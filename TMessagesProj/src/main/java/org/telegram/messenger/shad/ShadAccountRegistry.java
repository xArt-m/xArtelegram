/*
 * xArt Sh — dynamic Shad account registry.
 *
 * There is intentionally NO fixed account cap and no fixed-size array here:
 * accounts live in a LinkedHashMap keyed by a random local id, are restored
 * from the local database + encrypted session store, and each owns an
 * independent ShadApiClient. Removing or failing one account never touches
 * the others. (The legacy Telegram UserConfig/AccountInstance arrays are a
 * separate, Telegram-layer concern documented in SHAD_MIGRATION_FA.md; the
 * Shad backend never depends on them.)
 *
 * Part of xArt Sh, derived from the Telegram Android source (GPL v2+, LICENSE).
 */
package org.telegram.messenger.shad;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Dynamic registry of connected Shad accounts and their API clients. */
public final class ShadAccountRegistry {

    /** One connected account plus its dedicated API client. */
    public static final class AccountRuntime {
        public final ShadModels.ShadAccount account;
        public final ShadApiClient client;

        public AccountRuntime(ShadModels.ShadAccount account, ShadApiClient client) {
            this.account = account;
            this.client = client;
        }
    }

    private static volatile ShadAccountRegistry instance;

    public static ShadAccountRegistry getInstance() {
        if (instance == null) {
            synchronized (ShadAccountRegistry.class) {
                if (instance == null) {
                    instance = new ShadAccountRegistry();
                }
            }
        }
        return instance;
    }

    private final Map<String, AccountRuntime> runtimes = new LinkedHashMap<>();
    private ShadDatabase database;
    private SecureSessionStore sessionStore;
    private boolean initialized;

    private ShadAccountRegistry() {
    }

    public synchronized void init(Context context) {
        if (initialized) {
            return;
        }
        Context appContext = context.getApplicationContext();
        database = new ShadDatabase(appContext);
        sessionStore = new SecureSessionStore(appContext);
        restoreAccounts();
        initialized = true;
    }

    public ShadDatabase getDatabase() {
        return database;
    }

    public SecureSessionStore getSessionStore() {
        return sessionStore;
    }

    /** Restores every persisted account with a decryptable session. */
    public synchronized void restoreAccounts() {
        runtimes.clear();
        if (database == null || sessionStore == null) {
            return;
        }
        for (ShadModels.ShadAccount account : database.listAccounts()) {
            String sessionJson = sessionStore.getSession(account.localId);
            if (sessionJson == null) {
                account.connectionState = ShadModels.ConnectionState.SESSION_EXPIRED;
                database.upsertAccount(account);
                continue;
            }
            try {
                JSONObject session = new JSONObject(sessionJson);
                ShadApiClient client = new ShadApiClient();
                client.restoreSessionJson(session);
                if (account.shadGuid == null) {
                    account.shadGuid = client.getGuid();
                }
                runtimes.put(account.localId, new AccountRuntime(account, client));
            } catch (Exception e) {
                account.connectionState = ShadModels.ConnectionState.SESSION_EXPIRED;
                database.upsertAccount(account);
            }
        }
    }

    /**
     * Registers a freshly logged-in client as a new account.
     * The client must already hold auth + private key (and guid when known).
     */
    public synchronized ShadModels.ShadAccount addLoggedInAccount(ShadApiClient client) throws Exception {
        String guid = client.getGuid();
        if (guid == null || guid.isEmpty()) {
            JSONObject me = client.getMe();
            guid = me.optString("user_guid", null);
            if (guid == null || guid.isEmpty()) {
                guid = me.optString("guid", null);
            }
            if (guid == null || guid.isEmpty()) {
                throw new IllegalStateException("getMe response contains no user_guid");
            }
            client.setGuid(guid);
        }

        String localId = UUID.randomUUID().toString();
        ShadModels.ShadAccount account = new ShadModels.ShadAccount();
        account.localId = localId;
        account.shadGuid = guid;
        account.phoneNumber = client.getPhoneNumber();
        account.connectionState = ShadModels.ConnectionState.CONNECTED;
        account.lastSyncTime = System.currentTimeMillis() / 1000L;

        // Refresh display fields from the profile when available (non-fatal).
        try {
            JSONObject me = client.getMe();
            account.displayName = firstNonEmpty(
                    me.optString("first_name", null), me.optString("title", null),
                    me.optString("name", null));
            account.username = me.optString("username", null);
        } catch (Exception ignored) {
        }

        database.upsertAccount(account);
        sessionStore.putSession(localId, client.snapshotSessionJson().toString());
        runtimes.put(localId, new AccountRuntime(account, client));
        return account;
    }

    public synchronized void removeAccount(String localAccountId) {
        runtimes.remove(localAccountId);
        if (database != null) {
            database.deleteAccount(localAccountId);
        }
        if (sessionStore != null) {
            sessionStore.removeSession(localAccountId);
        }
    }

    public synchronized List<ShadModels.ShadAccount> getAccounts() {
        List<ShadModels.ShadAccount> out = new ArrayList<>();
        for (AccountRuntime runtime : runtimes.values()) {
            out.add(runtime.account);
        }
        return out;
    }

    public synchronized AccountRuntime getRuntime(String localAccountId) {
        return runtimes.get(localAccountId);
    }

    /** Returns the API client that owns a conversation (never a substitute). */
    public ShadApiClient clientForConversation(ShadModels.ConversationKey key) {
        AccountRuntime runtime = getRuntime(key.localAccountId);
        return runtime == null ? null : runtime.client;
    }

    public synchronized void updateConnectionState(String localAccountId,
                                                   ShadModels.ConnectionState state) {
        AccountRuntime runtime = runtimes.get(localAccountId);
        if (runtime == null) {
            return;
        }
        runtime.account.connectionState = state;
        if (database != null) {
            database.upsertAccount(runtime.account);
        }
    }

    public synchronized void markSynced(String localAccountId) {
        AccountRuntime runtime = runtimes.get(localAccountId);
        if (runtime == null) {
            return;
        }
        runtime.account.lastSyncTime = System.currentTimeMillis() / 1000L;
        if (database != null) {
            database.upsertAccount(runtime.account);
        }
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.isEmpty()) {
                return value;
            }
        }
        return null;
    }
}
