package org.telegram.messenger.shadservice.auth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.shadservice.config.ShadServiceConfig;
import org.telegram.messenger.shadservice.crypto.WireCrypto;
import org.telegram.messenger.shadservice.diag.ShadDiagnostics;
import org.telegram.messenger.shadservice.errors.ShadException;
import org.telegram.messenger.shadservice.session.ShadSession;
import org.telegram.messenger.shadservice.transport.ShadTransport;

import java.security.KeyPair;

/**
 * Shad v6 authentication repository.
 *
 * <p>The same RSA key pair is kept in the in-memory {@link LoginAttempt} from
 * sendCode through signIn. The public value sent to the server is
 * transformV6(base64(PEM text)); the private value is used only to decrypt the
 * server-returned auth token. No cleartext auth fallback is accepted.</p>
 *
 * <p>All methods are blocking and must be called from a background thread.
 * Diagnostics contain no phone, code, token, key, or response body.</p>
 */
public final class AuthRepository {

    private final ShadTransport transport;

    public AuthRepository(@NonNull ShadTransport transport) {
        this.transport = transport;
    }

    /** Mutable state of one login attempt; never persisted or logged. */
    public static final class LoginAttempt {
        public String tmpSession;
        public String phoneNormalized;
        public String phoneCodeHash;
        public int codeDigitsCount;
        public KeyPair keyPair;
        public String publicKey;
        public String deviceHash;
    }

    public static final class CodeResult {
        public LoginAttempt attempt;
        public boolean needsPasskey;
        public String passkeyHint = "";
    }

    // --------------------------------------------------------------- sendCode

    @NonNull
    public CodeResult requestCode(@NonNull String phoneRaw, @Nullable String passKey)
            throws ShadException {
        String phone = normalizePhone(phoneRaw);
        LoginAttempt attempt = new LoginAttempt();
        attempt.tmpSession = WireCrypto.generateTmpSession();
        attempt.phoneNormalized = phone;
        attempt.deviceHash = "web-" + WireCrypto.randomHex(8);
        try {
            attempt.keyPair = WireCrypto.generateRsaKeyPair2048();
            attempt.publicKey = WireCrypto.publicKeyForWire(attempt.keyPair.getPublic());
        } catch (Exception e) {
            throw new ShadException(ShadException.FailureKind.PROTOCOL,
                    "RSA key generation failed: " + e.getClass().getSimpleName(),
                    -1, null, e);
        }

        JSONObject input = new JSONObject();
        try {
            input.put("phone_number", phone);
            // MAXRubika-compatible nullable pass_key; public_key is also sent
            // so servers that use it during sendCode can associate the same key.
            input.put("pass_key", passKey != null ? passKey : JSONObject.NULL);
            input.put("send_type", "SMS");
            input.put("public_key", attempt.publicKey);
        } catch (Exception e) {
            throw ShadException.protocol("bad sendCode input");
        }
        JSONObject resp = transport.handshakeRequest("sendCode", input, attempt.tmpSession);
        JSONObject data = dataObject(resp);

        if (containsStatus(resp, data, "SendPassKey") || containsStatus(resp, data, "SendPassword")) {
            CodeResult r = new CodeResult();
            r.attempt = attempt;
            r.needsPasskey = true;
            r.passkeyHint = firstNonEmpty(optStr(data, "hint_pass_key"), optStr(data, "hint"));
            ShadDiagnostics.log("auth", "sendCode result=passkey-required");
            return r;
        }

        String hash = optStr(data, "phone_code_hash");
        if (hash == null) {
            hash = deepFindString(resp, "phone_code_hash", 0);
        }
        if (hash == null || hash.isEmpty()) {
            throw ShadException.protocol("phone_code_hash missing in sendCode response");
        }
        attempt.phoneCodeHash = hash;
        attempt.codeDigitsCount = data != null ? data.optInt("code_digits_count", 0) : 0;
        CodeResult r = new CodeResult();
        r.attempt = attempt;
        r.needsPasskey = false;
        ShadDiagnostics.log("auth", "sendCode result=code-sent");
        return r;
    }

    // ----------------------------------------------------------------- signIn

    /**
     * Complete login only after signIn returns a decryptable 32-character auth
     * token and registerDevice confirms the new session. Any failure is fatal
     * to this login attempt; it is never converted into a local fake session.
     */
    @NonNull
    public ShadSession signIn(@NonNull LoginAttempt attempt, @NonNull String codeRaw)
            throws ShadException {
        String code = toLatinDigits(codeRaw);
        if (code.isEmpty()) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "empty code");
        }
        if (attempt.codeDigitsCount > 0 && code.length() != attempt.codeDigitsCount) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "invalid code length");
        }
        if (attempt.phoneCodeHash == null || attempt.phoneCodeHash.isEmpty()
                || attempt.tmpSession == null || attempt.keyPair == null
                || attempt.publicKey == null) {
            throw ShadException.protocol("incomplete login attempt; request a new code");
        }

        JSONObject input = new JSONObject();
        try {
            input.put("phone_number", attempt.phoneNormalized);
            input.put("phone_code", code);
            input.put("phone_code_hash", attempt.phoneCodeHash);
            input.put("public_key", attempt.publicKey);
        } catch (Exception e) {
            throw ShadException.protocol("bad signIn input");
        }
        JSONObject resp = transport.handshakeRequest("signIn", input, attempt.tmpSession);
        JSONObject data = dataObject(resp);

        String authEnc = deepFindString(resp, "auth", 0);
        String userGuid = deepFindString(resp, "user_guid", 0);
        String phone = data != null ? optStr(data, "phone") : null;
        if (phone == null) {
            phone = attempt.phoneNormalized;
        }
        if (authEnc == null || userGuid == null || userGuid.isEmpty()) {
            throw ShadException.protocol("signIn response missing auth/user_guid");
        }
        byte[] authKey = WireCrypto.decryptAuth(authEnc, attempt.keyPair.getPrivate());
        if (!WireCrypto.isPlausibleAuth(authKey)) {
            ShadDiagnostics.log("auth", "signIn result=auth-decrypt-failed");
            throw ShadException.protocol("auth decryption failed or returned an invalid token");
        }

        String pem = privateKeyPem(attempt.keyPair);
        ShadSession session = new ShadSession(userGuid, phone,
                ShadServiceConfig.USER_AGENT, pem, authKey, attempt.deviceHash);

        // registerDevice is mandatory according to the Shad v6 contract. Do
        // not defer network, protocol, or authentication failures: without a
        // confirmed registration subsequent RPCs can return NOT_REGISTERED.
        transport.request("registerDevice", deviceInput(session), session);
        ShadDiagnostics.log("auth", "registerDevice result=OK");
        ShadDiagnostics.log("auth", "signIn result=OK");
        return session;
    }

    /** Exact registerDevice model used by the verified web protocol flow. */
    @NonNull
    public static JSONObject deviceInput(@NonNull ShadSession session) throws ShadException {
        if (session.deviceHash == null || session.deviceHash.isEmpty()) {
            throw ShadException.protocol("stable device hash missing");
        }
        JSONObject input = new JSONObject();
        try {
            input.put("token_type", ShadServiceConfig.CLIENT_PLATFORM);
            input.put("token", "");
            input.put("app_version", "WB_" + ShadServiceConfig.CLIENT_APP_VERSION);
            input.put("lang_code", ShadServiceConfig.CLIENT_LANG_CODE);
            input.put("system_version", ShadServiceConfig.SYSTEM_VERSION);
            input.put("device_model", ShadServiceConfig.DEVICE_MODEL);
            input.put("device_hash", session.deviceHash);
        } catch (Exception e) {
            throw ShadException.protocol("bad registerDevice input");
        }
        return input;
    }

    // -------------------------------------------------------------- phone utils

    /** Map ASCII, Arabic, Persian, and full-width decimal digits to ASCII. */
    @NonNull
    public static String toLatinDigits(@Nullable String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            } else if (c >= '\u0660' && c <= '\u0669') {
                sb.append((char) ('0' + (c - '\u0660')));
            } else if (c >= '\u06F0' && c <= '\u06F9') {
                sb.append((char) ('0' + (c - '\u06F0')));
            } else if (c >= '\uFF10' && c <= '\uFF19') {
                sb.append((char) ('0' + (c - '\uFF10')));
            }
        }
        return sb.toString();
    }

    /**
     * Normalize Iranian local forms without destroying international numbers.
     * The wire form contains digits only and no leading plus sign.
     */
    @NonNull
    public static String normalizePhone(@NonNull String raw) throws ShadException {
        String d = toLatinDigits(raw);
        if (d.startsWith("00")) {
            d = d.substring(2);
        }
        if (d.length() == 11 && d.startsWith("0") && d.charAt(1) == '9') {
            d = "98" + d.substring(1);
        } else if (d.length() == 10 && d.startsWith("9")) {
            d = "98" + d;
        }
        if (d.length() < 10 || d.length() > 15) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "invalid phone number");
        }
        return d;
    }

    // ----------------------------------------------------------------- helpers

    @NonNull
    private static String privateKeyPem(@NonNull KeyPair kp) {
        String b64 = WireCrypto.base64Encode(kp.getPrivate().getEncoded());
        StringBuilder sb = new StringBuilder();
        sb.append("-----BEGIN PRIVATE KEY-----\n");
        for (int i = 0; i < b64.length(); i += 64) {
            sb.append(b64, i, Math.min(b64.length(), i + 64));
            sb.append('\n');
        }
        sb.append("-----END PRIVATE KEY-----\n");
        return sb.toString();
    }

    @Nullable
    private static JSONObject dataObject(@NonNull JSONObject resp) {
        JSONObject d = resp.optJSONObject("data");
        return d != null ? d : resp;
    }

    @Nullable
    private static String optStr(@NonNull JSONObject o, @NonNull String key) {
        Object v = o.opt(key);
        if (v instanceof String && !((String) v).isEmpty()) {
            return (String) v;
        }
        if (v instanceof Number) {
            return String.valueOf(v);
        }
        return null;
    }

    @NonNull
    private static String firstNonEmpty(@Nullable String a, @Nullable String b) {
        return a != null && !a.isEmpty() ? a : (b != null ? b : "");
    }

    private static boolean containsStatus(@NonNull JSONObject resp, @Nullable JSONObject data,
                                          @NonNull String needle) {
        String[] keys = {"status", "status_det", "app_status", "send_type", "type"};
        for (String k : keys) {
            String v = optStr(resp, k);
            if (v != null && v.contains(needle)) {
                return true;
            }
            if (data != null) {
                v = optStr(data, k);
                if (v != null && v.contains(needle)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Depth-limited field search; values are never included in diagnostics. */
    @Nullable
    static String deepFindString(@Nullable JSONObject o, @NonNull String key, int depth) {
        if (o == null || depth > 6) {
            return null;
        }
        String direct = optStr(o, key);
        if (direct != null) {
            return direct;
        }
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) {
            Object v = o.opt(it.next());
            if (v instanceof JSONObject) {
                String r = deepFindString((JSONObject) v, key, depth + 1);
                if (r != null) {
                    return r;
                }
            } else if (v instanceof JSONArray) {
                JSONArray arr = (JSONArray) v;
                for (int i = 0; i < arr.length(); i++) {
                    Object el = arr.opt(i);
                    if (el instanceof JSONObject) {
                        String r = deepFindString((JSONObject) el, key, depth + 1);
                        if (r != null) {
                            return r;
                        }
                    }
                }
            }
        }
        return null;
    }
}
