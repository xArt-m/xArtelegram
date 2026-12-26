/*
 * xA Sh — Shad messaging operations (API v6).
 *
 * RPC names and input schemas cross-checked in the inspected reference
 * implementations (shadism / HoseanRC shad-api / MAXRubika documentation):
 *   sendMessage       {object_guid, rnd, text?, reply_to_message_id?, file_inline?}
 *   forwardMessages   {from_object_guid, message_ids[], rnd, to_object_guid}
 *   deleteMessages    {object_guid, message_ids[], type: Global|Local}
 *   editMessage       {object_guid, message_id, text}
 *   getChats          {start_id?} -> {chats: [...]}
 *   getMessages       {object_guid, sort:"FromMax", limit, max_id?} -> {messages: [...]}
 *   getUserInfo       {user_guid?} -> {user: {...}}
 *   seenChats         {seen_list: {object_guid: last_message_id}}
 *   actionOnMessageReaction {object_guid, message_id, reaction_id, action:Add|Remove}
 *   searchGlobalObjects {search_text} -> {objects: [...]}   (documented, untested)
 *
 * Every operation executes on the account passed in — a reply is never sent
 * from another account's session.
 */

package org.telegram.messenger.shad;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

public final class ShadMessaging {

    private static final SecureRandom SECURE = new SecureRandom();

    private ShadMessaging() {
    }

    @NonNull
    public static String randomRnd() {
        return String.valueOf(SECURE.nextLong() & 0xffffffffL);
    }

    @NonNull
    private static JSONObject dataOf(@NonNull JSONObject resp) {
        JSONObject data = resp.optJSONObject("data");
        return data != null ? data : resp;
    }

    @NonNull
    private static ShadModels.ShadMessage parseSent(@NonNull JSONObject resp) {
        return ShadModels.ShadMessage.fromJson(dataOf(resp));
    }

    @NonNull
    public static ShadModels.ShadMessage sendText(@NonNull ShadAccount account, @NonNull String chatGuid,
                                                  @NonNull String text, @Nullable String replyToMessageId)
            throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", chatGuid);
            input.put("rnd", randomRnd());
            input.put("text", text.trim());
            if (replyToMessageId != null) {
                input.put("reply_to_message_id", replyToMessageId);
            }
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.SEND_MESSAGE, input, account.session);
        return parseSent(resp);
    }

    /** Send a message carrying a previously uploaded file (see ShadMedia). */
    @NonNull
    public static ShadModels.ShadMessage sendFileInline(@NonNull ShadAccount account, @NonNull String chatGuid,
                                                        @NonNull JSONObject fileInline, @Nullable String caption,
                                                        @Nullable String replyToMessageId)
            throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", chatGuid);
            input.put("rnd", randomRnd());
            input.put("file_inline", fileInline);
            if (!TextUtils.isEmpty(caption)) {
                input.put("text", caption.trim());
            }
            if (replyToMessageId != null) {
                input.put("reply_to_message_id", replyToMessageId);
            }
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.SEND_MESSAGE, input, account.session);
        return parseSent(resp);
    }

    @NonNull
    public static ShadModels.ShadMessage forward(@NonNull ShadAccount account, @NonNull String fromChatGuid,
                                                 @NonNull String messageId, @NonNull String toChatGuid)
            throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            JSONArray ids = new JSONArray();
            ids.put(messageId);
            input.put("from_object_guid", fromChatGuid);
            input.put("message_ids", ids);
            input.put("rnd", randomRnd());
            input.put("to_object_guid", toChatGuid);
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.FORWARD_MESSAGES, input, account.session);
        return parseSent(resp);
    }

    public static void deleteMessage(@NonNull ShadAccount account, @NonNull String chatGuid, @NonNull String messageId,
                                     boolean forEveryone) throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            JSONArray ids = new JSONArray();
            ids.put(messageId);
            input.put("object_guid", chatGuid);
            input.put("message_ids", ids);
            input.put("type", forEveryone ? "Global" : "Local");
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        ShadClient.request(ShadConfig.Method.DELETE_MESSAGES, input, account.session);
    }

    @NonNull
    public static ShadModels.ShadMessage editMessage(@NonNull ShadAccount account, @NonNull String chatGuid,
                                                     @NonNull String messageId, @NonNull String newText)
            throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", chatGuid);
            input.put("message_id", messageId);
            input.put("text", newText);
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.EDIT_MESSAGE, input, account.session);
        return parseSent(resp);
    }

    /**
     * Add/remove a reaction (actionOnMessageReaction; schema verified in the
     * MAXRubika client: {object_guid, message_id, reaction_id, action}).
     * reaction_id is the emoji string for text reactions.
     */
    public static void react(@NonNull ShadAccount account, @NonNull String chatGuid, @NonNull String messageId,
                             @NonNull String reactionId, boolean add) throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", chatGuid);
            input.put("message_id", messageId);
            input.put("reaction_id", reactionId);
            input.put("action", add ? "Add" : "Remove");
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        ShadClient.request(ShadConfig.Method.ACTION_ON_MESSAGE_REACTION, input, account.session);
    }

    /** Mark a chat as seen up to the given message (seenChats). */
    public static void markAsRead(@NonNull ShadAccount account, @NonNull String chatGuid, @NonNull String lastMessageId)
            throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            JSONObject seenList = new JSONObject();
            seenList.put(chatGuid, lastMessageId);
            input.put("seen_list", seenList);
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        ShadClient.request(ShadConfig.Method.SEEN_CHATS, input, account.session);
    }

    /** Typing/uploading indicator (sendChatActivity). Best-effort by nature. */
    public static void sendChatActivity(@NonNull ShadAccount account, @NonNull String chatGuid, @NonNull String activity)
            throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", chatGuid);
            input.put("activity", activity);
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        ShadClient.request(ShadConfig.Method.SEND_CHAT_ACTIVITY, input, account.session);
    }

    /**
     * All chats with server pagination ({start_id} -> has_continue /
     * next_start_id), the contract used by the maintained Shad clients
     * (MAXRubika get_chats). A single empty-input page can miss chats
     * beyond page 1 and may return stripped items; pages are followed
     * (capped) and deduplicated by GUID.
     */
    @NonNull
    public static List<ShadModels.ShadChat> getChats(@NonNull ShadAccount account) throws ShadConfig.ShadException {
        List<ShadModels.ShadChat> out = new ArrayList<>();
        java.util.Set<String> seenGuids = new java.util.HashSet<>();
        String startId = null;
        for (int page = 0; page < 50; page++) {
            JSONObject input = new JSONObject();
            try {
                input.put("start_id", startId != null ? startId : JSONObject.NULL);
            } catch (Exception e) {
                throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
            }
            JSONObject resp = ShadClient.request(ShadConfig.Method.GET_CHATS, input, account.session);
            JSONArray arr = ShadClient.findArray(resp, "chats");
            int added = 0;
            if (arr != null) {
                for (ShadModels.ShadChat c : ShadModels.chatsFromArray(arr)) {
                    if (c.chatGuid != null && seenGuids.add(c.chatGuid)) {
                        out.add(c);
                        added++;
                    }
                }
            }
            String hc = ShadAuth.deepFindString(resp, "has_continue");
            String next = ShadAuth.deepFindString(resp, "next_start_id");
            boolean more = "true".equalsIgnoreCase(hc == null ? "" : hc) || "1".equals(hc);
            if (!more || next == null || next.isEmpty() || next.equals(startId) || added == 0) {
                break;
            }
            startId = next;
        }
        return out;
    }

    /**
     * All contacts with server pagination (getContacts {start_id} ->
     * users[]/has_continue/next_start_id), per MAXRubika get_contacts.
     * Deduplicated by user_guid. Any page failure propagates as a typed
     * error so callers keep their previous state (nothing is dropped
     * silently).
     */
    @NonNull
    public static List<ShadModels.ShadUser> getContacts(@NonNull ShadAccount account) throws ShadConfig.ShadException {
        List<ShadModels.ShadUser> out = new ArrayList<>();
        java.util.Set<String> seenGuids = new java.util.HashSet<>();
        String startId = null;
        for (int page = 0; page < 50; page++) {
            JSONObject input = new JSONObject();
            try {
                input.put("start_id", startId != null ? startId : JSONObject.NULL);
            } catch (Exception e) {
                throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
            }
            JSONObject resp = ShadClient.request(ShadConfig.Method.GET_CONTACTS, input, account.session);
            JSONArray arr = ShadClient.findArray(resp, "users");
            int added = 0;
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    ShadModels.ShadUser u = ShadModels.ShadUser.fromJson(arr.optJSONObject(i));
                    if (!TextUtils.isEmpty(u.userGuid) && seenGuids.add(u.userGuid)) {
                        out.add(u);
                        added++;
                    }
                }
            }
            String hc = ShadAuth.deepFindString(resp, "has_continue");
            String next = ShadAuth.deepFindString(resp, "next_start_id");
            boolean more = "true".equalsIgnoreCase(hc == null ? "" : hc) || "1".equals(hc);
            if (!more || next == null || next.isEmpty() || next.equals(startId) || added == 0) {
                break;
            }
            startId = next;
        }
        return out;
    }

    /** Group info by guid (getGroupInfo {group_guid}) — title enrichment. */
    @Nullable
    public static ShadModels.ShadChat getGroupInfo(@NonNull ShadAccount account, @NonNull String groupGuid)
            throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            input.put("group_guid", groupGuid);
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.GET_GROUP_INFO, input, account.session);
        return ShadModels.ShadChat.fromJson(resp);
    }

    /** Channel info by guid (getChannelInfo {channel_guid}) — title enrichment. */
    @Nullable
    public static ShadModels.ShadChat getChannelInfo(@NonNull ShadAccount account, @NonNull String channelGuid)
            throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            input.put("channel_guid", channelGuid);
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.GET_CHANNEL_INFO, input, account.session);
        return ShadModels.ShadChat.fromJson(resp);
    }

    @NonNull
    public static List<ShadModels.ShadMessage> getHistory(@NonNull ShadAccount account, @NonNull String chatGuid,
                                                          long beforeMessageId, int limit)
            throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            input.put("object_guid", chatGuid);
            input.put("sort", "FromMax");
            input.put("limit", limit);
            if (beforeMessageId > 0) {
                input.put("max_id", String.valueOf(beforeMessageId));
            }
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.GET_MESSAGES, input, account.session);
        JSONArray arr = ShadClient.findArray(resp, "messages");
        if (arr == null) {
            arr = ShadClient.findArray(resp, "updated_messages");
        }
        List<ShadModels.ShadMessage> out = ShadModels.messagesFromArray(arr);
        for (ShadModels.ShadMessage m : out) {
            if (TextUtils.isEmpty(m.chatGuid)) {
                m.chatGuid = chatGuid;
            }
        }
        return out;
    }

    /** Look up a Shad user (empty guid = self). */
    @Nullable
    public static ShadModels.ShadUser getUserInfo(@NonNull ShadAccount account, @Nullable String userGuid)
            throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            if (!TextUtils.isEmpty(userGuid)) {
                input.put("user_guid", userGuid);
            }
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.GET_USER_INFO, input, account.session);
        JSONObject user = resp.optJSONObject("user");
        if (user == null) {
            JSONObject data = resp.optJSONObject("data");
            if (data != null) {
                user = data.optJSONObject("user");
            }
        }
        return ShadModels.ShadUser.fromJson(user != null ? user : resp);
    }

    /**
     * Server-side global search (searchGlobalObjects, documented in the
     * reference implementations, not yet verified live). Returns only the
     * objects that look like messages; chat/user hits are available through
     * the local UnifiedInbox search.
     */
    @NonNull
    public static List<ShadModels.ShadMessage> search(@NonNull ShadAccount account, @NonNull String query)
            throws ShadConfig.ShadException {
        JSONObject input = new JSONObject();
        try {
            input.put("search_text", query);
        } catch (Exception e) {
            throw new ShadConfig.ShadException(ShadConfig.FailureKind.PROTOCOL, "bad params", null);
        }
        JSONObject resp = ShadClient.request(ShadConfig.Method.SEARCH_GLOBAL_OBJECTS, input, account.session);
        JSONArray arr = ShadClient.findArray(resp, "objects");
        List<ShadModels.ShadMessage> out = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && o.has("message_id")) {
                    out.add(ShadModels.ShadMessage.fromJson(o));
                }
            }
        }
        return out;
    }
}
