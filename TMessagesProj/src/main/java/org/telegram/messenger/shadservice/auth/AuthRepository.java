package org.telegram.messenger.shadservice.auth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;
import org.telegram.messenger.shadservice.config.ShadServiceConfig;
import org.telegram.messenger.shadservice.crypto.WireCrypto;
import org.telegram.messenger.shadservice.diag.ShadDiagnostics;
import org.telegram.messenger.shadservice.errors.ShadException;
import org.telegram.messenger.shadservice.session.ShadSession;
import org.telegram.messenger.shadservice.transport.ShadTransport;

import java.security.KeyPair;
import java.security.PrivateKey;

/**
 * Genuine Shad authentication (SPEC §6), rewritten fresh over
 * {@link ShadTransport} handshake + authenticated requests.
 *
 * <p>Flow (device-proven contract, MAXRubika-referenced):</p>
 * <ol>
 *   <li>{@code sendCode} via tmp_session envelope → {@code phone_code_hash},
 *       or a passkey requirement (then re-sendCode with {@code pass_key}).</li>
 *   <li>{@code signIn} with a FRESH RSA-2048 pair per attempt →
 *       encrypted {@code auth} decrypted here (OAEP probes in WireCrypto),
 *       {@code user_guid} + {@code phone} from the server payload.</li>
 *   <li>{@code registerDevice} proof on the new session; INVALID_AUTH there
 *       means the session is dead and login fails honestly.</li>
 * </ol>
 *
 * <p>All methods block; callers must use a background thread. Nothing here
 * logs secrets: diagnostics carry method/status/field names only.</p>
 */
public final class AuthRepository {

    private final ShadTransport transport;

    public AuthRepository(@NonNull ShadTransport transport) {
        this.transport = transport;
    }

    /** Mutable state of one login attempt (never persisted). */
    public static final class LoginAttempt {
        public String tmpSession;
        public String phoneNormalized;
        public String phoneCodeHash;
        /** RSA pair generated at sendCode time (bundle contract), reused by signIn. */
        public String privateKeyPem;
        public String publicKeyWire;
    }

    public static final class CodeResult {
        public LoginAttempt attempt;
        public boolean needsPasskey;
    }

    // --------------------------------------------------------------- sendCode

    @NonNull
    public CodeResult requestCode(@NonNull String phoneRaw, @Nullable String passKey)
            throws ShadException {
        String phone = normalizePhone(phoneRaw);
        LoginAttempt attempt = new LoginAttempt();
        attempt.tmpSession = WireCrypto.generateTmpSession();
        attempt.phoneNormalized = phone;

        KeyPair kp;
        try {
            kp = WireCrypto.generateRsaKeyPair2048();
        } catch (Exception e) {
            throw new ShadException(ShadException.FailureKind.PROTOCOL,
                    "key generation failed: " + e.getClass().getSimpleName(), -1, null, e);
        }
        attempt.privateKeyPem = privateKeyPem(kp);
        attempt.publicKeyWire = WireCrypto.publicKeyWire(kp.getPublic());

        JSONObject input = new JSONObject();
        try {
            input.put("phone_number", phone);
            input.put("public_key", attempt.publicKeyWire);
            if (passKey != null) {
                input.put("pass_key", passKey);
            } else {
                input.put("pass_key", JSONObject.NULL);
            }
            input.put("send_type", "SMS");
        } catch (Exception e) {
            throw ShadException.protocol("bad sendCode input");
        }
        JSONObject resp = transport.handshakeRequest("sendCode", input, attempt.tmpSession);
        JSONObject data = dataObject(resp);

        if (containsStatus(resp, data, "SendPassKey")) {
            CodeResult r = new CodeResult();
            r.attempt = attempt;
            r.needsPasskey = true;
            ShadDiagnostics.log("auth", "sendCode result=passkey-required");
            return r;
        }
        String hash = data != null ? optStr(data, "phone_code_hash") : null;
        if (hash == null) {
            hash = deepFindString(resp, "phone_code_hash", 0);
        }
        if (hash == null || hash.isEmpty()) {
            throw ShadException.protocol("phone_code_hash missing in sendCode response");
        }
        attempt.phoneCodeHash = hash;
        CodeResult r = new CodeResult();
        r.attempt = attempt;
        r.needsPasskey = false;
        ShadDiagnostics.log("auth", "sendCode result=code-sent");
        return r;
    }

    // ----------------------------------------------------------------- signIn

    /**
     * Complete login for an attempt from {@link #requestCode}. On success the
     * returned session is server-confirmed (signIn OK + registerDevice proof
     * attempted; INVALID_AUTH during proof is fatal and propagated).
     */
    @NonNull
    public ShadSession signIn(@NonNull LoginAttempt attempt, @NonNull String codeRaw)
            throws ShadException {
        String code = toLatinDigits(codeRaw);
        if (code.isEmpty()) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "empty code");
        }
        if (attempt.phoneCodeHash == null || attempt.phoneCodeHash.isEmpty()) {
            throw ShadException.protocol("missing phone_code_hash for signIn");
        }
        PrivateKey privKey;
        String privPem = attempt.privateKeyPem;
        try {
            if (privPem == null || privPem.isEmpty()) {
                KeyPair kp = WireCrypto.generateRsaKeyPair2048();
                privPem = privateKeyPem(kp);
                attempt.privateKeyPem = privPem;
                attempt.publicKeyWire = WireCrypto.publicKeyWire(kp.getPublic());
            }
            privKey = WireCrypto.parsePrivateKey(privPem);
        } catch (Exception e) {
            throw new ShadException(ShadException.FailureKind.PROTOCOL,
                    "key preparation failed: " + e.getClass().getSimpleName(), -1, null, e);
        }
        JSONObject input = new JSONObject();
        try {
            input.put("phone_number", attempt.phoneNormalized);
            input.put("phone_code", code);
            input.put("phone_code_hash", attempt.phoneCodeHash);
            input.put("public_key", attempt.publicKeyWire);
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
        if (authEnc == null || userGuid == null) {
            throw ShadException.protocol("signIn response missing auth/user_guid");
        }
        byte[] authKey = WireCrypto.decryptAuth(authEnc, privKey);
        if (authKey == null || authKey.length < 32) {
            ShadDiagnostics.log("auth", "signIn result=auth-decrypt-failed");
            throw ShadException.protocol("auth decryption failed");
        }
        String pem = privPem;
        ShadSession session = new ShadSession(userGuid, phone,
                ShadServiceConfig.DEFAULT_CLIENT_IDENTITY, pem, authKey);

        // registerDevice proof: INVALID_AUTH here = dead session (fatal).
        try {
            transport.request("registerDevice", deviceInput(), session);
            ShadDiagnostics.log("auth", "registerDevice result=OK");
        } catch (ShadException e) {
            if (e.kind == ShadException.FailureKind.INVALID_AUTH) {
                ShadDiagnostics.log("auth", "registerDevice result=invalid-auth");
                throw e;
            }
            ShadDiagnostics.log("auth", "registerDevice result=deferred kind=" + e.kind);
        }
        ShadDiagnostics.log("auth", "signIn result=OK");
        return session;
    }

    /** Device-proven registerDevice payload shape. */
    @NonNull
    public static JSONObject deviceInput() {
        JSONObject input = new JSONObject();
        try {
            input.put("app_version", "WB_" + ShadServiceConfig.CLIENT_APP_VERSION);
            input.put("device_hash", WireCrypto.randomDigits(26));
            input.put("device_model", "Chrome 153");
            input.put("is_multi_account", false);
            input.put("lang_code", ShadServiceConfig.CLIENT_LANG_CODE);
            input.put("system_version", "Mac/iOS");
            input.put("token", "");
            input.put("token_type", ShadServiceConfig.CLIENT_PLATFORM);
        } catch (Exception ignored) {
        }
        return input;
    }

    // -------------------------------------------------------------- phone utils
    // Regex-free by design (build lesson: Android ICU pattern hazards).

    /** Map non-Latin decimal digits to ASCII, drop everything else. */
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
     * Normalize to wire form: digits only, international prefix "98",
     * no '+' — the device-proven 2.1.2 contract.
     */
    @NonNull
    public static String normalizePhone(@NonNull String raw) throws ShadException {
        String d = toLatinDigits(raw);
        if (d.startsWith("00")) {
            d = d.substring(2);
        } else if (d.startsWith("0") && d.length() > 1) {
            d = "98" + d.substring(1);
        }
        if (!d.startsWith("98")) {
            d = "98" + d;
        }
        if (d.length() < 11 || d.length() > 15) {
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
        sb.append("-----END PRIVATE KEY-----");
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

    private static boolean containsStatus(@NonNull JSONObject resp, @Nullable JSONObject data,
                                          @NonNull String needle) {
        String[] keys = {"status", "status_det", "send_type", "type"};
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

    /** Depth-limited field search (field names only; values never logged). */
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
            } else if (v instanceof org.json.JSONArray) {
                org.json.JSONArray arr = (org.json.JSONArray) v;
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
