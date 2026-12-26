/*
 * xA Sh — unlimited multi-account manager.
 *
 * There is NO hardcoded account limit. Every Shad account has an independent,
 * encrypted session and runs its own synchronization loop. The only practical limits
 * are device resources, storage and the Shad service's own restrictions.
 *
 * The active account is just a pointer; UI operations always carry the target
 * account so a reply is never sent from the wrong session.
 */

package org.telegram.messenger.shad;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ShadAccountManager {

    private static final String PREFS = "xart_sh_accounts";
    private static final String KEY_ORDER = "account_order";

    private static ShadAccountManager instance;
    private final Context appContext;
    private final Map<String, ShadAccount> accounts = new LinkedHashMap<>();
    private String activeAccountId;

    private ShadAccountManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        load();
    }

    public static synchronized ShadAccountManager getInstance(@NonNull Context context) {
        if (instance == null) {
            instance = new ShadAccountManager(context);
        }
        return instance;
    }

    private void load() {
        SharedPreferences prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String order = prefs.getString(KEY_ORDER, "");
        if (order.isEmpty()) {
            return;
        }
        for (String id : order.split(",")) {
            if (id.isEmpty()) {
                continue;
            }
            ShadSession s = ShadSession.load(appContext, id);
            if (s != null) {
                accounts.put(id, new ShadAccount(s));
            }
        }
        activeAccountId = prefs.getString("active", accounts.isEmpty() ? null : firstId());
    }

    private void persistOrder() {
        SharedPreferences prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_ORDER, String.join(",", accounts.keySet())).apply();
        if (activeAccountId != null) {
            prefs.edit().putString("active", activeAccountId).apply();
        }
    }

    @NonNull
    private String firstId() {
        return accounts.isEmpty() ? "" : accounts.keySet().iterator().next();
    }

    /** Register a freshly authenticated session; generates a new local id if needed. */
    public synchronized ShadAccount addAccount(@NonNull ShadSession session) throws Exception {
        if (session.accountId == null || session.accountId.isEmpty()) {
            session.accountId = "acc_" + (accounts.size() + 1) + "_" + System.currentTimeMillis();
        }
        session.save(appContext);
        ShadAccount acc = new ShadAccount(session);
        acc.status = ShadAccount.Status.CONNECTED;
        accounts.put(session.accountId, acc);
        if (activeAccountId == null) {
            activeAccountId = session.accountId;
        }
        persistOrder();
        return acc;
    }

    public synchronized void removeAccount(@NonNull String accountId) {
        accounts.remove(accountId);
        ShadSession.delete(appContext, accountId);
        if (accountId.equals(activeAccountId)) {
            activeAccountId = accounts.isEmpty() ? null : firstId();
        }
        persistOrder();
    }

    public synchronized void setActive(@NonNull String accountId) {
        if (accounts.containsKey(accountId)) {
            activeAccountId = accountId;
            persistOrder();
        }
    }

    @Nullable
    public ShadAccount getActive() {
        return activeAccountId == null ? null : accounts.get(activeAccountId);
    }

    @NonNull
    public ShadAccount requireActive() throws IllegalStateException {
        ShadAccount a = getActive();
        if (a == null) {
            throw new IllegalStateException("No active Shad account");
        }
        return a;
    }

    @Nullable
    public ShadAccount get(@NonNull String accountId) {
        return accounts.get(accountId);
    }

    @NonNull
    public List<ShadAccount> getAll() {
        return new ArrayList<>(accounts.values());
    }

    public int size() {
        return accounts.size();
    }

    public boolean isEmpty() {
        return accounts.isEmpty();
    }
}
