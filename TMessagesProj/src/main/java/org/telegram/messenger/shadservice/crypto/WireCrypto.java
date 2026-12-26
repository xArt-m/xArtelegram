package org.telegram.messenger.shadservice.crypto;

import android.util.Base64;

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
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Shad v6 wire cryptography, rewritten fresh for the service layer.
 *
 * <p>Protocol facts (device-proven in 2.1.2, see ARCHITECTURE_AUDIT.md §6a):
 * AES-256-CBC with zero IV; passphrase derived from 32 auth bytes in chunk
 * order [16:24][0:8][24:32][8:16] mapped ((c-'a'+9)%26)+'a'; requests signed
 * RSA PKCS#1 v1.5 SHA-256 over the encrypted payload; login {@code auth}
 * values are RSA-encrypted and decrypted with the client private key.</p>
 *
 * <p>Hard build lessons baked in (ARCHITECTURE_AUDIT.md §6b):
 * <b>zero regex anywhere</b> (Android ICU rejects classes like {@code [^-----]} —
 * that was the 2.1.1 login-killer); PKCS#1 CRT fallback uses
 * {@link RSAPrivateCrtKeySpec}; only <b>named</b> OAEP transformations are used
 * because `OAEPParameterSpec` does not exist in this compile SDK.</p>
 */
public final class WireCrypto {

    private static final String[] OAEP_TRANSFORMS = {
            "RSA/ECB/OAEPWithSHA-1AndMGF1Padding",
            "RSA/ECB/OAEPWithSHA-256AndMGF1Padding",
            "RSA/ECB/PKCS1Padding"
    };

    /** Attempt names of the last decryptAuth call (algorithm names only — safe). */
    public static final List<String> lastDecryptAttempts = new ArrayList<>();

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
        String b64 = Base64.encodeToString(key.getEncoded(), Base64.NO_WRAP);
        StringBuilder sb = new StringBuilder();
        sb.append("-----BEGIN PUBLIC KEY-----\n");
        for (int i = 0; i < b64.length(); i += 64) {
            sb.append(b64, i, Math.min(b64.length(), i + 64));
            sb.append('\n');
        }
        // The reference clients base64-encode the PEM text, including its
        // terminating newline. Keep that exact representation on the wire.
        sb.append("-----END PUBLIC KEY-----\n");
        return sb.toString();
    }

    /**
     * The value expected by Shad v6 signIn: transformV6(base64(PEM text)),
     * not base64(DER) and not a raw PEM document.
     */
    @NonNull
    public static String publicKeyForWire(@NonNull PublicKey key) {
        return transformV6(base64Encode(publicKeyPem(key).getBytes(StandardCharsets.US_ASCII)));
    }

    /**
     * Parse a PEM private key with NO regex: manual line scan (skip
     * {@code -----} lines, concatenate body), PKCS#8 first, PKCS#1 DER
     * fallback via a minimal DER reader and {@link RSAPrivateCrtKeySpec}.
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
        StringBuilder b64 = new StringBuilder();
        int start = 0;
        int len = pem.length();
        while (start <= len) {
            int nl = pem.indexOf('\n', start);
            String line = (nl < 0) ? pem.substring(start) : pem.substring(start, nl);
            String t = trimAscii(line);
            if (!t.isEmpty() && !startsWith(t, "-----")) {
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
        return Base64.decode(b64.toString(), Base64.DEFAULT);
    }

    /** Minimal DER reader for PKCS#1: SEQUENCE of 9 INTEGERs (version + 8 CRT values). */
    @NonNull
    private static BigInteger[] parsePkcs1Crt(@NonNull byte[] der) {
        int[] pos = {0};
        readExpected(der, pos, 0x30); // SEQUENCE
        readLength(der, pos);
        BigInteger[] out = new BigInteger[8];
        readInteger(der, pos); // version, ignored
        for (int i = 0; i < 8; i++) {
            out[i] = readInteger(der, pos);
        }
        return out;
    }

    private static void readExpected(byte[] der, int[] pos, int tag) {
        if (pos[0] >= der.length || (der[pos[0]] & 0xff) != tag) {
            throw new IllegalArgumentException("bad der tag");
        }
        pos[0]++;
    }

    private static int readLength(byte[] der, int[] pos) {
        if (pos[0] >= der.length) {
            throw new IllegalArgumentException("bad der length");
        }
        int b = der[pos[0]++] & 0xff;
        if ((b & 0x80) == 0) {
            return b;
        }
        int n = b & 0x7f;
        if (n == 0 || n > 4 || pos[0] + n > der.length) {
            throw new IllegalArgumentException("bad der length");
        }
        int len = 0;
        for (int i = 0; i < n; i++) {
            len = (len << 8) | (der[pos[0]++] & 0xff);
        }
        return len;
    }

    @NonNull
    private static BigInteger readInteger(byte[] der, int[] pos) {
        readExpected(der, pos, 0x02); // INTEGER
        int len = readLength(der, pos);
        if (len <= 0 || pos[0] + len > der.length) {
            throw new IllegalArgumentException("bad der integer");
        }
        byte[] bytes = new byte[len];
        System.arraycopy(der, pos[0], bytes, 0, len);
        pos[0] += len;
        return new BigInteger(bytes);
    }

    // ------------------------------------------------------------ auth decrypt

    /**
     * Try every evidenced decoding of a server {@code auth} value against the
     * named OAEP/PKCS#1 transforms. A candidate is accepted only with valid
     * padding AND at least 32 printable-ASCII bytes (the v6 auth key shape).
     * Returns the decrypted bytes, or null. Attempt transform names are
     * recorded in {@link #lastDecryptAttempts} for safe diagnostics.
     */
    @Nullable
    public static byte[] decryptAuth(@Nullable String authValue, @NonNull PrivateKey key) {
        synchronized (lastDecryptAttempts) {
            lastDecryptAttempts.clear();
        }
        if (authValue == null || authValue.isEmpty()) {
            return null;
        }
        List<byte[]> candidates = new ArrayList<>();
        byte[] b64 = decodeBase64Lenient(authValue);
        if (b64 != null && b64.length > 0) {
            candidates.add(b64);
        }
        byte[] hex = decodeHex(authValue);
        if (hex != null && hex.length > 0 && (b64 == null || hex.length != b64.length)) {
            candidates.add(hex);
        }
        for (byte[] cand : candidates) {
            for (String transform : OAEP_TRANSFORMS) {
                byte[] out = tryDecrypt(cand, transform, key);
                recordAttempt(transform, out != null);
                if (out != null && isPlausibleAuth(out)) {
                    return out;
                }
            }
        }
        // Never accept an unencrypted/cleartext auth value as a successful
        // login. The server contract requires RSA-OAEP decryption; accepting
        // printable input here would turn a protocol error into a fake session.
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
     * Acceptance shape from the v6 contract: exactly 32 printable, non-space
     * ASCII characters. A shorter/longer value is a protocol error, not a
     * session that may be used for subsequent requests.
     */
    public static boolean isPlausibleAuth(@Nullable byte[] data) {
        if (data == null || data.length != 32) {
            return false;
        }
        for (byte b : data) {
            int v = b & 0xff;
            if (v <= 32 || v > 126) {
                return false;
            }
        }
        return true;
    }

    // --------------------------------------------------------------- passphrase

    /**
     * v6 passphrase derivation: chunks [16:24][0:8][24:32][8:16], digits
     * rotated by +5 and letters by +9. This is the per-character-class form
     * used by the current Shad web reference; lowercase-only tokens produce
     * the same result as the older letter-only implementation.
     */
    @NonNull
    public static String derivePassphrase(@NonNull byte[] authKey) {
        if (authKey.length < 32) {
            throw new IllegalArgumentException("auth key too short");
        }
        String secret = authBytesToString(authKey);
        int[][] chunks = {{16, 24}, {0, 8}, {24, 32}, {8, 16}};
        StringBuilder sb = new StringBuilder(32);
        for (int[] ch : chunks) {
            for (int i = ch[0]; i < ch[1]; i++) {
                char c = secret.charAt(i);
                if (c >= '0' && c <= '9') {
                    sb.append((char) ('0' + ((c - '0' + 5) % 10)));
                } else if (c >= 'a' && c <= 'z') {
                    sb.append((char) ('a' + ((c - 'a' + 9) % 26)));
                } else if (c >= 'A' && c <= 'Z') {
                    sb.append((char) ('A' + ((c - 'A' + 9) % 26)));
                } else {
                    throw new IllegalArgumentException("auth key contains a non-alphanumeric character");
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
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, keySpec(passphrase), new IvParameterSpec(new byte[16]));
        return cipher.doFinal(data);
    }

    @NonNull
    private static SecretKeySpec keySpec(@NonNull String passphrase) {
        return new SecretKeySpec(passphrase.getBytes(StandardCharsets.UTF_8), "AES");
    }

    /** RSA PKCS#1 v1.5 + SHA-256 signature over the encrypted payload. */
    @NonNull
    public static byte[] rsaSignSha256(@NonNull byte[] data, @NonNull PrivateKey key) throws Exception {
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(key);
        sig.update(data);
        return sig.sign();
    }

    /**
     * v6 wire-auth transform (MAXRubika Cipher.decode_auth): per-character
     * alphabet rotation applied to the 32-char auth string for the outer
     * {@code auth} field of authenticated envelopes.
     */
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

    /** 26 random decimal digits, retained for compatibility with older sessions. */
    @NonNull
    public static String randomDigits(int length) {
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

    @NonNull
    public static String base64Encode(@NonNull byte[] data) {
        return Base64.encodeToString(data, Base64.NO_WRAP);
    }

    /** Lenient base64 decode: manual alphabet filtering first (zero regex). */
    @Nullable
    public static byte[] decodeBase64Lenient(@Nullable String s) {
        if (s == null) {
            return null;
        }
        StringBuilder clean = new StringBuilder(s.length() + 4);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '-') {
                clean.append('+');
            } else if (c == '_') {
                clean.append('/');
            } else if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '+' || c == '/' || c == '=') {
                clean.append(c);
            }
        }
        if (clean.length() == 0) {
            return null;
        }
        while ((clean.length() & 3) != 0) {
            clean.append('=');
        }
        try {
            return Base64.decode(clean.toString(), Base64.DEFAULT);
        } catch (Exception e) {
            return null;
        }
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

    private static boolean startsWith(String s, String prefix) {
        return s.length() >= prefix.length() && s.regionMatches(0, prefix, 0, prefix.length());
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
