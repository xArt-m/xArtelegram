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
import java.util.Iterator;

public final class ShadAuth {

    private ShadAuth() {
    }

    /** Keep digits only (compat). Regex-free (zero ICU pattern dependency). */
    @NonNull
    public static String normalizePhone(@NonNull String phone) {
        StringBuilder sb = new StringBuilder(phone.length());
        for (int i = 0; i < phone.length(); i++) {
            char c = phone.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            }
        }
        return sb.toString();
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
        // Always generate a FRESH keypair for every handshake (as the
        // reference clients do). Reusing a stored pair would resurrect the
        // pre-2.1.0 DER-encoded public key held by older sessions and the
        // server would again reject signIn with INVALID INPUT.
        try {
            String[] keys = ShadWireCrypto.generateRsaKeys();
            session.publicKey = keys[0];
            session.privateKey = keys[1];
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                    "RSA key generation failed: " + e.getMessage(), null);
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

    /**
     * Parsed sendCode result, mirroring the real server contract (as used by
     * the maintained MAXRubika client): the application status lives in
     * data.status and can be "OK" (code sent, phone_code_hash present) or
     * "SendPassKey" (two-step password required BEFORE any code is sent,
     * with an optional hint_pass_key). It is never assumed to look like a
     * Telegram auth.sentCode.
     */
    public static final class SendCodeResult {
        public boolean passKeyRequired;
        public String hintPassKey = "";
        public String phoneCodeHash = "";
        public String sendType = "";
        public String appStatus = "";
    }

    @NonNull
    public static SendCodeResult parseSendCodeResponse(@NonNull JSONObject resp) {
        SendCodeResult r = new SendCodeResult();
        JSONObject data = resp.optJSONObject("data");
        JSONObject src = data != null ? data : resp;
        r.appStatus = src.optString("status", resp.optString("status", ""));
        if ("SendPassKey".equals(r.appStatus) || "SendPassword".equals(r.appStatus)) {
            r.passKeyRequired = true;
            r.hintPassKey = firstNonEmpty(src.optString("hint_pass_key", ""), src.optString("hint", ""));
            return r;
        }
        r.phoneCodeHash = deepFindString(resp, "phone_code_hash");
        r.sendType = firstNonEmpty(deepFindString(resp, "send_type"), src.optString("send_type", ""));
        return r;
    }

    @NonNull
    public static SendCodeResult requestCodeEx(@NonNull Context context, @NonNull ShadSession session,
                                               @NonNull String phone, @Nullable String passKey)
            throws ShadConfig.ShadException {
        // Shad-only connectivity preflight: refresh DC discovery; if Shad
        // infrastructure is unreachable, drop the sticky host so the request
        // rotates to the next Shad server (Telegram proxy is never involved).
        try {
            if (!ShadClient.checkShadConnectivity()) {
                session.messengerHost = "";
            }
        } catch (Exception ignore) {
        }
        session.phoneNumber = toInternationalDigits(phone);
        beginHandshake(session);

        JSONObject input = new JSONObject();
        try {
            input.put("phone_number", session.phoneNumber);
            // The maintained Shad clients always send pass_key (null when the
            // account has no two-step password / not provided yet). Omitting
            // the field is rejected by the server as INVALID INPUT.
            input.put("pass_key", passKey != null ? passKey : JSONObject.NULL);
            input.put("send_type", "SMS");
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad sendCode input", null);
        }

        JSONObject resp = ShadClient.handshakeRequest(ShadConfig.Method.SEND_CODE, input, session);
        SendCodeResult result = parseSendCodeResponse(resp);
        if (result.passKeyRequired) {
            session.passKeyHint = result.hintPassKey;
            saveQuietly(context, session);
            return result;
        }
        if (TextUtils.isEmpty(result.phoneCodeHash)) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL,
                    "sendCode failed: no phone_code_hash in server response (keys: "
                            + ShadClient.truncate(topLevelKeys(resp)) + ")", result.appStatus);
        }
        session.passKeyHint = null;
        session.phoneCodeHash = result.phoneCodeHash;
        saveQuietly(context, session);
        return result;
    }

    @NonNull
    public static ShadSession requestCode(@NonNull Context context, @NonNull ShadSession session,
                                          @NonNull String phone, @Nullable String passKey)
            throws ShadConfig.ShadException {
        SendCodeResult result = requestCodeEx(context, session, phone, passKey);
        if (result.passKeyRequired) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PASSWORD_REQUIRED,
                    "two-step passcode required", "SendPassKey");
        }
        return session;
    }

    private static String firstNonEmpty(@NonNull String a, @NonNull String b) {
        return !TextUtils.isEmpty(a) ? a : b;
    }

    /** Bounded recursive search for a string field anywhere in the response tree. */
    @Nullable
    public static String deepFindString(@Nullable JSONObject obj, @NonNull String key) {
        return deepFind(obj, key, 0);
    }

    @Nullable
    private static String deepFind(@Nullable Object node, @NonNull String key, int depth) {
        if (node == null || depth > 6) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            String v = o.optString(key, "");
            if (!v.isEmpty() && !"null".equals(v)) {
                return v;
            }
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String found = deepFind(o.opt(it.next()), key, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof org.json.JSONArray) {
            org.json.JSONArray a = (org.json.JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = deepFind(a.opt(i), key, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String topLevelKeys(@NonNull JSONObject o) {
        StringBuilder sb = new StringBuilder();
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(it.next());
        }
        return sb.toString();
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

        // Application-level status lives in data.status (see MAXRubika start flow):
        // SendPassKey -> password required first; CodeIsInvalid / CodeIsExpired
        // are reported without an auth token.
        JSONObject dataObj = resp.optJSONObject("data");
        String appStatus = dataObj != null ? dataObj.optString("status", "") : resp.optString("status", "");
        if ("SendPassKey".equals(appStatus) || "SendPassword".equals(appStatus)) {
            session.passKeyHint = dataObj != null
                    ? firstNonEmpty(dataObj.optString("hint_pass_key", ""), dataObj.optString("hint", "")) : "";
            return session; // unauthenticated: passcode step required
        }
        if ("CodeIsInvalid".equals(appStatus)) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.CODE_IS_INVALID, "invalid code", "CodeIsInvalid");
        }
        if ("CodeIsExpired".equals(appStatus)) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.CODE_EXPIRED, "code expired", "CodeIsExpired");
        }
        java.util.List<String> authValues = extractAuthValues(resp);
        ShadDiagnostics.log("signIn", "appStatus=" + appStatus + " authValues=" + authValues.size()
                + " authLens=" + lensOf(authValues) + " pubKeyLen="
                + (session.publicKey != null ? session.publicKey.length() : 0)
                + " " + ShadDiagnostics.keysSummary());
        if (authValues.isEmpty()) {
            // No auth token and no recognised two-step status above: the
            // server response does not match the documented signIn contract.
            // Never report a fake success — surface a protocol mismatch.
            // (Any other passcode-related status still routes to the
            // passcode step, as before.)
            if (appStatus.toUpperCase().contains("PASS")) {
                return session; // unauthenticated: passcode step required
            }
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL_MISMATCH,
                    "signIn returned no auth token (status: " + appStatus + "); "
                            + ShadDiagnostics.keysSummary(), appStatus);
        }
        finalizeLogin(context, session, authValues, extractUserGuid(resp));
        return session;
    }

    private static void finalizeLogin(@NonNull Context context, @NonNull ShadSession session,
                                      @NonNull java.util.List<String> authValues, @Nullable String userGuid)
            throws ShadConfig.ShadException {
        StringBuilder decryptSummary = new StringBuilder();
        String decryptedAuth = tryDecryptAuth(session.privateKey, authValues, decryptSummary);
        if (decryptedAuth == null) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL_MISMATCH,
                    "auth decryption failed; " + decryptSummary.toString(), null);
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
            ShadDiagnostics.log("registerDevice", "result=OK " + ShadDiagnostics.keysSummary());
        } catch (ShadConfig.ShadException e) {
            ShadDiagnostics.log("registerDevice", "result=FAIL kind=" + e.kind + " status=" + e.serverStatus);
            if (e.isAuthExpired()) {
                session.authenticated = false;
                saveQuietly(context, session);
                throw e;
            }
        }
    }

    /**
     * Decrypt the signIn auth token, trying every documented-compatible
     * candidate and recording SAFE per-attempt outcomes (algorithm names,
     * input variant labels, exception class names, lengths — never values).
     * Primary per references: RSA-OAEP(SHA-1/MGF1-SHA-1) over base64(auth).
     * Probe candidates: transformV6(auth) input, URL-safe/padding-fixed
     * base64, hex input, OAEP-SHA-256 variants, PKCS#1 v1.5. A candidate is
     * accepted only when padding verifies AND the plaintext is a plausible
     * token (trimmed length >= 32, printable non-space ASCII). Nothing is
     * guessed: exhausting all candidates returns null (honest failure).
     */
    @Nullable
    private static String tryDecryptAuth(@Nullable String privateKeyPem,
                                         @NonNull java.util.List<String> authValues,
                                         @NonNull StringBuilder summaryOut) {
        String privParse = ShadWireCrypto.parsePrivateKeyErrorName(privateKeyPem != null ? privateKeyPem : "");
        StringBuilder attempts = new StringBuilder();
        if (!"ok".equals(privParse)) {
            summaryOut.append("privParse=").append(privParse);
            ShadDiagnostics.log("authDecrypt", summaryOut.toString());
            return null;
        }
        int valueIndex = 0;
        for (String authRaw : authValues) {
            valueIndex++;
            String base = "v" + valueIndex + "(len=" + authRaw.length() + ")";
            if (authRaw.length() == 32 && isPlausibleAuth(authRaw)) {
                appendAttempt(attempts, base + "/cleartext:OK");
                summaryOut.append("privParse=ok tries=").append(attempts);
                ShadDiagnostics.log("authDecrypt", summaryOut.toString());
                return authRaw.trim();
            }
            java.util.List<byte[]> cipherInputs = new java.util.ArrayList<>();
            java.util.List<String> inputLabels = new java.util.ArrayList<>();
            try {
                cipherInputs.add(ShadWireCrypto.decodeBase64Lenient(authRaw));
                inputLabels.add("b64");
            } catch (Exception e) {
                appendAttempt(attempts, base + "/b64:" + e.getClass().getSimpleName());
            }
            try {
                cipherInputs.add(ShadWireCrypto.decodeBase64Lenient(ShadWireCrypto.transformV6(authRaw)));
                inputLabels.add("tr");
            } catch (Exception e) {
                appendAttempt(attempts, base + "/tr:" + e.getClass().getSimpleName());
            }
            if (isHexLike(authRaw)) {
                try {
                    cipherInputs.add(ShadWireCrypto.fromHex(authRaw));
                    inputLabels.add("hex");
                } catch (Exception e) {
                    appendAttempt(attempts, base + "/hex:" + e.getClass().getSimpleName());
                }
            }
            for (int ci = 0; ci < cipherInputs.size(); ci++) {
                String plain = tryDecryptWith(privateKeyPem, cipherInputs.get(ci), inputLabels.get(ci), base, attempts);
                if (plain != null) {
                    summaryOut.append("privParse=ok tries=").append(attempts);
                    ShadDiagnostics.log("authDecrypt", summaryOut.toString());
                    return plain;
                }
            }
        }
        summaryOut.append("privParse=ok tries=").append(attempts)
                .append(" ").append(ShadDiagnostics.keysSummary());
        ShadDiagnostics.log("authDecrypt", summaryOut.toString());
        return null;
    }

    private static void appendAttempt(@NonNull StringBuilder attempts, @NonNull String text) {
        if (attempts.length() > 0) {
            attempts.append('|');
        }
        attempts.append(text);
    }

    @Nullable
    private static String tryDecryptWith(@Nullable String privateKeyPem, @NonNull byte[] ciphertext,
                                         @NonNull String inputLabel, @NonNull String base,
                                         @NonNull StringBuilder attempts) {
        String[][] algos = {
                {"oaep1", "SHA-1", "SHA-1"},
                {"oaep256", "SHA-256", "SHA-256"},
                {"oaep256m1", "SHA-256", "SHA-1"},
                {"pkcs1", null, null}
        };
        for (String[] algo : algos) {
            byte[] plainBytes;
            try {
                if (algo[1] == null) {
                    plainBytes = ShadWireCrypto.decryptRsaPkcs1(privateKeyPem, ciphertext);
                } else {
                    plainBytes = ShadWireCrypto.decryptRsaOaepSpec(privateKeyPem, ciphertext, algo[1], algo[2]);
                }
            } catch (Exception e) {
                appendAttempt(attempts, base + "/" + algo[0] + "/" + inputLabel + ":" + e.getClass().getSimpleName());
                continue;
            }
            String plain = new String(plainBytes, java.nio.charset.StandardCharsets.UTF_8);
            String trimmed = plain.trim();
            if (isPlausibleAuth(trimmed)) {
                appendAttempt(attempts, base + "/" + algo[0] + "/" + inputLabel + ":OK(len=" + trimmed.length() + ")");
                return trimmed;
            }
            appendAttempt(attempts, base + "/" + algo[0] + "/" + inputLabel + ":OK-unusable(len=" + trimmed.length() + ")");
        }
        return null;
    }

    private static boolean isHexLike(@NonNull String s) {
        if (s.length() < 64 || (s.length() & 1) != 0) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static boolean isPlausibleAuth(@Nullable String s) {
        if (s == null) {
            return false;
        }
        String t = s.trim();
        if (t.length() < 32) {
            return false;
        }
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c < 33 || c > 126) {
                return false;
            }
        }
        return true;
    }

    /**
     * Two-step passcode handling via the documented pass_key flow: restart the
     * handshake with sendCode{pass_key=password}. The server then expects a
     * fresh code, so the returned session is NOT authenticated yet and carries
     * the new phone_code_hash; the UI must collect the new code and signIn again.
     * If the server still answers SendPassKey the password was wrong
     * (InvalidPassKey in the maintained Shad clients).
     */
    public static ShadSession twoStepVerify(@NonNull Context context, @NonNull ShadSession session, @NonNull String password)
            throws ShadConfig.ShadException {
        if (TextUtils.isEmpty(session.phoneNumber)) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "phone number missing", null);
        }
        SendCodeResult result = requestCodeEx(context, session, session.phoneNumber, password);
        if (result.passKeyRequired) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.INVALID_PASSKEY, "invalid passcode", "InvalidPassKey");
        }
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
        if (e.kind == ShadConfig.FailureKind.PASSWORD_REQUIRED) {
            return true;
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
        String hash = deepFindString(resp, "phone_code_hash");
        return hash != null ? hash : "";
    }

    /**
     * All STRING values stored under key "auth" anywhere in the response
     * (deduplicated, traversal order). String-typed only: a non-string
     * "auth" (null/object/bool) must never be coerced into a fake token.
     */
    @NonNull
    private static java.util.List<String> extractAuthValues(@NonNull JSONObject resp) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        collectAuthValues(resp, out, 0);
        return new java.util.ArrayList<>(out);
    }

    private static void collectAuthValues(@Nullable Object node, @NonNull java.util.LinkedHashSet<String> out, int depth) {
        if (node == null || depth > 6) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            Object v = o.opt("auth");
            if (v instanceof String && !((String) v).isEmpty()) {
                out.add((String) v);
            }
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                collectAuthValues(o.opt(it.next()), out, depth + 1);
            }
        } else if (node instanceof org.json.JSONArray) {
            org.json.JSONArray a = (org.json.JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectAuthValues(a.opt(i), out, depth + 1);
            }
        }
    }

    @NonNull
    private static String lensOf(@NonNull java.util.List<String> values) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(values.get(i).length());
        }
        return sb.append(']').toString();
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
