/*
 * Shad protocol helpers for xArt Sh.
 * Protocol facts are based on the MIT-licensed community reference listed in
 * THIRD_PARTY_NOTICES.md; this is not an official Shad SDK.
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package org.telegram.messenger.shad;

import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

/**
 * Crypto-envelope implementation aligned with a public, reverse-engineered Shad web client
 * reference. It is not an official SDK; keep protocol changes isolated and regression-tested.
 */
public final class ShadApiCrypto {
    private static final byte[] ZERO_IV = new byte[16];
    private static final char[] TEMP_SESSION_ALPHABET = "abcdefghijklmnopqrstuvwxyz".toCharArray();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private ShadApiCrypto() {
    }

    public static String obfuscate(String input) {
        StringBuilder output = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c >= '0' && c <= '9') {
                output.append((char) ('0' + (13 - (c - '0') + 10) % 10));
            } else if (c >= 'A' && c <= 'Z') {
                output.append((char) ('A' + (29 - (c - 'A') + 26) % 26));
            } else if (c >= 'a' && c <= 'z') {
                output.append((char) ('a' + (32 - (c - 'a') + 26) % 26));
            } else {
                output.append(c);
            }
        }
        return output.toString();
    }

    /** Derives the 32-byte AES key from a Shad temporary session or auth token. */
    public static byte[] passphrase(String secret) {
        if (secret == null || secret.length() < 32) {
            throw new IllegalArgumentException("Shad session secret must contain at least 32 characters");
        }
        StringBuilder transformed = new StringBuilder(32);
        appendShifted(transformed, secret, 16, 24);
        appendShifted(transformed, secret, 0, 8);
        appendShifted(transformed, secret, 24, 32);
        appendShifted(transformed, secret, 8, 16);
        return transformed.toString().getBytes(StandardCharsets.US_ASCII);
    }

    private static void appendShifted(StringBuilder target, String secret, int start, int end) {
        for (int i = start; i < end; i++) {
            char c = secret.charAt(i);
            if (c >= '0' && c <= '9') {
                target.append((char) ('0' + (c - '0' + 5) % 10));
            } else if (c >= 'a' && c <= 'z') {
                target.append((char) ('a' + (c - 'a' + 9) % 26));
            } else {
                throw new IllegalArgumentException("Unsupported character in Shad session secret");
            }
        }
    }

    public static String encryptJson(JSONObject payload, String secret) throws GeneralSecurityException {
        byte[] plaintext = (payload == null ? "{}" : payload.toString()).getBytes(StandardCharsets.UTF_8);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(passphrase(secret), "AES"), new IvParameterSpec(ZERO_IV));
        return Base64.encodeToString(cipher.doFinal(plaintext), Base64.NO_WRAP);
    }

    public static String decryptToJson(String encrypted, String secret) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(passphrase(secret), "AES"), new IvParameterSpec(ZERO_IV));
        byte[] plaintext = cipher.doFinal(Base64.decode(encrypted, Base64.DEFAULT));
        return new String(plaintext, StandardCharsets.UTF_8);
    }

    public static KeyPair generateLoginKeyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024, SECURE_RANDOM);
        return generator.generateKeyPair();
    }

    /** Wire format: obfuscated Base64(PEM SubjectPublicKeyInfo). */
    public static String publicKeyForServer(KeyPair pair) {
        String pem = toPem("PUBLIC KEY", pair.getPublic().getEncoded());
        return obfuscate(Base64.encodeToString(pem.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
    }

    /** Returns raw PKCS#8 encoded as Base64; persist only inside ShadSessionStore's encrypted record. */
    public static String privateKeyForStorage(PrivateKey privateKey) {
        return Base64.encodeToString(privateKey.getEncoded(), Base64.NO_WRAP);
    }

    public static PrivateKey privateKeyFromStorage(String encoded) throws GeneralSecurityException {
        byte[] keyBytes = Base64.decode(encoded, Base64.DEFAULT);
        return java.security.KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(keyBytes));
    }

    public static String decryptLoginAuth(String encryptedAuth, PrivateKey privateKey) throws GeneralSecurityException {
        byte[] ciphertext = Base64.decode(encryptedAuth, Base64.DEFAULT);
        GeneralSecurityException lastError = null;
        String[] digests = {"SHA-1", "SHA-256"};
        MGF1ParameterSpec[] mgfSpecs = {MGF1ParameterSpec.SHA1, MGF1ParameterSpec.SHA256};
        for (int i = 0; i < digests.length; i++) {
            try {
                Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWith" + digests[i] + "AndMGF1Padding");
                cipher.init(Cipher.DECRYPT_MODE, privateKey, new OAEPParameterSpec(
                        digests[i], "MGF1", mgfSpecs[i], PSource.PSpecified.DEFAULT));
                return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
            } catch (GeneralSecurityException e) {
                lastError = e;
            }
        }
        try {
            Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            cipher.init(Cipher.DECRYPT_MODE, privateKey);
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            if (lastError != null) {
                e.addSuppressed(lastError);
            }
            throw e;
        }
    }

    public static String signData(String data, PrivateKey privateKey) throws GeneralSecurityException {
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(privateKey, SECURE_RANDOM);
        signature.update(data.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(signature.sign(), Base64.NO_WRAP);
    }

    public static String newTemporarySession() {
        StringBuilder value = new StringBuilder(32);
        for (int i = 0; i < 32; i++) {
            value.append(TEMP_SESSION_ALPHABET[SECURE_RANDOM.nextInt(TEMP_SESSION_ALPHABET.length)]);
        }
        return value.toString();
    }

    public static String newDeviceHash() {
        byte[] random = new byte[16];
        SECURE_RANDOM.nextBytes(random);
        return "xartsh-" + Base64.encodeToString(random, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    public static Map<String, Object> orderedMap(Object... keyValues) {
        if (keyValues.length % 2 != 0) {
            throw new IllegalArgumentException("keyValues must contain key/value pairs");
        }
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            values.put((String) keyValues[i], keyValues[i + 1]);
        }
        return values;
    }

    private static String toPem(String type, byte[] keyBytes) {
        String encoded = Base64.encodeToString(keyBytes, Base64.NO_WRAP);
        StringBuilder pem = new StringBuilder(encoded.length() + 64);
        pem.append("-----BEGIN ").append(type).append("-----\n");
        for (int i = 0; i < encoded.length(); i += 64) {
            pem.append(encoded, i, Math.min(i + 64, encoded.length())).append('\n');
        }
        pem.append("-----END ").append(type).append("-----\n");
        return pem.toString();
    }
}
