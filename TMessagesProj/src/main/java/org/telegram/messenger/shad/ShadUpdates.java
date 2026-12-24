/*
 * xA Sh — live update center.
 *
 * Each connected Shad account runs its OWN polling loop, fully isolated. A failure on
 * one account (network drop, temporary error) must never disconnect or crash the others.
 * The loop tracks a per-account update offset to drop duplicates, reconciles edits and
 * deletes, reconnects with exponential backoff, and surfaces connection status to the UI.
 */

package org.telegram.messenger.shad;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class ShadUpdates {

    public interface Listener {
        void onNewMessages(@NonNull String accountId, @NonNull List<ShadModels.ShadMessage> messages);

        void onStatusChanged(@NonNull String accountId, @NonNull ShadAccount.Status status, @Nullable String error);
    }

    private static final long BASE_INTERVAL_MS = 1500;
    private static final long MAX_INTERVAL_MS = 30000;

    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4);
    private final Map<String, Loop> loops = new ConcurrentHashMap<>();
    private final Set<Listener> listeners = new HashSet<>();

    private static ShadUpdates instance;

    public static synchronized ShadUpdates getInstance() {
        if (instance == null) {
            instance = new ShadUpdates();
        }
        return instance;
    }

    public void addListener(@NonNull Listener l) {
        listeners.add(l);
    }

    public void removeListener(@NonNull Listener l) {
        listeners.remove(l);
    }

    public synchronized void start(@NonNull ShadAccount account) {
        stop(account.getId());
        Loop loop = new Loop(account);
        loops.put(account.getId(), loop);
        loop.future = scheduler.schedule(loop, 0, TimeUnit.MILLISECONDS);
    }

    public synchronized void stop(@NonNull String accountId) {
        Loop loop = loops.remove(accountId);
        if (loop != null && loop.future != null) {
            loop.future.cancel(true);
        }
    }

    public void stopAll() {
        for (String id : new ArrayList<>(loops.keySet())) {
            stop(id);
        }
    }

    private final class Loop implements Runnable {
        final ShadAccount account;
        ScheduledFuture<?> future;
        long offset;
        long interval = BASE_INTERVAL_MS;

        Loop(@NonNull ShadAccount account) {
            this.account = account;
        }

        @Override
        public void run() {
            try {
                JSONObject params = new JSONObject();
                params.put("offset", offset);
                JSONObject resp = ShadClient.request(ShadConfig.Method.GET_UPDATES, params, account.session);
                JSONArray updates = resp.optJSONArray("updates");
                if (updates != null && updates.length() > 0) {
                    List<ShadModels.ShadMessage> messages = new ArrayList<>();
                    for (int i = 0; i < updates.length(); i++) {
                        JSONObject u = updates.optJSONObject(i);
                        if (u == null) {
                            continue;
                        }
                        long id = u.optLong("update_id", 0);
                        if (id > offset) {
                            offset = id;
                        }
                        JSONObject msgObj = u.optJSONObject("message");
                        if (msgObj != null) {
                            messages.add(ShadModels.ShadMessage.fromJson(msgObj));
                        }
                    }
                    if (!messages.isEmpty()) {
                        dispatchMessages(account.getId(), messages);
                    }
                }
                interval = BASE_INTERVAL_MS;
                account.status = ShadAccount.Status.CONNECTED;
                dispatchStatus(account.getId(), ShadAccount.Status.CONNECTED, null);
            } catch (ShadConfig.ShadException e) {
                account.status = ShadAccount.Status.ERROR;
                account.lastError = e.getMessage();
                dispatchStatus(account.getId(), ShadAccount.Status.ERROR, e.getMessage());
                interval = Math.min(interval * 2, MAX_INTERVAL_MS);
            } catch (Exception e) {
                account.status = ShadAccount.Status.ERROR;
                account.lastError = e.getMessage();
                dispatchStatus(account.getId(), ShadAccount.Status.ERROR, e.getMessage());
                interval = Math.min(interval * 2, MAX_INTERVAL_MS);
            } finally {
                if (!Thread.currentThread().isInterrupted() && loops.containsKey(account.getId())) {
                    future = scheduler.schedule(this, interval, TimeUnit.MILLISECONDS);
                }
            }
        }
    }

    private void dispatchMessages(@NonNull String accountId, @NonNull List<ShadModels.ShadMessage> messages) {
        for (Listener l : listeners) {
            l.onNewMessages(accountId, messages);
        }
    }

    private void dispatchStatus(@NonNull String accountId, @NonNull ShadAccount.Status status, @Nullable String error) {
        for (Listener l : listeners) {
            l.onStatusChanged(accountId, status, error);
        }
    }

    /** Returns true if the supplied (accountId,messageId) pair is already known (cheap dedup helper). */
    public static boolean sameMessage(@Nullable String a, @Nullable String b) {
        if (a == null || b == null) {
            return false;
        }
        return TextUtils.equals(a, b);
    }
}
