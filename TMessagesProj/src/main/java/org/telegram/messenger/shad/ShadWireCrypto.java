/*
 * xA Sh — Shad API v6 wire cryptography.
 *
 * Ported protocol parameters (observed identically in multiple publicly available
 * third-party Shad client implementations — the Python "shadism" client and the
 * PHP "shad-serializer-laravel" package):
 *
 *  - transformV6 (a.k.a. decode_auth): per-character substitution used for the
 *    auth token on the wire and for encoding the RSA public key.
 *  - deriveAesKey(auth): reorder the 32-char auth/tmp_session into chunks
 *    [2][0][3][1], shift digits +5 (mod 10) and lowercase letters +9 (mod 26);
 *    the resulting 32 ASCII chars are the AES-256 key.
 *  - Payload encryption: AES-256-CBC, zero IV, PKCS#7 padding, base64.
 *  - Request signing: RSA PKCS#1 v1.5 + SHA-256 over the base64 data_enc
 *    string with the client private key (base64 signature). Fallback used by
 *    the reference implementations when no private key exists:
 *    hex(sha256(data_enc + base64(key))).
 *  - signIn returns the auth token RSA-OAEP(SHA-1) encrypted to the client
 *    public key; the client decrypts it with its private key.
 *
 * This class is derived from protocol facts documented by those public
 * implementations. It was NOT verified against a live Shad account from this
 * environment (see API_DOCUMENTATION.md, capability matrix).
 */

package org.telegram.messenger.shad;

import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class ShadWireCrypto {

    private static final SecureRandom SECURE = new SecureRandom();

    private ShadWireCrypto() {
    }

    /** transformV6 / decode_auth substitution. */
    public static String transformV6(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append((char) ('0' + (13 - (c - '0')) % 10));
            } else if (c >= 'A' && c <= 'Z') {
                sb.append((char) ('A' + (29 - (c - 'A')) % 26));
            } else if (c >= 'a' && c <= 'z') {
                sb.append((char) ('a' + (32 - (c - 'a')) % 26));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Passphrase derivation exactly as implemented by the maintained Python
     * reference clients (shadism derive_passphrase == MAXRubika Cipher.passphrase):
     * chunks [2][0][3][1], every char mapped via ((c - 'a' + 9) % 26) + 'a'.
     * tmp_session is lowercase-only so this is unambiguous there; for server
     * auths containing digits the per-class variant below is kept as a
     * decryption-probe candidate.
     */
    @NonNull
    public static byte[] deriveAesKey(@NonNull String auth) {
        if (auth.length() < 32) {
            throw new IllegalArgumentException("auth/tmp_session must contain at least 32 characters");
        }
        String shuffled = auth.substring(16, 24) + auth.substring(0, 8)
                + auth.substring(24, 32) + auth.substring(8, 16);
        StringBuilder sb = new StringBuilder(32);
        for (int i = 0; i < shuffled.length(); i++) {
            char c = shuffled.charAt(i);
            sb.append((char) ('a' + (((c - 'a') + 9) % 26 + 26) % 26));
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** Per-character-class passphrase (digits +5, letters +9) — probe candidate only. */
    @NonNull
    public static byte[] derivePassphrasePerClass(@NonNull String auth) {
        if (auth.length() < 32) {
            throw new IllegalArgumentException("auth/tmp_session must contain at least 32 characters");
        }
        String shuffled = auth.substring(16, 24) + auth.substring(0, 8)
                + auth.substring(24, 32) + auth.substring(8, 16);
        StringBuilder sb = new StringBuilder(32);
        for (int i = 0; i < shuffled.length(); i++) {
            char c = shuffled.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append((char) ('0' + ((c - '0') + 5) % 10));
            } else if (c >= 'a' && c <= 'z') {
                sb.append((char) ('a' + ((c - 'a') + 9) % 26));
            } else if (c >= 'A' && c <= 'Z') {
                sb.append((char) ('A' + ((c - 'A') + 9) % 26));
            } else {
                sb.append(c);
            }
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    @NonNull
    public static String generateTmpSession() {
        StringBuilder sb = new StringBuilder(32);
        for (int i = 0; i < 32; i++) {
            sb.append((char) ('a' + SECURE.nextInt(26)));
        }
        return sb.toString();
    }

    /**
     * Generate a 2048-bit RSA keypair, as the maintained Shad clients do
     * (MAXRubika Cipher.create_keys uses RSA-2048; the server rejects weaker
     * keys at signIn validation). @return [encodedPublicKey, privateKeyPemPkcs8]
     */
    @NonNull
    public static String[] generateRsaKeys() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048, SECURE);
        KeyPair kp = gen.generateKeyPair();
        // CRITICAL (signIn root cause, fixed in 2.1.0): both maintained
        // reference clients (shadism create_rsa_keys, MAXRubika
        // Cipher.create_keys) send transformV6(base64(PEM text of the
        // SubjectPublicKeyInfo public key)) — they base64-encode the PEM
        // *text* ("-----BEGIN PUBLIC KEY-----..."), NOT the raw DER bytes.
        // Sending base64(DER) made the server reject signIn with
        // INVALID INPUT, while sendCode (which does not use the RSA key)
        // succeeded. Reproduced exactly here.
        String pubPem = pemEncode("PUBLIC KEY", kp.getPublic().getEncoded());
        String pubB64 = Base64.encodeToString(pubPem.getBytes(StandardCharsets.US_ASCII), Base64.NO_WRAP);
        String pubEncoded = transformV6(pubB64);
        String privPem = pemEncode("PRIVATE KEY", kp.getPrivate().getEncoded());
        return new String[]{pubEncoded, privPem};
    }

    @NonNull
    public static String decryptRsaOaep(@NonNull String privateKeyPem, @NonNull String dataB64) throws Exception {
        PrivateKey key = parsePrivateKey(privateKeyPem);
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding");
        cipher.init(Cipher.DECRYPT_MODE, key);
        byte[] decrypted = cipher.doFinal(Base64.decode(dataB64, Base64.DEFAULT));
        return new String(decrypted, StandardCharsets.UTF_8);
    }

    /**
     * OAEP decryption probe variant (SHA-256). Used only as a fallback
     * candidate in ShadAuth.finalizeLogin for deployments that encrypt the
     * signIn auth with OAEP-SHA-256 instead of the references' OAEP-SHA-1.
     * Throws on unsupported runtimes — callers treat that as "no match".
     */
    @NonNull
    public static String decryptRsaOaepSha256(@NonNull String privateKeyPem, @NonNull String dataB64) throws Exception {
        PrivateKey key = parsePrivateKey(privateKeyPem);
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        cipher.init(Cipher.DECRYPT_MODE, key);
        byte[] decrypted = cipher.doFinal(Base64.decode(dataB64, Base64.DEFAULT));
        return new String(decrypted, StandardCharsets.UTF_8);
    }

    /**
     * Lenient base64 decode for server-provided ciphertexts: drops
     * whitespace/other noise, translates the URL-safe alphabet to standard
     * and restores padding. (Android Base64.DEFAULT rejects '-'/'_' and
     * missing padding handling differs from the reference clients.)
     */
    @NonNull
    public static byte[] decodeBase64Lenient(@Nullable String value) {
        if (value == null) {
            return new byte[0];
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '-') {
                sb.append('+');
            } else if (c == '_') {
                sb.append('/');
            } else if (c == '+' || c == '/' || c == '=' || (c >= 'A' && c <= 'Z')
                    || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
            }
        }
        String s = sb.toString();
        int mod = s.length() % 4;
        if (mod == 2) {
            s += "==";
        } else if (mod == 3) {
            s += "=";
        } else if (mod == 1) {
            s = s.substring(0, s.length() - 1);
        }
        return Base64.decode(s, Base64.DEFAULT);
    }

    /**
     * RSA-OAEP decrypt with explicit OAEP/MGF1 digests (probe variants),
     * via the named JCA transformations (OAEPParameterSpec is unavailable
     * in this compile SDK). Supported combos are the reference ones:
     * SHA-1/MGF1-SHA-1 and SHA-256/MGF1-SHA-256; other combos throw
     * InvalidAlgorithmParameterException and are recorded as failed attempts.
     */
    @NonNull
    public static byte[] decryptRsaOaepSpec(@NonNull String privateKeyPem, @NonNull byte[] ciphertext,
                                            @NonNull String oaepDigest, @NonNull String mgfDigest) throws Exception {
        String transformation;
        if ("SHA-1".equals(oaepDigest) && "SHA-1".equals(mgfDigest)) {
            transformation = "RSA/ECB/OAEPWithSHA-1AndMGF1Padding";
        } else if ("SHA-256".equals(oaepDigest) && "SHA-256".equals(mgfDigest)) {
            transformation = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";
        } else {
            throw new java.security.InvalidAlgorithmParameterException("unsupported OAEP combo: " + oaepDigest + "/" + mgfDigest);
        }
        PrivateKey key = parsePrivateKey(privateKeyPem);
        Cipher cipher = Cipher.getInstance(transformation);
        cipher.init(Cipher.DECRYPT_MODE, key);
        return cipher.doFinal(ciphertext);
    }

    /** RSA PKCS#1 v1.5 decrypt (probe variant). */
    @NonNull
    public static byte[] decryptRsaPkcs1(@NonNull String privateKeyPem, @NonNull byte[] ciphertext) throws Exception {
        PrivateKey key = parsePrivateKey(privateKeyPem);
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.DECRYPT_MODE, key);
        return cipher.doFinal(ciphertext);
    }

    /** Diagnostic only: "ok" or the simple name of the parse failure. Never returns key material. */
    @NonNull
    public static String parsePrivateKeyErrorName(@Nullable String privateKeyPem) {
        try {
            parsePrivateKey(privateKeyPem != null ? privateKeyPem : "");
            return "ok";
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    @NonNull
    public static String rsaSignSha256(@NonNull String privateKeyPem, @NonNull String dataEnc) throws Exception {
        PrivateKey key = parsePrivateKey(privateKeyPem);
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(key);
        sig.update(dataEnc.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(sig.sign(), Base64.NO_WRAP);
    }

    /** Fallback sign used by reference clients when no RSA private key is available. */
    @NonNull
    public static String computeSignFallback(@NonNull byte[] key, @NonNull String dataEnc) throws Exception {
        String raw = dataEnc + Base64.encodeToString(key, Base64.NO_WRAP);
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
        return toHex(hash);
    }

    @NonNull
    public static String encryptPayload(@NonNull byte[] key, @NonNull byte[] plaintext) throws Exception {
        return encryptPayload(key, new byte[16], plaintext);
    }

    @NonNull
    public static String encryptPayload(@NonNull byte[] key, @NonNull byte[] iv, @NonNull byte[] plaintext) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return Base64.encodeToString(cipher.doFinal(plaintext), Base64.NO_WRAP);
    }

    @NonNull
    public static byte[] decryptPayload(@NonNull byte[] key, @NonNull String dataEncB64) throws Exception {
        return decryptPayload(key, new byte[16], dataEncB64);
    }

    @NonNull
    public static byte[] decryptPayload(@NonNull byte[] key, @NonNull byte[] iv, @NonNull String dataEncB64) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(Base64.decode(dataEncB64, Base64.DEFAULT));
    }

    /**
     * Candidate (key, iv) derivations for decrypting handshake responses, as probed
     * by the reference Python client when the primary derivation fails padding.
     */
    @NonNull
    public static List<byte[][]> candidateKeyIvPairs(@NonNull String tmpSession) {
        List<byte[][]> out = new ArrayList<>();
        byte[] passphraseKey = deriveAesKey(tmpSession);
        byte[] raw = tmpSession.getBytes(StandardCharsets.UTF_8);
        byte[] sha = sha256(raw);
        byte[] zeroIv = new byte[16];
        byte[] asciiIv = new byte[16];
        for (int i = 0; i < 16; i++) {
            asciiIv[i] = (byte) '0';
        }
        out.add(new byte[][]{passphraseKey, zeroIv});
        out.add(new byte[][]{passphraseKey, asciiIv});
        try {
            byte[] perClass = derivePassphrasePerClass(tmpSession);
            out.add(new byte[][]{perClass, zeroIv});
            out.add(new byte[][]{sha256(perClass), zeroIv});
        } catch (Exception ignore) {
        }
        if (raw.length == 16 || raw.length == 24 || raw.length == 32) {
            out.add(new byte[][]{raw, zeroIv});
            out.add(new byte[][]{raw, asciiIv});
        }
        out.add(new byte[][]{sha, zeroIv});
        out.add(new byte[][]{sha, asciiIv});
        out.add(new byte[][]{sha256(passphraseKey), zeroIv});
        return out;
    }

    @NonNull
    public static byte[] sha256(@NonNull byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @NonNull
    public static String toHex(@NonNull byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    @NonNull
    public static byte[] fromHex(@NonNull String hex) {
        int len = hex.length() / 2;
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    @NonNull
    private static String pemEncode(@NonNull String type, @NonNull byte[] der) {
        String b64 = Base64.encodeToString(der, Base64.NO_WRAP);
        StringBuilder sb = new StringBuilder();
        sb.append("-----BEGIN ").append(type).append("-----\n");
        for (int i = 0; i < b64.length(); i += 64) {
            sb.append(b64, i, Math.min(i + 64, b64.length())).append('\n');
        }
        sb.append("-----END ").append(type).append("-----");
        return sb.toString();
    }

    @NonNull
    private static PrivateKey parsePrivateKey(@NonNull String pem) throws Exception {
        // Regex-free PEM body extraction. The previous regexes
        // ("-----BEGIN[^-----]*-----", "-----END[^-----]*-----", "\\s")
        // throw PatternSyntaxException under Android's ICU regex engine
        // (device-confirmed, 2.1.1: dialog showed
        // "auth decryption failed; privParse=PatternSyntaxException").
        // Because this parser is shared by OAEP auth decryption AND RSA
        // request signing, that single bug silently broke every
        // authenticated-path crypto operation. Manual line handling here
        // cannot throw pattern errors: skip ----- header/footer lines,
        // concatenate the remaining base64 body without whitespace.
        StringBuilder sb = new StringBuilder(pem.length());
        int start = 0;
        while (start < pem.length()) {
            int nl = pem.indexOf('\n', start);
            if (nl < 0) {
                nl = pem.length();
            }
            String line = pem.substring(start, nl).trim();
            if (!line.isEmpty() && !line.startsWith("-----")) {
                for (int i = 0; i < line.length(); i++) {
                    char c = line.charAt(i);
                    if (!Character.isWhitespace(c)) {
                        sb.append(c);
                    }
                }
            }
            start = nl + 1;
        }
        byte[] der = Base64.decode(sb.toString(), Base64.DEFAULT);
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (Exception pkcs8Failure) {
            // Fallback: PKCS#1 RSAPrivateKey DER ("BEGIN RSA PRIVATE KEY") —
            // the other standard private-key format used by Shad clients.
            return parsePkcs1PrivateKey(der);
        }
    }

    /** Minimal DER reader for the PKCS#1 RSAPrivateKey sequence. */
    private static final class DerReader {
        private final byte[] buf;
        private int pos;

        DerReader(@NonNull byte[] buf) {
            this.buf = buf;
        }

        void expect(int tag) throws Exception {
            if (pos >= buf.length || (buf[pos++] & 0xFF) != tag) {
                throw new Exception("DER tag mismatch");
            }
        }

        int readLength() throws Exception {
            if (pos >= buf.length) {
                throw new Exception("DER truncated");
            }
            int first = buf[pos++] & 0xFF;
            if ((first & 0x80) == 0) {
                return first;
            }
            int numBytes = first & 0x7F;
            if (numBytes == 0 || numBytes > 4 || pos + numBytes > buf.length) {
                throw new Exception("DER unsupported length");
            }
            int len = 0;
            for (int i = 0; i < numBytes; i++) {
                len = (len << 8) | (buf[pos++] & 0xFF);
            }
            return len;
        }

        @NonNull
        byte[] readBytes(int len) throws Exception {
            if (len < 0 || pos + len > buf.length) {
                throw new Exception("DER truncated value");
            }
            byte[] out = new byte[len];
            System.arraycopy(buf, pos, out, 0, len);
            pos += len;
            return out;
        }
    }

    @NonNull
    private static PrivateKey parsePkcs1PrivateKey(@NonNull byte[] der) throws Exception {
        // RSAPrivateKey ::= SEQUENCE { version, n, e, d, p, q, dP, dQ, qInv }
        DerReader r = new DerReader(der);
        r.expect(0x30);
        r.readLength();
        r.expect(0x02);
        int versionLen = r.readLength();
        r.readBytes(versionLen);
        java.math.BigInteger[] v = new java.math.BigInteger[8];
        for (int i = 0; i < 8; i++) {
            r.expect(0x02);
            int len = r.readLength();
            v[i] = new java.math.BigInteger(1, r.readBytes(len));
        }
        return KeyFactory.getInstance("RSA").generatePrivate(
                new java.security.spec.RSAPrivateCrtKeySpec(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7]));
    }
}
