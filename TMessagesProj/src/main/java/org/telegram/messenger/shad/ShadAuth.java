/*
 * xA Sh — Shad authentication (API v6 handshake).
 *
 * Real flow, cross-checked in the inspected reference implementations
 * (Python "shadism", PHP serializer, ArseinShad, MAXRubika documentation):
 *
 *   1. Generate tmp_session (32 lowercase chars); session key = deriveAesKey(tmp).
 *   2. Generate a 1024-bit RSA keypair; send transformV6(base64(public key)).
 *   3. handshake "sendCode"  {phone_number (international digits), send_type:"SMS"}
 *      (with "pass_key" when the account has a two-step password — documented
 *      MAXRubika send_code parameter) -> phone_code_hash.
 *   4. handshake "signIn"    {phone_code, phone_number, phone_code_hash, public_key}
 *      -> auth token encrypted with our RSA public key (OAEP-SHA1) + user{user_guid}.
 *   5. Decrypt auth with the private key; permanent session key =
 *      deriveAesKey(auth); wire auth = transformV6(auth).
 *   6. registerDevice to prove the session (INVALID_AUTH here = dead session).
 *
 * Two-step login is NOT implemented by the bot libraries (they assume an
 * already-authorized session). The documented client flow for passcode
 * accounts is the pass_key parameter on sendCode; {@link #twoStepVerify}
 * restarts the handshake that way and a fresh code is then required.
 * Classified DOCUMENTED-BUT-UNTESTED until verified on a live account.
 */

package org.telegram.messenger.shad;

import android.content.Context;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.security.SecureRandom;

public final class ShadAuth {

    private ShadAuth() {
    }

    /** Keep digits only (compat). */
    @NonNull
    public static String normalizePhone(@NonNull String phone) {
        return phone.replaceAll("[^0-9]", "");
    }

    /**
     * Convert a user-typed Iranian number to the international digits form the
     * API expects (country code 98 + subscriber, no '+'):
     * 0912... / +98 912... / 0098912... / 912... -> 98912...
     * Non-Iranian numbers are returned as bare digits.
     */
    @NonNull
    public static String toInternationalDigits(@NonNull String phone) {
        String digits = normalizePhone(phone);
        if (digits.startsWith("00")) {
            digits = digits.substring(2);
        }
        if (digits.startsWith("98") && digits.length() >= 12) {
            return digits;
        }
        if (digits.startsWith("0") && digits.length() == 11) {
            return "98" + digits.substring(1);
        }
        if (digits.length() == 10 && digits.startsWith("9")) {
            return "98" + digits;
        }
        return digits;
    }

    private static void beginHandshake(@NonNull ShadSession session) throws ShadConfig.ShadException {
        session.tmpSession = ShadWireCrypto.generateTmpSession();
        session.keyHex = ShadWireCrypto.toHex(ShadWireCrypto.deriveAesKey(session.tmpSession));
        session.ivHex = "";
        if (TextUtils.isEmpty(session.messengerHost)) {
            session.messengerHost = ShadConfig.DEFAULT_HOSTS[0];
        }
        if (TextUtils.isEmpty(session.privateKey) || TextUtils.isEmpty(session.publicKey)) {
            try {
                String[] keys = ShadWireCrypto.generateRsaKeys();
                session.publicKey = keys[0];
                session.privateKey = keys[1];
            } catch (Exception e) {
                throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                        "RSA key generation failed: " + e.getMessage(), null);
            }
        }
    }

    private static void saveQuietly(@NonNull Context context, @NonNull ShadSession session) {
        try {
            session.save(context);
        } catch (Exception ignore) {
            // Kept in memory for this login attempt; persistence is best-effort here.
        }
    }

    @NonNull
    public static ShadSession requestCode(@NonNull Context context, @NonNull ShadSession session, @NonNull String phone)
            throws ShadConfig.ShadException {
        return requestCode(context, session, phone, null);
    }

    @NonNull
    public static ShadSession requestCode(@NonNull Context context, @NonNull ShadSession session,
                                          @NonNull String phone, @Nullable String passKey)
            throws ShadConfig.ShadException {
        session.phoneNumber = toInternationalDigits(phone);
        beginHandshake(session);

        JSONObject input = new JSONObject();
        try {
            input.put("phone_number", session.phoneNumber);
            input.put("send_type", "SMS");
            if (!TextUtils.isEmpty(passKey)) {
                input.put("pass_key", passKey);
            }
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad sendCode input", null);
        }

        JSONObject resp = ShadClient.handshakeRequest(ShadConfig.Method.SEND_CODE, input, session);
        String hash = extractPhoneCodeHash(resp);
        if (TextUtils.isEmpty(hash)) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                    "sendCode failed: no phone_code_hash in server response", null);
        }
        session.phoneCodeHash = hash;
        saveQuietly(context, session);
        return session;
    }

    /**
     * Complete login with the SMS/app code. On success the session is
     * authenticated and the permanent (auth-derived) key is installed.
     * If the server requires a two-step passcode instead of returning auth,
     * the session is returned unauthenticated (caller shows the passcode step).
     */
    @NonNull
    public static ShadSession signIn(@NonNull Context context, @NonNull ShadSession session, @NonNull String code)
            throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            input.put("phone_code", normalizePhone(code));
            input.put("phone_number", session.phoneNumber);
            input.put("phone_code_hash", session.phoneCodeHash);
            input.put("public_key", session.publicKey);
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad signIn input", null);
        }

        JSONObject resp;
        try {
            resp = ShadClient.handshakeRequest(ShadConfig.Method.SIGN_IN, input, session);
        } catch (ShadConfig.ShadException e) {
            if (isTwoStepStatus(e.serverStatus)) {
                return session; // unauthenticated: passcode step required
            }
            throw e;
        }

        String authRaw = extractAuth(resp);
        if (TextUtils.isEmpty(authRaw)) {
            return session; // no auth returned (e.g. two-step required)
        }
        finalizeLogin(context, session, authRaw, extractUserGuid(resp));
        return session;
    }

    private static void finalizeLogin(@NonNull Context context, @NonNull ShadSession session,
                                      @NonNull String authRaw, @Nullable String userGuid)
            throws ShadConfig.ShadException {
        String decryptedAuth;
        try {
            decryptedAuth = ShadWireCrypto.decryptRsaOaep(session.privateKey, authRaw);
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                    "auth decryption failed: " + e.getMessage(), null);
        }
        if (decryptedAuth.length() < 32) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                    "auth token returned by server is too short", null);
        }
        session.auth = decryptedAuth;
        session.decodeAuth = ShadWireCrypto.transformV6(decryptedAuth);
        session.keyHex = ShadWireCrypto.toHex(ShadWireCrypto.deriveAesKey(decryptedAuth));
        session.ivHex = "";
        if (!TextUtils.isEmpty(userGuid)) {
            session.userGuid = userGuid;
        }
        session.authenticated = true;
        session.loginTime = System.currentTimeMillis();
        saveQuietly(context, session);

        // Prove the session the way the reference clients do. Other errors than
        // INVALID_AUTH are tolerated (transient), an auth error means dead session.
        try {
            ShadClient.request(ShadConfig.Method.REGISTER_DEVICE, deviceInput(), session);
        } catch (ShadConfig.ShadException e) {
            if (e.isAuthExpired()) {
                session.authenticated = false;
                saveQuietly(context, session);
                throw e;
            }
        }
    }

    /**
     * Two-step passcode handling via the documented pass_key flow: restart the
     * handshake with sendCode{pass_key=password}. The server then expects a
     * fresh code, so the returned session is NOT authenticated yet and carries
     * the new phone_code_hash; the UI must collect the new code and signIn again.
     */
    @NonNull
    public static ShadSession twoStepVerify(@NonNull Context context, @NonNull ShadSession session, @NonNull String password)
            throws ShadConfig.ShadException {
        if (TextUtils.isEmpty(session.phoneNumber)) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "phone number missing", null);
        }
        // Fresh tmp session + key; keep the existing RSA pair for the following signIn.
        String keepPriv = session.privateKey;
        String keepPub = session.publicKey;
        beginHandshake(session);
        session.privateKey = keepPriv;
        session.publicKey = keepPub;
        if (TextUtils.isEmpty(session.privateKey) || TextUtils.isEmpty(session.publicKey)) {
            String[] keys;
            try {
                keys = ShadWireCrypto.generateRsaKeys();
            } catch (Exception e) {
                throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                        "RSA key generation failed: " + e.getMessage(), null);
            }
            session.publicKey = keys[0];
            session.privateKey = keys[1];
        }

        JSONObject input = new JSONObject();
        try {
            input.put("phone_number", session.phoneNumber);
            input.put("send_type", "SMS");
            input.put("pass_key", password);
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad sendCode input", null);
        }
        JSONObject resp = ShadClient.handshakeRequest(ShadConfig.Method.SEND_CODE, input, session);
        String hash = extractPhoneCodeHash(resp);
        if (TextUtils.isEmpty(hash)) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                    "sendCode with pass_key failed: no phone_code_hash in response", null);
        }
        session.phoneCodeHash = hash;
        session.auth = "";
        session.decodeAuth = "";
        session.authenticated = false;
        saveQuietly(context, session);
        return session;
    }

    /** Authenticated self lookup (getUserInfo with empty input = self). */
    @Nullable
    public static ShadModels.ShadUser getSelf(@NonNull Context context, @NonNull ShadSession session)
            throws ShadConfig.ShadException {
        JSONObject resp = ShadClient.request(ShadConfig.Method.GET_USER_INFO, new JSONObject(), session);
        JSONObject user = resp.optJSONObject("user");
        if (user == null) {
            JSONObject data = resp.optJSONObject("data");
            if (data != null) {
                user = data.optJSONObject("user");
            }
        }
        return ShadModels.ShadUser.fromJson(user != null ? user : resp);
    }

    /**
     * Connectivity probe for one account: registerDevice doubles as the
     * reference clients' session validation. Returns null when healthy,
     * otherwise the typed failure kind.
     */
    @Nullable
    public static ShadConfig.FailureKind ping(@NonNull ShadSession session) {
        try {
            ShadClient.request(ShadConfig.Method.REGISTER_DEVICE, deviceInput(), session);
            return null;
        } catch (ShadConfig.ShadException e) {
            return e.kind;
        }
    }

    @NonNull
    public static JSONObject deviceInput() {
        JSONObject input = new JSONObject();
        try {
            input.put("app_version", "WB_" + ShadConfig.CLIENT_APP_VERSION);
            input.put("device_hash", randomDigits(26));
            input.put("device_model", "Chrome 153");
            input.put("is_multi_account", false);
            input.put("lang_code", ShadConfig.CLIENT_LANG_CODE);
            input.put("system_version", "Mac/iOS");
            input.put("token", "");
            input.put("token_type", ShadConfig.CLIENT_PLATFORM);
        } catch (Exception ignore) {
        }
        return input;
    }

    private static String randomDigits(int length) {
        SecureRandom rnd = new SecureRandom();
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append((char) ('0' + rnd.nextInt(10)));
        }
        return sb.toString();
    }

    /**
     * True when a failure indicates the server wants the two-step passcode
     * (matched on the server status/message, never logged values). Used by the
     * Telegram login UI state machine to route Phone -> Password -> Code.
     */
    public static boolean isTwoStepRequired(@Nullable ShadConfig.ShadException e) {
        if (e == null) {
            return false;
        }
        String st = e.serverStatus != null ? e.serverStatus : "";
        String msg = e.getMessage() != null ? e.getMessage() : "";
        String all = (st + " " + msg).toUpperCase();
        return all.contains("TWO_STEP") || all.contains("TWOSTEP") || all.contains("PASSCODE")
                || all.contains("PASSWORD") || all.contains("PASS_KEY") || all.contains("PASSKEY");
    }

    private static boolean isTwoStepStatus(@Nullable String status) {
        if (status == null) {
            return false;
        }
        String s = status.toUpperCase();
        return s.contains("TWO") || s.contains("PASSCODE") || s.contains("PASSWORD");
    }

    private static String extractPhoneCodeHash(@NonNull JSONObject resp) {
        String hash = resp.optString("phone_code_hash", "");
        if (hash.isEmpty()) {
            JSONObject data = resp.optJSONObject("data");
            if (data != null) {
                hash = data.optString("phone_code_hash", "");
            }
        }
        return hash;
    }

    private static String extractAuth(@NonNull JSONObject resp) {
        String auth = resp.optString("auth", "");
        if (auth.isEmpty()) {
            JSONObject data = resp.optJSONObject("data");
            if (data != null) {
                auth = data.optString("auth", "");
            }
        }
        return auth;
    }

    private static String extractUserGuid(@NonNull JSONObject resp) {
        JSONObject user = resp.optJSONObject("user");
        if (user == null) {
            JSONObject data = resp.optJSONObject("data");
            if (data != null) {
                user = data.optJSONObject("user");
            }
        }
        return user != null ? user.optString("user_guid", "") : "";
    }
}
