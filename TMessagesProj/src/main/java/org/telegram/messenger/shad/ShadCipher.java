/*
 * xArt Sh — Shad protocol cryptography (pure Java, no Android dependencies).
 *
 * Implements the Shad/Rubika API v6 wire crypto exactly as used by the
 * reference client implementations (see SHAD_API_MATRIX.md):
 *  - decodeAuth: per-character substitution applied to the session auth token.
 *  - passphrase: derives the 32-char AES key string from a 32-char auth token.
 *  - data_enc: AES/CBC/PKCS5Padding with an all-zero IV, standard Base64.
 *  - sign: SHA256withRSA (PKCS#1 v1.5) over the Base64 data_enc string.
 *  - signIn public key: decodeAuth(base64(PEM SubjectPublicKeyInfo)).
 *  - signIn response auth: RSAES-OAEP(SHA-1, MGF1-SHA1) decrypt.
 *
 * This file is part of xArt Sh, derived from the Telegram Android source
 * (GPL v2 or later, see LICENSE). New Shad code is released under the same
 * license.
 */
package org.telegram.messenger.shad;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

/** Wire cryptography for the Shad messenger API (v6 envelope). */
public final class ShadCipher {

    private ShadCipher() {
    }

    // ---------- Base64 (standard alphabet, tolerant decode) ----------

    private static final char[] B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    public static String base64Encode(byte[] data) {
        StringBuilder out = new StringBuilder(((data.length + 2) / 3) * 4);
        int i = 0;
        while (i + 3 <= data.length) {
            int v = ((data[i] & 0xff) << 16) | ((data[i + 1] & 0xff) << 8) | (data[i + 2] & 0xff);
            out.append(B64[(v >> 18) & 63]).append(B64[(v >> 12) & 63])
                    .append(B64[(v >> 6) & 63]).append(B64[v & 63]);
            i += 3;
        }
        int rem = data.length - i;
        if (rem == 1) {
            int v = (data[i] & 0xff) << 16;
            out.append(B64[(v >> 18) & 63]).append(B64[(v >> 12) & 63]).append("==");
        } else if (rem == 2) {
            int v = ((data[i] & 0xff) << 16) | ((data[i + 1] & 0xff) << 8);
            out.append(B64[(v >> 18) & 63]).append(B64[(v >> 12) & 63])
                    .append(B64[(v >> 6) & 63]).append('=');
        }
        return out.toString();
    }

    public static String base64EncodeMime(byte[] data, int lineLength) {
        String raw = base64Encode(data);
        if (lineLength <= 0 || raw.length() <= lineLength) {
            return raw;
        }
        StringBuilder out = new StringBuilder(raw.length() + raw.length() / lineLength);
        for (int i = 0; i < raw.length(); i += lineLength) {
            if (i > 0) {
                out.append('\n');
            }
            out.append(raw, i, Math.min(raw.length(), i + lineLength));
        }
        return out.toString();
    }

    public static byte[] base64Decode(String s) {
        if (s == null) {
            return new byte[0];
        }
        StringBuilder clean = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '-') {
                clean.append('+');
            } else if (c == '_') {
                clean.append('/');
            } else if (Character.isWhitespace(c)) {
                // skip
            } else {
                clean.append(c);
            }
        }
        int len = clean.length();
        while (len % 4 != 0) {
            clean.append('=');
            len++;
        }
        byte[] out = new byte[(len / 4) * 3];
        int o = 0;
        for (int i = 0; i < len; i += 4) {
            int a = b64Value(clean.charAt(i));
            int b = b64Value(clean.charAt(i + 1));
            int c = clean.charAt(i + 2) == '=' ? 0 : b64Value(clean.charAt(i + 2));
            int d = clean.charAt(i + 3) == '=' ? 0 : b64Value(clean.charAt(i + 3));
            int v = (a << 18) | (b << 12) | (c << 6) | d;
            if (o < out.length) {
                out[o++] = (byte) (v >> 16);
            }
            if (o < out.length && clean.charAt(i + 2) != '=') {
                out[o++] = (byte) (v >> 8);
            }
            if (o < out.length && clean.charAt(i + 3) != '=') {
                out[o++] = (byte) v;
            }
        }
        return o == out.length ? out : Arrays.copyOf(out, o);
    }

    private static int b64Value(char c) {
        if (c >= 'A' && c <= 'Z') {
            return c - 'A';
        }
        if (c >= 'a' && c <= 'z') {
            return c - 'a' + 26;
        }
        if (c >= '0' && c <= '9') {
            return c - '0' + 52;
        }
        if (c == '+') {
            return 62;
        }
        if (c == '/') {
            return 63;
        }
        throw new IllegalArgumentException("Invalid Base64 character: " + c);
    }

    // ---------- Auth token transforms (v6) ----------

    /** Random 32-char lowercase auth token used for temporary sessions. */
    public static String newSecret(int length) {
        StringBuilder sb = new StringBuilder(length);
        java.util.Random rnd = new java.security.SecureRandom();
        for (int i = 0; i < length; i++) {
            sb.append((char) ('a' + rnd.nextInt(26)));
        }
        return sb.toString();
    }

    /**
     * decodeAuth from the reference implementation: letters are mirrored with
     * different offsets for lower/upper case, digits shifted by +3 (mod 10).
     */
    public static String decodeAuth(String auth) {
        StringBuilder out = new StringBuilder(auth.length());
        for (int i = 0; i < auth.length(); i++) {
            char c = auth.charAt(i);
            if (c >= 'a' && c <= 'z') {
                out.append((char) (((32 - (c - 'a')) % 26) + 'a'));
            } else if (c >= 'A' && c <= 'Z') {
                out.append((char) (((29 - (c - 'A')) % 26) + 'A'));
            } else if (c >= '0' && c <= '9') {
                out.append((char) (((13 - (c - '0')) % 10) + '0'));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** Derives the 32-char AES passphrase from a 32-char auth token (v6). */
    public static String passphrase(String auth) {
        if (auth == null || auth.length() != 32) {
            throw new IllegalArgumentException("auth length should be 32 digits.");
        }
        String c0 = auth.substring(0, 8);
        String c1 = auth.substring(8, 16);
        String c2 = auth.substring(16, 24);
        String c3 = auth.substring(24, 32);
        String joined = c2 + c0 + c3 + c1;
        StringBuilder out = new StringBuilder(32);
        for (int i = 0; i < joined.length(); i++) {
            char c = joined.charAt(i);
            out.append((char) (((c - 'a' + 9) % 26) + 'a'));
        }
        return out.toString();
    }

    /** v5 key derivation (kept for completeness; the client speaks v6). */
    public static String secretV5(String auth) {
        if (auth == null || auth.length() != 32) {
            throw new IllegalArgumentException("auth length should be 32 digits.");
        }
        String t = auth.substring(0, 8);
        String i8 = auth.substring(8, 16);
        String n = auth.substring(16, 24) + t + auth.substring(24, 32) + i8;
        StringBuilder out = new StringBuilder(n);
        for (int s = 0; s < out.length(); s++) {
            char c = out.charAt(s);
            if (c >= '0' && c <= '9') {
                out.setCharAt(s, (char) ((c - '0' + 5) % 10 + '0'));
            } else if (c >= 'a' && c <= 'z') {
                // Reference: digits shift by +5, letters by +9.
                out.setCharAt(s, (char) ((c - 'a' + 9) % 26 + 'a'));
            }
        }
        return out.toString();
    }

    // ---------- AES data_enc ----------

    private static SecretKeySpec aesKey(String key32) {
        return new SecretKeySpec(key32.getBytes(StandardCharsets.UTF_8), "AES");
    }

    public static String encrypt(String plainJson, String key32) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, aesKey(key32), new IvParameterSpec(new byte[16]));
        byte[] enc = cipher.doFinal(plainJson.getBytes(StandardCharsets.UTF_8));
        return base64Encode(enc);
    }

    public static String decrypt(String dataEncB64, String key32) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, aesKey(key32), new IvParameterSpec(new byte[16]));
        byte[] dec = cipher.doFinal(base64Decode(dataEncB64.trim()));
        String text = new String(dec, StandardCharsets.UTF_8);
        // Reference client repairs these truncated numeric fields before parsing.
        text = text.replace("\"time\":,", "\"time\":0,");
        text = text.replace("\"size\":,", "\"size\":0,");
        return text;
    }

    // ---------- RSA keys / signing ----------

    public static KeyPair generateKeyPair() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair();
    }

    /** PEM (SubjectPublicKeyInfo) for a public key, as used by the reference client. */
    public static String publicKeyPem(PublicKey publicKey) {
        String body = base64EncodeMime(publicKey.getEncoded(), 64);
        return "-----BEGIN PUBLIC KEY-----\n" + body + "\n-----END PUBLIC KEY-----\n";
    }

    /** Value sent as signIn.public_key: decodeAuth(base64(PEM)). */
    public static String publicKeyForSignIn(PublicKey publicKey) {
        String pemB64 = base64Encode(publicKeyPem(publicKey).getBytes(StandardCharsets.UTF_8));
        return decodeAuth(pemB64);
    }

    public static PrivateKey privateKeyFromPkcs8B64(String b64) throws Exception {
        return KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(base64Decode(b64)));
    }

    public static PublicKey publicKeyFromSpkiB64(String b64) throws Exception {
        return KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(base64Decode(b64)));
    }

    /** SHA256withRSA signature over the UTF-8 bytes of the data_enc string. */
    public static String sign(PrivateKey privateKey, String dataEncB64) throws Exception {
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(privateKey);
        signer.update(dataEncB64.getBytes(StandardCharsets.UTF_8));
        return base64Encode(signer.sign());
    }

    /** Decrypts the auth token returned by signIn (RSAES-OAEP with SHA-1/MGF1-SHA1). */
    public static String decryptAuth(PrivateKey privateKey, String encryptedAuthB64) throws Exception {
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding");
        cipher.init(Cipher.DECRYPT_MODE, privateKey,
                new OAEPParameterSpec("SHA-1", "MGF1", MGF1ParameterSpec.SHA1,
                        PSource.PSpecified.DEFAULT));
        byte[] dec = cipher.doFinal(base64Decode(encryptedAuthB64.trim()));
        return new String(dec, StandardCharsets.UTF_8);
    }
}
