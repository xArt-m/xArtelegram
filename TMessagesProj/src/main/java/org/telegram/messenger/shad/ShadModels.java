/*
 * xA Sh — Shad data models.
 *
 * Plain data holders used by the Shad backend layer. These mirror the logical
 * structure the UI needs; they are intentionally independent of Telegram's
 * TLRPC types so the rest of the app can address Shad data without touching
 * MTProto objects.
 */

package org.telegram.messenger.shad;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class ShadModels {

    private ShadModels() {
    }

    /** A Shad user / contact. */
    public static class ShadUser {
        public String userGuid;
        public String shadId;          // numeric Shad ID as shown in the app
        public String firstName = "";
        public String lastName = "";
        public String username;
        public String phoneNumber;
        public String avatarUrl;
        public boolean online;
        public long lastSeen;

        @NonNull
        public String getDisplayName() {
            String name = (firstName + " " + lastName).trim();
            if (!name.isEmpty()) {
                return name;
            }
            if (username != null && !username.isEmpty()) {
                return username;
            }
            return phoneNumber != null ? phoneNumber : (shadId != null ? shadId : "Unknown");
        }

        public static ShadUser fromJson(@Nullable JSONObject o) {
            ShadUser u = new ShadUser();
            if (o == null) {
                return u;
            }
            u.userGuid = o.optString("user_guid", o.optString("guid", null));
            u.shadId = o.optString("shad_id", o.optString("user_id", null));
            u.firstName = o.optString("first_name", "");
            u.lastName = o.optString("last_name", "");
            u.username = o.optString("username", null);
            u.phoneNumber = o.optString("phone_number", o.optString("phone", null));
            u.avatarUrl = o.optString("avatar", o.optString("profile_image", null));
            u.online = o.optBoolean("online", false);
            u.lastSeen = o.optLong("last_seen", 0);
            return u;
        }
    }

    /** A Shad conversation (private chat, group or channel). */
    public static class ShadChat {
        public String chatGuid;
        public long chatId;
        public int type;               // 0 private, 1 group, 2 channel
        public String title;
        public String avatarUrl;
        public long lastMessageId;
        public long lastMessageDate;
        public String lastMessageText;
        public int unreadCount;
        public boolean muted;
        public boolean archived;       // 0 = active, 1 = Archive 1, 2 = Archive 2
        public String peerUserGuid;    // for private chats

        public static ShadChat fromJson(@Nullable JSONObject o) {
            ShadChat c = new ShadChat();
            if (o == null) {
                return c;
            }
            c.chatGuid = o.optString("chat_guid", o.optString("guid", null));
            c.chatId = o.optLong("chat_id", 0);
            c.type = o.optInt("type", 0);
            c.title = o.optString("title", o.optString("name", ""));
            c.avatarUrl = o.optString("avatar", null);
            c.lastMessageId = o.optLong("last_message_id", 0);
            c.lastMessageDate = o.optLong("last_message_date", 0);
            c.lastMessageText = o.optString("last_message", "");
            c.unreadCount = o.optInt("unread_count", 0);
            c.muted = o.optBoolean("muted", false);
            c.peerUserGuid = o.optString("peer_user_guid", null);
            return c;
        }
    }

    /** A single Shad message. */
    public static class ShadMessage {
        public String messageId;
        public String chatGuid;
        public String senderGuid;
        public int type;               // 0 text, 1 image, 2 video, 3 voice, 4 audio, 5 document, ...
        public String text = "";
        public long date;
        public String replyToMessageId;
        public String fileId;
        public String fileName;
        public String mimeType;
        public boolean isDeleted;
        public boolean isEdited;
        public int sendState;          // 0 sent, 1 sending, 2 failed, 3 received
        public boolean outgoing;

        public static ShadMessage fromJson(@Nullable JSONObject o) {
            ShadMessage m = new ShadMessage();
            if (o == null) {
                return m;
            }
            m.messageId = o.optString("message_id", o.optString("id", null));
            m.chatGuid = o.optString("chat_guid", o.optString("chat_id", null));
            m.senderGuid = o.optString("sender_guid", o.optString("from_id", null));
            m.type = o.optInt("type", 0);
            m.text = o.optString("text", "");
            m.date = o.optLong("date", 0);
            m.replyToMessageId = o.optString("reply_to_message_id", null);
            m.fileId = o.optString("file_id", null);
            m.fileName = o.optString("file_name", null);
            m.mimeType = o.optString("mime_type", null);
            m.isDeleted = o.optBoolean("is_deleted", false);
            m.isEdited = o.optBoolean("is_edited", false);
            m.outgoing = o.optBoolean("outgoing", false);
            return m;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("message_id", messageId);
                o.put("chat_guid", chatGuid);
                o.put("sender_guid", senderGuid);
                o.put("type", type);
                o.put("text", text);
                o.put("date", date);
                o.put("reply_to_message_id", replyToMessageId);
                o.put("file_id", fileId);
                o.put("file_name", fileName);
                o.put("mime_type", mimeType);
                o.put("is_deleted", isDeleted);
                o.put("is_edited", isEdited);
                o.put("outgoing", outgoing);
            } catch (Exception ignore) {
            }
            return o;
        }
    }

    public static List<ShadChat> chatsFromArray(@Nullable JSONArray arr) {
        List<ShadChat> out = new ArrayList<>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            out.add(ShadChat.fromJson(arr.optJSONObject(i)));
        }
        return out;
    }

    public static List<ShadMessage> messagesFromArray(@Nullable JSONArray arr) {
        List<ShadMessage> out = new ArrayList<>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            out.add(ShadMessage.fromJson(arr.optJSONObject(i)));
        }
        return out;
    }
}
