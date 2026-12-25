/* SPDX-License-Identifier: GPL-2.0-or-later */
package org.telegram.messenger.shad;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Unbounded account-session storage. Each record is AES-GCM encrypted with an Android Keystore key,
 * and its account ID is authenticated as associated data to prevent record swapping.
 */
public final class ShadSessionStore {
    private static final String PREFS_NAME = "xartsh_shad_sessions_v1";
    private static final String KEY_ALIAS = "xartsh.shad.sessions.aesgcm.v1";
    private static final int GCM_TAG_BITS = 128;
    private static final int GCM_IV_BYTES = 12;

    private final SharedPreferences preferences;
    private final Gson gson = new GsonBuilder().disableHtmlEscaping().create();

    public ShadSessionStore(Context context) {
        preferences = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public synchronized void save(ShadSession session) throws GeneralSecurityException, IOException {
        if (session == null) {
            throw new IllegalArgumentException("session is required");
        }
        byte[] ivAndCiphertext = encrypt(session.accountId, gson.toJson(session).getBytes(StandardCharsets.UTF_8));
        String value = Base64.encodeToString(ivAndCiphertext, Base64.NO_WRAP);
        if (!preferences.edit().putString(session.accountId, value).commit()) {
            throw new IOException("Could not persist encrypted Shad session");
        }
    }

    public synchronized ShadSession get(String accountId) throws GeneralSecurityException, IOException {
        String value = preferences.getString(accountId, null);
        return value == null ? null : decode(accountId, value);
    }

    /** Returns every stored account; there is intentionally no baked-in account limit. */
    public synchronized List<ShadSession> getAll() throws GeneralSecurityException, IOException {
        ArrayList<ShadSession> sessions = new ArrayList<>();
        for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            if (!(entry.getValue() instanceof String)) {
                continue;
            }
            sessions.add(decode(entry.getKey(), (String) entry.getValue()));
        }
        Collections.sort(sessions, Comparator.comparingLong(value -> value.createdAtMillis));
        return Collections.unmodifiableList(sessions);
    }

    public synchronized boolean delete(String accountId) throws IOException {
        return preferences.edit().remove(accountId).commit();
    }

    /** Wipes records and the encryption key after explicit user confirmation. */
    public synchronized void deleteAll() throws GeneralSecurityException, IOException {
        if (!preferences.edit().clear().commit()) {
            throw new IOException("Could not clear encrypted Shad sessions");
        }
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) {
            keyStore.deleteEntry(KEY_ALIAS);
        }
    }

    private ShadSession decode(String accountId, String encoded)
            throws GeneralSecurityException, IOException {
        try {
            byte[] payload = Base64.decode(encoded, Base64.DEFAULT);
            String json = new String(decrypt(accountId, payload), StandardCharsets.UTF_8);
            JsonObject record = gson.fromJson(json, JsonObject.class);
            if (record == null) {
                throw new IOException("Encrypted Shad session record is empty");
            }
            ShadSession session = new ShadSession(
                    requiredString(record, "accountId"),
                    requiredString(record, "phoneNumber"),
                    requiredString(record, "authToken"),
                    requiredString(record, "privateKeyBase64"),
                    requiredString(record, "apiUrl"),
                    requiredString(record, "deviceHash"),
                    optionalString(record, "shadUserGuid"),
                    optionalString(record, "displayName"),
                    record.has("createdAtMillis") ? record.get("createdAtMillis").getAsLong() : 0L);
            if (!accountId.equals(session.accountId)) {
                throw new IOException("Encrypted Shad session record did not match its account key");
            }
            return session;
        } catch (IllegalArgumentException e) {
            throw new IOException("Encrypted Shad session record is malformed", e);
        }
    }

    private byte[] encrypt(String accountId, byte[] plaintext) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        cipher.updateAAD(accountId.getBytes(StandardCharsets.UTF_8));
        byte[] ciphertext = cipher.doFinal(plaintext);
        byte[] iv = cipher.getIV();
        if (iv == null || iv.length != GCM_IV_BYTES) {
            throw new GeneralSecurityException("Android Keystore returned an unexpected GCM IV length");
        }
        return ByteBuffer.allocate(iv.length + ciphertext.length).put(iv).put(ciphertext).array();
    }

    private byte[] decrypt(String accountId, byte[] ivAndCiphertext) throws GeneralSecurityException, IOException {
        if (ivAndCiphertext.length <= GCM_IV_BYTES) {
            throw new IOException("Encrypted Shad session record is truncated");
        }
        byte[] iv = new byte[GCM_IV_BYTES];
        byte[] ciphertext = new byte[ivAndCiphertext.length - GCM_IV_BYTES];
        System.arraycopy(ivAndCiphertext, 0, iv, 0, iv.length);
        System.arraycopy(ivAndCiphertext, iv.length, ciphertext, 0, ciphertext.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(GCM_TAG_BITS, iv));
        cipher.updateAAD(accountId.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(ciphertext);
    }

    private SecretKey getOrCreateKey() throws GeneralSecurityException {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        try {
            keyStore.load(null);
            Key existing = keyStore.getKey(KEY_ALIAS, null);
            if (existing instanceof SecretKey) {
                return (SecretKey) existing;
            }
        } catch (Exception e) {
            if (e instanceof GeneralSecurityException) {
                throw (GeneralSecurityException) e;
            }
            throw new GeneralSecurityException("Could not load Android Keystore session key", e);
        }

        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    private static String requiredString(JsonObject object, String name) throws IOException {
        if (!object.has(name) || object.get(name).isJsonNull()) {
            throw new IOException("Encrypted Shad session record is missing a required field");
        }
        return object.get(name).getAsString();
    }

    private static String optionalString(JsonObject object, String name) {
        return !object.has(name) || object.get(name).isJsonNull() ? "" : object.get(name).getAsString();
    }
}
