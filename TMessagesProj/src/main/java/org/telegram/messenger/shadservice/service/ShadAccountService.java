package org.telegram.messenger.shadservice.service;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.shadservice.auth.AuthRepository;
import org.telegram.messenger.shadservice.diag.ShadDiagnostics;
import org.telegram.messenger.shadservice.errors.ShadException;
import org.telegram.messenger.shadservice.model.AppAccount;
import org.telegram.messenger.shadservice.session.KeystoreSessionStore;
import org.telegram.messenger.shadservice.session.ShadSession;
import org.telegram.messenger.shadservice.session.SessionStore;
import org.telegram.messenger.shadservice.sync.AccountRuntime;
import org.telegram.messenger.shadservice.transport.ShadConnectionStateManager;
import org.telegram.messenger.shadservice.transport.ShadTransport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Registry of all connected Shad accounts and their runtimes.
 *
 * <p>Multi-account rules (condition 6): every account has its own
 * {@link AccountRuntime} (own serial executor, own session reference, own
 * health state). Registration/restore/removal of one account never touches
 * the others. Sessions are restored synchronously at init (local keystore
 * decrypts only — zero network), so {@link #hasAccounts()} is always exact
 * when the UI asks.</p>
 */
public final class ShadAccountService {

    private static ShadAccountService instance;

    private final SessionStore store;
    private final ShadTransport transport;
    private final ShadConnectionStateManager connectionState;
    private final Map<String, AppAccount> accounts = new LinkedHashMap<>();
    private final Map<String, AccountRuntime> runtimes = new LinkedHashMap<>();

    private ShadAccountService(@NonNull Context context) {
        ShadDiagnostics.init(context);
        this.store = new KeystoreSessionStore(context);
        this.connectionState = new ShadConnectionStateManager();
        this.transport = new ShadTransport(connectionState);
        restoreAllSync();
    }

    @NonNull
    public static synchronized ShadAccountService getInstance(@NonNull Context context) {
        if (instance == null) {
            instance = new ShadAccountService(context.getApplicationContext());
        }
        return instance;
    }

    /** Test/restart hook: drop the singleton (runtimes closed). */
    public static synchronized void resetForTests() {
        if (instance != null) {
            for (AccountRuntime r : instance.runtimes.values()) {
                r.close();
            }
            instance = null;
        }
    }

    private void restoreAllSync() {
        try {
            for (String accountId : store.accountIds()) {
                try {
                    ShadSession s = store.load(accountId);
                    if (s == null) {
                        continue;
                    }
                    AppAccount acc = new AppAccount(accountId, s.phoneNumber,
                            s.serverUserGuid, System.currentTimeMillis());
                    synchronized (accounts) {
                        accounts.put(accountId, acc);
                        runtimes.put(accountId, new AccountRuntime(accountId, s));
                    }
                } catch (Exception e) {
                    ShadDiagnostics.logError("account-restore-one", e);
                }
            }
            ShadDiagnostics.log("account-service", "restored accounts=" + accounts.size());
        } catch (Exception e) {
            ShadDiagnostics.logError("account-restore", e);
        }
    }

    @NonNull
    public ShadTransport transport() {
        return transport;
    }

    @NonNull
    public ShadConnectionStateManager connectionStateManager() {
        return connectionState;
    }

    /** Existing instance or null (never constructs — safe for hot paths). */
    @Nullable
    public static synchronized ShadAccountService peek() {
        return instance;
    }

    @NonNull
    public AuthRepository authRepository() {
        return new AuthRepository(transport);
    }

    public boolean hasAccounts() {
        synchronized (accounts) {
            return !accounts.isEmpty();
        }
    }

    @NonNull
    public List<AppAccount> accounts() {
        synchronized (accounts) {
            return new ArrayList<>(accounts.values());
        }
    }

    @Nullable
    public AccountRuntime runtimeFor(@NonNull String accountId) {
        synchronized (accounts) {
            return runtimes.get(accountId);
        }
    }

    /** Persist a freshly authenticated session and start its runtime. */
    @NonNull
    public AppAccount addAccount(@NonNull ShadSession session) throws ShadException {
        AppAccount acc = new AppAccount(session.phoneNumber);
        acc.serverUserGuid = session.serverUserGuid;
        store.save(acc.localId, session);
        synchronized (accounts) {
            accounts.put(acc.localId, acc);
            runtimes.put(acc.localId, new AccountRuntime(acc.localId, session));
        }
        ShadDiagnostics.log("account-service", "account added total=" + accounts.size());
        return acc;
    }

    /** Remove one account (stored session + runtime); others untouched. */
    public void removeAccount(@NonNull String accountId) {
        AccountRuntime rt;
        synchronized (accounts) {
            accounts.remove(accountId);
            rt = runtimes.remove(accountId);
        }
        store.delete(accountId);
        if (rt != null) {
            rt.close();
        }
        ShadDiagnostics.log("account-service", "account removed");
    }
}
