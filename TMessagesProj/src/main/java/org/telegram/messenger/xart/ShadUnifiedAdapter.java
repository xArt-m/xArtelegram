/*
 * xA Sh — Unified Inbox adapter (Telegram UI shell <-> Shad data).
 *
 * ONE DialogsActivity shows the private conversations of EVERY connected
 * Shad account, sorted by last activity, without any account switching.
 * Shad data is mapped onto the Telegram UI shell through synthetic TLRPC
 * objects stored in the shell account-0 storage (pure display adapter):
 * no MTProto request is ever issued for them, and every operation is
 * executed on the owning Shad account through the real Shad API.
 *
 * Identity model (collision-free, persisted):
 *   conversationKey = accountId + "|" + objectGuid        -> dialogId (signed long)
 *   messageKey      = accountId + "|" + objectGuid + "|" + shadMessageId -> synth int id
 * Synthetic user ids start at 4.0e12, group chats at 4.2e12, channels at
 * 4.3e12 (real Telegram ids never reach these ranges in practice).
 * The shell account-0 "current user" is the FIRST Shad account's self user,
 * which is what makes the stock Telegram screens render at all; outgoing
 * messages from other Shad accounts carry out=true so they render on the
 * correct side regardless.
 */

package org.telegram.messenger.xart;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.shad.ShadAccount;
import org.telegram.messenger.shad.ShadAccountManager;
import org.telegram.messenger.shad.ShadAuth;
import org.telegram.messenger.shad.ShadConfig;
import org.telegram.messenger.shad.ShadMedia;
import org.telegram.messenger.shad.ShadMessaging;
import org.telegram.messenger.shad.ShadModels;
import org.telegram.messenger.shad.ShadUpdates;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ShadUnifiedAdapter implements ShadUpdates.Listener {

    public static final int SHELL_ACCOUNT = 0;

    private static final String PREFS = "xart_sh_synth";
    private static final String KEY_STATE = "state_v1";
    private static final long USER_BASE = 4_000_000_000_000L;
    private static final long CHAT_BASE = 4_200_000_000_000L;
    private static final long CHANNEL_BASE = 4_300_000_000_000L;
    private static final int HISTORY_LIMIT = 30;

    private static ShadUnifiedAdapter instance;

    private final Context appContext;
    private final SharedPreferences prefs;

    // persisted registry
    private final Map<String, Long> convToDialog = new HashMap<>();
    private final Map<String, Long> selfToSynth = new HashMap<>();
    private final Map<String, Integer> msgToSynth = new HashMap<>();
    private final Map<String, Integer> msgCounters = new HashMap<>();
    private long userCounter;
    private long chatCounter;
    private long channelCounter;

    // in-memory indexes
    private final Map<Long, String[]> dialogToConv = new HashMap<>();      // dialogId -> {accountId, guid}
    private final Map<String, String> synthMsgToShad = new HashMap<>();    // convKey|synthInt -> shadMsgId
    private final Map<String, ShadModels.ShadChat> chatCache = new HashMap<>();
    private final Set<String> seededAccounts = new HashSet<>();
    private boolean listenerRegistered;
    private boolean shellSelfSet;

    // Locally tracked reaction emojis per message (convKey|synthMsgId -> set),
    // used to diff stock-UI reaction toggles into real Shad Add/Remove calls.
    // Reactions made from other devices are UNKNOWN until reported by the server.
    private final Map<String, Set<String>> localReactions = new HashMap<>();
    private final Map<String, Long> lastTypingSentMs = new HashMap<>();
    // Persisted peer profiles (accountId|guid -> {first,last,username,phone}):
    // display names/phone survive restarts and list payloads that omit them.
    private final Map<String, String[]> profileCache = new HashMap<>();

    public static synchronized ShadUnifiedAdapter getInstance(@NonNull Context context) {
        if (instance == null) {
            instance = new ShadUnifiedAdapter(context.getApplicationContext());
        }
        return instance;
    }

    private ShadUnifiedAdapter(@NonNull Context context) {
        this.appContext = context;
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
    }

    // ------------------------------------------------------------------ state

    private void load() {
        try {
            String raw = prefs.getString(KEY_STATE, null);
            if (TextUtils.isEmpty(raw)) {
                return;
            }
            JSONObject o = new JSONObject(raw);
            userCounter = o.optLong("userCounter", 0);
            chatCounter = o.optLong("chatCounter", 0);
            channelCounter = o.optLong("channelCounter", 0);
            JSONObject conv = o.optJSONObject("conv");
            if (conv != null) {
                Iterator<String> it = conv.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    convToDialog.put(k, conv.optLong(k, 0));
                }
            }
            JSONObject self = o.optJSONObject("self");
            if (self != null) {
                Iterator<String> it = self.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    selfToSynth.put(k, self.optLong(k, 0));
                }
            }
            JSONObject msgs = o.optJSONObject("msgs");
            if (msgs != null) {
                Iterator<String> it = msgs.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    msgToSynth.put(k, msgs.optInt(k, 0));
                }
            }
            JSONObject ctrs = o.optJSONObject("ctrs");
            if (ctrs != null) {
                Iterator<String> it = ctrs.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    msgCounters.put(k, ctrs.optInt(k, 0));
                }
            }
            JSONObject profiles = o.optJSONObject("profiles");
            if (profiles != null) {
                Iterator<String> it = profiles.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONObject pr = profiles.optJSONObject(k);
                    if (pr != null) {
                        profileCache.put(k, new String[]{
                                pr.optString("f", ""), pr.optString("l", ""),
                                pr.optString("u", ""), pr.optString("p", "")});
                    }
                }
            }
            rebuildIndexes();
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    private void rebuildIndexes() {
        dialogToConv.clear();
        synthMsgToShad.clear();
        for (Map.Entry<String, Long> e : convToDialog.entrySet()) {
            String[] parts = e.getKey().split("\\|", 2);
            if (parts.length == 2) {
                dialogToConv.put(e.getValue(), parts);
            }
        }
        for (Map.Entry<String, Integer> e : msgToSynth.entrySet()) {
            String k = e.getKey();
            int last = k.lastIndexOf('|');
            if (last > 0) {
                synthMsgToShad.put(k.substring(0, last) + "|" + e.getValue(), k.substring(last + 1));
            }
        }
    }

    private synchronized void persist() {
        try {
            JSONObject o = new JSONObject();
            o.put("userCounter", userCounter);
            o.put("chatCounter", chatCounter);
            o.put("channelCounter", channelCounter);
            JSONObject conv = new JSONObject();
            for (Map.Entry<String, Long> e : convToDialog.entrySet()) {
                conv.put(e.getKey(), e.getValue());
            }
            o.put("conv", conv);
            JSONObject self = new JSONObject();
            for (Map.Entry<String, Long> e : selfToSynth.entrySet()) {
                self.put(e.getKey(), e.getValue());
            }
            o.put("self", self);
            JSONObject msgs = new JSONObject();
            for (Map.Entry<String, Integer> e : msgToSynth.entrySet()) {
                msgs.put(e.getKey(), e.getValue());
            }
            o.put("msgs", msgs);
            JSONObject ctrs = new JSONObject();
            for (Map.Entry<String, Integer> e : msgCounters.entrySet()) {
                ctrs.put(e.getKey(), e.getValue());
            }
            o.put("ctrs", ctrs);
            JSONObject profiles = new JSONObject();
            for (Map.Entry<String, String[]> e : profileCache.entrySet()) {
                JSONObject pr = new JSONObject();
                pr.put("f", e.getValue()[0]);
                pr.put("l", e.getValue()[1]);
                pr.put("u", e.getValue()[2]);
                pr.put("p", e.getValue()[3]);
                profiles.put(e.getKey(), pr);
            }
            o.put("profiles", profiles);
            prefs.edit().putString(KEY_STATE, o.toString()).apply();
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    // ------------------------------------------------------------- id mapping

    private static String convKey(@NonNull String accountId, @NonNull String guid) {
        return accountId + "|" + guid;
    }

    private synchronized long dialogIdFor(@NonNull String accountId, @NonNull ShadModels.ShadChat chat) {
        String key = convKey(accountId, chat.chatGuid);
        Long existing = convToDialog.get(key);
        if (existing != null) {
            return existing;
        }
        long id;
        if (chat.type == 1) {
            id = -(CHAT_BASE + (++chatCounter));
        } else if (chat.type == 2) {
            id = -(CHANNEL_BASE + (++channelCounter));
        } else {
            id = USER_BASE + (++userCounter);
        }
        convToDialog.put(key, id);
        dialogToConv.put(id, new String[]{accountId, chat.chatGuid});
        chatCache.put(key, chat);
        persist();
        return id;
    }

    private synchronized long selfSynthId(@NonNull String accountId) {
        Long existing = selfToSynth.get(accountId);
        if (existing != null) {
            return existing;
        }
        long id = USER_BASE + (++userCounter);
        selfToSynth.put(accountId, id);
        persist();
        return id;
    }

    private synchronized int synthMsgId(@NonNull String accountId, @NonNull String guid, @NonNull String shadMsgId) {
        String key = accountId + "|" + guid + "|" + shadMsgId;
        Integer existing = msgToSynth.get(key);
        if (existing != null) {
            return existing;
        }
        String ck = convKey(accountId, guid);
        int next = msgCounters.getOrDefault(ck, 0) + 1;
        msgCounters.put(ck, next);
        msgToSynth.put(key, next);
        synthMsgToShad.put(ck + "|" + next, shadMsgId);
        persist();
        return next;
    }

    @Nullable
    public synchronized String shadMsgIdForSynth(long dialogId, int synthMsgId) {
        String[] conv = dialogToConv.get(dialogId);
        if (conv == null) {
            return null;
        }
        return synthMsgToShad.get(convKey(conv[0], conv[1]) + "|" + synthMsgId);
    }

    public synchronized boolean isShadDialog(long dialogId) {
        return dialogToConv.containsKey(dialogId);
    }

    @Nullable
    public synchronized ShadAccount accountForDialog(long dialogId) {
        String[] conv = dialogToConv.get(dialogId);
        if (conv == null) {
            return null;
        }
        return ShadAccountManager.getInstance(appContext).get(conv[0]);
    }

    @Nullable
    public synchronized String guidForDialog(long dialogId) {
        String[] conv = dialogToConv.get(dialogId);
        return conv != null ? conv[1] : null;
    }

    // --------------------------------------------------------- TLRPC builders

    @NonNull
    private TLRPC.User buildSelfUser(@NonNull ShadAccount account) {
        long id = selfSynthId(account.getId());
        TLRPC.TL_user user = new TLRPC.TL_user();
        user.id = id;
        ShadModels.ShadUser me = null;
        try {
            me = ShadMessaging.getUserInfo(account, null);
        } catch (Exception ignore) {
        }
        String first = me != null ? me.firstName : "";
        String last = me != null ? me.lastName : "";
        if ((first == null || first.isEmpty()) && (last == null || last.isEmpty())) {
            // Real-data fallback so the shell self never renders nameless.
            first = me != null && me.phoneNumber != null && !me.phoneNumber.isEmpty()
                    ? me.phoneNumber : account.session.phoneNumber;
            if (first == null || first.isEmpty()) {
                first = "xA Sh";
            }
        }
        user.first_name = first;
        user.last_name = last;
        user.username = me != null ? me.username : null;
        user.phone = me != null ? me.phoneNumber : account.session.phoneNumber;
        user.photo = new TLRPC.TL_userProfilePhotoEmpty();
        user.status = new TLRPC.TL_userStatusOnline();
        user.self = true;
        user.verified = me != null && me.verified;
        return user;
    }

    private synchronized void ensureShellSelf(@NonNull ShadAccount account) {
        if (shellSelfSet) {
            return;
        }
        try {
            TLRPC.User self = buildSelfUser(account);
            ArrayList<TLRPC.User> selfList = new ArrayList<>();
            selfList.add(self);
            MessagesController.getInstance(SHELL_ACCOUNT).putUsers(selfList, false);
            UserConfig.getInstance(SHELL_ACCOUNT).setCurrentUser(self);
            UserConfig.getInstance(SHELL_ACCOUNT).saveConfig(true);
            shellSelfSet = true;
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    @NonNull
    private TLRPC.Peer peerFor(@NonNull ShadModels.ShadChat chat, long dialogId) {
        if (chat.type == 1) {
            TLRPC.TL_peerChat peer = new TLRPC.TL_peerChat();
            peer.chat_id = -dialogId;
            return peer;
        }
        if (chat.type == 2) {
            TLRPC.TL_peerChannel peer = new TLRPC.TL_peerChannel();
            peer.channel_id = -dialogId;
            return peer;
        }
        TLRPC.TL_peerUser peer = new TLRPC.TL_peerUser();
        peer.user_id = dialogId;
        return peer;
    }

    private static String profileKey(@NonNull String accountId, @NonNull String guid) {
        return accountId + "|" + guid;
    }

    private synchronized void rememberProfile(@NonNull String accountId, @NonNull String guid,
                                              @NonNull String first, @NonNull String last,
                                              @NonNull String username, @NonNull String phone) {
        String key = profileKey(accountId, guid);
        String[] prev = profileCache.get(key);
        String[] next = new String[]{
                !first.isEmpty() ? first : (prev != null ? prev[0] : ""),
                !last.isEmpty() ? last : (prev != null ? prev[1] : ""),
                !username.isEmpty() ? username : (prev != null ? prev[2] : ""),
                !phone.isEmpty() ? phone : (prev != null ? prev[3] : "")};
        if (prev == null || !java.util.Arrays.equals(prev, next)) {
            profileCache.put(key, next);
            persist();
        }
    }

    /**
     * Fill missing display data for a chat from the profile cache / server.
     * Background seeding threads only. A profile-fetch failure is logged and
     * is NEVER treated as a deleted account — buildPeerUser falls back to
     * other real identifiers (username/phone/guid).
     */
    private void enrichChat(@NonNull ShadAccount account, @NonNull ShadModels.ShadChat chat) {
        if (chat.chatGuid == null) {
            return;
        }
        String accountId = account.getId();
        if (chat.type == 0) {
            synchronized (this) {
                String[] cached = profileCache.get(profileKey(accountId, chat.chatGuid));
                if (cached != null) {
                    if (TextUtils.isEmpty(chat.title)) {
                        chat.title = (cached[0] + " " + cached[1]).trim();
                    }
                    if (TextUtils.isEmpty(chat.username)) {
                        chat.username = cached[2].isEmpty() ? null : cached[2];
                    }
                    if (TextUtils.isEmpty(chat.phone)) {
                        chat.phone = cached[3].isEmpty() ? null : cached[3];
                    }
                }
            }
            if (TextUtils.isEmpty(chat.title) && TextUtils.isEmpty(chat.username)
                    && TextUtils.isEmpty(chat.phone)) {
                try {
                    String peerGuid = !TextUtils.isEmpty(chat.peerUserGuid) ? chat.peerUserGuid : chat.chatGuid;
                    ShadModels.ShadUser u = ShadMessaging.getUserInfo(account, peerGuid);
                    if (u != null) {
                        String name = ((u.firstName != null ? u.firstName : "") + " "
                                + (u.lastName != null ? u.lastName : "")).trim();
                        if (!name.isEmpty()) {
                            chat.title = name;
                        }
                        if (TextUtils.isEmpty(chat.username)) {
                            chat.username = u.username;
                        }
                        if (TextUtils.isEmpty(chat.phone)) {
                            chat.phone = u.phoneNumber;
                        }
                        rememberProfile(accountId, chat.chatGuid,
                                u.firstName != null ? u.firstName : "",
                                u.lastName != null ? u.lastName : "",
                                u.username != null ? u.username : "",
                                u.phoneNumber != null ? u.phoneNumber : "");
                    }
                } catch (Exception e) {
                    FileLog.e("shad profile fetch failed (not treated as deleted): " + e.getMessage());
                }
            } else if (!TextUtils.isEmpty(chat.title) || !TextUtils.isEmpty(chat.username)) {
                rememberProfile(accountId, chat.chatGuid, chat.title != null ? chat.title : "", "",
                        chat.username != null ? chat.username : "",
                        chat.phone != null ? chat.phone : "");
            }
        } else if (chat.type == 1 && TextUtils.isEmpty(chat.title)) {
            try {
                ShadModels.ShadChat info = ShadMessaging.getGroupInfo(account, chat.chatGuid);
                if (info != null && !TextUtils.isEmpty(info.title)) {
                    chat.title = info.title;
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        } else if (chat.type == 2 && TextUtils.isEmpty(chat.title)) {
            try {
                ShadModels.ShadChat info = ShadMessaging.getChannelInfo(account, chat.chatGuid);
                if (info != null && !TextUtils.isEmpty(info.title)) {
                    chat.title = info.title;
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }

    /**
     * Unified contacts: fetch this account's Shad contacts and seed them
     * into the single shared inbox. Existing conversations are refreshed
     * (peer user incl. contact flag), new contacts appear as conversations.
     * A sync failure is logged and leaves existing state untouched — no
     * contact is ever dropped because of a transient fetch error.
     */
    private void syncContacts(@NonNull ShadAccount account) {
        List<ShadModels.ShadUser> contacts;
        try {
            contacts = ShadMessaging.getContacts(account);
        } catch (Exception e) {
            FileLog.e("shad contacts sync failed: " + e.getMessage());
            return;
        }
        for (ShadModels.ShadUser u : contacts) {
            if (u == null || TextUtils.isEmpty(u.userGuid)) {
                continue;
            }
            String first = u.firstName != null ? u.firstName : "";
            String last = u.lastName != null ? u.lastName : "";
            String name = (first + " " + last).trim();
            rememberProfile(account.getId(), u.userGuid, first, last,
                    u.username != null ? u.username : "",
                    u.phoneNumber != null ? u.phoneNumber : "");
            ShadModels.ShadChat existing;
            synchronized (this) {
                existing = chatCache.get(convKey(account.getId(), u.userGuid));
            }
            if (existing != null) {
                try {
                    existing.contact = true;
                    if (TextUtils.isEmpty(existing.title) && !name.isEmpty()) {
                        existing.title = name;
                    }
                    if (TextUtils.isEmpty(existing.username)) {
                        existing.username = u.username;
                    }
                    if (TextUtils.isEmpty(existing.phone)) {
                        existing.phone = u.phoneNumber;
                    }
                    long did = dialogIdFor(account.getId(), existing);
                    TLRPC.User peer = buildPeerUser(existing, did);
                    if (peer != null) {
                        ArrayList<TLRPC.User> list = new ArrayList<>();
                        list.add(peer);
                        MessagesController.getInstance(SHELL_ACCOUNT).putUsers(list, false);
                    }
                } catch (Exception e) {
                    FileLog.e(e);
                }
                continue;
            }
            ShadModels.ShadChat chat = new ShadModels.ShadChat();
            chat.chatGuid = u.userGuid;
            chat.peerUserGuid = u.userGuid;
            chat.type = 0;
            chat.title = name;
            chat.username = u.username;
            chat.phone = u.phoneNumber;
            chat.contact = true;
            try {
                seedChat(account, chat, false);
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }

    @Nullable
    // ------------------------------------------------------- account ownership

    /**
     * xA Sh (U3): which Shad account owns this synthetic conversation, rendered as a
     * subtle badge next to the peer name. Returned only when MORE THAN ONE account is
     * connected — a single-account setup keeps the untouched stock look. The label is
     * derived from real session data (phone tail), never invented.
     */
    @Nullable
    private synchronized String accountBadge(long dialogId) {
        try {
            ShadAccountManager manager = ShadAccountManager.getInstance(appContext);
            if (manager == null || manager.size() < 2) {
                return null;
            }
            String[] conv = dialogToConv.get(dialogId);
            if (conv == null || conv[0] == null) {
                return null;
            }
            ShadAccount account = manager.get(conv[0]);
            if (account == null) {
                return null;
            }
            String phone = account.session != null ? account.session.phoneNumber : null;
            if (!TextUtils.isEmpty(phone) && phone.length() >= 4) {
                return "…" + phone.substring(phone.length() - 4);
            }
            String label = account.getLabel();
            return TextUtils.isEmpty(label) ? null : label;
        } catch (Throwable ignore) {
            return null;
        }
    }

    /** Appends the account badge to a display name, keeping the name itself intact. */
    @NonNull
    private static String withAccountBadge(@Nullable String name, @Nullable String badge) {
        String base = name == null ? "" : name.trim();
        if (badge == null) {
            return base;
        }
        return base.isEmpty() ? badge : base + " · " + badge;
    }

    private TLRPC.User buildPeerUser(@NonNull ShadModels.ShadChat chat, long dialogId) {
        if (chat.type == 1 || chat.type == 2) {
            return null;
        }
        TLRPC.TL_user user = new TLRPC.TL_user();
        user.id = dialogId;
        String title = chat.title != null ? chat.title.trim() : "";
        int sp = title.indexOf(' ');
        if (sp > 0) {
            user.first_name = title.substring(0, sp);
            user.last_name = title.substring(sp + 1).trim();
        } else {
            user.first_name = title;
            user.last_name = "";
        }
        // Never leave an empty display name (the stock UI renders it as
        // "Deleted Account"). Fall back through REAL identifiers only:
        // username, then phone, then a short form of the peer GUID.
        // A failed profile fetch must not look like a deleted account.
        if (user.first_name == null || user.first_name.isEmpty()) {
            if (!TextUtils.isEmpty(chat.username)) {
                user.first_name = chat.username;
            } else if (!TextUtils.isEmpty(chat.phone)) {
                user.first_name = chat.phone;
            } else if (!TextUtils.isEmpty(chat.chatGuid)) {
                user.first_name = chat.chatGuid.length() > 8
                        ? chat.chatGuid.substring(0, 8) : chat.chatGuid;
            } else {
                user.first_name = "User";
            }
        }
        user.contact = chat.contact;
        user.phone = chat.phone;
        user.username = chat.username;
        // xA Sh (U3): subtle owning-account badge (multi-account only); see accountBadge().
        user.last_name = withAccountBadge(user.last_name, accountBadge(dialogId));
        user.photo = new TLRPC.TL_userProfilePhotoEmpty();
        TLRPC.TL_userStatusOffline status = new TLRPC.TL_userStatusOffline();
        status.expires = (int) (System.currentTimeMillis() / 1000);
        user.status = status;
        user.bot = chat.type == 3;
        return user;
    }

    @Nullable
    private TLRPC.Chat buildPeerChat(@NonNull ShadModels.ShadChat chat, long dialogId) {
        if (chat.type == 0 || chat.type == 3) {
            return null;
        }
        TLRPC.Chat result;
        if (chat.type == 2) {
            TLRPC.TL_channel channel = new TLRPC.TL_channel();
            channel.broadcast = true;
            result = channel;
        } else {
            result = new TLRPC.TL_chat();
        }
        result.id = -dialogId;
        result.title = withAccountBadge(chat.title != null ? chat.title : "", accountBadge(dialogId));
        result.username = chat.username;
        result.photo = new TLRPC.TL_chatPhotoEmpty();
        result.participants_count = 0;
        result.date = (int) (System.currentTimeMillis() / 1000);
        result.version = 1;
        return result;
    }

    @NonNull
    private TLRPC.Message toTlMessage(@NonNull ShadAccount account, @NonNull String guid,
                                      @NonNull ShadModels.ShadMessage m) {
        String accountId = account.getId();
        long dialogId = convToDialog.getOrDefault(convKey(accountId, guid), 0L);
        ShadModels.ShadChat chat = chatCache.get(convKey(accountId, guid));

        TLRPC.TL_message msg = new TLRPC.TL_message();
        msg.id = synthMsgId(accountId, guid, m.messageId != null ? m.messageId : "");
        msg.date = m.date > 0 ? (int) m.date : (int) (System.currentTimeMillis() / 1000);
        msg.message = m.text != null ? m.text : "";

        TLRPC.Peer peer;
        if (chat != null) {
            peer = peerFor(chat, dialogId);
        } else {
            TLRPC.TL_peerUser p = new TLRPC.TL_peerUser();
            p.user_id = dialogId;
            peer = p;
        }
        msg.peer_id = peer;

        boolean fromSelf = m.outgoing
                || (account.session.userGuid != null && account.session.userGuid.equals(m.senderGuid));
        TLRPC.TL_peerUser from = new TLRPC.TL_peerUser();
        from.user_id = fromSelf ? selfSynthId(accountId) : dialogId;
        msg.from_id = from;
        msg.out = fromSelf;

        if (!TextUtils.isEmpty(m.replyToMessageId)) {
            TLRPC.TL_messageReplyHeader header = new TLRPC.TL_messageReplyHeader();
            header.reply_to_msg_id = synthMsgId(accountId, guid, m.replyToMessageId);
            msg.reply_to = header;
        }

        if (!TextUtils.isEmpty(m.fileId)) {
            TLRPC.TL_messageMediaDocument media = new TLRPC.TL_messageMediaDocument();
            TLRPC.TL_document doc = new TLRPC.TL_document();
            doc.id = fileSynthId(accountId, m);
            doc.dc_id = 1;
            doc.size = m.fileSize;
            doc.mime_type = !TextUtils.isEmpty(m.mimeType) ? m.mimeType : "application/octet-stream";
            doc.file_reference = new byte[0];
            doc.date = msg.date;
            TLRPC.TL_documentAttributeFilename attr = new TLRPC.TL_documentAttributeFilename();
            attr.file_name = !TextUtils.isEmpty(m.fileName) ? m.fileName : "file";
            doc.attributes.add(attr);
            media.document = doc;
            msg.media = media;
        }
        return msg;
    }

    private long fileSynthId(@NonNull String accountId, @NonNull ShadModels.ShadMessage m) {
        String raw = accountId + "|" + m.fileId + "|" + (m.accessHashRec != null ? m.accessHashRec : "");
        long h = 0;
        for (int i = 0; i < raw.length(); i++) {
            h = h * 31 + raw.charAt(i);
        }
        return 5_000_000_000_000L + Math.abs(h % 900_000_000_000L);
    }

    // -------------------------------------------------------------- seeding

    public void seedAllAsync() {
        synchronized (this) {
            if (!listenerRegistered) {
                ShadUpdates.getInstance().addListener(this);
                listenerRegistered = true;
            }
        }
        new Thread(() -> {
            try {
                for (ShadAccount account : ShadAccountManager.getInstance(appContext).getAll()) {
                    if (account.session.authenticated) {
                        seedAccount(account);
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
            reloadDialogsUi();
        }, "shad-seed").start();
    }

    private void seedAccount(@NonNull ShadAccount account) {
        ensureShellSelf(account);
        List<ShadModels.ShadChat> chats;
        try {
            chats = ShadMessaging.getChats(account);
        } catch (ShadConfig.ShadException e) {
            FileLog.e("seed getChats failed: " + e.getMessage());
            return;
        }
        for (ShadModels.ShadChat chat : chats) {
            if (chat.chatGuid == null) {
                continue;
            }
            try {
                seedChat(account, chat, true);
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        syncContacts(account);
        synchronized (this) {
            seededAccounts.add(account.getId());
        }
    }

    private void seedChat(@NonNull ShadAccount account, @NonNull ShadModels.ShadChat chat, boolean fetchHistory) {
        enrichChat(account, chat);
        long dialogId = dialogIdFor(account.getId(), chat);
        synchronized (this) {
            chatCache.put(convKey(account.getId(), chat.chatGuid), chat);
        }

        ArrayList<TLRPC.Message> tlMessages = new ArrayList<>();
        ShadModels.ShadMessage top = null;
        if (fetchHistory) {
            try {
                List<ShadModels.ShadMessage> history = ShadMessaging.getHistory(account, chat.chatGuid, 0, HISTORY_LIMIT);
                history.sort(Comparator.comparingLong((ShadModels.ShadMessage m) -> m.date));
                for (ShadModels.ShadMessage m : history) {
                    if (TextUtils.isEmpty(m.messageId)) {
                        continue;
                    }
                    tlMessages.add(toTlMessage(account, chat.chatGuid, m));
                    top = m;
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }

        if (!tlMessages.isEmpty()) {
            MessagesStorage.getInstance(SHELL_ACCOUNT)
                    .putMessages(tlMessages, false, true, false, 0, 0, 0);
            if (top != null) {
                try {
                    ShadMessaging.markAsRead(account, chat.chatGuid, top.messageId);
                } catch (Exception ignore) {
                }
            }
        }

        TLRPC.TL_dialog dialog = new TLRPC.TL_dialog();
        dialog.id = dialogId;
        dialog.peer = peerFor(chat, dialogId);
        dialog.folder_id = 0;
        dialog.unread_count = chat.unreadCount;
        dialog.notify_settings = new TLRPC.TL_peerNotifySettings();
        if (top != null) {
            dialog.top_message = synthMsgId(account.getId(), chat.chatGuid, top.messageId);
            dialog.last_message_date = (int) top.date;
        } else {
            dialog.top_message = 0;
            dialog.last_message_date = (int) chat.lastMessageDate;
        }

        TLRPC.TL_messages_dialogs md = new TLRPC.TL_messages_dialogs();
        md.dialogs.add(dialog);
        TLRPC.User peerUser = buildPeerUser(chat, dialogId);
        if (peerUser != null) {
            md.users.add(peerUser);
            ArrayList<TLRPC.User> userList = new ArrayList<>();
            userList.add(peerUser);
            MessagesController.getInstance(SHELL_ACCOUNT).putUsers(userList, false);
        }
        TLRPC.Chat peerChat = buildPeerChat(chat, dialogId);
        if (peerChat != null) {
            md.chats.add(peerChat);
            MessagesController.getInstance(SHELL_ACCOUNT).putChat(peerChat, false);
        }
        MessagesStorage.getInstance(SHELL_ACCOUNT).putDialogs(md, 0);
    }

    private void reloadDialogsUi() {
        AndroidUtilities.runOnUIThread(() -> {
            try {
                MessagesController.getInstance(SHELL_ACCOUNT).loadDialogs(0, 0, 100, false);
                NotificationCenter.getInstance(SHELL_ACCOUNT)
                        .postNotificationName(NotificationCenter.dialogsNeedReload);
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    // ------------------------------------------------------- live updates

    @Override
    public void onNewMessages(@NonNull String accountId, @NonNull List<ShadModels.ShadMessage> messages) {
        ShadAccount account = ShadAccountManager.getInstance(appContext).get(accountId);
        if (account == null) {
            return;
        }
        Map<String, List<ShadModels.ShadMessage>> byChat = new HashMap<>();
        for (ShadModels.ShadMessage m : messages) {
            if (TextUtils.isEmpty(m.chatGuid) || TextUtils.isEmpty(m.messageId)) {
                continue;
            }
            byChat.computeIfAbsent(m.chatGuid, k -> new ArrayList<>()).add(m);
        }
        for (Map.Entry<String, List<ShadModels.ShadMessage>> e : byChat.entrySet()) {
            try {
                String key = convKey(accountId, e.getKey());
                ShadModels.ShadChat chat;
                synchronized (this) {
                    chat = chatCache.get(key);
                }
                if (chat == null) {
                    // Unknown conversation: fetch the chat list once to learn its meta.
                    for (ShadModels.ShadChat c : ShadMessaging.getChats(account)) {
                        if (e.getKey().equals(c.chatGuid)) {
                            chat = c;
                            break;
                        }
                    }
                }
                if (chat == null) {
                    continue;
                }
                enrichChat(account, chat);
                long dialogId = dialogIdFor(accountId, chat);
                ArrayList<TLRPC.Message> tlMessages = new ArrayList<>();
                ArrayList<MessageObject> messageObjects = new ArrayList<>();
                for (ShadModels.ShadMessage m : e.getValue()) {
                    TLRPC.Message tl = toTlMessage(account, e.getKey(), m);
                    tlMessages.add(tl);
                    messageObjects.add(new MessageObject(SHELL_ACCOUNT, tl, false, false));
                }
                MessagesStorage.getInstance(SHELL_ACCOUNT)
                        .putMessages(tlMessages, false, true, false, 0, 0, 0);
                try {
                    ShadModels.ShadMessage lastMsg = e.getValue().get(e.getValue().size() - 1);
                    if (!lastMsg.outgoing && !TextUtils.isEmpty(lastMsg.messageId)) {
                        ShadMessaging.markAsRead(account, e.getKey(), lastMsg.messageId);
                    }
                } catch (Exception ignore) {
                }
                final long did = dialogId;
                AndroidUtilities.runOnUIThread(() -> {
                    try {
                        MessagesController.getInstance(SHELL_ACCOUNT)
                                .updateInterfaceWithMessages(did, messageObjects, 0);
                    } catch (Exception ex) {
                        FileLog.e(ex);
                    }
                });
            } catch (Exception ex) {
                FileLog.e(ex);
            }
        }
    }

    @Override
    public void onStatusChanged(@NonNull String accountId, @NonNull ShadAccount.Status status, @Nullable String error) {
        if (status == ShadAccount.Status.CONNECTED) {
            boolean already;
            synchronized (this) {
                already = seededAccounts.contains(accountId);
            }
            if (!already) {
                ShadAccount account = ShadAccountManager.getInstance(appContext).get(accountId);
                if (account != null) {
                    new Thread(() -> {
                        try {
                            seedAccount(account);
                        } catch (Exception e) {
                            FileLog.e(e);
                        }
                        reloadDialogsUi();
                    }, "shad-seed-live").start();
                }
            }
        }
    }

    // ----------------------------------------------------------------- send

    /**
     * Executes a Telegram-shell send on the OWNING Shad account. Called from
     * SendMessagesHelper for synthetic Shad dialogs only. The message appears
     * in the chat after the real server acknowledgement (no fake bubble).
     */
    public void handleSend(@NonNull SendMessagesHelper.SendMessageParams params) {
        final long dialogId = params.peer;
        final ShadAccount account = accountForDialog(dialogId);
        final String guid = guidForDialog(dialogId);
        if (account == null || guid == null) {
            toast("Shad send failed: unknown conversation");
            return;
        }
        final String replyShadId = params.replyToMsg != null
                ? shadMsgIdForSynth(dialogId, params.replyToMsg.getId()) : null;
        final String path = params.path;
        final boolean isMedia = path != null && new File(path).exists();
        final String text = params.message != null ? params.message : "";
        final String caption = params.caption != null ? params.caption : "";

        new Thread(() -> {
            ShadModels.ShadMessage sent = null;
            try {
                if (isMedia) {
                    File file = new File(path);
                    String type = params.photo != null ? "Image" : "File";
                    ShadMedia.FileRef ref = ShadMedia.uploadFile(account, file, null, null);
                    sent = ShadMedia.sendUploadedFile(account, guid, ref, type,
                            !TextUtils.isEmpty(caption) ? caption : text, replyShadId);
                } else {
                    sent = ShadMessaging.sendText(account, guid, text, replyShadId);
                }
            } catch (Exception e) {
                FileLog.e(e);
                final String msg = e.getMessage();
                AndroidUtilities.runOnUIThread(() -> toast("Shad send failed: " + msg));
                return;
            }
            if (sent == null || TextUtils.isEmpty(sent.messageId)) {
                AndroidUtilities.runOnUIThread(() -> toast("Shad send failed: empty server response"));
                return;
            }
            try {
                TLRPC.Message tl = toTlMessage(account, guid, sent);
                ArrayList<TLRPC.Message> list = new ArrayList<>();
                list.add(tl);
                MessagesStorage.getInstance(SHELL_ACCOUNT)
                        .putMessages(list, false, true, false, 0, 0, 0);
                ArrayList<MessageObject> objs = new ArrayList<>();
                objs.add(new MessageObject(SHELL_ACCOUNT, tl, false, false));
                AndroidUtilities.runOnUIThread(() -> {
                    try {
                        MessagesController.getInstance(SHELL_ACCOUNT)
                                .updateInterfaceWithMessages(dialogId, objs, 0);
                    } catch (Exception e) {
                        FileLog.e(e);
                    }
                });
                try {
                    ShadMessaging.markAsRead(account, guid, sent.messageId);
                } catch (Exception ignore) {
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }, "shad-send").start();
    }

    /**
     * Edit a synthetic Shad message on the OWNING account via the real Shad
     * editMessage RPC ({object_guid, message_id, text}). Media replacement
     * is not part of the documented Shad edit schema and is rejected by the
     * SendMessagesHelper intercept before reaching this method.
     */
    public void handleEdit(@NonNull MessageObject messageObject, @Nullable java.util.HashMap<String, String> params) {
        final long dialogId = messageObject.getDialogId();
        final ShadAccount account = accountForDialog(dialogId);
        final String guid = guidForDialog(dialogId);
        final String shadId = shadMsgIdForSynth(dialogId, messageObject.getId());
        String newText = messageObject.editingMessage != null ? messageObject.editingMessage.toString() : null;
        if (newText == null && params != null) {
            newText = params.get("message");
        }
        final String text = newText;
        if (account == null || guid == null || shadId == null || text == null) {
            toast("Shad edit failed: unknown message");
            return;
        }
        new Thread(() -> {
            try {
                ShadMessaging.editMessage(account, guid, shadId, text);
            } catch (Exception e) {
                FileLog.e(e);
                final String m = "Shad edit failed: " + e.getMessage();
                AndroidUtilities.runOnUIThread(() -> toast(m));
                return;
            }
            try {
                TLRPC.Message owner = messageObject.messageOwner;
                if (owner != null) {
                    owner.message = text;
                    owner.edit_date = (int) (System.currentTimeMillis() / 1000);
                    owner.flags |= 32768;
                    ArrayList<TLRPC.Message> list = new ArrayList<>();
                    list.add(owner);
                    MessagesStorage.getInstance(SHELL_ACCOUNT).putMessages(list, false, true, false, 0, 0, 0);
                    ArrayList<MessageObject> objs = new ArrayList<>();
                    objs.add(messageObject);
                    AndroidUtilities.runOnUIThread(() -> {
                        try {
                            MessagesController.getInstance(SHELL_ACCOUNT).updateInterfaceWithMessages(dialogId, objs, 0);
                        } catch (Exception ex) {
                            FileLog.e(ex);
                        }
                    });
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }, "shad-edit").start();
    }

    /**
     * Delete synthetic Shad messages on the OWNING account via the real Shad
     * deleteMessages RPC, then mirror the removal locally exactly like the
     * stock flow (storage flags + updateDialogsWithDeletedMessages +
     * messagesDeleted). Local removal happens only for server-confirmed ids.
     */
    public void handleDelete(long dialogId, @NonNull ArrayList<Integer> synthIds, boolean forAll) {
        final ShadAccount account = accountForDialog(dialogId);
        final String guid = guidForDialog(dialogId);
        if (account == null || guid == null) {
            toast("Shad delete failed: unknown conversation");
            return;
        }
        final ArrayList<Integer> idsCopy = new ArrayList<>(synthIds);
        new Thread(() -> {
            ArrayList<Integer> deleted = new ArrayList<>();
            for (Integer synthId : idsCopy) {
                String shadId = shadMsgIdForSynth(dialogId, synthId);
                if (shadId == null) {
                    continue;
                }
                try {
                    ShadMessaging.deleteMessage(account, guid, shadId, forAll);
                    deleted.add(synthId);
                } catch (Exception e) {
                    FileLog.e(e);
                    final String m = "Shad delete failed: " + e.getMessage();
                    AndroidUtilities.runOnUIThread(() -> toast(m));
                }
            }
            if (deleted.isEmpty()) {
                return;
            }
            try {
                MessagesStorage storage = MessagesStorage.getInstance(SHELL_ACCOUNT);
                storage.markMessagesAsDeleted(dialogId, deleted, true, forAll, 0, 0);
                storage.updateDialogsWithDeletedMessages(dialogId, 0, deleted, null);
                final ArrayList<Integer> delCopy = deleted;
                AndroidUtilities.runOnUIThread(() -> {
                    try {
                        NotificationCenter.getInstance(SHELL_ACCOUNT).postNotificationName(
                                NotificationCenter.messagesDeleted, delCopy, 0L, false, false, false, 0);
                    } catch (Exception ex) {
                        FileLog.e(ex);
                    }
                });
            } catch (Exception e) {
                FileLog.e(e);
            }
        }, "shad-delete").start();
    }

    /**
     * Forward synthetic Shad messages to a target Shad dialog on the SAME
     * owning account via the real Shad forwardMessages RPC. Cross-account
     * forwards are skipped with an honest toast (the Shad RPC works within
     * one account's session).
     */
    public void handleForward(@NonNull ArrayList<MessageObject> messages, long targetDialogId) {
        final ShadAccount targetAccount = accountForDialog(targetDialogId);
        final String targetGuid = guidForDialog(targetDialogId);
        if (targetAccount == null || targetGuid == null) {
            toast("Shad forward failed: unknown target conversation");
            return;
        }
        final ArrayList<MessageObject> copy = new ArrayList<>(messages);
        new Thread(() -> {
            for (MessageObject mo : copy) {
                try {
                    long sourceDialogId = mo.getDialogId();
                    ShadAccount sourceAccount = accountForDialog(sourceDialogId);
                    String sourceGuid = guidForDialog(sourceDialogId);
                    String shadId = shadMsgIdForSynth(sourceDialogId, mo.getId());
                    if (sourceAccount == null || sourceGuid == null || shadId == null) {
                        continue;
                    }
                    if (!sourceAccount.getId().equals(targetAccount.getId())) {
                        AndroidUtilities.runOnUIThread(() -> toast("Shad forward skipped: source and target are different accounts"));
                        continue;
                    }
                    ShadModels.ShadMessage sent = ShadMessaging.forward(targetAccount, sourceGuid, shadId, targetGuid);
                    if (sent != null && !TextUtils.isEmpty(sent.messageId)) {
                        sent.chatGuid = targetGuid;
                        TLRPC.Message tl = toTlMessage(targetAccount, targetGuid, sent);
                        ArrayList<TLRPC.Message> list = new ArrayList<>();
                        list.add(tl);
                        MessagesStorage.getInstance(SHELL_ACCOUNT).putMessages(list, false, true, false, 0, 0, 0);
                        ArrayList<MessageObject> objs = new ArrayList<>();
                        objs.add(new MessageObject(SHELL_ACCOUNT, tl, false, false));
                        AndroidUtilities.runOnUIThread(() -> {
                            try {
                                MessagesController.getInstance(SHELL_ACCOUNT).updateInterfaceWithMessages(targetDialogId, objs, 0);
                            } catch (Exception ex) {
                                FileLog.e(ex);
                            }
                        });
                    }
                } catch (Exception e) {
                    FileLog.e(e);
                    final String m = "Shad forward failed: " + e.getMessage();
                    AndroidUtilities.runOnUIThread(() -> toast(m));
                }
            }
        }, "shad-forward").start();
    }

    /**
     * Apply a reaction toggle on a synthetic Shad message. The stock UI
     * passes the NEW visible reaction set; diff it against the locally
     * tracked set and issue real Shad actionOnMessageReaction Add/Remove
     * calls. Text emoji reactions only — custom-emoji/sticker reactions
     * have no documented Shad equivalent and are skipped honestly. The
     * local set (and the on-screen reactions) update only after the server
     * confirms, so no fake success state is shown.
     */
    public void handleReaction(@NonNull MessageObject messageObject,
                               @Nullable ArrayList<ReactionsLayoutInBubble.VisibleReaction> visibleReactions) {
        final long dialogId = messageObject.getDialogId();
        final ShadAccount account = accountForDialog(dialogId);
        final String guid = guidForDialog(dialogId);
        final String shadId = shadMsgIdForSynth(dialogId, messageObject.getId());
        if (account == null || guid == null || shadId == null) {
            return;
        }
        final Set<String> newSet = new HashSet<>();
        if (visibleReactions != null) {
            for (ReactionsLayoutInBubble.VisibleReaction vr : visibleReactions) {
                if (vr != null && vr.emojicon != null) {
                    newSet.add(vr.emojicon);
                }
            }
        }
        final String key = convKey(account.getId(), guid) + "|" + messageObject.getId();
        final Set<String> oldSet;
        synchronized (this) {
            Set<String> prev = localReactions.get(key);
            oldSet = prev != null ? new HashSet<>(prev) : new HashSet<>();
        }
        if (oldSet.equals(newSet)) {
            return;
        }
        new Thread(() -> {
            try {
                for (String emoji : newSet) {
                    if (!oldSet.contains(emoji)) {
                        ShadMessaging.react(account, guid, shadId, emoji, true);
                    }
                }
                for (String emoji : oldSet) {
                    if (!newSet.contains(emoji)) {
                        ShadMessaging.react(account, guid, shadId, emoji, false);
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
                final String m = "Shad reaction failed: " + e.getMessage();
                AndroidUtilities.runOnUIThread(() -> toast(m));
                return;
            }
            synchronized (ShadUnifiedAdapter.this) {
                localReactions.put(key, new HashSet<>(newSet));
            }
            try {
                TLRPC.Message owner = messageObject.messageOwner;
                if (owner != null) {
                    TLRPC.TL_messageReactions reactions = new TLRPC.TL_messageReactions();
                    reactions.flags = 4;
                    reactions.can_see_list = true;
                    for (String emoji : newSet) {
                        TLRPC.TL_reactionCount rc = new TLRPC.TL_reactionCount();
                        TLRPC.TL_reactionEmoji re = new TLRPC.TL_reactionEmoji();
                        re.emoticon = emoji;
                        rc.reaction = re;
                        rc.count = 1;
                        rc.flags = 1;
                        rc.chosen = true;
                        rc.chosen_order = 1;
                        reactions.results.add(rc);
                    }
                    owner.reactions = reactions;
                    owner.flags |= 8388608;
                    ArrayList<TLRPC.Message> list = new ArrayList<>();
                    list.add(owner);
                    MessagesStorage.getInstance(SHELL_ACCOUNT).putMessages(list, false, true, false, 0, 0, 0);
                    ArrayList<MessageObject> objs = new ArrayList<>();
                    objs.add(messageObject);
                    AndroidUtilities.runOnUIThread(() -> {
                        try {
                            MessagesController.getInstance(SHELL_ACCOUNT).updateInterfaceWithMessages(dialogId, objs, 0);
                        } catch (Exception ex) {
                            FileLog.e(ex);
                        }
                    });
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }, "shad-reaction").start();
    }

    /**
     * Typing/activity indicator for a synthetic Shad dialog via the real
     * sendChatActivity RPC, throttled to one server call per 3s per chat.
     * Stock action mapping (MessagesController.sendTyping): 0=typing,
     * 1=record audio, 3/4/5/9=uploading; Shad accepts Typing/Recording/
     * Uploading. Other actions are not sent.
     */
    public void handleTyping(long dialogId, int action) {
        final String activity;
        if (action == 0) {
            activity = "Typing";
        } else if (action == 1) {
            activity = "Recording";
        } else if (action == 3 || action == 4 || action == 5 || action == 9) {
            activity = "Uploading";
        } else {
            return;
        }
        final ShadAccount account = accountForDialog(dialogId);
        final String guid = guidForDialog(dialogId);
        if (account == null || guid == null) {
            return;
        }
        final String key = account.getId() + "|" + guid;
        synchronized (this) {
            Long last = lastTypingSentMs.get(key);
            long now = System.currentTimeMillis();
            if (last != null && now - last < 3000) {
                return;
            }
            lastTypingSentMs.put(key, now);
        }
        new Thread(() -> {
            try {
                ShadMessaging.sendChatActivity(account, guid, activity);
            } catch (Exception e) {
                FileLog.e(e);
            }
        }, "shad-typing").start();
    }

    private void toast(@NonNull String msg) {
        try {
            Toast.makeText(appContext, msg, Toast.LENGTH_LONG).show();
        } catch (Exception ignore) {
        }
    }

    /** Reference kept for callers that only have a Context (e.g. SendMessagesHelper). */
    public static boolean isShadDialogFor(@NonNull Context context, long dialogId) {
        return getInstance(context).isShadDialog(dialogId);
    }

    @SuppressWarnings("unused")
    private static Context fallbackContext() {
        return ApplicationLoader.applicationContext;
    }
}
