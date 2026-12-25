/*
 * xArt Sh — UI bridge between the real Shad backend and the preserved
 * Telegram Android UI (DialogsActivity / ChatActivity).
 *
 * How it works:
 *  - Shad accounts/conversations/messages live in ShadDatabase (account-scoped).
 *  - This bridge converts them into synthetic TLRPC.User/Chat/Dialog/Message
 *    objects with stable, locally-allocated peer/message ids and feeds them
 *    through the normal MessagesStorage/MessagesController ingestion paths
 *    (processLoadedMessages / putDialogs / updateInterfaceWithMessages), so
 *    the original UI renders them unchanged. No Telegram server is involved:
 *    every synthetic object is backed by a real Shad record, and every user
 *    action is routed back to ShadApiClient keyed by the owning account.
 *  - Peer ids come from a monotonic local range (1.7e9+) stored in the
 *    peers table; message ids are the per-conversation local_int_id values
 *    assigned by ShadDatabase. Real Shad server ids (strings) are only ever
 *    used in ShadApiClient calls.
 *
 * Part of xArt Sh, derived from the Telegram Android source (GPL v2+, LICENSE).
 */
package org.telegram.messenger.shad;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.text.TextUtils;
import androidx.collection.LongSparseArray;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.Timer;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.shad.ShadApiClient.ShadApiException;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Converts Shad data <-> Telegram UI objects and routes UI actions to Shad. */
public final class ShadUiBridge {

    public static final String EXTRA_OPEN_DIALOG = "xart_shad_open_dialog";
    private static final String NOTIF_CHANNEL = "xart_shad_messages";
    private static final long PEER_ID_BASE = 1700000000L;
    private static final int SEED_MESSAGES_PER_CHAT = 100;

    private static volatile Context appContext;
    private static volatile boolean ready;
    private static volatile int bridgeClassGuid;

    private static final ExecutorService executor = Executors.newFixedThreadPool(2, runnable -> {
        Thread t = new Thread(runnable, "xart-shad-bridge");
        t.setDaemon(true);
        return t;
    });

    private static final Map<String, ShadDatabase.PeerRecord> peersByKey = new ConcurrentHashMap<>();
    private static final Map<Long, ShadDatabase.PeerRecord> peersById = new ConcurrentHashMap<>();
    private static final Map<String, Integer> seededMaxByConv = new ConcurrentHashMap<>();
    private static final Map<String, Integer> notifyBaselineByConv = new ConcurrentHashMap<>();
    private static final Map<String, Long> lastOpenedAt = new ConcurrentHashMap<>();
    private static final Set<String> enrichAttempted = ConcurrentHashMap.newKeySet();
    private static final Set<String> downloadsInFlight = ConcurrentHashMap.newKeySet();
    private static final Set<String> pinnedKeys = ConcurrentHashMap.newKeySet();

    private ShadUiBridge() {
    }

    // ------------------------------------------------------------------ setup

    private static Context context() {
        if (appContext != null) {
            return appContext;
        }
        return ApplicationLoader.applicationContext;
    }

    private static ShadDatabase db() {
        ShadAccountRegistry registry = ShadAccountRegistry.getInstance();
        return registry == null ? null : registry.getDatabase();
    }

    private static MessagesController mc() {
        return MessagesController.getInstance(0);
    }

    private static MessagesStorage storage() {
        return MessagesStorage.getInstance(0);
    }

    /** Called from LaunchActivity.onCreate. Idempotent. */
    public static void ensureReady(Context context) {
        try {
            if (context != null) {
                appContext = context.getApplicationContext();
            }
            if (ready) {
                return;
            }
            ShadAccountRegistry registry = ShadAccountRegistry.getInstance();
            if (registry.getDatabase() == null && context() != null) {
                registry.init(context());
            }
            if (registry.getDatabase() == null) {
                return;
            }
            bridgeClassGuid = (int) (System.currentTimeMillis() & 0x7fffffff);
            for (ShadDatabase.PeerRecord peer : db().listAllPeers()) {
                cachePeer(peer);
            }
            ensureActivated();
            ready = true;
            executor.execute(ShadUiBridge::seedAllFromDb);
        } catch (Throwable t) {
            FileLog.e("xart shad bridge init failed", t);
        }
    }

    /** Called after a successful Shad login (account added at runtime). */
    public static void onAccountAdded(String localAccountId) {
        try {
            ensureActivated();
            executor.execute(() -> {
                ShadDatabase database = db();
                if (database == null) {
                    return;
                }
                for (int archive = 0; archive <= 2; archive++) {
                    for (ShadModels.ShadConversation conv : database.getUnifiedInbox(archive)) {
                        if (localAccountId.equals(conv.localAccountId)) {
                            seedConversation(conv, true);
                        }
                    }
                }
            });
        } catch (Throwable t) {
            FileLog.e("xart shad bridge onAccountAdded failed", t);
        }
    }

    /**
     * Makes slot-0 UserConfig report an activated client when at least one
     * Shad account exists, using a synthetic self user derived from the
     * first Shad account. This only satisfies UI gates; it never talks to
     * Telegram servers and carries no Telegram credentials.
     */
    /** True when at least one Shad account is registered. */
    public static boolean hasAccounts() {
        try {
            List<ShadModels.ShadAccount> accounts = ShadAccountRegistry.getInstance().getAccounts();
            return accounts != null && !accounts.isEmpty();
        } catch (Throwable t) {
            FileLog.e("xart shad bridge hasAccounts failed", t);
            return false;
        }
    }

    public static void ensureActivated() {
        try {
            List<ShadModels.ShadAccount> accounts = ShadAccountRegistry.getInstance().getAccounts();
            if (accounts == null || accounts.isEmpty()) {
                return;
            }
            UserConfig userConfig = UserConfig.getInstance(0);
            ShadModels.ShadAccount first = accounts.get(0);
            ShadDatabase.PeerRecord self = selfPeer(first);
            if (self == null) {
                return;
            }
            TLRPC.User current = userConfig.getCurrentUser();
            if (current != null && current.id == self.peerId) {
                return;
            }
            TLRPC.User user = toTlUser(self, true);
            userConfig.setCurrentUser(user);
            mc().putUser(user, false);
        } catch (Throwable t) {
            FileLog.e("xart shad bridge ensureActivated failed", t);
        }
    }

    // ------------------------------------------------------------- peer mapping

    private static String peerKey(String accountId, String guid) {
        return accountId + ":" + guid;
    }

    private static void cachePeer(ShadDatabase.PeerRecord peer) {
        if (peer == null || peer.shadGuid == null) {
            return;
        }
        peersByKey.put(peerKey(peer.localAccountId, peer.shadGuid), peer);
        peersById.put(peer.peerId, peer);
    }

    public static ShadDatabase.PeerRecord resolveByDialogId(long dialogId) {
        if (dialogId == 0) {
            return null;
        }
        long peerId = dialogId < 0 ? -dialogId : dialogId;
        ShadDatabase.PeerRecord cached = peersById.get(peerId);
        if (cached != null) {
            return cached;
        }
        ShadDatabase database = db();
        if (database == null) {
            return null;
        }
        ShadDatabase.PeerRecord peer = database.getPeerById(peerId);
        if (peer != null) {
            cachePeer(peer);
        }
        return peer;
    }

    public static boolean isShadDialog(long dialogId) {
        return resolveByDialogId(dialogId) != null;
    }

    public static long dialogIdFor(String localAccountId, String shadChatId, String chatType) {
        ShadDatabase database = db();
        if (database == null) {
            return 0;
        }
        ShadDatabase.PeerRecord peer = database.getPeerByGuid(localAccountId, shadChatId);
        if (peer == null) {
            return 0;
        }
        return isGroupLike(chatType) || isChannelLike(chatType) ? -peer.peerId : peer.peerId;
    }

    private static synchronized long allocatePeerId(ShadDatabase database) {
        long next = PEER_ID_BASE;
        try {
            String stored = database.getMeta("bridge_next_peer_id");
            if (stored != null) {
                next = Math.max(PEER_ID_BASE, Long.parseLong(stored));
            }
        } catch (Exception ignored) {
        }
        database.setMeta("bridge_next_peer_id", String.valueOf(next + 1));
        return next;
    }

    public static ShadDatabase.PeerRecord ensurePeer(String localAccountId, String shadGuid,
                                                     String firstName, String lastName,
                                                     String username, String phone) {
        if (localAccountId == null || shadGuid == null || shadGuid.isEmpty()) {
            return null;
        }
        ShadDatabase database = db();
        if (database == null) {
            return null;
        }
        String key = peerKey(localAccountId, shadGuid);
        ShadDatabase.PeerRecord peer = peersByKey.get(key);
        if (peer == null) {
            peer = database.getPeerByGuid(localAccountId, shadGuid);
            if (peer != null) {
                cachePeer(peer);
            }
        }
        if (peer == null) {
            peer = new ShadDatabase.PeerRecord();
            peer.localAccountId = localAccountId;
            peer.shadGuid = shadGuid;
            peer.peerId = allocatePeerId(database);
            peer.firstName = firstName;
            peer.lastName = lastName;
            peer.username = username;
            peer.phone = phone;
            database.upsertPeer(peer);
            cachePeer(peer);
            return peer;
        }
        boolean dirty = false;
        if (!TextUtils.isEmpty(firstName) && TextUtils.isEmpty(peer.firstName)) {
            peer.firstName = firstName;
            dirty = true;
        }
        if (!TextUtils.isEmpty(lastName) && TextUtils.isEmpty(peer.lastName)) {
            peer.lastName = lastName;
            dirty = true;
        }
        if (!TextUtils.isEmpty(username) && TextUtils.isEmpty(peer.username)) {
            peer.username = username;
            dirty = true;
        }
        if (!TextUtils.isEmpty(phone) && TextUtils.isEmpty(peer.phone)) {
            peer.phone = phone;
            dirty = true;
        }
        if (dirty) {
            database.upsertPeer(peer);
            cachePeer(peer);
        }
        return peer;
    }

    private static ShadDatabase.PeerRecord selfPeer(ShadModels.ShadAccount account) {
        if (account == null || account.shadGuid == null) {
            return null;
        }
        String first = account.displayName;
        String last = null;
        if (!TextUtils.isEmpty(first)) {
            int space = first.indexOf(' ');
            if (space > 0) {
                last = first.substring(space + 1);
                first = first.substring(0, space);
            }
        }
        return ensurePeer(account.localId, account.shadGuid, first, last,
                account.username, account.phoneNumber);
    }

    private static String selfGuid(String localAccountId) {
        ShadAccountRegistry.AccountRuntime runtime =
                ShadAccountRegistry.getInstance().getRuntime(localAccountId);
        if (runtime != null && runtime.client.getGuid() != null) {
            return runtime.client.getGuid();
        }
        ShadModels.ShadAccount account = null;
        for (ShadModels.ShadAccount candidate : ShadAccountRegistry.getInstance().getAccounts()) {
            if (localAccountId.equals(candidate.localId)) {
                account = candidate;
                break;
            }
        }
        return account != null ? account.shadGuid : null;
    }

    private static boolean isGroupLike(String chatType) {
        return chatType != null && chatType.toLowerCase().contains("group");
    }

    private static boolean isChannelLike(String chatType) {
        return chatType != null && chatType.toLowerCase().contains("channel");
    }

    private static ShadDatabase.PeerRecord conversationPeer(ShadModels.ShadConversation conv) {
        String first = null;
        String last = null;
        if (!TextUtils.isEmpty(conv.title)) {
            String title = conv.title.trim();
            int space = title.indexOf(' ');
            if (space > 0) {
                first = title.substring(0, space);
                last = title.substring(space + 1);
            } else {
                first = title;
            }
        }
        String username = conv.username;
        if (username != null && username.startsWith("@")) {
            username = username.substring(1);
        }
        return ensurePeer(conv.localAccountId, conv.shadChatId, first, last, username, null);
    }

    private static long dialogIdForRecord(ShadDatabase.PeerRecord peer, String chatType) {
        return isGroupLike(chatType) || isChannelLike(chatType) ? -peer.peerId : peer.peerId;
    }

    // ------------------------------------------------------------- TLRPC builders

    private static TLRPC.User toTlUser(ShadDatabase.PeerRecord peer, boolean self) {
        TLRPC.TL_user user = new TLRPC.TL_user();
        user.id = peer.peerId;
        user.first_name = peer.firstName != null ? peer.firstName : "";
        user.last_name = peer.lastName != null ? peer.lastName : "";
        user.username = peer.username;
        user.phone = peer.phone;
        user.self = self;
        user.contact = false;
        user.verified = false;
        user.premium = false;
        user.bot = false;
        user.deleted = false;
        user.photo = new TLRPC.TL_userProfilePhotoEmpty();
        user.status = new TLRPC.TL_userStatusEmpty();
        return user;
    }

    private static TLRPC.Chat toTlChat(ShadDatabase.PeerRecord peer, String chatType) {
        TLRPC.TL_chat chat = new TLRPC.TL_chat();
        chat.id = (int) peer.peerId;
        chat.title = !TextUtils.isEmpty(peer.firstName) ? peer.firstName : "";
        if (!TextUtils.isEmpty(peer.lastName)) {
            chat.title = (chat.title + " " + peer.lastName).trim();
        }
        chat.username = peer.username;
        chat.date = (int) (System.currentTimeMillis() / 1000L);
        chat.photo = new TLRPC.TL_chatPhotoEmpty();
        chat.verified = false;
        chat.broadcast = isChannelLike(chatType);
        chat.megagroup = isGroupLike(chatType);
        chat.participants_count = 0;
        return chat;
    }

    private static TLRPC.Peer peerForRecord(ShadDatabase.PeerRecord peer, String chatType) {
        if (isChannelLike(chatType)) {
            TLRPC.TL_peerChannel peerChannel = new TLRPC.TL_peerChannel();
            peerChannel.channel_id = (int) peer.peerId;
            return peerChannel;
        }
        if (isGroupLike(chatType)) {
            TLRPC.TL_peerChat peerChat = new TLRPC.TL_peerChat();
            peerChat.chat_id = (int) peer.peerId;
            return peerChat;
        }
        TLRPC.TL_peerUser peerUser = new TLRPC.TL_peerUser();
        peerUser.user_id = peer.peerId;
        return peerUser;
    }

    private static TLRPC.Peer userPeer(long userId) {
        TLRPC.TL_peerUser peerUser = new TLRPC.TL_peerUser();
        peerUser.user_id = userId;
        return peerUser;
    }

    private static int normTs(long ts) {
        if (ts > 100000000000L) {
            ts /= 1000L;
        }
        if (ts <= 0) {
            ts = System.currentTimeMillis() / 1000L;
        }
        return (int) ts;
    }

    // ------------------------------------------------------------- reactions

    private static JSONObject reactionMapJson(ShadDatabase database) {
        try {
            String raw = database.getMeta("bridge_reaction_map");
            if (raw != null) {
                return new JSONObject(raw);
            }
        } catch (Exception ignored) {
        }
        return new JSONObject();
    }

    private static synchronized void learnReaction(String reactionId, String emoji) {
        if (reactionId == null || emoji == null || emoji.isEmpty()) {
            return;
        }
        ShadDatabase database = db();
        if (database == null) {
            return;
        }
        try {
            JSONObject map = reactionMapJson(database);
            if (!emoji.equals(map.optString(reactionId, null))) {
                map.put(reactionId, emoji);
                database.setMeta("bridge_reaction_map", map.toString());
            }
        } catch (Exception ignored) {
        }
    }

    private static String emojiForReactionId(String reactionId) {
        ShadDatabase database = db();
        if (database == null || reactionId == null) {
            return null;
        }
        try {
            return reactionMapJson(database).optString(reactionId, null);
        } catch (Exception e) {
            return null;
        }
    }

    private static String reactionIdForEmoji(String emoji) {
        ShadDatabase database = db();
        if (database == null || emoji == null) {
            return null;
        }
        try {
            JSONObject map = reactionMapJson(database);
            Iterator<String> keys = map.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (emoji.equals(map.optString(key, null))) {
                    return key;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static final class ReactionEntry {
        String id;
        String emoji;
        int count = 1;
        boolean chosenBySelf;
    }

    private static List<ReactionEntry> parseReactionEntries(String reactionsJson, String selfGuid) {
        List<ReactionEntry> out = new ArrayList<>();
        if (reactionsJson == null) {
            return out;
        }
        try {
            Object root = new JSONObject(reactionsJson).opt("reactions");
            if (root == null) {
                root = new JSONObject(reactionsJson);
            }
            if (root instanceof JSONArray) {
                JSONArray arr = (JSONArray) root;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item != null) {
                        addReactionEntry(out, item, null, selfGuid);
                    }
                }
            } else if (root instanceof JSONObject) {
                JSONObject obj = (JSONObject) root;
                Iterator<String> keys = obj.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    Object value = obj.opt(key);
                    if (value instanceof JSONObject) {
                        addReactionEntry(out, (JSONObject) value, key, selfGuid);
                    } else if (value instanceof Number) {
                        ReactionEntry entry = new ReactionEntry();
                        entry.count = ((Number) value).intValue();
                        if (isNumericId(key)) {
                            entry.id = key;
                            entry.emoji = emojiForReactionId(key);
                        } else {
                            entry.emoji = key;
                            entry.id = reactionIdForEmoji(key);
                        }
                        if (entry.emoji != null) {
                            out.add(entry);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void addReactionEntry(List<ReactionEntry> out, JSONObject item,
                                         String mapKey, String selfGuid) {
        ReactionEntry entry = new ReactionEntry();
        entry.id = firstString(item, "reaction_id", "id");
        if (entry.id == null && mapKey != null && isNumericId(mapKey)) {
            entry.id = mapKey;
        }
        entry.emoji = firstString(item, "emoji_char", "emoji", "emoticon");
        if (entry.emoji == null && mapKey != null && !isNumericId(mapKey)) {
            entry.emoji = mapKey;
        }
        if (entry.emoji == null && entry.id != null) {
            entry.emoji = emojiForReactionId(entry.id);
        }
        entry.count = Math.max(1, item.optInt("count", 1));
        JSONArray reactors = item.optJSONArray("user_guids");
        if (reactors == null) {
            reactors = item.optJSONArray("reactors");
        }
        if (reactors != null && selfGuid != null) {
            for (int i = 0; i < reactors.length(); i++) {
                String guid = reactors.optString(i, null);
                if (selfGuid.equals(guid)) {
                    entry.chosenBySelf = true;
                    break;
                }
                JSONObject reactor = reactors.optJSONObject(i);
                if (reactor != null && selfGuid.equals(firstString(reactor, "guid", "author_guid", "sender_guid"))) {
                    entry.chosenBySelf = true;
                    break;
                }
            }
        }
        if (entry.emoji != null) {
            if (entry.id != null) {
                learnReaction(entry.id, entry.emoji);
            }
            out.add(entry);
        }
    }

    private static boolean isNumericId(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static TLRPC.TL_messageReactions toTlReactions(List<ReactionEntry> entries) {
        if (entries.isEmpty()) {
            return null;
        }
        TLRPC.TL_messageReactions reactions = new TLRPC.TL_messageReactions();
        reactions.can_see_list = true;
        int order = 0;
        for (ReactionEntry entry : entries) {
            if (entry.emoji == null) {
                continue;
            }
            TLRPC.TL_reactionEmoji reaction = new TLRPC.TL_reactionEmoji();
            reaction.emoticon = entry.emoji;
            TLRPC.TL_reactionCount count = new TLRPC.TL_reactionCount();
            count.reaction = reaction;
            count.count = Math.max(1, entry.count);
            count.chosen = entry.chosenBySelf;
            count.chosen_order = order++;
            reactions.results.add(count);
        }
        return reactions.results.isEmpty() ? null : reactions;
    }

    private static String ownReactionsKey(ShadModels.ShadMessage msg) {
        return "bridge_rx_self:" + msg.localAccountId + ":" + msg.shadChatId + ":" + msg.shadMessageId;
    }

    private static Set<String> loadOwnReactions(ShadModels.ShadMessage msg) {
        Set<String> out = new LinkedHashSet<>();
        ShadDatabase database = db();
        if (database == null) {
            return out;
        }
        try {
            String raw = database.getMeta(ownReactionsKey(msg));
            if (raw != null) {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    out.add(arr.optString(i));
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void saveOwnReactions(ShadModels.ShadMessage msg, Set<String> emojis) {
        ShadDatabase database = db();
        if (database == null) {
            return;
        }
        try {
            JSONArray arr = new JSONArray();
            for (String emoji : emojis) {
                arr.put(emoji);
            }
            database.setMeta(ownReactionsKey(msg), arr.toString());
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------- media

    private static File mediaCacheFile(String localAccountId, String fileToken, String fileName) {
        Context context = context();
        String dirName = "shad_media";
        String safeAccount = localAccountId == null ? "acc"
                : localAccountId.replaceAll("[^A-Za-z0-9_-]", "_");
        String safeName = fileName == null ? "file" : fileName.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safeName.isEmpty()) {
            safeName = "file";
        }
        File dir = context != null
                ? new File(context.getCacheDir(), dirName + "/" + safeAccount)
                : new File(dirName + "/" + safeAccount);
        return new File(dir, fileToken + "_" + safeName);
    }

    private static String mimeForFile(File file) {
        String name = file.getName().toLowerCase();
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) return "image/jpeg";
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".gif")) return "image/gif";
        if (name.endsWith(".webp")) return "image/webp";
        if (name.endsWith(".mp4")) return "video/mp4";
        if (name.endsWith(".3gp")) return "video/3gp";
        if (name.endsWith(".mp3")) return "audio/mpeg";
        if (name.endsWith(".ogg")) return "audio/ogg";
        if (name.endsWith(".m4a")) return "audio/mp4";
        if (name.endsWith(".opus")) return "audio/opus";
        if (name.endsWith(".pdf")) return "application/pdf";
        if (name.endsWith(".zip")) return "application/zip";
        return "application/octet-stream";
    }

    private static JSONObject parseMediaJson(String mediaJson) {
        if (mediaJson == null) {
            return null;
        }
        try {
            return new JSONObject(mediaJson);
        } catch (Exception e) {
            return null;
        }
    }

    private static TLRPC.TL_messageMediaDocument toTlMedia(ShadModels.ShadMessage msg,
                                                           ShadAccountRegistry.AccountRuntime runtime,
                                                           boolean allowDownload) {
        JSONObject media = parseMediaJson(msg.mediaJson);
        if (media == null) {
            return null;
        }
        String fileToken = firstString(media, "file_id", "id");
        if (fileToken == null) {
            fileToken = String.valueOf(Math.abs(msg.mediaJson.hashCode()));
        }
        String fileName = firstString(media, "file_name", "name");
        String mime = firstString(media, "mime", "mime_type");
        long size = media.optLong("size", 0L);
        if (fileName == null) {
            fileName = "file_" + fileToken;
        }
        File dest = mediaCacheFile(msg.localAccountId, fileToken, fileName);
        if (allowDownload && !dest.exists()) {
            enqueueDownload(msg, media, dest, runtime);
        }
        TLRPC.TL_document document = new TLRPC.TL_document();
        long numericId = 0;
        try {
            numericId = Long.parseLong(fileToken);
        } catch (Exception ignored) {
            numericId = Math.abs(fileToken.hashCode()) & 0x7fffffffffffffffL;
        }
        document.id = numericId;
        document.access_hash = 0;
        document.file_name = fileName;
        document.mime_type = mime != null ? mime : "application/octet-stream";
        document.size = size;
        document.date = normTs(msg.timestamp);
        document.dc_id = (int) media.optLong("dc_id", 0L);

        TLRPC.TL_documentAttributeFilename nameAttr = new TLRPC.TL_documentAttributeFilename();
        nameAttr.file_name = fileName;
        document.attributes.add(nameAttr);

        String type = msg.type != null ? msg.type.toLowerCase() : "";
        int width = media.optInt("width", 0);
        int height = media.optInt("height", 0);
        long duration = media.optLong("duration", media.optLong("time", 0L));
        boolean isImage = (mime != null && mime.startsWith("image/"))
                || type.contains("image") || type.contains("photo");
        boolean isVideo = (mime != null && mime.startsWith("video/")) || type.contains("video");
        boolean isAudio = (mime != null && mime.startsWith("audio/"))
                || type.contains("audio") || type.contains("voice") || type.contains("music");
        if (isImage && width > 0 && height > 0) {
            TLRPC.TL_documentAttributeImageSize attr = new TLRPC.TL_documentAttributeImageSize();
            attr.w = width;
            attr.h = height;
            document.attributes.add(attr);
        } else if (isVideo) {
            TLRPC.TL_documentAttributeVideo attr = new TLRPC.TL_documentAttributeVideo();
            attr.duration = duration;
            attr.w = width;
            attr.h = height;
            attr.supports_streaming = true;
            document.attributes.add(attr);
        } else if (isAudio) {
            TLRPC.TL_documentAttributeAudio attr = new TLRPC.TL_documentAttributeAudio();
            attr.duration = (int) duration;
            attr.voice = type.contains("voice");
            document.attributes.add(attr);
        } else if (width > 0 && height > 0) {
            TLRPC.TL_documentAttributeImageSize attr = new TLRPC.TL_documentAttributeImageSize();
            attr.w = width;
            attr.h = height;
            document.attributes.add(attr);
        }

        TLRPC.TL_messageMediaDocument mediaDocument = new TLRPC.TL_messageMediaDocument();
        mediaDocument.document = document;
        return mediaDocument;
    }

    private static void enqueueDownload(ShadModels.ShadMessage msg, JSONObject media, File dest,
                                        ShadAccountRegistry.AccountRuntime runtime) {
        if (runtime == null) {
            return;
        }
        String fileId = firstString(media, "file_id", "id");
        String accessHash = firstString(media, "access_hash_rec", "access_hash");
        if (fileId == null || accessHash == null) {
            return;
        }
        String key = msg.localAccountId + ":" + msg.shadChatId + ":" + fileId;
        if (!downloadsInFlight.add(key)) {
            return;
        }
        long dcId = media.optLong("dc_id", 0L);
        long numericFileId;
        try {
            numericFileId = Long.parseLong(fileId);
        } catch (Exception e) {
            downloadsInFlight.remove(key);
            return;
        }
        long size = media.optLong("size", 0L);
        executor.execute(() -> {
            try {
                File parent = dest.getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                runtime.client.downloadFile(dcId, numericFileId, accessHash, size, dest, null);
                ShadDatabase database = db();
                if (database != null) {
                    ShadModels.ShadConversation conv = database.getConversation(
                            msg.localAccountId, msg.shadChatId);
                    ShadModels.ShadMessage fresh = database.getMessageByLocalIntId(
                            msg.localAccountId, msg.shadChatId, msg.localIntId);
                    if (conv != null && fresh != null) {
                        pushMessages(conv, Collections.singletonList(fresh), false);
                    }
                }
            } catch (Exception e) {
                dest.delete();
                FileLog.e("xart shad media download failed", e);
            } finally {
                downloadsInFlight.remove(key);
            }
        });
    }

    // ------------------------------------------------------------- conversion

    private static TLRPC.Message convertMessage(ShadModels.ShadMessage msg,
                                                ShadModels.ShadConversation conv,
                                                String selfGuid,
                                                ShadDatabase.PeerRecord convPeer,
                                                ShadAccountRegistry.AccountRuntime runtime,
                                                boolean allowDownload) {
        TLRPC.TL_message message = new TLRPC.TL_message();
        message.id = msg.localIntId;
        message.date = normTs(msg.timestamp);
        message.message = msg.text != null ? PhoneNumberNormalizer.normalizeDisplayText(msg.text) : "";
        message.peer_id = peerForRecord(convPeer, conv.chatType);
        String senderGuid = msg.senderGuid;
        boolean out = selfGuid != null && selfGuid.equals(senderGuid);
        message.out = out;
        ShadDatabase.PeerRecord senderPeer;
        if (out) {
            senderPeer = ensurePeer(msg.localAccountId, selfGuid, null, null, null, null);
        } else if (senderGuid != null && senderGuid.equals(conv.shadChatId)) {
            senderPeer = convPeer;
        } else if (senderGuid != null) {
            senderPeer = ensurePeer(msg.localAccountId, senderGuid, null, null, null, null);
        } else {
            senderPeer = convPeer;
        }
        if (senderPeer != null) {
            message.from_id = userPeer(senderPeer.peerId);
            message.flags |= TLRPC.MESSAGE_FLAG_HAS_FROM_ID;
        }
        if (msg.edited) {
            message.flags |= TLRPC.MESSAGE_FLAG_EDITED;
            message.edit_date = message.date;
        }
        if (!TextUtils.isEmpty(msg.replyToMessageId) && !msg.replyToMessageId.startsWith("local:")
                && !msg.replyToMessageId.startsWith("fwd:")) {
            ShadDatabase database = db();
            int replyLocal = database != null
                    ? database.getLocalIntIdByShadMessageId(
                            msg.localAccountId, msg.shadChatId, msg.replyToMessageId)
                    : 0;
            if (replyLocal > 0) {
                TLRPC.TL_messageReplyHeader replyHeader = new TLRPC.TL_messageReplyHeader();
                replyHeader.reply_to_msg_id = replyLocal;
                message.reply_to = replyHeader;
                message.flags |= TLRPC.MESSAGE_FLAG_REPLY;
            }
        }
        if (msg.mediaJson != null) {
            TLRPC.TL_messageMediaDocument media = toTlMedia(msg, runtime, allowDownload);
            if (media != null) {
                message.media = media;
                message.flags |= TLRPC.MESSAGE_FLAG_HAS_MEDIA;
                String fileToken = firstString(parseMediaJson(msg.mediaJson), "file_id", "id");
                if (fileToken != null) {
                    JSONObject mediaJson = parseMediaJson(msg.mediaJson);
                    String fileName = firstString(mediaJson, "file_name", "name");
                    if (fileName == null) {
                        fileName = "file_" + fileToken;
                    }
                    File dest = mediaCacheFile(msg.localAccountId, fileToken, fileName);
                    if (dest.exists()) {
                        message.attachPath = dest.getAbsolutePath();
                    }
                }
            }
        }
        List<ReactionEntry> entries = parseReactionEntries(msg.reactionsJson, selfGuid);
        Set<String> own = loadOwnReactions(msg);
        if (!own.isEmpty()) {
            for (ReactionEntry entry : entries) {
                if (own.contains(entry.emoji)) {
                    entry.chosenBySelf = true;
                }
            }
        }
        TLRPC.TL_messageReactions reactions = toTlReactions(entries);
        if (reactions != null) {
            message.reactions = reactions;
        }
        String pinKey = pinKeyOf(msg);
        if (pinnedKeys.contains(pinKey)) {
            message.pinned = true;
        }
        switch (msg.deliveryState) {
            case SENDING:
                message.send_state = MessageObject.MESSAGE_SEND_STATE_SENDING;
                break;
            case FAILED:
                message.send_state = MessageObject.MESSAGE_SEND_STATE_SEND_ERROR;
                break;
            default:
                message.send_state = MessageObject.MESSAGE_SEND_STATE_SENT;
                break;
        }
        message.dialog_id = dialogIdForRecord(convPeer, conv.chatType);
        return message;
    }

    private static String pinKeyOf(ShadModels.ShadMessage msg) {
        return msg.localAccountId + ":" + msg.shadChatId + ":" + msg.shadMessageId;
    }

    // ------------------------------------------------------------- pushing to UI

    private static void putSelfAndPeer(ShadModels.ShadConversation conv,
                                       ShadDatabase.PeerRecord convPeer) {
        try {
            String selfGuid = selfGuid(conv.localAccountId);
            if (selfGuid != null) {
                ShadDatabase.PeerRecord self = ensurePeer(conv.localAccountId, selfGuid, null, null, null, null);
                if (self != null) {
                    mc().putUser(toTlUser(self, true), false);
                }
            }
            if (isGroupLike(conv.chatType) || isChannelLike(conv.chatType)) {
                mc().putChat(toTlChat(convPeer, conv.chatType), false);
            } else {
                mc().putUser(toTlUser(convPeer, false), false);
            }
        } catch (Throwable t) {
            FileLog.e("xart shad putSelfAndPeer failed", t);
        }
    }

    private static LongSparseArray<TLRPC.User> usersDictOf(List<TLRPC.User> users) {
        LongSparseArray<TLRPC.User> dict = new LongSparseArray<>();
        for (TLRPC.User user : users) {
            dict.put(user.id, user);
        }
        return dict;
    }

    private static LongSparseArray<TLRPC.Chat> chatsDictOf(List<TLRPC.Chat> chats) {
        LongSparseArray<TLRPC.Chat> dict = new LongSparseArray<>();
        for (TLRPC.Chat chat : chats) {
            dict.put(chat.id, chat);
        }
        return dict;
    }

    /**
     * Writes already-persisted Shad messages into the Telegram storage/cache
     * so the untouched DialogsActivity/ChatActivity render them, then
     * refreshes the dialog row (top message, unread, folder).
     */
    private static void pushMessages(ShadModels.ShadConversation conv,
                                     List<ShadModels.ShadMessage> msgs,
                                     boolean allowDownload) {
        if (conv == null || msgs == null || msgs.isEmpty()) {
            return;
        }
        try {
            ShadDatabase.PeerRecord convPeer = conversationPeer(conv);
            if (convPeer == null) {
                return;
            }
            String selfGuid = selfGuid(conv.localAccountId);
            ShadAccountRegistry.AccountRuntime runtime =
                    ShadAccountRegistry.getInstance().getRuntime(conv.localAccountId);
            putSelfAndPeer(conv, convPeer);

            List<ShadModels.ShadMessage> sorted = new ArrayList<>(msgs);
            sorted.sort(Comparator.comparingInt(a -> a.localIntId));

            TLRPC.TL_messages_messages batch = new TLRPC.TL_messages_messages();
            Map<Long, TLRPC.User> batchUsers = new LinkedHashMap<>();
            Map<Long, TLRPC.Chat> batchChats = new LinkedHashMap<>();
            List<TLRPC.Message> converted = new ArrayList<>();
            for (ShadModels.ShadMessage msg : sorted) {
                if (msg.localIntId <= 0) {
                    continue;
                }
                TLRPC.Message tl = convertMessage(msg, conv, selfGuid, convPeer, runtime, allowDownload);
                converted.add(tl);
                collectBatchUsers(tl, msg, conv, selfGuid, convPeer, batchUsers, batchChats);
            }
            if (converted.isEmpty()) {
                return;
            }
            batch.messages.addAll(converted);
            Collections.reverse(batch.messages); // server order: newest first
            batch.users.addAll(batchUsers.values());
            batch.chats.addAll(batchChats.values());
            batch.count = converted.size();

            long dialogId = dialogIdForRecord(convPeer, conv.chatType);
            mc().processLoadedMessages(batch, converted.size(), dialogId, 0,
                    converted.size(), 0, 0, false, bridgeClassGuid,
                    0, 0, 0, 0, MessagesController.LOAD_BACKWARD, false, 0, 0, 0,
                    false, 0, true, false, Timer.create("xartshad"));

            // Refresh any open ChatActivity for this dialog.
            LongSparseArray<TLRPC.User> usersDict = usersDictOf(batch.users);
            LongSparseArray<TLRPC.Chat> chatsDict = chatsDictOf(batch.chats);
            ArrayList<MessageObject> objects = new ArrayList<>();
            for (TLRPC.Message tl : converted) {
                objects.add(new MessageObject(0, tl, usersDict, chatsDict, false, false));
            }
            if (!objects.isEmpty()) {
                AndroidUtilities.runOnUIThread(() -> {
                    try {
                        mc().updateInterfaceWithMessages(dialogId, objects, 0);
                    } catch (Throwable t) {
                        FileLog.e("xart shad updateInterface failed", t);
                    }
                });
            }
            pushDialogRow(conv, convPeer, sorted.get(sorted.size() - 1), batchUsers, batchChats);
        } catch (Throwable t) {
            FileLog.e("xart shad pushMessages failed", t);
        }
    }

    private static void collectBatchUsers(TLRPC.Message tl, ShadModels.ShadMessage msg,
                                          ShadModels.ShadConversation conv, String selfGuid,
                                          ShadDatabase.PeerRecord convPeer,
                                          Map<Long, TLRPC.User> batchUsers,
                                          Map<Long, TLRPC.Chat> batchChats) {
        if (msg.senderGuid != null) {
            ShadDatabase.PeerRecord sender = null;
            if (selfGuid != null && selfGuid.equals(msg.senderGuid)) {
                sender = ensurePeer(msg.localAccountId, selfGuid, null, null, null, null);
                if (sender != null) {
                    batchUsers.put(sender.peerId, toTlUser(sender, true));
                }
            } else if (msg.senderGuid.equals(conv.shadChatId)) {
                sender = convPeer;
            } else {
                sender = ensurePeer(msg.localAccountId, msg.senderGuid, null, null, null, null);
                if (sender != null) {
                    batchUsers.put(sender.peerId,
                            toTlUser(sender, sender.peerId == convPeer.peerId
                                    && !isGroupLike(conv.chatType) && !isChannelLike(conv.chatType)));
                }
            }
        }
        if (isGroupLike(conv.chatType) || isChannelLike(conv.chatType)) {
            batchChats.put(convPeer.peerId, toTlChat(convPeer, conv.chatType));
        } else if (!batchUsers.containsKey(convPeer.peerId)) {
            batchUsers.put(convPeer.peerId, toTlUser(convPeer, false));
        }
    }

    private static int folderIdFor(ShadModels.ShadConversation conv) {
        if (conv.archiveType == ShadModels.ArchiveType.ARCHIVE_1) {
            return 1;
        }
        if (conv.archiveType == ShadModels.ArchiveType.ARCHIVE_2) {
            return 2;
        }
        return 0;
    }

    private static void pushDialogRow(ShadModels.ShadConversation conv,
                                      ShadDatabase.PeerRecord convPeer,
                                      ShadModels.ShadMessage topMsg,
                                      Map<Long, TLRPC.User> batchUsers,
                                      Map<Long, TLRPC.Chat> batchChats) {
        try {
            TLRPC.TL_messages_dialogs dialogsBatch = new TLRPC.TL_messages_dialogs();
            TLRPC.TL_dialog dialog = new TLRPC.TL_dialog();
            dialog.peer = peerForRecord(convPeer, conv.chatType);
            dialog.top_message = topMsg.localIntId;
            dialog.last_message_date = normTs(topMsg.timestamp);
            dialog.unread_count = Math.max(0, conv.unreadCount);
            dialog.read_inbox_max_id = 0;
            dialog.read_outbox_max_id = topMsg.localIntId;
            dialog.folder_id = folderIdFor(conv);
            dialog.pinned = conv.pinned;
            TLRPC.TL_peerNotifySettings notifySettings = new TLRPC.TL_peerNotifySettings();
            notifySettings.mute_until = conv.muted ? Integer.MAX_VALUE : 0;
            notifySettings.show_previews = true;
            dialog.notify_settings = notifySettings;
            dialogsBatch.dialogs.add(dialog);

            String selfGuid = selfGuid(conv.localAccountId);
            TLRPC.Message topTl = convertMessage(topMsg, conv, selfGuid, convPeer,
                    ShadAccountRegistry.getInstance().getRuntime(conv.localAccountId), false);
            dialogsBatch.messages.add(topTl);
            dialogsBatch.users.addAll(batchUsers.values());
            dialogsBatch.chats.addAll(batchChats.values());
            if (isGroupLike(conv.chatType) || isChannelLike(conv.chatType)) {
                if (!batchChats.containsKey(convPeer.peerId)) {
                    dialogsBatch.chats.add(toTlChat(convPeer, conv.chatType));
                }
            } else if (!batchUsers.containsKey(convPeer.peerId)) {
                dialogsBatch.users.add(toTlUser(convPeer, false));
            }
            dialogsBatch.count = dialogsBatch.dialogs.size();

            storage().putUsersAndChats(dialogsBatch.users, dialogsBatch.chats, true, true);
            storage().putDialogs(dialogsBatch, 0);
            mc().processDialogsUpdate(dialogsBatch, null, false);
        } catch (Throwable t) {
            FileLog.e("xart shad pushDialogRow failed", t);
        }
    }

    // ------------------------------------------------------------- seeding

    private static void assignMissingLocalIds(ShadDatabase database, String accountId,
                                              String chatId, List<ShadModels.ShadMessage> msgs) {
        List<ShadModels.ShadMessage> missing = new ArrayList<>();
        for (ShadModels.ShadMessage msg : msgs) {
            if (msg.localIntId <= 0) {
                missing.add(msg);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        missing.sort(Comparator.comparingLong(a -> a.timestamp));
        synchronized (database) {
            for (ShadModels.ShadMessage msg : missing) {
                int id = database.nextLocalIntId(accountId, chatId);
                database.setLocalIntId(accountId, chatId, msg.shadMessageId, id);
                msg.localIntId = id;
            }
        }
    }

    public static void seedConversation(ShadModels.ShadConversation conv, boolean force) {
        ShadDatabase database = db();
        if (database == null || conv == null) {
            return;
        }
        List<ShadModels.ShadMessage> msgs = database.getMessages(
                conv.localAccountId, conv.shadChatId, SEED_MESSAGES_PER_CHAT, null);
        assignMissingLocalIds(database, conv.localAccountId, conv.shadChatId, msgs);
        String key = conv.localAccountId + ":" + conv.shadChatId;
        int alreadySeeded = seededMaxByConv.getOrDefault(key, 0);
        List<ShadModels.ShadMessage> toPush = new ArrayList<>();
        int maxId = alreadySeeded;
        for (ShadModels.ShadMessage msg : msgs) {
            if (msg.localIntId > maxId) {
                maxId = msg.localIntId;
            }
            if (force || msg.localIntId > alreadySeeded) {
                toPush.add(msg);
            }
        }
        if (!toPush.isEmpty()) {
            pushMessages(conv, toPush, true);
            seededMaxByConv.put(key, maxId);
        } else if (force) {
            // Conversation metadata only (e.g. archive move / empty history).
            ShadDatabase.PeerRecord peer = conversationPeer(conv);
            ShadModels.ShadMessage top = msgs.isEmpty() ? null : msgs.get(0);
            if (peer != null && top != null) {
                pushDialogRow(conv, peer, top, new LinkedHashMap<>(), new LinkedHashMap<>());
            }
        }
    }

    private static void seedAllFromDb() {
        ShadDatabase database = db();
        if (database == null) {
            return;
        }
        try {
            for (int archive = 0; archive <= 2; archive++) {
                for (ShadModels.ShadConversation conv : database.getUnifiedInbox(archive)) {
                    seedConversation(conv, true);
                    List<ShadModels.ShadMessage> msgs = database.getMessages(
                            conv.localAccountId, conv.shadChatId, 1, null);
                    int maxLocal = msgs.isEmpty() ? 0 : msgs.get(0).localIntId;
                    notifyBaselineByConv.put(
                            conv.localAccountId + ":" + conv.shadChatId, maxLocal);
                }
            }
        } catch (Throwable t) {
            FileLog.e("xart shad seedAll failed", t);
        }
    }

    /** Called by ShadSyncEngine after each successful sync pass. */
    public static void onAccountSynced(String localAccountId,
                                       List<ShadModels.ShadConversation> changed) {
        if (changed == null || changed.isEmpty()) {
            return;
        }
        executor.execute(() -> {
            for (ShadModels.ShadConversation conv : changed) {
                enrichConversationPeer(conv);
                seedConversation(conv, false);
                maybeNotify(conv);
            }
        });
    }

    private static void enrichConversationPeer(ShadModels.ShadConversation conv) {
        try {
            ShadDatabase.PeerRecord peer = conversationPeer(conv);
            if (peer == null) {
                return;
            }
            boolean needsInfo = (isGroupLike(conv.chatType) || isChannelLike(conv.chatType))
                    ? TextUtils.isEmpty(peer.firstName)
                    : (TextUtils.isEmpty(peer.firstName) && TextUtils.isEmpty(peer.username));
            if (!needsInfo) {
                return;
            }
            String key = peerKey(peer.localAccountId, peer.shadGuid);
            ShadAccountRegistry.AccountRuntime runtime =
                    ShadAccountRegistry.getInstance().getRuntime(conv.localAccountId);
            if (runtime == null || !enrichAttempted.add(key)) {
                return;
            }
            JSONObject info = runtime.client.getUserInfo(peer.shadGuid);
            if (info != null) {
                String first = firstStringDeep(info, "first_name");
                String last = firstStringDeep(info, "last_name");
                String username = firstStringDeep(info, "username", "user_name");
                String phone = firstStringDeep(info, "phone_number", "phone");
                ensurePeer(peer.localAccountId, peer.shadGuid, first, last, username, phone);
            }
        } catch (Exception e) {
            // Best-effort enrichment only; conversation still renders.
        }
    }

    // ------------------------------------------------------------- notifications

    private static void maybeNotify(ShadModels.ShadConversation conv) {
        try {
            ShadDatabase database = db();
            if (database == null) {
                return;
            }
            String key = conv.localAccountId + ":" + conv.shadChatId;
            List<ShadModels.ShadMessage> recent = database.getMessages(
                    conv.localAccountId, conv.shadChatId, 5, null);
            if (recent.isEmpty()) {
                return;
            }
            int maxId = 0;
            for (ShadModels.ShadMessage msg : recent) {
                maxId = Math.max(maxId, msg.localIntId);
            }
            Integer baseline = notifyBaselineByConv.get(key);
            if (baseline == null) {
                notifyBaselineByConv.put(key, maxId);
                return;
            }
            String selfGuid = selfGuid(conv.localAccountId);
            ShadModels.ShadMessage newestIncoming = null;
            for (ShadModels.ShadMessage msg : recent) {
                if (msg.localIntId <= baseline) {
                    continue;
                }
                if (selfGuid != null && selfGuid.equals(msg.senderGuid)) {
                    continue;
                }
                if (newestIncoming == null || msg.localIntId > newestIncoming.localIntId) {
                    newestIncoming = msg;
                }
            }
            notifyBaselineByConv.put(key, Math.max(baseline, maxId));
            if (newestIncoming != null) {
                postNotification(conv, newestIncoming);
            }
        } catch (Throwable t) {
            FileLog.e("xart shad notify failed", t);
        }
    }

    private static void postNotification(ShadModels.ShadConversation conv, ShadModels.ShadMessage msg) {
        Context context = context();
        if (context == null) {
            return;
        }
        try {
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) {
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel channel = new NotificationChannel(
                        NOTIF_CHANNEL, "Shad messages", NotificationManager.IMPORTANCE_DEFAULT);
                manager.createNotificationChannel(channel);
            }
            ShadDatabase.PeerRecord peer = conversationPeer(conv);
            long dialogId = peer != null ? dialogIdForRecord(peer, conv.chatType) : 0;
            Intent intent = new Intent(context, org.telegram.ui.LaunchActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            if (dialogId != 0) {
                intent.putExtra(EXTRA_OPEN_DIALOG, dialogId);
            }
            int requestCode = (int) (dialogId & 0x7fffffffL);
            PendingIntent pendingIntent = PendingIntent.getActivity(context, requestCode, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            String accountLabel = "";
            for (ShadModels.ShadAccount account : ShadAccountRegistry.getInstance().getAccounts()) {
                if (conv.localAccountId.equals(account.localId)) {
                    accountLabel = !TextUtils.isEmpty(account.displayName)
                            ? account.displayName : account.phoneNumber;
                    break;
                }
            }
            String text = msg.text != null
                    ? PhoneNumberNormalizer.normalizeDisplayText(msg.text) : "";
            if (msg.mediaJson != null && TextUtils.isEmpty(text)) {
                text = "[media]";
            }
            int icon = context.getApplicationInfo().icon;
            if (icon == 0) {
                icon = android.R.drawable.sym_action_chat;
            }
            NotificationCompat.Builder builder = new NotificationCompat.Builder(context, NOTIF_CHANNEL)
                    .setSmallIcon(icon)
                    .setContentTitle(conv.title != null ? conv.title : "")
                    .setContentText(text)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                    .setSubText(accountLabel != null ? accountLabel : "")
                    .setAutoCancel(true)
                    .setContentIntent(pendingIntent);
            manager.notify(("shad_" + dialogId).hashCode(), builder.build());
        } catch (Throwable t) {
            FileLog.e("xart shad postNotification failed", t);
        }
    }

    public static void onDialogOpened(long dialogId) {
        try {
            ShadDatabase.PeerRecord peer = resolveByDialogId(dialogId);
            if (peer == null) {
                return;
            }
            long now = System.currentTimeMillis();
            String key = peer.localAccountId + ":" + peer.shadGuid;
            Long last = lastOpenedAt.get(key);
            if (last != null && now - last < 10000L) {
                return;
            }
            lastOpenedAt.put(key, now);
            ShadDatabase database = db();
            if (database == null) {
                return;
            }
            ShadModels.ShadConversation conv = database.getConversation(
                    peer.localAccountId, peer.shadGuid);
            if (conv == null || conv.unreadCount <= 0 || conv.lastShadMessageId == null) {
                return;
            }
            database.setUnreadCount(conv.key(), 0);
            ShadAccountRegistry.AccountRuntime runtime =
                    ShadAccountRegistry.getInstance().getRuntime(peer.localAccountId);
            if (runtime != null) {
                String lastId = conv.lastShadMessageId;
                executor.execute(() -> {
                    try {
                        runtime.client.markSeen(peer.shadGuid, lastId);
                    } catch (Exception e) {
                        FileLog.e("xart shad markSeen failed", e);
                    }
                });
            }
        } catch (Throwable t) {
            FileLog.e("xart shad onDialogOpened failed", t);
        }
    }

    // ------------------------------------------------------------- send (UI -> Shad)

    public static boolean trySendMessage(SendMessagesHelper.SendMessageParams p) {
        try {
            if (p == null || p.peer == 0) {
                return false;
            }
            ShadDatabase.PeerRecord peer = resolveByDialogId(p.peer);
            if (peer == null) {
                return false;
            }
            if (p.scheduleDate != 0) {
                return true; // scheduled sending is not supported by Shad here
            }
            String text = !TextUtils.isEmpty(p.message) ? p.message : p.caption;
            MessageObject replyObj = p.replyToMsg;
            if (p.replyQuote != null && p.replyQuote.message != null) {
                replyObj = p.replyQuote.message;
            }
            String path = p.path;
            if (TextUtils.isEmpty(path) && p.document != null) {
                path = p.document.localPath;
            }
            File mediaFile = !TextUtils.isEmpty(path) ? new File(path) : null;
            boolean hasMedia = mediaFile != null && mediaFile.exists();
            boolean unsupported = p.location != null || p.poll != null || p.todo != null
                    || p.game != null || p.invoice != null || p.sendingStory != null
                    || p.replyToStoryItem != null
                    || (p.document != null && !hasMedia)
                    || (p.photo != null && !hasMedia);
            if (unsupported) {
                return true; // never simulate unsupported media locally
            }
            if (TextUtils.isEmpty(text) && !hasMedia) {
                return true;
            }
            ShadDatabase database = db();
            String selfGuid = selfGuid(peer.localAccountId);
            if (database == null || selfGuid == null) {
                return true;
            }
            String replyShadId = null;
            if (replyObj != null && replyObj.getId() > 0
                    && replyObj.getDialogId() == p.peer) {
                String candidate = database.getShadMessageIdByLocalIntId(
                        peer.localAccountId, peer.shadGuid, replyObj.getId());
                if (candidate != null && !candidate.startsWith("local:")
                        && !candidate.startsWith("fwd:")) {
                    replyShadId = candidate;
                }
            }

            ShadModels.ShadMessage msg = new ShadModels.ShadMessage();
            msg.localAccountId = peer.localAccountId;
            msg.shadChatId = peer.shadGuid;
            msg.shadMessageId = "local:" + UUID.randomUUID().toString();
            msg.senderGuid = selfGuid;
            msg.type = hasMedia ? "file" : "text";
            msg.text = text;
            msg.timestamp = System.currentTimeMillis() / 1000L;
            msg.replyToMessageId = replyShadId;
            msg.deliveryState = ShadModels.DeliveryState.SENDING;
            database.insertMessageIfAbsent(msg);

            ShadModels.ShadConversation conv = database.getConversation(
                    peer.localAccountId, peer.shadGuid);
            if (conv == null) {
                conv = syntheticConversation(peer);
            }
            final ShadModels.ShadConversation pushConv = conv;
            final ShadModels.ShadMessage pushMsg = msg;
            executor.execute(() -> pushMessages(pushConv,
                    Collections.singletonList(pushMsg), false));
            seededMaxByConv.merge(peer.localAccountId + ":" + peer.shadGuid,
                    msg.localIntId, Math::max);

            final String placeholderId = msg.shadMessageId;
            final String replyTo = replyShadId;
            final File file = hasMedia ? mediaFile : null;
            final String finalText = text;
            ShadAccountRegistry.AccountRuntime runtime =
                    ShadAccountRegistry.getInstance().getRuntime(peer.localAccountId);
            if (runtime == null) {
                markSendFailed(peer, placeholderId);
                return true;
            }
            executor.execute(() -> {
                try {
                    JSONObject response;
                    if (file != null) {
                        JSONObject fileInline = runtime.client.uploadFile(file, mimeForFile(file), null);
                        database.setMessageMediaJson(peer.localAccountId, peer.shadGuid,
                                placeholderId, fileInline.toString());
                        response = runtime.client.sendFileMessage(
                                peer.shadGuid, fileInline, finalText, replyTo);
                    } else {
                        response = runtime.client.sendTextMessage(
                                peer.shadGuid, finalText, replyTo);
                    }
                    String realId = extractServerMessageId(response);
                    if (realId != null) {
                        database.updateShadMessageId(peer.localAccountId, peer.shadGuid,
                                placeholderId, realId);
                    } else {
                        reconcilePlaceholder(runtime, peer, placeholderId, finalText, selfGuid);
                        realId = database.getShadMessageIdByLocalIntId(
                                peer.localAccountId, peer.shadGuid, msg.localIntId);
                    }
                    database.updateMessageDeliveryState(
                            new ShadModels.MessageKey(peer.localAccountId, peer.shadGuid,
                                    realId != null ? realId : placeholderId),
                            ShadModels.DeliveryState.SENT);
                    pushRowByShadId(peer, realId != null ? realId : placeholderId);
                } catch (Exception e) {
                    FileLog.e("xart shad send failed", e);
                    markSendFailed(peer, placeholderId);
                }
            });
            return true;
        } catch (Throwable t) {
            FileLog.e("xart shad trySendMessage failed", t);
            return true;
        }
    }

    private static ShadModels.ShadConversation syntheticConversation(ShadDatabase.PeerRecord peer) {
        ShadModels.ShadConversation conv = new ShadModels.ShadConversation();
        conv.localAccountId = peer.localAccountId;
        conv.shadChatId = peer.shadGuid;
        conv.title = peer.firstName;
        conv.username = peer.username;
        conv.chatType = "User";
        return conv;
    }

    private static void markSendFailed(ShadDatabase.PeerRecord peer, String shadMessageId) {
        ShadDatabase database = db();
        if (database == null) {
            return;
        }
        database.updateMessageDeliveryState(
                new ShadModels.MessageKey(peer.localAccountId, peer.shadGuid, shadMessageId),
                ShadModels.DeliveryState.FAILED);
        pushRowByShadId(peer, shadMessageId);
    }

    private static void pushFresh(ShadDatabase.PeerRecord peer) {
        if (peer == null) {
            return;
        }
        ShadDatabase database = db();
        if (database == null) {
            return;
        }
        ShadModels.ShadConversation conv = database.getConversation(
                peer.localAccountId, peer.shadGuid);
        if (conv == null) {
            conv = syntheticConversation(peer);
        }
        List<ShadModels.ShadMessage> msgs = database.getMessages(
                peer.localAccountId, peer.shadGuid, 1, null);
        if (!msgs.isEmpty()) {
            pushMessages(conv, msgs, true);
        }
    }

    /** Re-pushes one specific persisted message (edit/reaction/pin refresh). */
    private static void pushRowByShadId(ShadDatabase.PeerRecord peer, String shadMessageId) {
        if (peer == null || shadMessageId == null) {
            return;
        }
        ShadDatabase database = db();
        if (database == null) {
            return;
        }
        ShadModels.ShadConversation conv = database.getConversation(
                peer.localAccountId, peer.shadGuid);
        if (conv == null) {
            conv = syntheticConversation(peer);
        }
        for (ShadModels.ShadMessage candidate : database.getMessages(
                peer.localAccountId, peer.shadGuid, SEED_MESSAGES_PER_CHAT, null)) {
            if (shadMessageId.equals(candidate.shadMessageId)) {
                pushMessages(conv, Collections.singletonList(candidate), true);
                return;
            }
        }
        pushFresh(peer);
    }

    private static void reconcilePlaceholder(ShadAccountRegistry.AccountRuntime runtime,
                                             ShadDatabase.PeerRecord peer, String placeholderId,
                                             String text, String selfGuid) {
        try {
            ShadDatabase database = db();
            List<JSONObject> recent = runtime.client.getRecentMessages(peer.shadGuid, 10);
            for (JSONObject json : recent) {
                ShadModels.ShadMessage parsed = ShadSyncEngine.parseMessage(
                        peer.localAccountId, peer.shadGuid, json, selfGuid);
                if (parsed == null || parsed.shadMessageId == null) {
                    continue;
                }
                boolean matches = selfGuid != null && selfGuid.equals(parsed.senderGuid)
                        && TextUtils.equals(parsed.text, text);
                if (matches) {
                    // Rename the optimistic placeholder instead of inserting a
                    // duplicate row for the same server message.
                    database.updateShadMessageId(peer.localAccountId, peer.shadGuid,
                            placeholderId, parsed.shadMessageId);
                    if (parsed.mediaJson != null) {
                        database.setMessageMediaJson(peer.localAccountId, peer.shadGuid,
                                parsed.shadMessageId, parsed.mediaJson);
                    }
                    return;
                }
                database.insertMessageIfAbsent(parsed);
            }
        } catch (Exception e) {
            FileLog.e("xart shad reconcile failed", e);
        }
    }

    private static String extractServerMessageId(Object node) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            String direct = firstString(obj, "message_id", "msg_id");
            if (direct != null) {
                return direct;
            }
            JSONObject message = obj.optJSONObject("message");
            if (message != null) {
                String nested = extractServerMessageId(message);
                if (nested != null) {
                    return nested;
                }
            }
            JSONArray messages = obj.optJSONArray("messages");
            if (messages != null && messages.length() > 0) {
                String nested = extractServerMessageId(messages.opt(0));
                if (nested != null) {
                    return nested;
                }
            }
            String id = obj.optString("id", null);
            if (id != null && isNumericId(id)) {
                return id;
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            if (arr.length() > 0) {
                return extractServerMessageId(arr.opt(0));
            }
        }
        return null;
    }

    // ------------------------------------------------------------- edit (UI -> Shad)

    public static boolean tryEditMessage(MessageObject messageObject, TLRPC.TL_photo photo,
                                         TLRPC.TL_document document, String path) {
        try {
            if (messageObject == null) {
                return false;
            }
            long dialogId = messageObject.getDialogId();
            ShadDatabase.PeerRecord peer = resolveByDialogId(dialogId);
            if (peer == null) {
                return false;
            }
            ShadDatabase database = db();
            if (database == null) {
                return true;
            }
            ShadModels.ShadMessage dbMsg = database.getMessageByLocalIntId(
                    peer.localAccountId, peer.shadGuid, messageObject.getId());
            boolean mediaEdit = photo != null || document != null
                    || !TextUtils.isEmpty(path);
            if (dbMsg == null || dbMsg.shadMessageId.startsWith("local:")
                    || dbMsg.shadMessageId.startsWith("fwd:") || mediaEdit) {
                revertEditUi(messageObject, dbMsg);
                return true;
            }
            String newText = messageObject.editingMessage != null
                    ? messageObject.editingMessage.toString()
                    : messageObject.messageOwner.message;
            ShadAccountRegistry.AccountRuntime runtime =
                    ShadAccountRegistry.getInstance().getRuntime(peer.localAccountId);
            if (runtime == null) {
                revertEditUi(messageObject, dbMsg);
                return true;
            }
            String shadMessageId = dbMsg.shadMessageId;
            executor.execute(() -> {
                try {
                    runtime.client.editMessage(peer.shadGuid, shadMessageId, newText);
                    database.updateMessageText(peer.localAccountId, peer.shadGuid,
                            shadMessageId, newText, true);
                    pushRowByShadId(peer, shadMessageId);
                } catch (Exception e) {
                    FileLog.e("xart shad edit failed", e);
                    pushRowByShadId(peer, shadMessageId);
                }
            });
            return true;
        } catch (Throwable t) {
            FileLog.e("xart shad tryEditMessage failed", t);
            return true;
        }
    }

    private static void revertEditUi(MessageObject messageObject, ShadModels.ShadMessage dbMsg) {
        if (messageObject == null || dbMsg == null) {
            return;
        }
        messageObject.messageOwner.message = dbMsg.text;
        messageObject.editingMessage = null;
        messageObject.cancelEditing = true;
    }

    // ------------------------------------------------------------- reactions (UI -> Shad)

    public static boolean trySendReaction(MessageObject messageObject,
                                          ArrayList<ReactionsLayoutInBubble.VisibleReaction> visibleReactions,
                                          ReactionsLayoutInBubble.VisibleReaction addedReaction,
                                          Runnable callback) {
        try {
            if (messageObject == null) {
                return false;
            }
            ShadDatabase.PeerRecord peer = resolveByDialogId(messageObject.getDialogId());
            if (peer == null) {
                return false;
            }
            ShadDatabase database = db();
            if (database == null) {
                return true;
            }
            ShadModels.ShadMessage dbMsg = database.getMessageByLocalIntId(
                    peer.localAccountId, peer.shadGuid, messageObject.getId());
            if (dbMsg == null || dbMsg.shadMessageId.startsWith("local:")
                    || dbMsg.shadMessageId.startsWith("fwd:")) {
                return true;
            }
            Set<String> desired = new LinkedHashSet<>();
            if (visibleReactions != null) {
                for (ReactionsLayoutInBubble.VisibleReaction reaction : visibleReactions) {
                    if (reaction != null && !TextUtils.isEmpty(reaction.emojicon)) {
                        desired.add(reaction.emojicon);
                    }
                }
            }
            Set<String> own = loadOwnReactions(dbMsg);
            Set<String> toAdd = new LinkedHashSet<>(desired);
            toAdd.removeAll(own);
            Set<String> toRemove = new LinkedHashSet<>(own);
            toRemove.removeAll(desired);
            if (toAdd.isEmpty() && toRemove.isEmpty()) {
                runCallback(callback);
                return true;
            }
            ShadAccountRegistry.AccountRuntime runtime =
                    ShadAccountRegistry.getInstance().getRuntime(peer.localAccountId);
            if (runtime == null) {
                pushRowByShadId(peer, dbMsg.shadMessageId);
                return true;
            }
            String shadMessageId = dbMsg.shadMessageId;
            executor.execute(() -> {
                boolean ok = true;
                try {
                    for (String emoji : toAdd) {
                        String reactionId = reactionIdForEmoji(emoji);
                        if (reactionId == null) {
                            ok = false;
                            break;
                        }
                        runtime.client.actionOnMessageReaction(
                                peer.shadGuid, shadMessageId, reactionId, true);
                    }
                    if (ok) {
                        for (String emoji : toRemove) {
                            String reactionId = reactionIdForEmoji(emoji);
                            if (reactionId == null) {
                                continue;
                            }
                            runtime.client.actionOnMessageReaction(
                                    peer.shadGuid, shadMessageId, reactionId, false);
                        }
                    }
                } catch (Exception e) {
                    FileLog.e("xart shad reaction failed", e);
                    ok = false;
                }
                if (ok) {
                    Set<String> newOwn = new LinkedHashSet<>(own);
                    newOwn.addAll(toAdd);
                    newOwn.removeAll(toRemove);
                    saveOwnReactions(dbMsg, newOwn);
                    mergeOwnReactionsIntoDb(dbMsg, toAdd, toRemove);
                    pushRowByShadId(peer, shadMessageId);
                    runCallback(callback);
                } else {
                    // No server confirmation: revert the optimistic UI toggle.
                    pushRowByShadId(peer, shadMessageId);
                }
            });
            return true;
        } catch (Throwable t) {
            FileLog.e("xart shad trySendReaction failed", t);
            return true;
        }
    }

    private static void runCallback(Runnable callback) {
        if (callback != null) {
            AndroidUtilities.runOnUIThread(callback);
        }
    }

    private static void mergeOwnReactionsIntoDb(ShadModels.ShadMessage dbMsg,
                                                Set<String> toAdd, Set<String> toRemove) {
        ShadDatabase database = db();
        if (database == null) {
            return;
        }
        try {
            String selfGuid = selfGuid(dbMsg.localAccountId);
            List<ReactionEntry> entries = parseReactionEntries(dbMsg.reactionsJson, selfGuid);
            Map<String, ReactionEntry> byEmoji = new LinkedHashMap<>();
            for (ReactionEntry entry : entries) {
                byEmoji.put(entry.emoji, entry);
            }
            for (String emoji : toAdd) {
                ReactionEntry entry = byEmoji.get(emoji);
                if (entry == null) {
                    entry = new ReactionEntry();
                    entry.emoji = emoji;
                    entry.id = reactionIdForEmoji(emoji);
                    entry.count = 1;
                    byEmoji.put(emoji, entry);
                } else {
                    entry.count++;
                }
                entry.chosenBySelf = true;
            }
            for (String emoji : toRemove) {
                ReactionEntry entry = byEmoji.get(emoji);
                if (entry != null) {
                    entry.count--;
                    entry.chosenBySelf = false;
                    if (entry.count <= 0) {
                        byEmoji.remove(emoji);
                    }
                }
            }
            JSONArray arr = new JSONArray();
            for (ReactionEntry entry : byEmoji.values()) {
                JSONObject item = new JSONObject();
                if (entry.id != null) {
                    item.put("reaction_id", entry.id);
                }
                item.put("emoji_char", entry.emoji);
                item.put("count", entry.count);
                arr.put(item);
            }
            JSONObject root = new JSONObject();
            root.put("reactions", arr);
            database.setReactionsJson(dbMsg.localAccountId, dbMsg.shadChatId,
                    dbMsg.shadMessageId, root.toString());
        } catch (Exception e) {
            FileLog.e("xart shad mergeReactions failed", e);
        }
    }

    // ------------------------------------------------------------- forward (UI -> Shad)

    public static boolean tryForward(ArrayList<MessageObject> messages, long peer,
                                     boolean forwardFromMyName) {
        try {
            if (messages == null || messages.isEmpty() || peer == 0) {
                return false;
            }
            ShadDatabase.PeerRecord target = resolveByDialogId(peer);
            if (target == null) {
                return false;
            }
            ShadDatabase database = db();
            if (database == null) {
                return true;
            }
            Map<String, List<ShadModels.ShadMessage>> bySource = new LinkedHashMap<>();
            Map<String, ShadDatabase.PeerRecord> sourcePeers = new HashMap<>();
            for (MessageObject messageObject : messages) {
                ShadDatabase.PeerRecord source = resolveByDialogId(messageObject.getDialogId());
                if (source == null) {
                    continue;
                }
                ShadModels.ShadMessage dbMsg = database.getMessageByLocalIntId(
                        source.localAccountId, source.shadGuid, messageObject.getId());
                if (dbMsg == null || dbMsg.shadMessageId.startsWith("local:")
                        || dbMsg.shadMessageId.startsWith("fwd:")) {
                    continue;
                }
                String key = source.localAccountId + ":" + source.shadGuid;
                bySource.computeIfAbsent(key, k -> new ArrayList<>()).add(dbMsg);
                sourcePeers.put(key, source);
            }
            if (bySource.isEmpty()) {
                return true;
            }
            // Optimistic local copies in the target conversation.
            ShadModels.ShadConversation targetConv = database.getConversation(
                    target.localAccountId, target.shadGuid);
            if (targetConv == null) {
                targetConv = syntheticConversation(target);
            }
            List<String> placeholderIds = new ArrayList<>();
            for (List<ShadModels.ShadMessage> group : bySource.values()) {
                for (ShadModels.ShadMessage sourceMsg : group) {
                    ShadModels.ShadMessage copy = new ShadModels.ShadMessage();
                    copy.localAccountId = target.localAccountId;
                    copy.shadChatId = target.shadGuid;
                    copy.shadMessageId = "fwd:" + UUID.randomUUID().toString();
                    copy.senderGuid = sourceMsg.senderGuid;
                    copy.type = sourceMsg.type;
                    copy.text = sourceMsg.text;
                    copy.mediaJson = sourceMsg.mediaJson;
                    copy.timestamp = System.currentTimeMillis() / 1000L;
                    copy.deliveryState = ShadModels.DeliveryState.SENDING;
                    database.insertMessageIfAbsent(copy);
                    placeholderIds.add(copy.shadMessageId);
                    pushMessages(targetConv, Collections.singletonList(copy), false);
                }
            }
            ShadAccountRegistry.AccountRuntime runtime =
                    ShadAccountRegistry.getInstance().getRuntime(target.localAccountId);
            if (runtime == null) {
                markForwardPlaceholdersFailed(target, placeholderIds);
                return true;
            }
            final ShadModels.ShadConversation targetConvFinal = targetConv;
            executor.execute(() -> {
                try {
                    for (Map.Entry<String, List<ShadModels.ShadMessage>> entry : bySource.entrySet()) {
                        ShadDatabase.PeerRecord source = sourcePeers.get(entry.getKey());
                        List<String> ids = new ArrayList<>();
                        for (ShadModels.ShadMessage m : entry.getValue()) {
                            ids.add(m.shadMessageId);
                        }
                        if (source != null && source.localAccountId.equals(target.localAccountId)) {
                            runtime.client.forwardMessages(source.shadGuid, target.shadGuid,
                                    ids, forwardFromMyName);
                        } else if (source != null) {
                            ShadAccountRegistry.AccountRuntime sourceRuntime = ShadAccountRegistry
                                    .getInstance().getRuntime(source.localAccountId);
                            if (sourceRuntime != null) {
                                sourceRuntime.client.forwardMessages(source.shadGuid,
                                        target.shadGuid, ids, forwardFromMyName);
                            }
                        }
                    }
                    fetchAndReconcileTarget(runtime, target, placeholderIds);
                    seedConversation(targetConvFinal, true);
                } catch (Exception e) {
                    FileLog.e("xart shad forward failed", e);
                    markForwardPlaceholdersFailed(target, placeholderIds);
                }
            });
            return true;
        } catch (Throwable t) {
            FileLog.e("xart shad tryForward failed", t);
            return true;
        }
    }

    private static void fetchAndReconcileTarget(ShadAccountRegistry.AccountRuntime runtime,
                                                ShadDatabase.PeerRecord target,
                                                List<String> placeholderIds) {
        try {
            ShadDatabase database = db();
            if (database == null) {
                return;
            }
            String selfGuid = runtime.client.getGuid();
            List<JSONObject> recent = runtime.client.getRecentMessages(target.shadGuid, 25);
            List<ShadModels.ShadMessage> fetched = new ArrayList<>();
            for (JSONObject json : recent) {
                ShadModels.ShadMessage parsed = ShadSyncEngine.parseMessage(
                        target.localAccountId, target.shadGuid, json, selfGuid);
                if (parsed != null && parsed.shadMessageId != null) {
                    database.insertMessageIfAbsent(parsed);
                    fetched.add(parsed);
                }
            }
            // Drop optimistic placeholders now covered by real server copies.
            List<ShadModels.ShadMessage> local = database.getMessages(
                    target.localAccountId, target.shadGuid, 50, null);
            for (String placeholderId : placeholderIds) {
                ShadModels.ShadMessage placeholder = null;
                for (ShadModels.ShadMessage candidate : local) {
                    if (placeholderId.equals(candidate.shadMessageId)) {
                        placeholder = candidate;
                        break;
                    }
                }
                if (placeholder == null) {
                    continue;
                }
                for (ShadModels.ShadMessage real : fetched) {
                    if (TextUtils.equals(real.text, placeholder.text)
                            && TextUtils.equals(real.senderGuid, placeholder.senderGuid)) {
                        database.deleteMessageRow(target.localAccountId, target.shadGuid,
                                placeholderId);
                        break;
                    }
                }
            }
        } catch (Exception e) {
            FileLog.e("xart shad forward reconcile failed", e);
        }
    }

    private static void markForwardPlaceholdersFailed(ShadDatabase.PeerRecord target,
                                                      List<String> placeholderIds) {
        ShadDatabase database = db();
        if (database == null) {
            return;
        }
        for (String placeholderId : placeholderIds) {
            database.updateMessageDeliveryState(
                    new ShadModels.MessageKey(target.localAccountId, target.shadGuid, placeholderId),
                    ShadModels.DeliveryState.FAILED);
        }
        for (String placeholderId : placeholderIds) {
            pushRowByShadId(target, placeholderId);
        }
    }

    // ------------------------------------------------------------- delete (UI -> Shad, local delete proceeds)

    public static void onDeleteMessages(long dialogId, ArrayList<Integer> messages, boolean forAll) {
        try {
            if (messages == null || messages.isEmpty()) {
                return;
            }
            ShadDatabase.PeerRecord peer = resolveByDialogId(dialogId);
            if (peer == null) {
                return;
            }
            ShadDatabase database = db();
            if (database == null) {
                return;
            }
            List<String> shadIds = new ArrayList<>();
            for (Integer localId : messages) {
                if (localId == null || localId <= 0) {
                    continue;
                }
                String shadId = database.getShadMessageIdByLocalIntId(
                        peer.localAccountId, peer.shadGuid, localId);
                if (shadId != null && !shadId.startsWith("local:") && !shadId.startsWith("fwd:")) {
                    shadIds.add(shadId);
                }
            }
            if (shadIds.isEmpty()) {
                return;
            }
            ShadAccountRegistry.AccountRuntime runtime =
                    ShadAccountRegistry.getInstance().getRuntime(peer.localAccountId);
            if (runtime == null) {
                return;
            }
            List<String> toDelete = new ArrayList<>(shadIds);
            executor.execute(() -> {
                try {
                    runtime.client.deleteMessages(peer.shadGuid, toDelete,
                            forAll ? "Global" : "Local");
                    for (String shadId : toDelete) {
                        database.deleteMessageRow(peer.localAccountId, peer.shadGuid, shadId);
                    }
                } catch (Exception e) {
                    FileLog.e("xart shad delete failed", e);
                    // Server still has the messages: re-seed restores them truthfully.
                    ShadModels.ShadConversation conv = database.getConversation(
                            peer.localAccountId, peer.shadGuid);
                    if (conv != null) {
                        seedConversation(conv, true);
                    }
                }
            });
        } catch (Throwable t) {
            FileLog.e("xart shad onDeleteMessages failed", t);
        }
    }

    // ------------------------------------------------------------- pin (UI -> Shad)

    public static boolean tryPinMessage(TLRPC.Chat chat, TLRPC.User user, int id, boolean unpin) {
        try {
            long dialogId = chat != null ? -chat.id : (user != null ? user.id : 0);
            if (dialogId == 0) {
                return false;
            }
            ShadDatabase.PeerRecord peer = resolveByDialogId(dialogId);
            if (peer == null) {
                return false;
            }
            ShadDatabase database = db();
            if (database == null) {
                return true;
            }
            ShadModels.ShadMessage dbMsg = database.getMessageByLocalIntId(
                    peer.localAccountId, peer.shadGuid, id);
            if (dbMsg == null) {
                return true;
            }
            ShadAccountRegistry.AccountRuntime runtime =
                    ShadAccountRegistry.getInstance().getRuntime(peer.localAccountId);
            if (runtime == null) {
                return true;
            }
            String shadMessageId = dbMsg.shadMessageId;
            executor.execute(() -> {
                try {
                    runtime.client.setPinMessage(peer.shadGuid, shadMessageId,
                            unpin ? "Unpin" : "Pin");
                    String key = pinKeyOf(dbMsg);
                    if (unpin) {
                        pinnedKeys.remove(key);
                    } else {
                        pinnedKeys.add(key);
                    }
                    ArrayList<Integer> ids = new ArrayList<>();
                    ids.add(id);
                    storage().updatePinnedMessages(dialogId, ids, !unpin, -1, 0, false, null);
                    pushRowByShadId(peer, shadMessageId);
                } catch (Exception e) {
                    FileLog.e("xart shad pin failed", e);
                }
            });
            return true;
        } catch (Throwable t) {
            FileLog.e("xart shad tryPinMessage failed", t);
            return true;
        }
    }

    /** Re-seeds a single conversation dialog row (used by archive folder moves). */
    public static void refreshDialogRow(ShadModels.ConversationKey key) {
        ShadDatabase database = db();
        if (database == null) {
            return;
        }
        ShadModels.ShadConversation conv = database.getConversation(
                key.localAccountId, key.shadChatId);
        if (conv != null) {
            executor.execute(() -> seedConversation(conv, true));
        }
    }

    /**
     * Fully removes one Shad account: stops its sync, deletes its encrypted
     * session and local data, purges bridge peer caches, and removes its
     * synthetic dialogs from the Telegram UI storage. Other accounts are
     * untouched. Server-side data on Shad is not deleted.
     */
    public static void removeAccountEverywhere(String localAccountId) {
        try {
            ShadDatabase database = db();
            List<Long> dialogIds = new ArrayList<>();
            if (database != null) {
                for (int archive = 0; archive <= 2; archive++) {
                    for (ShadModels.ShadConversation conv : database.getUnifiedInbox(archive)) {
                        if (localAccountId.equals(conv.localAccountId)) {
                            ShadDatabase.PeerRecord peer = database.getPeerByGuid(
                                    localAccountId, conv.shadChatId);
                            if (peer != null) {
                                dialogIds.add(dialogIdForRecord(peer, conv.chatType));
                            }
                        }
                    }
                }
            }
            String prefix = localAccountId + ":";
            peersByKey.keySet().removeIf(k -> k.startsWith(prefix));
            peersById.values().removeIf(p -> localAccountId.equals(p.localAccountId));
            seededMaxByConv.keySet().removeIf(k -> k.startsWith(prefix));
            notifyBaselineByConv.keySet().removeIf(k -> k.startsWith(prefix));
            lastOpenedAt.keySet().removeIf(k -> k.startsWith(prefix));
            ShadSyncEngine.getInstance().stopAccount(localAccountId);
            ShadAccountRegistry.getInstance().removeAccount(localAccountId);
            AndroidUtilities.runOnUIThread(() -> {
                for (Long did : dialogIds) {
                    try {
                        mc().deleteDialog(did, 0);
                    } catch (Throwable ignored) {
                    }
                }
                NotificationCenter.getInstance(0).postNotificationName(
                        NotificationCenter.dialogsNeedReload);
                ensureActivated();
            });
        } catch (Throwable t) {
            FileLog.e("xart shad removeAccountEverywhere failed", t);
        }
    }

    // ------------------------------------------------------------- archives

    /** Mirrors DialogsActivity's private action ids for archive actions. */
    public static final int ACTION_TG_ARCHIVE = 105;
    public static final int ACTION_TG_ARCHIVE2 = 107;
    public static final int ACTION_SHAD_ARCHIVE2 = 9003;
    public static final int ACTION_SHAD_RESTORE = 9004;

    public static ShadModels.ArchiveType archiveTypeOfDialog(long dialogId) {
        ShadDatabase.PeerRecord peer = resolveByDialogId(dialogId);
        ShadDatabase database = db();
        if (peer == null || database == null) {
            return ShadModels.ArchiveType.NONE;
        }
        ShadModels.ShadConversation conv = database.getConversation(
                peer.localAccountId, peer.shadGuid);
        return conv != null && conv.archiveType != null
                ? conv.archiveType : ShadModels.ArchiveType.NONE;
    }

    public static void moveDialogToArchive(long dialogId, ShadModels.ArchiveType type) {
        ShadDatabase.PeerRecord peer = resolveByDialogId(dialogId);
        if (peer == null) {
            return;
        }
        ShadModels.ConversationKey key = new ShadModels.ConversationKey(
                peer.localAccountId, peer.shadGuid);
        UnifiedInboxController.getInstance().moveToArchive(key, type);
        refreshDialogRow(key);
    }

    /**
     * Handles DialogsActivity archive actions for selections consisting
     * entirely of Shad dialogs. Returns true when handled (Archive1/2 are
     * local metadata only; the server conversation is never deleted).
     */
    public static boolean handleDialogsArchiveAction(ArrayList<Long> selectedDialogs, int action) {
        if (selectedDialogs == null || selectedDialogs.isEmpty()) {
            return false;
        }
        if (action != ACTION_TG_ARCHIVE && action != ACTION_TG_ARCHIVE2
                && action != ACTION_SHAD_ARCHIVE2 && action != ACTION_SHAD_RESTORE) {
            return false;
        }
        ShadDatabase database = db();
        if (database == null) {
            return false;
        }
        List<ShadModels.ConversationKey> keys = new ArrayList<>();
        for (Long dialogId : selectedDialogs) {
            ShadDatabase.PeerRecord peer = resolveByDialogId(dialogId);
            if (peer == null) {
                return false;
            }
            keys.add(new ShadModels.ConversationKey(peer.localAccountId, peer.shadGuid));
        }
        for (ShadModels.ConversationKey key : keys) {
            ShadModels.ShadConversation conv = database.getConversation(
                    key.localAccountId, key.shadChatId);
            ShadModels.ArchiveType current = conv != null && conv.archiveType != null
                    ? conv.archiveType : ShadModels.ArchiveType.NONE;
            ShadModels.ArchiveType target;
            if (action == ACTION_SHAD_ARCHIVE2) {
                target = ShadModels.ArchiveType.ARCHIVE_2;
            } else if (action == ACTION_SHAD_RESTORE) {
                target = ShadModels.ArchiveType.NONE;
            } else {
                target = current == ShadModels.ArchiveType.NONE
                        ? ShadModels.ArchiveType.ARCHIVE_1
                        : ShadModels.ArchiveType.NONE;
            }
            UnifiedInboxController.getInstance().moveToArchive(key, target);
            refreshDialogRow(key);
        }
        return true;
    }

    // ------------------------------------------------------------- small helpers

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
        Iterator<String> names = obj.keys();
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
