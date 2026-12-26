/*
 * xA Sh — saved two-step verification credentials.
 *
 * The operator may save multiple two-step passwords for accounts they own or are
 * authorized to manage. Each is stored ENCRYPTED via {@link org.telegram.messenger.shad.ShadCrypto}.
 * Passwords are NEVER stored in plaintext and are NEVER silently applied to an unrelated
 * account. When a login hits a two-step prompt, the app may OFFER the matching saved
 * credential for the operator to choose; applying it requires explicit user action.
 */

package org.telegram.messenger.xart;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.shad.ShadCrypto;

import java.util.ArrayList;
import java.util.List;

public final class TwoFactorVault {

    public static final class Credential {
        public String id;
        public String label;
        public String accountHint;      // phone/account this credential is for; empty = any
        public String passwordEnc;      // encrypted, never plaintext

        public String decryptPassword() throws Exception {
            return ShadCrypto.decrypt(passwordEnc);
        }
    }

    private static final String PREFS = "xart_2fa_vault";

    private final SharedPreferences prefs;

    public TwoFactorVault(@NonNull Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @NonNull
    public List<Credential> listAll() {
        List<Credential> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("creds", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                out.add(fromJson(arr.getJSONObject(i)));
            }
        } catch (Exception ignore) {
        }
        return out;
    }

    /** Credentials that may apply to this account (exact hint match, or no hint). */
    @NonNull
    public List<Credential> getForAccount(@Nullable String accountId) {
        List<Credential> out = new ArrayList<>();
        for (Credential c : listAll()) {
            if (c.accountHint == null || c.accountHint.isEmpty() || c.accountHint.equals(accountId)) {
                out.add(c);
            }
        }
        return out;
    }

    public void add(@NonNull String label, @Nullable String accountHint, @NonNull String password) throws Exception {
        List<Credential> list = listAll();
        Credential c = new Credential();
        c.id = "2fa_" + System.currentTimeMillis();
        c.label = label;
        c.accountHint = accountHint;
        c.passwordEnc = ShadCrypto.encrypt(password);
        list.add(c);
        save(list);
    }

    public void update(@NonNull Credential c) throws Exception {
        List<Credential> list = listAll();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(c.id)) {
                list.set(i, c);
                break;
            }
        }
        save(list);
    }

    public void delete(@NonNull String id) {
        List<Credential> list = listAll();
        list.removeIf(c -> c.id.equals(id));
        save(list);
    }

    private void save(@NonNull List<Credential> list) {
        JSONArray arr = new JSONArray();
        for (Credential c : list) {
            arr.put(toJson(c));
        }
        prefs.edit().putString("creds", arr.toString()).apply();
    }

    private static JSONObject toJson(Credential c) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", c.id);
            o.put("label", c.label);
            o.put("accountHint", c.accountHint);
            o.put("passwordEnc", c.passwordEnc);
        } catch (Exception ignore) {
        }
        return o;
    }

    private static Credential fromJson(JSONObject o) {
        Credential c = new Credential();
        c.id = o.optString("id");
        c.label = o.optString("label");
        c.accountHint = o.optString("accountHint");
        c.passwordEnc = o.optString("passwordEnc");
        return c;
    }
}
