/*
 * xA Sh — per-account Shad session.
 *
 * Holds the authenticated state for a single Shad account. Sensitive fields
 * (auth token, RSA private key, derived session key) are encrypted at rest via
 * {@link ShadCrypto} (Android Keystore AES-GCM) and never persisted in plaintext.
 *
 * Wire fields follow the documented Shad API v6 session model used by the
 * reference client implementations: auth, decode_auth (transformV6), RSA
 * private/public key pair, tmp_session for the login handshake, the derived
 * AES key (hex) + IV (hex, empty = zero IV), current messenger host and the
 * incremental updates state.
 */

package org.telegram.messenger.shad;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

public final class ShadSession {

    public String accountId;          // local identifier, e.g. "acc_1"
    public String phoneNumber;        // international digits (e.g. 98912...), as sent to sendCode
    public String phoneCodeHash;
    public String auth;               // decrypted auth token (32 chars)
    public String decodeAuth;         // transformV6(auth), sent on the wire
    public String privateKey;         // RSA private key, PKCS#8 PEM
    public String publicKey;          // transformV6(base64(PEM SubjectPublicKeyInfo text)) — see ShadWireCrypto
    public String tmpSession;         // 32-char handshake session id (login only)
    public String keyHex;             // current AES key (hex); derived from tmp_session, then from auth
    public String ivHex;              // current IV (hex); empty = 16 zero bytes
    public String messengerHost;      // last healthy API host
    public String userGuid;
    public String passKeyHint;        // two-step hint from server (non-sensitive, shown on login screen)
    public String deviceGuid;
    public String userAgent = "xA-Sh/" + ShadConfig.APP_VERSION;
    public int apiVersion = ShadConfig.API_VERSION;
    public String appVersion = ShadConfig.APP_VERSION;
    public long updatesState;         // getChatsUpdates incremental state
    public long loginTime;
    public boolean authenticated;

    private static final String PREFS = "xart_sh_sessions";

    public ShadSession() {
    }

    @NonNull
    public static ShadSession create(@NonNull String accountId) {
        ShadSession s = new ShadSession();
        s.accountId = accountId;
        return s;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("account_id", accountId);
            o.put("phone_number", phoneNumber);
            o.put("phone_code_hash", phoneCodeHash);
            o.put("auth", auth);
            o.put("decode_auth", decodeAuth);
            o.put("private_key", privateKey);
            o.put("public_key", publicKey);
            o.put("tmp_session", tmpSession);
            o.put("key_hex", keyHex);
            o.put("iv_hex", ivHex);
            o.put("messenger_host", messengerHost);
            o.put("user_guid", userGuid);
            o.put("pass_key_hint", passKeyHint);
            o.put("device_guid", deviceGuid);
            o.put("user_agent", userAgent);
            o.put("api_version", apiVersion);
            o.put("app_version", appVersion);
            o.put("updates_state", updatesState);
            o.put("login_time", loginTime);
            o.put("authenticated", authenticated);
        } catch (JSONException ignore) {
        }
        return o;
    }

    public static ShadSession fromJson(@NonNull JSONObject o) {
        ShadSession s = new ShadSession();
        s.accountId = o.optString("account_id");
        s.phoneNumber = o.optString("phone_number");
        s.phoneCodeHash = o.optString("phone_code_hash");
        s.auth = o.optString("auth");
        s.decodeAuth = o.optString("decode_auth");
        s.privateKey = o.optString("private_key");
        s.publicKey = o.optString("public_key");
        s.tmpSession = o.optString("tmp_session");
        s.keyHex = o.optString("key_hex");
        s.ivHex = o.optString("iv_hex");
        s.messengerHost = o.optString("messenger_host");
        s.userGuid = o.optString("user_guid");
        s.passKeyHint = o.optString("pass_key_hint");
        s.deviceGuid = o.optString("device_guid");
        s.userAgent = o.optString("user_agent", s.userAgent);
        s.apiVersion = o.optInt("api_version", ShadConfig.API_VERSION);
        s.appVersion = o.optString("app_version", ShadConfig.APP_VERSION);
        s.updatesState = o.optLong("updates_state", 0);
        s.loginTime = o.optLong("login_time", 0);
        s.authenticated = o.optBoolean("authenticated", false);
        return s;
    }

    /** Persist this session encrypted under its account id. */
    public void save(@NonNull Context context) throws Exception {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String encrypted = ShadCrypto.encrypt(toJson().toString());
        prefs.edit().putString("session_" + accountId, encrypted).apply();
    }

    @Nullable
    public static ShadSession load(@NonNull Context context, @NonNull String accountId) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String encrypted = prefs.getString("session_" + accountId, null);
            if (encrypted == null) {
                return null;
            }
            String json = ShadCrypto.decrypt(encrypted);
            return fromJson(new JSONObject(json));
        } catch (Exception e) {
            return null;
        }
    }

    public static void delete(@NonNull Context context, @NonNull String accountId) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("session_" + accountId).apply();
    }
}
