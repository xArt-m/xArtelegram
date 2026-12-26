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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Blocking Shad v6 authentication repository. Call from a background thread. */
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
        // Public v6 references create the key pair at signIn, not here. Keeping
        // no key in sendCode also avoids associating a later auth token with a
        // key that was never used for this attempt.
        JSONObject input = new JSONObject();
        try {
            input.put("phone_number", phone);
            input.put("pass_key", passKey != null ? passKey : JSONObject.NULL);
            input.put("send_type", "SMS");
        } catch (Exception e) {
            throw ShadException.protocol("bad sendCode input");
        }
        JSONObject resp = transport.handshakeRequest("sendCode", input, attempt.tmpSession);
        JSONObject data = dataObject(resp);

        if (containsStatus(resp, data, "SendPassKey") || containsStatus(resp, data, "SendPassword")
                || containsStatus(resp, data, "PasskeyRequired") || containsStatus(resp, data, "PasswordRequired")
                || containsStatus(resp, data, "PASSKEY_REQUIRED") || containsStatus(resp, data, "PASSWORD_REQUIRED")) {
            CodeResult r = new CodeResult();
            r.attempt = attempt;
            r.needsPasskey = true;
            r.passkeyHint = firstNonEmpty(optStr(data, "hint_pass_key"), optStr(data, "hint"));
            ShadDiagnostics.log("auth", "sendCode result=passkey-required");
            return r;
        }

        String hash = deepString(resp, "phone_code_hash");
        if (hash == null || hash.isEmpty()) {
            throw ShadException.protocol("phone_code_hash missing in sendCode response");
        }
        attempt.phoneCodeHash = hash;
        attempt.codeDigitsCount = codeDigitsCount(data, resp);
        CodeResult r = new CodeResult();
        r.attempt = attempt;
        r.needsPasskey = false;
        ShadDiagnostics.log("auth", "sendCode result=code-sent");
        return r;
    }

    // ----------------------------------------------------------------- signIn

    /**
     * Complete signIn only after a decryptable 32-character auth token and
     * server user GUID are obtained. A network-only registerDevice failure
     * returns an explicitly pending session; protocol/auth failures never do.
     */
    @NonNull
    public ShadSession signIn(@NonNull LoginAttempt attempt, @NonNull String codeRaw)
            throws ShadException {
        String code = strictDigits(codeRaw, false);
        if (code == null || code.isEmpty() || code.length() > 16) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "invalid verification code");
        }
        if (attempt.codeDigitsCount > 0 && code.length() != attempt.codeDigitsCount) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "invalid code length");
        }
        if (attempt.phoneCodeHash == null || attempt.phoneCodeHash.isEmpty()
                || attempt.tmpSession == null || attempt.phoneNormalized == null) {
            throw ShadException.protocol("incomplete login attempt; request a new code");
        }
        try {
            // Generate once immediately before the first signIn. Reusing the
            // same pair on a retry is required when the server did not process
            // the first request; generating a new pair would invalidate it.
            if (attempt.keyPair == null) {
                attempt.keyPair = WireCrypto.generateRsaKeyPair2048();
                attempt.publicKey = WireCrypto.publicKeyForWire(attempt.keyPair.getPublic());
            }
            if (attempt.publicKey == null) {
                attempt.publicKey = WireCrypto.publicKeyForWire(attempt.keyPair.getPublic());
            }
        } catch (Exception e) {
            throw new ShadException(ShadException.FailureKind.PROTOCOL,
                    "RSA key generation failed: " + e.getClass().getSimpleName(),
                    -1, null, e);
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

        List<String> authValues = authValues(resp);
        String userGuid = userGuid(data, resp);
        if (authValues.isEmpty() || userGuid == null || userGuid.isEmpty()
                || containsWhitespace(userGuid)) {
            throw ShadException.protocol("signIn response missing valid auth/user_guid");
        }
        byte[] authKey = null;
        for (String authEnc : authValues) {
            byte[] candidate = WireCrypto.decryptAuth(authEnc, attempt.keyPair.getPrivate());
            if (WireCrypto.isPlausibleAuth(candidate)) {
                authKey = candidate;
                break;
            }
        }
        if (authKey == null) {
            ShadDiagnostics.log("auth", "signIn result=auth-decrypt-failed");
            throw ShadException.protocol("auth decryption failed or returned an invalid token");
        }
        String phone = attempt.phoneNormalized;
        String returnedPhone = firstString(data, resp, "phone", "phone_number");
        if (returnedPhone != null) {
            String normalizedReturned = normalizePhone(returnedPhone);
            if (!phone.equals(normalizedReturned)) {
                throw ShadException.protocol("signIn returned a different phone number");
            }
        }

        String pem = privateKeyPem(attempt.keyPair);
        ShadSession session = new ShadSession(userGuid, phone,
                ShadServiceConfig.USER_AGENT, pem, authKey, attempt.deviceHash, false);
        try {
            transport.request("registerDevice", deviceInput(session), session);
            session = session.withDeviceRegistered(true);
            ShadDiagnostics.log("auth", "registerDevice result=OK");
            ShadDiagnostics.log("auth", "signIn result=OK");
        } catch (ShadException e) {
            if (e.kind != ShadException.FailureKind.NETWORK) {
                throw e;
            }
            ShadDiagnostics.log("auth", "registerDevice result=pending-network");
            ShadDiagnostics.log("auth", "signIn result=auth-ok-registration-pending");
        }
        return session;
    }

    /** registerDevice model from the public Shad web reference flow. */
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

    /** Map supported decimal digits to ASCII; invalid input returns empty. */
    @NonNull
    public static String toLatinDigits(@Nullable String s) {
        String value = strictDigits(s, true);
        return value != null ? value : "";
    }

    /**
     * Normalize Iranian local forms without destroying international numbers.
     * Letters and other arbitrary punctuation are rejected, not discarded.
     */
    @NonNull
    public static String normalizePhone(@NonNull String raw) throws ShadException {
        String d = strictDigits(raw, true);
        if (d == null || d.isEmpty()) {
            throw new ShadException(ShadException.FailureKind.INVALID_INPUT, "invalid phone number");
        }
        if (d.startsWith("00")) {
            d = d.substring(2);
        }
        if (d.length() == 11 && d.startsWith("0") && d.charAt(1) == '9') {
            d = "98" + d.substring(1);
        } else if (d.length() == 10 && d.startsWith("9")) {
            d = "98" + d;
        }
        if (d.startsWith("0") || d.length() < 10 || d.length() > 15) {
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

    @NonNull
    private static JSONObject dataObject(@NonNull JSONObject resp) {
        JSONObject d = resp.optJSONObject("data");
        return d != null ? d : resp;
    }

    @Nullable
    private static String optStr(@Nullable JSONObject o, @NonNull String... keys) {
        if (o == null) {
            return null;
        }
        for (String key : keys) {
            Object value = o.opt(key);
            if (value instanceof String && !((String) value).isEmpty()) {
                return (String) value;
            }
            if (value instanceof Number) {
                return String.valueOf(value);
            }
        }
        return null;
    }

    @Nullable
    private static String firstString(@Nullable JSONObject first, @Nullable JSONObject second,
                                      @NonNull String... keys) {
        String value = optStr(first, keys);
        return value != null ? value : optStr(second, keys);
    }

    @Nullable
    private static String userGuid(@Nullable JSONObject data, @Nullable JSONObject resp)
            throws ShadException {
        if (resp == null) {
            return null;
        }
        // SignIn has one owning user. Search the complete validated envelope,
        // not just data.user, and reject conflicting identities instead of
        // silently choosing the first GUID encountered.
        String value = deepString(resp, "user_guid");
        if (value != null) {
            return value;
        }
        // Some references call the same field simply "guid". Keep the old
        // narrow fallback for that shape; do not search arbitrary nested
        // objects where a device/chat GUID could be mistaken for the user.
        JSONObject dataUser = data != null ? data.optJSONObject("user") : null;
        JSONObject respUser = resp.optJSONObject("user");
        value = optStr(dataUser, "guid");
        if (value == null) {
            value = optStr(data, "guid");
        }
        if (value == null) {
            value = optStr(respUser, "guid");
        }
        if (value == null) {
            value = optStr(resp, "guid");
        }
        return value;
    }

    private static int codeDigitsCount(@Nullable JSONObject data, @Nullable JSONObject resp)
            throws ShadException {
        String value = deepString(resp, "code_digits_count");
        if (value == null) {
            return 0;
        }
        final long count;
        try {
            count = Long.parseLong(value.trim());
        } catch (Exception e) {
            throw ShadException.protocol("invalid code_digits_count in sendCode response");
        }
        if (count < 0 || count > 16) {
            throw ShadException.protocol("invalid code_digits_count in sendCode response");
        }
        return (int) count;
    }

    /**
     * Collect string auth candidates in traversal order. Several envelopes can
     * legitimately carry alternative auth values; try each during RSA
     * decryption instead of treating different values as conflicting identities.
     */
    @NonNull
    private static List<String> authValues(@Nullable JSONObject resp) throws ShadException {
        LinkedHashSet<String> values = new LinkedHashSet<>();
        collectAuthValues(resp, values, 0, new int[]{0});
        return new ArrayList<>(values);
    }

    private static void collectAuthValues(@Nullable Object node,
                                          @NonNull LinkedHashSet<String> values,
                                          int depth, @NonNull int[] visited) throws ShadException {
        if (node == null || node == JSONObject.NULL || depth > 6) {
            return;
        }
        if (++visited[0] > 256) {
            throw ShadException.protocol("server response tree is too large");
        }
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            Object direct = object.opt("auth");
            if (direct instanceof String && !((String) direct).isEmpty()) {
                values.add((String) direct);
            }
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                collectAuthValues(object.opt(keys.next()), values, depth + 1, visited);
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                collectAuthValues(array.opt(i), values, depth + 1, visited);
            }
        }
    }

    /**
     * Find one scalar field in a bounded response tree. Repeating the same
     * value is harmless (outer and decrypted envelopes are merged), while
     * conflicting values are a protocol error. This is deliberately stricter
     * than the old "first match wins" behavior.
     */
    @Nullable
    private static String deepString(@Nullable Object node, @NonNull String key)
            throws ShadException {
        Set<String> values = new HashSet<>();
        collectDeepStrings(node, key, 0, new int[]{0}, values);
        if (values.size() > 1) {
            throw ShadException.protocol("conflicting " + key + " fields in server response");
        }
        return values.isEmpty() ? null : values.iterator().next();
    }

    private static void collectDeepStrings(@Nullable Object node, @NonNull String key,
                                           int depth, @NonNull int[] visited,
                                           @NonNull Set<String> values) throws ShadException {
        if (node == null || node == JSONObject.NULL || depth > 6) {
            return;
        }
        if (++visited[0] > 256) {
            throw ShadException.protocol("server response tree is too large");
        }
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            Object direct = object.opt(key);
            if (direct != null && direct != JSONObject.NULL) {
                values.add(scalarString(direct, key));
            }
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String childKey = keys.next();
                if (!key.equals(childKey)) {
                    collectDeepStrings(object.opt(childKey), key, depth + 1, visited, values);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                collectDeepStrings(array.opt(i), key, depth + 1, visited, values);
            }
        }
    }

    @NonNull
    private static String scalarString(@NonNull Object value, @NonNull String key)
            throws ShadException {
        if (value instanceof String) {
            String text = (String) value;
            if (text.isEmpty()) {
                throw ShadException.protocol("empty " + key + " in server response");
            }
            return text;
        }
        if (value instanceof Number) {
            return String.valueOf(value);
        }
        throw ShadException.protocol("invalid " + key + " field in server response");
    }

    @NonNull
    private static String firstNonEmpty(@Nullable String a, @Nullable String b) {
        return a != null && !a.isEmpty() ? a : (b != null ? b : "");
    }

    private static boolean containsStatus(@NonNull JSONObject resp, @Nullable JSONObject data,
                                          @NonNull String needle) {
        String[] keys = {"status", "status_det", "app_status", "send_type", "type"};
        String expected = needle.toUpperCase(Locale.US);
        for (String key : keys) {
            String value = optStr(resp, key);
            if (value != null && value.toUpperCase(Locale.US).contains(expected)) {
                return true;
            }
            value = optStr(data, key);
            if (value != null && value.toUpperCase(Locale.US).contains(expected)) {
                return true;
            }
        }
        return false;
    }

    /** Strictly translate supported digits; optionally allow phone punctuation. */
    @Nullable
    private static String strictDigits(@Nullable String input, boolean phoneFormatting) {
        if (input == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            int digit = latinDigit(c);
            if (digit >= 0) {
                out.append((char) ('0' + digit));
            } else if (Character.isWhitespace(c)) {
                if (!phoneFormatting) {
                    return null;
                }
            } else if (phoneFormatting && (c == '+' || c == '-' || c == '(' || c == ')'
                    || c == '.' || c == '/')) {
                // Formatting is ignored only for phone numbers, never for OTP.
            } else {
                return null;
            }
        }
        return out.toString();
    }

    private static int latinDigit(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= '\u0660' && c <= '\u0669') {
            return c - '\u0660';
        }
        if (c >= '\u06F0' && c <= '\u06F9') {
            return c - '\u06F0';
        }
        if (c >= '\uFF10' && c <= '\uFF19') {
            return c - '\uFF10';
        }
        return -1;
    }

    private static boolean containsWhitespace(@NonNull String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
