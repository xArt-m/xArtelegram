/*
 * xA Sh — live update center (getChatsUpdates polling).
 *
 * Each connected Shad account runs its OWN loop, fully isolated: one account
 * failing (network, server, auth) never affects the others. The loop keeps a
 * per-account incremental state, deduplicates (account, chat, message) triples
 * (edits keyed by text hash), suppresses the first-poll chat flood the way the
 * reference clients do, backs off exponentially on transient errors, and stops
 * permanently on INVALID_AUTH so the UI can ask for a fresh login instead of
 * hammering the service with a dead session.
 *
 * Response shape follows the reference dispatcher: data.{state, new_state,
 * message_updates[{action, state, object_guid, message}], chats[{...,
 * last_message, last_seen_peer_mid}]}.
 *
 * Recovery note: state-based polling is the recovery mechanism itself — after
 * a disconnect the next poll asks the server for everything since the last
 * state, so missed updates are fetched rather than depending on a push stream.
 */

package org.telegram.messenger.shad;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.FileLog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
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
    private static final int MAX_SEEN_KEYS = 10000;

    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4);
    private final Map<String, Loop> loops = new ConcurrentHashMap<>();
    private final Set<Listener> listeners = ConcurrentHashMap.newKeySet();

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
        if (account.session.updatesState > 0) {
            loop.state = account.session.updatesState;
        }
        loops.put(account.getId(), loop);
        loop.future = scheduler.schedule(loop, 0, TimeUnit.MILLISECONDS);
        // Live channel (Shad update WebSocket). It only nudges the poll below;
        // polling stays the source of truth for updates that are not pushed.
        try {
            org.telegram.messenger.shadservice.realtime.ShadRealtime.getInstance().attach(account);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public synchronized void stop(@NonNull String accountId) {
        Loop loop = loops.remove(accountId);
        if (loop != null) {
            loop.stopped = true;
            if (loop.future != null) {
                loop.future.cancel(true);
            }
        }
        try {
            org.telegram.messenger.shadservice.realtime.ShadRealtime.getInstance().detach(accountId);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    /**
     * Run the next state poll for this account immediately (used when the live
     * WebSocket pushes something). Throttling/dedup happens inside the loop, so
     * a burst of pushes still produces exactly one extra poll.
     */
    public void requestImmediatePoll(@NonNull String accountId) {
        Loop loop = loops.get(accountId);
        if (loop != null) {
            loop.nudge();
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
        volatile boolean stopped;
        long state;
        long interval = BASE_INTERVAL_MS;
        boolean firstPoll = true;
        ShadAccount.Status lastDispatchedStatus;
        final Set<String> seen = ConcurrentHashMap.newKeySet();
        // Guards against double-scheduling when a WebSocket push pulls the next
        // poll forward while the current poll is still running (that would
        // duplicate requests and multiply the loop on every push).
        final Object schedLock = new Object();
        final java.util.concurrent.atomic.AtomicBoolean running =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        boolean pendingImmediate;

        Loop(@NonNull ShadAccount account) {
            this.account = account;
        }

        /** Pull the next poll forward; keeps the loop's own guard/backoff intact. */
        void nudge() {
            if (stopped) {
                return;
            }
            synchronized (schedLock) {
                pendingImmediate = true;
                if (running.get()) {
                    // A poll is in flight: its finally-block will honour the flag
                    // and reschedule immediately. Scheduling here too would run
                    // two loops for the same account.
                    return;
                }
                try {
                    ScheduledFuture<?> pending = future;
                    if (pending != null) {
                        pending.cancel(false);
                    }
                    interval = Math.min(interval, BASE_INTERVAL_MS);
                    pendingImmediate = false;
                    future = scheduler.schedule(this, 0, TimeUnit.MILLISECONDS);
                } catch (Throwable ignore) {
                }
            }
        }

        private void dispatchStatus(@NonNull ShadAccount.Status status, @Nullable String error) {
            if (status == lastDispatchedStatus && error == null) {
                return;
            }
            lastDispatchedStatus = status;
            for (Listener l : listeners) {
                l.onStatusChanged(account.getId(), status, error);
            }
        }

        private boolean markSeen(@NonNull String key) {
            if (seen.size() > MAX_SEEN_KEYS) {
                seen.clear();
            }
            return seen.add(key);
        }

        @Override
        public void run() {
            if (stopped) {
                return;
            }
            if (!running.compareAndSet(false, true)) {
                // A second task for the same loop was already queued (nudge +
                // periodic reschedule racing): drop it instead of double-polling.
                return;
            }
            try {
                long nowSec = System.currentTimeMillis() / 1000;
                long requestState = state > 0 ? state : Math.max(0, nowSec - 150);
                JSONObject input = new JSONObject();
                input.put("state", requestState);
                JSONObject resp = ShadClient.request(ShadConfig.Method.GET_CHATS_UPDATES, input, account.session);
                JSONObject data = resp.optJSONObject("data");
                if (data == null) {
                    data = resp;
                }

                long newState = state;
                newState = Math.max(newState, data.optLong("state", 0));
                newState = Math.max(newState, data.optLong("new_state", 0));

                List<ShadModels.ShadMessage> fresh = new ArrayList<>();

                JSONArray updates = data.optJSONArray("message_updates");
                if (updates != null) {
                    for (int i = 0; i < updates.length(); i++) {
                        JSONObject item = updates.optJSONObject(i);
                        if (item == null) {
                            continue;
                        }
                        newState = Math.max(newState, item.optLong("state", 0));
                        String action = item.optString("action", item.optString("type", "New"));
                        JSONObject msgObj = item.optJSONObject("message");
                        JSONObject src = msgObj != null ? msgObj : item;
                        ShadModels.ShadMessage m = ShadModels.ShadMessage.fromJson(src);
                        if (TextUtils.isEmpty(m.messageId)) {
                            continue;
                        }
                        if (TextUtils.isEmpty(m.chatGuid)) {
                            m.chatGuid = item.optString("object_guid", "");
                        }
                        boolean isEdit = action.contains("Edit") || m.isEdited;
                        String key = m.chatGuid + "|" + m.messageId
                                + (isEdit ? "|e|" + Math.abs(m.text != null ? m.text.hashCode() : 0) : "");
                        if (!markSeen(key)) {
                            continue;
                        }
                        if (isEdit || action.contains("New") || action.contains("Add") || action.contains("Send")) {
                            fresh.add(m);
                        }
                    }
                }

                JSONArray chats = data.optJSONArray("chats");
                if (chats != null) {
                    for (int i = 0; i < chats.length(); i++) {
                        JSONObject chatObj = chats.optJSONObject(i);
                        if (chatObj == null) {
                            continue;
                        }
                        JSONObject lastMsg = chatObj.optJSONObject("last_message");
                        if (lastMsg == null) {
                            JSONObject chatMeta = chatObj.optJSONObject("chat");
                            if (chatMeta != null) {
                                lastMsg = chatMeta.optJSONObject("last_message");
                            }
                        }
                        if (lastMsg == null) {
                            continue;
                        }
                        ShadModels.ShadMessage m = ShadModels.ShadMessage.fromJson(lastMsg);
                        if (TextUtils.isEmpty(m.messageId)) {
                            continue;
                        }
                        if (TextUtils.isEmpty(m.chatGuid)) {
                            m.chatGuid = chatObj.optString("object_guid", "");
                        }
                        String key = m.chatGuid + "|" + m.messageId;
                        boolean isNew = markSeen(key);
                        // Reference clients suppress the initial chat-list flood:
                        // on the first poll, chats only seed the dedup set.
                        if (isNew && !firstPoll) {
                            fresh.add(m);
                        }
                    }
                }

                firstPoll = false;
                if (newState > state) {
                    state = newState;
                    account.session.updatesState = state;
                }
                if (!fresh.isEmpty()) {
                    for (Listener l : listeners) {
                        l.onNewMessages(account.getId(), fresh);
                    }
                }

                interval = BASE_INTERVAL_MS;
                account.status = ShadAccount.Status.CONNECTED;
                account.lastSyncTime = System.currentTimeMillis();
                dispatchStatus(ShadAccount.Status.CONNECTED, null);
            } catch (ShadConfig.ShadException e) {
                account.lastError = e.kind.name() + ": " + e.getMessage();
                if (e.isAuthExpired()) {
                    // Only a real auth failure is terminal: the UI must re-login
                    // THIS account and the other accounts keep running.
                    account.status = ShadAccount.Status.ERROR;
                    dispatchStatus(ShadAccount.Status.ERROR, e.getMessage());
                    stopped = true;
                    loops.remove(account.getId());
                    return;
                }
                // Transient (network/server) failure: the session is still valid,
                // so this is a RECONNECT, not an error state. Flapping the account
                // to ERROR used to make the UI show a dead connection and could
                // trigger needless re-login prompts.
                account.status = ShadAccount.Status.CONNECTING;
                dispatchStatus(ShadAccount.Status.CONNECTING, e.getMessage());
                interval = Math.min(interval * 2, MAX_INTERVAL_MS);
            } catch (Exception e) {
                // Same reasoning: a malformed/partial response is a temporary
                // condition for this poll round, never proof of a dead session.
                account.lastError = e.getMessage();
                account.status = ShadAccount.Status.CONNECTING;
                dispatchStatus(ShadAccount.Status.CONNECTING, e.getMessage());
                interval = Math.min(interval * 2, MAX_INTERVAL_MS);
            } finally {
                synchronized (schedLock) {
                    running.set(false);
                    if (!stopped && loops.containsKey(account.getId())) {
                        long delay = pendingImmediate ? 0 : interval;
                        pendingImmediate = false;
                        future = scheduler.schedule(this, delay, TimeUnit.MILLISECONDS);
                    }
                }
            }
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
