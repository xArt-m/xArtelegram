/*
 * xA Sh — Shad data models.
 *
 * Parsers follow the real Shad API response shapes as implemented by the
 * inspected reference clients (nested user/group/channel/bot objects inside
 * chat entries; message_update/message wrappers for sent messages;
 * author_object_guid / object_guid identifiers; file_inline media objects).
 * Defensive fallbacks keep older/generic field names working.
 */

package org.telegram.messenger.shad;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class ShadModels {

    private ShadModels() {
    }

    private static String str(@NonNull JSONObject o, @NonNull String... keys) {
        for (String k : keys) {
            String v = o.optString(k, "");
            if (!v.isEmpty() && !"null".equals(v)) {
                return v;
            }
        }
        return "";
    }

    /** Normalize a Shad timestamp (seconds or milliseconds) to seconds. */
    public static long normalizeTime(long v) {
        if (v > 100_000_000_000L) {
            return v / 1000;
        }
        return v;
    }

    @Nullable
    private static String extractAvatarUrl(@Nullable Object thumbnail) {
        if (thumbnail instanceof String) {
            String s = (String) thumbnail;
            return s.isEmpty() ? null : s;
        }
        if (thumbnail instanceof JSONObject) {
            String url = ((JSONObject) thumbnail).optString("url", "");
            if (!url.isEmpty()) {
                return url;
            }
        }
        return null;
    }

    /** Merge data{} under the top level (top-level keys win), like the reference parsers. */
    @NonNull
    private static JSONObject unwrapData(@Nullable JSONObject o) {
        JSONObject out = new JSONObject();
        if (o == null) {
            return out;
        }
        JSONObject data = o.optJSONObject("data");
        if (data != null) {
            java.util.Iterator<String> it = data.keys();
            while (it.hasNext()) {
                String k = it.next();
                try {
                    out.put(k, data.get(k));
                } catch (Exception ignore) {
                }
            }
        }
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (!"data".equals(k)) {
                try {
                    out.put(k, o.get(k));
                } catch (Exception ignore) {
                }
            }
        }
        return out;
    }

    /** A Shad user / contact. */
    public static class ShadUser {
        public String userGuid;
        public String shadId;
        public String firstName = "";
        public String lastName = "";
        public String username;
        public String phoneNumber;
        public String bio = "";
        public boolean verified;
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
            JSONObject p = unwrapData(o);
            JSONObject nested = p.optJSONObject("user");
            if (nested == null) {
                nested = p.optJSONObject("contact");
            }
            if (nested != null) {
                JSONObject inner = nested.optJSONObject("user");
                p = inner != null ? inner : nested;
            }
            u.userGuid = str(p, "user_guid", "guid");
            u.shadId = str(p, "shad_id", "user_id", "id");
            if (u.shadId.isEmpty()) {
                u.shadId = u.userGuid;
            }
            u.firstName = p.optString("first_name", "");
            u.lastName = p.optString("last_name", "");
            u.username = str(p, "username");
            if (u.username.isEmpty()) {
                u.username = null;
            }
            u.phoneNumber = str(p, "phone", "phone_number");
            if (u.phoneNumber.isEmpty()) {
                u.phoneNumber = null;
            }
            u.bio = p.optString("bio", "");
            u.verified = p.optBoolean("is_verified", false);
            u.avatarUrl = extractAvatarUrl(p.opt("avatar_thumbnail"));
            if (u.avatarUrl == null) {
                u.avatarUrl = extractAvatarUrl(p.opt("avatar"));
            }
            JSONObject onlineStatus = p.optJSONObject("online_status");
            if (onlineStatus != null) {
                u.online = "Exact".equals(onlineStatus.optString("type", ""));
            } else {
                u.online = p.optBoolean("online", false);
            }
            u.lastSeen = normalizeTime(p.optLong("last_seen", 0));
            return u;
        }
    }

    /** A Shad conversation (private chat, group, channel or bot). */
    public static class ShadChat {
        public String chatGuid;
        public long chatId;
        public int type;               // 0 private, 1 group, 2 channel, 3 bot
        public String title;
        public String username;
        public String avatarUrl;
        public long lastMessageId;
        public long lastMessageDate;
        public String lastMessageText;
        public int unreadCount;
        public boolean muted;
        public boolean archived;       // legacy flag; archive state lives in ArchiveManager
        public String peerUserGuid;    // for private chats
        public String phone;           // for private chats, when the server reports it
        public boolean contact;        // true for chats created from the contacts list

        public static ShadChat fromJson(@Nullable JSONObject o) {
            ShadChat c = new ShadChat();
            if (o == null) {
                return c;
            }
            JSONObject raw = unwrapData(o);
            JSONObject group = raw.optJSONObject("group");
            JSONObject channel = raw.optJSONObject("channel");
            JSONObject bot = raw.optJSONObject("bot");
            JSONObject user = raw.optJSONObject("user");
            JSONObject chatMeta = raw.optJSONObject("chat");

            String guid = "";
            String title = "";
            if (group != null) {
                guid = str(group, "group_guid");
                if (guid.isEmpty()) guid = str(raw, "object_guid", "guid");
                title = str(group, "group_title", "title");
                c.type = 1;
                c.username = str(group, "username");
                c.avatarUrl = extractAvatarUrl(group.opt("avatar_thumbnail"));
            } else if (channel != null) {
                guid = str(channel, "channel_guid");
                if (guid.isEmpty()) guid = str(raw, "object_guid", "guid");
                title = str(channel, "channel_title", "title");
                c.type = 2;
                c.username = str(channel, "username");
                c.avatarUrl = extractAvatarUrl(channel.opt("avatar_thumbnail"));
            } else if (bot != null) {
                guid = str(bot, "bot_guid");
                if (guid.isEmpty()) guid = str(raw, "object_guid", "guid");
                title = str(bot, "bot_title", "title", "name");
                c.type = 3;
                c.username = str(bot, "username");
                c.avatarUrl = extractAvatarUrl(bot.opt("avatar_thumbnail"));
            } else if (user != null) {
                guid = str(user, "user_guid");
                if (guid.isEmpty()) guid = str(raw, "object_guid", "guid");
                String first = user.optString("first_name", "");
                String last = user.optString("last_name", "");
                title = (first + " " + last).trim();
                if (title.isEmpty()) title = str(user, "name");
                c.type = 0;
                c.username = str(user, "username");
                c.peerUserGuid = str(user, "user_guid");
                c.phone = str(user, "phone", "phone_number");
                if (c.phone != null && c.phone.isEmpty()) {
                    c.phone = null;
                }
                c.avatarUrl = extractAvatarUrl(user.opt("avatar_thumbnail"));
            } else {
                guid = str(raw, "object_guid", "chat_guid", "guid");
                if (guid.startsWith("g0")) {
                    c.type = 1;
                } else if (guid.startsWith("c0") || guid.startsWith("s0")) {
                    c.type = 2;
                } else if (guid.startsWith("b0")) {
                    c.type = 3;
                } else {
                    c.type = 0;
                }
                title = str(raw, "title", "first_name");
                c.username = str(raw, "username");
            }

            c.chatGuid = guid.isEmpty() ? null : guid;
            c.chatId = guid.isEmpty() ? 0 : (guid.hashCode() & 0xffffffffL);
            c.title = title != null ? title : "";
            if (c.username != null && c.username.isEmpty()) {
                c.username = null;
            }
            if (c.avatarUrl == null && chatMeta != null) {
                c.avatarUrl = extractAvatarUrl(chatMeta.opt("avatar_thumbnail"));
            }
            if (c.avatarUrl == null) {
                c.avatarUrl = extractAvatarUrl(raw.opt("avatar_thumbnail"));
            }

            c.unreadCount = raw.optInt("count_unseen", chatMeta != null ? chatMeta.optInt("count_unseen", 0) : 0);
            c.muted = raw.optBoolean("is_muted", raw.optBoolean("muted", false));

            JSONObject lastMsg = raw.optJSONObject("last_message");
            if (lastMsg == null && chatMeta != null) {
                lastMsg = chatMeta.optJSONObject("last_message");
            }
            if (lastMsg != null) {
                c.lastMessageText = lastMsg.optString("text", "");
                try {
                    c.lastMessageId = Long.parseLong(lastMsg.optString("message_id", "0"));
                } catch (Exception ignore) {
                    c.lastMessageId = 0;
                }
                long t = lastMsg.optLong("time", lastMsg.optLong("date", 0));
                c.lastMessageDate = normalizeTime(t);
            } else {
                c.lastMessageText = str(raw, "last_message_text", "last_message");
                c.lastMessageDate = normalizeTime(raw.optLong("last_message_date", 0));
            }
            return c;
        }
    }

    /** A single Shad message. */
    public static class ShadMessage {
        public String messageId;
        public String chatGuid;
        public String senderGuid;
        public int type;               // 0 text, 1 image, 2 video, 3 voice, 4 audio, 5 file, 6 gif, 7 sticker, 9 poll, ...
        public String text = "";
        public long date;
        public String replyToMessageId;
        public String fileId;
        public String dcId;
        public String accessHashRec;
        public long fileSize;
        public String fileName;
        public String mimeType;
        public boolean isDeleted;
        public boolean isEdited;
        public int sendState;          // 0 sent, 1 sending, 2 failed, 3 received
        public boolean outgoing;

        public static int mapType(@Nullable Object rawType) {
            if (rawType instanceof Number) {
                return ((Number) rawType).intValue();
            }
            String t = rawType != null ? rawType.toString().toUpperCase(Locale.ROOT) : "";
            switch (t) {
                case "IMAGE":
                case "PHOTO":
                    return 1;
                case "VIDEO":
                case "VIDEOMESSAGE":
                    return 2;
                case "VOICE":
                    return 3;
                case "AUDIO":
                case "MUSIC":
                    return 4;
                case "FILE":
                case "DOCUMENT":
                    return 5;
                case "GIF":
                    return 6;
                case "STICKER":
                    return 7;
                case "LOCATION":
                    return 8;
                case "POLL":
                case "QUIZ":
                    return 9;
                case "CONTACT":
                    return 10;
                case "EVENT":
                    return 11;
                default:
                    return 0;
            }
        }

        private static String field(@NonNull JSONObject top, @NonNull JSONObject inner, @NonNull String key) {
            String v = top.optString(key, "");
            if (!v.isEmpty() && !"null".equals(v)) {
                return v;
            }
            v = inner.optString(key, "");
            return !"null".equals(v) ? v : "";
        }

        public static ShadMessage fromJson(@Nullable JSONObject o) {
            ShadMessage m = new ShadMessage();
            if (o == null) {
                return m;
            }
            JSONObject top = o;
            JSONObject inner = o.optJSONObject("message");
            if (inner == null) {
                JSONObject upd = o.optJSONObject("message_update");
                if (upd != null) {
                    JSONObject updMsg = upd.optJSONObject("message");
                    top = upd;
                    inner = updMsg != null ? updMsg : new JSONObject();
                } else {
                    inner = new JSONObject();
                }
            }

            m.messageId = field(top, inner, "message_id");
            m.chatGuid = field(top, inner, "object_guid");
            if (m.chatGuid.isEmpty()) {
                m.chatGuid = field(top, inner, "chat_guid");
            }
            m.senderGuid = field(top, inner, "author_object_guid");
            if (m.senderGuid.isEmpty()) {
                m.senderGuid = field(top, inner, "sender_guid");
            }
            Object rawType = top.has("type") ? top.opt("type") : inner.opt("type");
            m.type = mapType(rawType);
            m.text = field(top, inner, "text");

            Object reply = top.has("reply_to_message_id") ? top.opt("reply_to_message_id") : inner.opt("reply_to_message_id");
            if (reply instanceof JSONObject) {
                m.replyToMessageId = ((JSONObject) reply).optString("message_id", ((JSONObject) reply).optString("id", null));
            } else if (reply != null) {
                m.replyToMessageId = reply.toString();
            }

            JSONObject fi = top.optJSONObject("file_inline");
            if (fi == null) {
                fi = inner.optJSONObject("file_inline");
            }
            if (fi != null) {
                m.fileId = fi.optString("file_id", "");
                m.dcId = fi.optString("dc_id", "");
                m.accessHashRec = fi.optString("access_hash_rec", "");
                m.fileSize = fi.optLong("size", 0);
                m.fileName = fi.optString("file_name", null);
                m.mimeType = fi.optString("mime", fi.optString("mime_type", null));
            }

            long t = top.optLong("time", inner.optLong("time", top.optLong("date", inner.optLong("date", 0))));
            m.date = normalizeTime(t);
            m.isDeleted = top.optBoolean("is_deleted", inner.optBoolean("is_deleted", false));
            m.isEdited = top.optBoolean("is_edited", inner.optBoolean("is_edited", false));
            m.outgoing = top.optBoolean("outgoing", top.optBoolean("is_outgoing", false));
            return m;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("message_id", messageId);
                o.put("object_guid", chatGuid);
                o.put("author_object_guid", senderGuid);
                o.put("type", type);
                o.put("text", text);
                o.put("date", date);
                o.put("reply_to_message_id", replyToMessageId);
                o.put("file_id", fileId);
                o.put("dc_id", dcId);
                o.put("access_hash_rec", accessHashRec);
                o.put("size", fileSize);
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
