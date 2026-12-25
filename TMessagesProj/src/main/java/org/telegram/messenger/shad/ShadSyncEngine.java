/*
 * xArt Sh — multi-account synchronization engine.
 *
 * Design constraints honoured here:
 *  - One shared, bounded executor (2 threads) for ALL accounts; never one
 *    permanent loop per account.
 *  - At most one in-flight sync per account.
 *  - Per-account failure backoff (5s doubling, capped at 2 min); one
 *    account failing never blocks or cancels the others.
 *  - Incremental work: conversation headers are refreshed from getChats,
 *    and message history is fetched only for chats whose last message
 *    changed or that report unread messages.
 *
 * Part of xArt Sh, derived from the Telegram Android source (GPL v2+, LICENSE).
 */
package org.telegram.messenger.shad;

import org.json.JSONObject;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Background synchronization for every connected Shad account. */
public final class ShadSyncEngine {

    public static final long DEFAULT_POLL_INTERVAL_MS = 30000L;
    private static final int MAX_RECENT_MESSAGES_PER_CHAT = 25;
    private static final long MAX_BACKOFF_MS = 120000L;

    private static volatile ShadSyncEngine instance;

    public static ShadSyncEngine getInstance() {
        if (instance == null) {
            synchronized (ShadSyncEngine.class) {
                if (instance == null) {
                    instance = new ShadSyncEngine();
                }
            }
        }
        return instance;
    }

    private final ScheduledExecutorService executor =
            Executors.newScheduledThreadPool(2, runnable -> {
                Thread thread = new Thread(runnable, "xart-sh-sync");
                thread.setDaemon(true);
                return thread;
            });
    private final Map<String, ScheduledFuture<?>> futures = new ConcurrentHashMap<>();
    private final Map<String, AtomicBoolean> inFlight = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> failures = new ConcurrentHashMap<>();
    private volatile long pollIntervalMs = DEFAULT_POLL_INTERVAL_MS;

    private ShadSyncEngine() {
    }

    public void setPollIntervalMs(long pollIntervalMs) {
        this.pollIntervalMs = Math.max(5000L, pollIntervalMs);
    }

    public void startAccount(String localAccountId) {
        if (localAccountId == null) {
            return;
        }
        inFlight.putIfAbsent(localAccountId, new AtomicBoolean(false));
        failures.putIfAbsent(localAccountId, new AtomicInteger(0));
        schedule(localAccountId, 0L);
    }

    public void startAllAccounts() {
        ShadAccountRegistry registry = ShadAccountRegistry.getInstance();
        for (ShadModels.ShadAccount account : registry.getAccounts()) {
            startAccount(account.localId);
        }
    }

    public void stopAccount(String localAccountId) {
        ScheduledFuture<?> future = futures.remove(localAccountId);
        if (future != null) {
            future.cancel(false);
        }
        inFlight.remove(localAccountId);
        failures.remove(localAccountId);
    }

    private void schedule(String localAccountId, long delayMs) {
        ShadAccountRegistry.AccountRuntime runtime =
                ShadAccountRegistry.getInstance().getRuntime(localAccountId);
        if (runtime == null) {
            stopAccount(localAccountId);
            return;
        }
        ScheduledFuture<?> future = executor.schedule(() -> {
            AtomicBoolean running = inFlight.get(localAccountId);
            if (running == null || !running.compareAndSet(false, true)) {
                schedule(localAccountId, pollIntervalMs);
                return;
            }
            long nextDelay = pollIntervalMs;
            try {
                syncAccountOnce(runtime);
                AtomicInteger fail = failures.get(localAccountId);
                if (fail != null) {
                    fail.set(0);
                }
            } catch (Exception e) {
                ShadAccountRegistry.getInstance().updateConnectionState(
                        localAccountId, connectionStateFor(e));
                AtomicInteger fail = failures.get(localAccountId);
                int level = fail == null ? 0 : fail.incrementAndGet();
                nextDelay = Math.min(MAX_BACKOFF_MS, 5000L * (1L << Math.min(level, 5)));
            } finally {
                running.set(false);
            }
            if (ShadAccountRegistry.getInstance().getRuntime(localAccountId) != null) {
                schedule(localAccountId, nextDelay);
            }
        }, delayMs, TimeUnit.MILLISECONDS);
        futures.put(localAccountId, future);
    }

    private static ShadModels.ConnectionState connectionStateFor(Exception e) {
        if (e instanceof ShadApiClient.ShadApiException) {
            String det = ((ShadApiClient.ShadApiException) e).statusDet;
            if (det != null && (det.contains("INVALID_ACCESS")
                    || det.contains("NOT_REGISTERED") || det.contains("UNAUTHORIZED")
                    || det.contains("INVALID_AUTH"))) {
                return ShadModels.ConnectionState.SESSION_EXPIRED;
            }
        }
        return ShadModels.ConnectionState.ERROR;
    }

    /** One synchronization pass for a single account. Throws on failure. */
    public void syncAccountOnce(ShadAccountRegistry.AccountRuntime runtime) throws Exception {
        ShadAccountRegistry registry = ShadAccountRegistry.getInstance();
        ShadDatabase db = registry.getDatabase();
        if (db == null) {
            return;
        }
        String accountId = runtime.account.localId;

        List<JSONObject> chats = runtime.client.getAllChats();
        List<ShadModels.ShadConversation> changedConvs = new java.util.ArrayList<>();
        for (JSONObject chatJson : chats) {
            ShadModels.ShadConversation conv = parseConversation(accountId, chatJson);
            if (conv == null || conv.shadChatId == null || conv.shadChatId.isEmpty()) {
                continue;
            }
            ShadModels.ShadConversation existing = db.getConversation(accountId, conv.shadChatId);
            boolean changed = existing == null
                    || !equalsNullable(existing.lastShadMessageId, conv.lastShadMessageId)
                    || conv.unreadCount > 0;
            db.upsertConversation(conv);
            if (changed) {
                List<JSONObject> messages = runtime.client.getRecentMessages(
                        conv.shadChatId, MAX_RECENT_MESSAGES_PER_CHAT);
                ShadModels.ShadMessage newest = null;
                for (JSONObject messageJson : messages) {
                    ShadModels.ShadMessage msg = parseMessage(
                            accountId, conv.shadChatId, messageJson, runtime.client.getGuid());
                    if (msg != null && msg.shadMessageId != null) {
                        db.insertMessageIfAbsent(msg);
                        if (newest == null) {
                            newest = msg;
                        }
                    }
                }
                if (newest != null && (conv.lastMessageText == null || conv.lastMessageText.isEmpty())) {
                    conv.lastMessageText = newest.text;
                    conv.lastShadMessageId = newest.shadMessageId;
                    conv.lastMessageTime = newest.timestamp;
                    db.upsertConversation(conv);
                }
                changedConvs.add(conv);
            }
        }

        long nowSeconds = System.currentTimeMillis() / 1000L;
        db.setMeta("sync_cursor_" + accountId, String.valueOf(nowSeconds));
        registry.markSynced(accountId);
        registry.updateConnectionState(accountId, ShadModels.ConnectionState.CONNECTED);
        // Push freshly synced data into the preserved Telegram UI layer.
        ShadUiBridge.onAccountSynced(accountId, changedConvs);
        UnifiedInboxController.getInstance().notifyChanged();
    }

    // ---------- defensive JSON parsing (tolerates nested abs_chat shapes) ----------

    public static ShadModels.ShadConversation parseConversation(String localAccountId, JSONObject chat) {
        if (chat == null) {
            return null;
        }
        ShadModels.ShadConversation conv = new ShadModels.ShadConversation();
        conv.localAccountId = localAccountId;
        conv.shadChatId = firstStringDeep(chat, "object_guid", "chat_guid", "guid");
        if (conv.shadChatId == null) {
            return null;
        }
        JSONObject abs = chat.optJSONObject("abs_chat");
        JSONObject source = abs != null ? abs : chat;

        conv.chatType = firstString(source, "type", "chat_type");
        if (conv.chatType == null && abs == null) {
            conv.chatType = firstString(chat, "type");
        }
        String title = firstString(source, "title", "name", "chat_title");
        if (title == null) {
            String first = firstString(source, "first_name");
            String last = firstString(source, "last_name");
            if (first != null || last != null) {
                title = ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
            }
        }
        if (title == null) {
            title = firstString(chat, "title", "name");
        }
        conv.title = title;
        conv.username = firstString(source, "username");
        if (conv.username == null) {
            conv.username = firstString(chat, "username");
        }
        Object avatar = source.has("avatar") ? source.opt("avatar") : chat.opt("avatar");
        if (avatar instanceof String) {
            conv.avatarUrl = (String) avatar;
        }

        JSONObject lastMessage = chat.optJSONObject("last_message");
        if (lastMessage != null) {
            conv.lastShadMessageId = lastMessage.optString("message_id", null);
            String text = lastMessage.optString("text", null);
            conv.lastMessageText = text;
            conv.lastMessageTime = lastMessage.optLong("time", 0L);
            if (conv.lastMessageTime == 0L) {
                conv.lastMessageTime = lastMessage.optLong("timestamp", 0L);
            }
        }
        if (conv.lastShadMessageId == null) {
            conv.lastShadMessageId = firstStringDeep(chat, "last_message_id", "last_message_shad_id");
        }
        conv.unreadCount = chat.optInt("unread_count", 0);
        if (conv.unreadCount == 0 && abs != null) {
            conv.unreadCount = abs.optInt("unread_count", 0);
        }
        if (firstStringDeep(chat, "pinned") != null || chat.optBoolean("pinned", false)) {
            conv.pinned = true;
        }
        if (chat.optBoolean("muted", false)) {
            conv.muted = true;
        }
        return conv;
    }

    public static ShadModels.ShadMessage parseMessage(String localAccountId, String shadChatId,
                                                      JSONObject msg, String selfGuid) {
        if (msg == null) {
            return null;
        }
        ShadModels.ShadMessage out = new ShadModels.ShadMessage();
        out.localAccountId = localAccountId;
        out.shadChatId = shadChatId;
        out.shadMessageId = msg.optString("message_id", null);
        out.text = msg.optString("text", null);

        Object sender = msg.opt("sender_id");
        if (sender instanceof String) {
            out.senderGuid = (String) sender;
        } else if (sender instanceof JSONObject) {
            JSONObject senderObj = (JSONObject) sender;
            out.senderGuid = firstString(senderObj, "author_guid", "sender_guid", "guid");
        }
        if (out.senderGuid == null) {
            out.senderGuid = firstString(msg, "author_guid", "sender_guid");
        }

        out.timestamp = msg.optLong("time", 0L);
        if (out.timestamp == 0L) {
            out.timestamp = msg.optLong("timestamp", 0L);
        }
        out.replyToMessageId = msg.optString("reply_to_message_id", null);

        JSONObject fileInline = msg.optJSONObject("file_inline");
        if (fileInline != null) {
            out.mediaJson = fileInline.toString();
            String fileType = firstString(fileInline, "type");
            out.type = fileType != null ? fileType : "file";
        } else {
            out.type = firstString(msg, "type");
            if (out.type == null) {
                out.type = "text";
            }
        }
        out.edited = msg.optBoolean("is_edited", msg.optBoolean("edited", false));

        if (selfGuid != null && out.senderGuid != null) {
            out.deliveryState = selfGuid.equals(out.senderGuid)
                    ? ShadModels.DeliveryState.SENT
                    : ShadModels.DeliveryState.DELIVERED;
        } else {
            out.deliveryState = ShadModels.DeliveryState.UNKNOWN;
        }
        JSONObject reactions = msg.optJSONObject("reactions");
        if (reactions != null) {
            out.reactionsJson = reactions.toString();
        }
        return out;
    }

    private static boolean equalsNullable(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static String firstString(JSONObject obj, String... keys) {
        if (obj == null) {
            return null;
        }
        for (String key : keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                String value = obj.optString(key, null);
                if (value != null && !value.isEmpty()) {
                    return value;
                }
            }
        }
        return null;
    }

    private static String firstStringDeep(JSONObject obj, String... keys) {
        String direct = firstString(obj, keys);
        if (direct != null) {
            return direct;
        }
        java.util.Iterator<String> names = obj.keys();
        while (names.hasNext()) {
            Object value = obj.opt(names.next());
            if (value instanceof JSONObject) {
                String nested = firstStringDeep((JSONObject) value, keys);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
