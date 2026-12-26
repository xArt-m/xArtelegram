package org.telegram.messenger.shadservice.session;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;
import org.telegram.messenger.shadservice.diag.ShadDiagnostics;
import org.telegram.messenger.shadservice.errors.ShadException;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * {@link SessionStore} backed by an AndroidKeyStore AES-GCM key.
 *
 * <p>The encryption key never leaves the device keystore. SharedPreferences
 * (app-private) holds only {@code base64(iv).base64(ciphertext)} blobs keyed
 * by local account id; plaintext session JSON exists only in memory. No
 * session material is ever logged. Keystore-unavailable devices fail closed
 * (save throws, load returns null) rather than storing anything in clear.</p>
 */
public final class KeystoreSessionStore implements SessionStore {

    private static final String PREFS = "shadservice_sessions";
    private static final String KEY_PREFIX = "sess_";
    private static final String KEY_ALIAS = "shadservice_session_key_v1";
    private static final int GCM_TAG_BITS = 128;

    private final SharedPreferences prefs;

    public KeystoreSessionStore(@NonNull Context context) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @Override
    public void save(@NonNull String accountId, @NonNull ShadSession session) throws ShadException {
        try {
            JSONObject o = new JSONObject();
            o.put("v", 1);
            o.put("guid", session.serverUserGuid);
            o.put("phone", session.phoneNumber != null ? session.phoneNumber : "");
            o.put("ua", session.userAgent);
            o.put("device_hash", session.deviceHash);
            o.put("pem", session.privateKeyPem);
            o.put("auth", Base64.encodeToString(session.getAuthKey(), Base64.NO_WRAP));
            byte[] plain = o.toString().getBytes(StandardCharsets.UTF_8);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
            byte[] ct = cipher.doFinal(plain);
            String stored = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP)
                    + "." + Base64.encodeToString(ct, Base64.NO_WRAP);
            // A session is not considered added until the encrypted record is
            // synchronously durable. apply() could lose it on immediate process death.
            if (!prefs.edit().putString(KEY_PREFIX + accountId, stored).commit()) {
                throw new IllegalStateException("could not persist encrypted session");
            }
            ShadDiagnostics.log("session-store", "saved accountPresent=true");
        } catch (Exception e) {
            ShadDiagnostics.logError("session-store-save", e);
            throw new ShadException(ShadException.FailureKind.PROTOCOL,
                    "session save failed: " + e.getClass().getSimpleName(), -1, null, e);
        }
    }

    @Nullable
    @Override
    public ShadSession load(@NonNull String accountId) {
        try {
            String stored = prefs.getString(KEY_PREFIX + accountId, null);
            if (stored == null) {
                return null;
            }
            int dot = stored.indexOf('.');
            if (dot < 0) {
                return null;
            }
            byte[] iv = Base64.decode(stored.substring(0, dot), Base64.DEFAULT);
            byte[] ct = Base64.decode(stored.substring(dot + 1), Base64.DEFAULT);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plain = cipher.doFinal(ct);
            JSONObject o = new JSONObject(new String(plain, StandardCharsets.UTF_8));
            String guid = o.optString("guid", "");
            String phone = o.optString("phone", "");
            String ua = o.optString("ua", "");
            String deviceHash = o.optString("device_hash", "");
            String pem = o.optString("pem", "");
            byte[] authKey = Base64.decode(o.optString("auth", ""), Base64.DEFAULT);
            if (guid.isEmpty() || pem.isEmpty() || authKey == null || authKey.length != 32) {
                ShadDiagnostics.log("session-store", "load rejected malformed");
                return null;
            }
            return new ShadSession(guid, phone.isEmpty() ? null : phone, ua, pem, authKey, deviceHash);
        } catch (Exception e) {
            ShadDiagnostics.logError("session-store-load", e);
            return null;
        }
    }

    @Override
    public void delete(@NonNull String accountId) {
        prefs.edit().remove(KEY_PREFIX + accountId).commit();
    }

    @NonNull
    @Override
    public List<String> accountIds() {
        List<String> out = new ArrayList<>();
        for (String k : prefs.getAll().keySet()) {
            if (k.startsWith(KEY_PREFIX)) {
                out.add(k.substring(KEY_PREFIX.length()));
            }
        }
        return out;
    }

    @NonNull
    private SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        java.security.Key existing = ks.getKey(KEY_ALIAS, null);
        if (existing instanceof SecretKey) {
            return (SecretKey) existing;
        }
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        gen.init(spec);
        return gen.generateKey();
    }
}
