package org.telegram.messenger.shadservice.crypto;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.shadservice.diag.ShadDiagnostics;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPrivateCrtKeySpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Candidate Shad v6 wire cryptography based on the public client references.
 * This class does not establish that a server accepted a particular profile;
 * live device verification remains a separate gate.
 *
 * <p>The implementation uses AES-256-CBC with a zero IV, the reference
 * passphrase chunk order, RSA PKCS#1 v1.5 SHA-256 request signatures, and
 * RSA-OAEP-SHA1 login auth decryption. Private keys may be PKCS#8 or PKCS#1;
 * authentication responses never fall back to cleartext or PKCS#1 v1.5.</p>
 */
public final class WireCrypto {

    private static final String OAEP_SHA1 = "RSA/ECB/OAEPWithSHA-1AndMGF1Padding";
    private static final char[] BASE64_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    /** Algorithm names only; never include tokens, keys, or response bodies. */
    public static final List<String> lastDecryptAttempts =
            Collections.synchronizedList(new ArrayList<String>());

    private WireCrypto() {
    }

    // ------------------------------------------------------------------ keys

    @NonNull
    public static KeyPair generateRsaKeyPair2048() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair();
    }

    /** PEM (SubjectPublicKeyInfo) text for the signIn {@code public_key} field. */
    @NonNull
    public static String publicKeyPem(@NonNull PublicKey key) {
        String b64 = base64Encode(key.getEncoded());
        StringBuilder sb = new StringBuilder();
        sb.append("-----BEGIN PUBLIC KEY-----\n");
        for (int i = 0; i < b64.length(); i += 64) {
            sb.append(b64, i, Math.min(b64.length(), i + 64));
            sb.append('\n');
        }
        // The reference clients base64-encode the PEM text, including its
        // terminating newline, and then apply the v6 character transform.
        sb.append("-----END PUBLIC KEY-----\n");
        return sb.toString();
    }

    /** The signIn value is transformV6(base64(PEM text)), not raw PEM/DER. */
    @NonNull
    public static String publicKeyForWire(@NonNull PublicKey key) {
        return transformV6(base64Encode(publicKeyPem(key).getBytes(StandardCharsets.US_ASCII)));
    }

    /**
     * Parse a PEM private key without regex. Both PKCS#8 and traditional
     * PKCS#1 are supported because persisted reference sessions use both.
     */
    @NonNull
    public static PrivateKey parsePrivateKey(@NonNull String pem) throws Exception {
        byte[] der = pemToDer(pem);
        KeyFactory kf = KeyFactory.getInstance("RSA");
        try {
            return kf.generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (Exception pkcs8Failed) {
            // Fall through to PKCS#1 (traditional OpenSSL form).
        }
        BigInteger[] crt = parsePkcs1Crt(der); // [n,e,d,p,q,dp,dq,qinv]
        return kf.generatePrivate(new RSAPrivateCrtKeySpec(
                crt[0], crt[1], crt[2], crt[3], crt[4], crt[5], crt[6], crt[7]));
    }

    @NonNull
    private static byte[] pemToDer(@NonNull String pem) {
        String beginPkcs8 = "-----BEGIN PRIVATE KEY-----";
        String endPkcs8 = "-----END PRIVATE KEY-----";
        String beginPkcs1 = "-----BEGIN RSA PRIVATE KEY-----";
        String endPkcs1 = "-----END RSA PRIVATE KEY-----";
        String begin = null;
        String end = null;
        StringBuilder b64 = new StringBuilder();
        boolean inKey = false;
        boolean foundEnd = false;
        int start = 0;
        while (start <= pem.length()) {
            int nl = pem.indexOf('\n', start);
            String line = nl < 0 ? pem.substring(start) : pem.substring(start, nl);
            String t = trimAscii(line);
            if (!inKey) {
                if (begin == null && (t.equals(beginPkcs8) || t.equals(beginPkcs1))) {
                    begin = t;
                    end = begin.equals(beginPkcs8) ? endPkcs8 : endPkcs1;
                    inKey = true;
                } else if (!t.isEmpty()) {
                    throw new IllegalArgumentException("unexpected text outside private key PEM");
                }
            } else if (t.equals(end)) {
                inKey = false;
                foundEnd = true;
                // No second key or non-whitespace trailer is accepted.
                int rest = nl < 0 ? pem.length() : nl + 1;
                while (rest < pem.length()) {
                    int next = pem.indexOf('\n', rest);
                    String tail = next < 0 ? pem.substring(rest) : pem.substring(rest, next);
                    if (!trimAscii(tail).isEmpty()) {
                        throw new IllegalArgumentException("unexpected text after private key PEM");
                    }
                    if (next < 0) {
                        break;
                    }
                    rest = next + 1;
                }
                break;
            } else {
                if (t.startsWith("-----")) {
                    throw new IllegalArgumentException("unexpected PEM boundary");
                }
                for (int i = 0; i < t.length(); i++) {
                    char c = t.charAt(i);
                    if (c != ' ' && c != '\t' && c != '\r') {
                        b64.append(c);
                    }
                }
            }
            if (nl < 0) {
                break;
            }
            start = nl + 1;
        }
        if (begin == null || !foundEnd || inKey || b64.length() == 0) {
            throw new IllegalArgumentException("incomplete private key PEM");
        }
        byte[] der = decodeBase64Strict(b64.toString());
        if (der == null || der.length == 0) {
            throw new IllegalArgumentException("invalid private key base64");
        }
        return der;
    }

    /** Minimal DER reader for PKCS#1: SEQUENCE of version + eight CRT integers. */
    @NonNull
    private static BigInteger[] parsePkcs1Crt(@NonNull byte[] der) {
        int[] pos = {0};
        readExpected(der, pos, 0x30); // SEQUENCE
        int sequenceLength = readLength(der, pos);
        if (sequenceLength < 0 || pos[0] + sequenceLength != der.length) {
            throw new IllegalArgumentException("bad PKCS#1 sequence length");
        }
        BigInteger version = readInteger(der, pos);
        if (!BigInteger.ZERO.equals(version)) {
            throw new IllegalArgumentException("unsupported PKCS#1 version");
        }
        BigInteger[] out = new BigInteger[8];
        for (int i = 0; i < 8; i++) {
            out[i] = readInteger(der, pos);
            if (out[i].signum() <= 0) {
                throw new IllegalArgumentException("invalid PKCS#1 CRT value");
            }
        }
        if (pos[0] != der.length) {
            throw new IllegalArgumentException("trailing PKCS#1 data");
        }
        return out;
    }

    private static void readExpected(byte[] der, int[] pos, int tag) {
        if (pos[0] >= der.length || (der[pos[0]] & 0xff) != tag) {
            throw new IllegalArgumentException("bad DER tag");
        }
        pos[0]++;
    }

    private static int readLength(byte[] der, int[] pos) {
        if (pos[0] >= der.length) {
            throw new IllegalArgumentException("bad DER length");
        }
        int b = der[pos[0]++] & 0xff;
        if ((b & 0x80) == 0) {
            return b;
        }
        int n = b & 0x7f;
        if (n == 0 || n > 4 || pos[0] + n > der.length) {
            throw new IllegalArgumentException("bad DER length");
        }
        long len = 0;
        for (int i = 0; i < n; i++) {
            len = (len << 8) | (der[pos[0]++] & 0xff);
        }
        if (len > Integer.MAX_VALUE || pos[0] + len > der.length) {
            throw new IllegalArgumentException("DER length out of bounds");
        }
        return (int) len;
    }

    @NonNull
    private static BigInteger readInteger(byte[] der, int[] pos) {
        readExpected(der, pos, 0x02); // INTEGER
        int len = readLength(der, pos);
        if (len <= 0 || pos[0] + len > der.length) {
            throw new IllegalArgumentException("bad DER integer");
        }
        byte[] bytes = new byte[len];
        System.arraycopy(der, pos[0], bytes, 0, len);
        pos[0] += len;
        return new BigInteger(bytes);
    }

    // ------------------------------------------------------------ auth decrypt

    /**
     * Decode base64/base64url RSA-OAEP-SHA1 auth and accept only a valid
     * 32-character v6 token. No cleartext, hex, or PKCS#1 fallback is accepted.
     */
    @Nullable
    public static byte[] decryptAuth(@Nullable String authValue, @NonNull PrivateKey key) {
        synchronized (lastDecryptAttempts) {
            lastDecryptAttempts.clear();
        }
        if (authValue == null || authValue.isEmpty()) {
            return null;
        }
        byte[] ciphertext = decodeBase64Strict(authValue);
        if (ciphertext == null || ciphertext.length == 0) {
            recordAttempt("base64", false);
            return null;
        }
        byte[] out = tryDecrypt(ciphertext, OAEP_SHA1, key);
        recordAttempt(OAEP_SHA1, out != null);
        if (out != null && isPlausibleAuth(out)) {
            return out;
        }
        recordAttempt("cleartext", false);
        return null;
    }

    private static byte[] tryDecrypt(byte[] cand, String transform, PrivateKey key) {
        try {
            Cipher cipher = Cipher.getInstance(transform);
            cipher.init(Cipher.DECRYPT_MODE, key);
            return cipher.doFinal(cand);
        } catch (Exception e) {
            return null;
        }
    }

    private static void recordAttempt(String name, boolean ok) {
        synchronized (lastDecryptAttempts) {
            lastDecryptAttempts.add(name + (ok ? ":ok" : ":fail"));
        }
        ShadDiagnostics.log("auth-decrypt", "attempt=" + name + " result=" + (ok ? "ok" : "fail"));
    }

    /**
     * The v6 references use 32 lowercase ASCII letters and/or decimal digits.
     * Whitespace, punctuation, uppercase, and other bytes are rejected rather
     * than being silently normalized into a different session key.
     */
    public static boolean isPlausibleAuth(@Nullable byte[] data) {
        if (data == null || data.length != 32) {
            return false;
        }
        for (byte b : data) {
            int v = b & 0xff;
            if (!((v >= 'a' && v <= 'z') || (v >= '0' && v <= '9'))) {
                return false;
            }
        }
        return true;
    }

    // --------------------------------------------------------------- passphrase

    /**
     * Derive the 32-byte AES key using chunks [16:24][0:8][24:32][8:16].
     * Lowercase letters rotate by +9 and digits by +5, as in the references.
     */
    @NonNull
    public static String derivePassphrase(@NonNull byte[] authKey) {
        if (!isPlausibleAuth(authKey)) {
            throw new IllegalArgumentException("auth key must contain 32 lowercase letters or digits");
        }
        String secret = authBytesToString(authKey);
        int[][] chunks = {{16, 24}, {0, 8}, {24, 32}, {8, 16}};
        StringBuilder sb = new StringBuilder(32);
        for (int[] ch : chunks) {
            for (int i = ch[0]; i < ch[1]; i++) {
                char c = secret.charAt(i);
                if (c >= '0' && c <= '9') {
                    sb.append((char) ('0' + ((c - '0' + 5) % 10)));
                } else {
                    sb.append((char) ('a' + ((c - 'a' + 9) % 26)));
                }
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------- AES/SIGN

    @NonNull
    public static byte[] aesEncrypt(@NonNull byte[] plain, @NonNull String passphrase) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, keySpec(passphrase), new IvParameterSpec(new byte[16]));
        return cipher.doFinal(plain);
    }

    @NonNull
    public static byte[] aesDecrypt(@NonNull byte[] data, @NonNull String passphrase) throws Exception {
        if (data.length == 0 || (data.length & 15) != 0) {
            throw new IllegalArgumentException("AES-CBC ciphertext must be a nonempty block sequence");
        }
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, keySpec(passphrase), new IvParameterSpec(new byte[16]));
        return cipher.doFinal(data);
    }

    @NonNull
    private static SecretKeySpec keySpec(@NonNull String passphrase) {
        byte[] key = passphrase.getBytes(StandardCharsets.UTF_8);
        if (key.length != 16 && key.length != 24 && key.length != 32) {
            throw new IllegalArgumentException("AES passphrase must be 16, 24, or 32 bytes");
        }
        return new SecretKeySpec(key, "AES");
    }

    /** RSA PKCS#1 v1.5 + SHA-256 signature over the base64 data_enc text. */
    @NonNull
    public static byte[] rsaSignSha256(@NonNull byte[] data, @NonNull PrivateKey key) throws Exception {
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(key);
        sig.update(data);
        return sig.sign();
    }

    /** The reversible v6 character transform used for outer auth/public keys. */
    @NonNull
    public static String transformV6(@NonNull String auth) {
        StringBuilder sb = new StringBuilder(auth.length());
        for (int i = 0; i < auth.length(); i++) {
            char c = auth.charAt(i);
            if (c >= 'a' && c <= 'z') {
                sb.append((char) (((32 - (c - 'a')) % 26) + 'a'));
            } else if (c >= 'A' && c <= 'Z') {
                sb.append((char) (((29 - (c - 'A')) % 26) + 'A'));
            } else if (c >= '0' && c <= '9') {
                sb.append((char) (((13 - (c - '0')) % 10) + '0'));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Random 32-lowercase-letter temporary session for pre-auth requests. */
    @NonNull
    public static String generateTmpSession() {
        SecureRandom rnd = new SecureRandom();
        StringBuilder sb = new StringBuilder(32);
        for (int i = 0; i < 32; i++) {
            sb.append((char) ('a' + rnd.nextInt(26)));
        }
        return sb.toString();
    }

    /** Auth key bytes back to their 32-char string form (ISO-8859-1 is byte-exact). */
    @NonNull
    public static String authBytesToString(@NonNull byte[] authKey) {
        return new String(authKey, StandardCharsets.ISO_8859_1);
    }

    /** Random decimal digits, retained for compatibility with older callers. */
    @NonNull
    public static String randomDigits(int length) {
        if (length < 0) {
            throw new IllegalArgumentException("length must not be negative");
        }
        SecureRandom rnd = new SecureRandom();
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append((char) ('0' + rnd.nextInt(10)));
        }
        return sb.toString();
    }

    /** Random hexadecimal device identifier used by the web registerDevice flow. */
    @NonNull
    public static String randomHex(int bytes) {
        if (bytes <= 0) {
            throw new IllegalArgumentException("bytes must be positive");
        }
        byte[] value = new byte[bytes];
        new SecureRandom().nextBytes(value);
        StringBuilder out = new StringBuilder(bytes * 2);
        for (byte b : value) {
            out.append(Character.forDigit((b >> 4) & 0xf, 16));
            out.append(Character.forDigit(b & 0xf, 16));
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ codecs

    /** Standard padded base64, implemented locally to keep JVM tests Android-free. */
    @NonNull
    public static String base64Encode(@NonNull byte[] data) {
        StringBuilder out = new StringBuilder(((data.length + 2) / 3) * 4);
        int i = 0;
        while (i + 3 <= data.length) {
            int a = data[i++] & 0xff;
            int b = data[i++] & 0xff;
            int c = data[i++] & 0xff;
            out.append(BASE64_ALPHABET[a >>> 2]);
            out.append(BASE64_ALPHABET[((a & 3) << 4) | (b >>> 4)]);
            out.append(BASE64_ALPHABET[((b & 15) << 2) | (c >>> 6)]);
            out.append(BASE64_ALPHABET[c & 63]);
        }
        int remaining = data.length - i;
        if (remaining == 1) {
            int a = data[i] & 0xff;
            out.append(BASE64_ALPHABET[a >>> 2]);
            out.append(BASE64_ALPHABET[(a & 3) << 4]);
            out.append("==");
        } else if (remaining == 2) {
            int a = data[i++] & 0xff;
            int b = data[i] & 0xff;
            out.append(BASE64_ALPHABET[a >>> 2]);
            out.append(BASE64_ALPHABET[((a & 3) << 4) | (b >>> 4)]);
            out.append(BASE64_ALPHABET[(b & 15) << 2]);
            out.append('=');
        }
        return out.toString();
    }

    /**
     * Strict standard/base64url decoder. It rejects whitespace, arbitrary
     * punctuation, mixed alphabets, misplaced padding, impossible lengths,
     * and nonzero unused bits instead of silently filtering the input.
     */
    @Nullable
    public static byte[] decodeBase64Strict(@Nullable String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        int length = s.length();
        int firstPadding = -1;
        int padding = 0;
        boolean standardAlphabet = false;
        boolean urlAlphabet = false;
        for (int i = 0; i < length; i++) {
            char c = s.charAt(i);
            if (c == '=') {
                if (firstPadding < 0) {
                    firstPadding = i;
                }
                padding++;
            } else {
                if (firstPadding >= 0 || base64Value(c) < 0) {
                    return null;
                }
                if (c == '-' || c == '_') {
                    urlAlphabet = true;
                } else if (c == '+' || c == '/') {
                    standardAlphabet = true;
                }
            }
        }
        int dataLength = firstPadding >= 0 ? firstPadding : length;
        if (standardAlphabet && urlAlphabet) {
            return null;
        }
        if (firstPadding >= 0) {
            if (padding > 2 || firstPadding != length - padding || (length & 3) != 0) {
                return null;
            }
            int remainder = dataLength & 3;
            if ((remainder == 2 && padding != 2) || (remainder == 3 && padding != 1)
                    || remainder == 0 || remainder == 1) {
                return null;
            }
        } else if ((dataLength & 3) == 1) {
            return null;
        }
        int remainder = dataLength & 3;
        if (remainder == 2) {
            if ((base64Value(s.charAt(dataLength - 1)) & 15) != 0) {
                return null;
            }
        } else if (remainder == 3) {
            if ((base64Value(s.charAt(dataLength - 1)) & 3) != 0) {
                return null;
            }
        }
        int outputLength = (dataLength / 4) * 3 + (remainder == 2 ? 1 : remainder == 3 ? 2 : 0);
        byte[] out = new byte[outputLength];
        int src = 0;
        int dst = 0;
        while (src + 4 <= dataLength) {
            int a = base64Value(s.charAt(src++));
            int b = base64Value(s.charAt(src++));
            int c = base64Value(s.charAt(src++));
            int d = base64Value(s.charAt(src++));
            out[dst++] = (byte) ((a << 2) | (b >>> 4));
            out[dst++] = (byte) ((b << 4) | (c >>> 2));
            out[dst++] = (byte) ((c << 6) | d);
        }
        if (remainder == 2) {
            int a = base64Value(s.charAt(src++));
            int b = base64Value(s.charAt(src));
            out[dst] = (byte) ((a << 2) | (b >>> 4));
        } else if (remainder == 3) {
            int a = base64Value(s.charAt(src++));
            int b = base64Value(s.charAt(src++));
            int c = base64Value(s.charAt(src));
            out[dst++] = (byte) ((a << 2) | (b >>> 4));
            out[dst] = (byte) ((b << 4) | (c >>> 2));
        }
        return out;
    }

    /** @deprecated Use {@link #decodeBase64Strict(String)}; no lenient filtering. */
    @Deprecated
    @Nullable
    public static byte[] decodeBase64Lenient(@Nullable String s) {
        return decodeBase64Strict(s);
    }

    private static int base64Value(char c) {
        if (c >= 'A' && c <= 'Z') {
            return c - 'A';
        }
        if (c >= 'a' && c <= 'z') {
            return c - 'a' + 26;
        }
        if (c >= '0' && c <= '9') {
            return c - '0' + 52;
        }
        if (c == '+' || c == '-') {
            return 62;
        }
        if (c == '/' || c == '_') {
            return 63;
        }
        return -1;
    }

    @Nullable
    public static byte[] decodeHex(@Nullable String s) {
        if (s == null) {
            return null;
        }
        int n = s.length();
        if (n < 2 || (n & 1) != 0) {
            return null;
        }
        byte[] out = new byte[n / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = hexVal(s.charAt(i * 2));
            int lo = hexVal(s.charAt(i * 2 + 1));
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static int hexVal(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        return -1;
    }

    @NonNull
    private static String trimAscii(@NonNull String s) {
        int a = 0;
        int b = s.length();
        while (a < b && s.charAt(a) <= ' ') {
            a++;
        }
        while (b > a && s.charAt(b - 1) <= ' ') {
            b--;
        }
        return (a == 0 && b == s.length()) ? s : s.substring(a, b);
    }
}
