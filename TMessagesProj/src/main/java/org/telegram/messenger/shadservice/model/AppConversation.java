package org.telegram.messenger.shadservice.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

/**
 * Application-level conversation model (DM/group/channel/bot/service unified,
 * always owned by exactly one account).
 *
 * <p>Evidence: shadism {@code types/chat.py} {@code Chat.from_dict} — nested
 * {@code user{user_guid,first_name,last_name,name,bio,avatar_thumbnail,
 * is_deleted}}, {@code group{group_guid,group_title|title,description,
 * count_members,username,voice_chat_id}}, {@code channel{channel_guid,
 * channel_title}}, plus {@code count_unseen}, {@code last_message},
 * {@code avatar_thumbnail}, {@code is_deleted}; getChats also carries
 * {@code abs_object{type,title,first_name,last_name}} and optional
 * {@code chat{count_unseen,last_message,avatar_thumbnail}} metadata. Fallback
 * uses {@code object_guid} + {@code title}/{@code first_name}; GUID prefixes
 * (u/b/c/g/s) provide only a kind hint, never fabricated display metadata.</p>
 */
public final class AppConversation {

    public enum Kind {DM, GROUP, CHANNEL, BOT, SERVICE, UNKNOWN}

    public String accountId;
    public String objectGuid;
    public Kind kind = Kind.UNKNOWN;
    public String title;
    public String peerUserGuid;
    public String username;
    public String phone;
    public String description;
    public int memberCount = -1;
    public String voiceChatId;
    public int unseenCount;
    public boolean deleted;
    public String avatarUrl;
    public AppMessage lastMessage;

    /** Display title: real server title/name only; may be empty pre-enrichment. */
    @NonNull
    public String displayTitle() {
        return title != null ? title : "";
    }

    @Nullable
    public static AppConversation fromJson(@Nullable JSONObject data) {
        return fromJson(data, null);
    }

    @Nullable
    public static AppConversation fromJson(@Nullable JSONObject data, @Nullable String accountId) {
        if (data == null) {
            return null;
        }
        if (!AppUser.accountMatches(data, accountId)) {
            return null;
        }
        JSONObject innerData = data.optJSONObject("data");
        if (innerData != null) {
            data = mergeData(data, innerData);
            if (data == null) {
                return null;
            }
        }
        AppConversation c = new AppConversation();
        c.accountId = accountId;
        JSONObject user = data.optJSONObject("user");
        JSONObject group = data.optJSONObject("group");
        JSONObject channel = data.optJSONObject("channel");
        JSONObject bot = data.optJSONObject("bot");
        JSONObject abs = data.optJSONObject("abs_object");
        JSONObject chatMeta = data.optJSONObject("chat");
        if (!consistentGuid(data, user, "user_guid", "guid")
                || !consistentGuid(data, group, "group_guid")
                || !consistentGuid(data, channel, "channel_guid")
                || !consistentGuid(data, bot, "bot_guid", "user_guid", "guid")
                || !consistentGuid(data, abs, "object_guid")) {
            return null;
        }
        if (user != null) {
            c.kind = Kind.DM;
            c.objectGuid = chatGuid(data);
            c.peerUserGuid = AppUser.str(user, "user_guid", "guid");
            if (c.objectGuid == null) {
                c.objectGuid = c.peerUserGuid;
            }
            String joined = AppUser.joinName(AppUser.str(user, "first_name"), AppUser.str(user, "last_name"));
            c.title = !joined.isEmpty() ? joined : AppUser.str(user, "name");
            c.username = AppUser.str(user, "username");
            c.phone = AppUser.str(user, "phone", "phone_number");
            c.description = AppUser.str(user, "bio");
            c.deleted = AppUser.optBool(user, "is_deleted");
            c.avatarUrl = AppUser.extractAvatarUrl(user.opt("avatar_thumbnail"));
        } else if (group != null) {
            c.kind = Kind.GROUP;
            c.objectGuid = chatGuid(data);
            if (c.objectGuid == null) {
                c.objectGuid = AppUser.str(group, "group_guid");
            }
            c.title = AppUser.str(group, "group_title", "title");
            c.description = AppUser.str(group, "description");
            c.username = AppUser.str(group, "username");
            c.voiceChatId = AppUser.str(group, "voice_chat_id");
            if (c.voiceChatId == null && chatMeta != null) {
                c.voiceChatId = AppUser.str(chatMeta, "group_voice_chat_id");
            }
            long members = AppAttachment.optLong(group, "count_members", -1L);
            c.memberCount = members >= 0 ? (int) members : -1;
        } else if (channel != null) {
            c.kind = Kind.CHANNEL;
            c.objectGuid = chatGuid(data);
            if (c.objectGuid == null) {
                c.objectGuid = AppUser.str(channel, "channel_guid");
            }
            c.title = AppUser.str(channel, "channel_title", "title");
            c.description = AppUser.str(channel, "description");
            c.username = AppUser.str(channel, "username");
            long channelMembers = AppAttachment.optLong(channel, "count_members", -1L);
            c.memberCount = channelMembers >= 0 ? (int) channelMembers : -1;
            c.voiceChatId = AppUser.str(channel, "voice_chat_id");
            if (c.voiceChatId == null && chatMeta != null) {
                c.voiceChatId = AppUser.str(chatMeta, "channel_voice_chat_id");
            }
        } else if (bot != null) {
            c.kind = Kind.BOT;
            c.objectGuid = chatGuid(data);
            c.peerUserGuid = AppUser.str(bot, "bot_guid", "user_guid", "guid");
            if (c.objectGuid == null) {
                c.objectGuid = c.peerUserGuid;
            }
            String joined = AppUser.joinName(AppUser.str(bot, "first_name"), AppUser.str(bot, "last_name"));
            c.title = !joined.isEmpty() ? joined : AppUser.str(bot, "bot_title", "title", "name");
            c.username = AppUser.str(bot, "username");
            c.description = AppUser.str(bot, "description");
            c.avatarUrl = AppUser.extractAvatarUrl(bot.opt("avatar_thumbnail"));
        } else if (abs != null) {
            // getChats commonly returns an abstract object beside object_guid.
            // Keep the chat GUID as the primary identity and use abs_object only
            // for the real display metadata supplied by the server.
            c.objectGuid = chatGuid(data);
            if (c.objectGuid == null) {
                c.objectGuid = AppUser.str(abs, "object_guid", "user_guid", "group_guid",
                        "channel_guid", "bot_guid", "guid");
            }
            c.kind = kindFromType(AppUser.str(abs, "type"));
            if (c.kind == Kind.UNKNOWN) {
                c.kind = kindFromGuid(c.objectGuid);
            }
            String joined = AppUser.joinName(AppUser.str(abs, "first_name"), AppUser.str(abs, "last_name"));
            c.title = AppUser.str(abs, "title");
            if (c.title == null) {
                c.title = !joined.isEmpty() ? joined : AppUser.str(abs, "name");
            }
            if (c.kind == Kind.DM || c.kind == Kind.BOT) {
                c.peerUserGuid = AppUser.str(abs, "user_guid", "bot_guid", "guid");
                if (c.peerUserGuid == null) {
                    c.peerUserGuid = c.objectGuid;
                }
            }
            c.username = AppUser.str(abs, "username");
            c.phone = AppUser.str(abs, "phone", "phone_number");
            c.description = AppUser.str(abs, "description");
            c.avatarUrl = AppUser.extractAvatarUrl(abs.opt("avatar_thumbnail"));
            c.deleted = AppUser.optBool(abs, "is_deleted");
        } else {
            c.objectGuid = chatGuid(data);
            c.kind = kindFromGuid(c.objectGuid);
            String joined = AppUser.joinName(AppUser.str(data, "first_name"), AppUser.str(data, "last_name"));
            c.title = AppUser.str(data, "title");
            if (c.title == null) {
                c.title = !joined.isEmpty() ? joined : AppUser.str(data, "name");
            }
            if (c.kind == Kind.DM) {
                c.peerUserGuid = c.objectGuid;
            }
            c.username = AppUser.str(data, "username");
            c.phone = AppUser.str(data, "phone", "phone_number");
            c.description = AppUser.str(data, "description", "bio");
            long flatMembers = AppAttachment.optLong(data, "count_members", -1L);
            c.memberCount = flatMembers >= 0 ? (int) flatMembers : -1;
            c.voiceChatId = AppUser.str(data, "group_voice_chat_id", "channel_voice_chat_id");
            if (c.voiceChatId == null && chatMeta != null) {
                c.voiceChatId = AppUser.str(chatMeta, "group_voice_chat_id", "channel_voice_chat_id");
            }
        }
        if (c.objectGuid == null) {
            return null;
        }
        long unseen = AppAttachment.optLong(data, "count_unseen", -1L);
        if (unseen < 0 && chatMeta != null) {
            unseen = AppAttachment.optLong(chatMeta, "count_unseen", -1L);
        }
        c.unseenCount = unseen >= 0 ? (int) unseen : 0;
        c.deleted = c.deleted || AppUser.optBool(data, "is_deleted");
        if (c.avatarUrl == null) {
            c.avatarUrl = AppUser.extractAvatarUrl(data.opt("avatar_thumbnail"));
        }
        if (c.avatarUrl == null && chatMeta != null) {
            c.avatarUrl = AppUser.extractAvatarUrl(chatMeta.opt("avatar_thumbnail"));
        }
        JSONObject last = data.optJSONObject("last_message");
        if (last == null && chatMeta != null) {
            last = chatMeta.optJSONObject("last_message");
        }
        if (last != null) {
            AppMessage lm = AppMessage.fromJson(last, accountId);
            if (lm == null || lm.messageId == null || lm.messageId.isEmpty()
                    || (lm.chatGuid != null && !c.objectGuid.equals(lm.chatGuid))) {
                return null;
            }
            lm.chatGuid = c.objectGuid;
            c.lastMessage = lm;
        }
        return c;
    }

    /** Merge the reference data envelope without letting inner fields override outer ones. */
    @Nullable
    private static JSONObject mergeData(@NonNull JSONObject outer, @NonNull JSONObject inner) {
        JSONObject merged = new JSONObject();
        try {
            java.util.Iterator<String> keys = inner.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                merged.put(key, inner.opt(key));
            }
            keys = outer.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                merged.put(key, outer.opt(key));
            }
        } catch (Exception e) {
            return null;
        }
        return merged;
    }

    @Nullable
    private static String chatGuid(@NonNull JSONObject data) {
        return AppUser.str(data, "object_guid", "guid");
    }

    private static boolean consistentGuid(@NonNull JSONObject outer, @Nullable JSONObject inner,
                                          @NonNull String... keys) {
        if (inner == null) {
            return true;
        }
        String expected = chatGuid(outer);
        for (String key : keys) {
            String value = AppUser.str(inner, key);
            if (value == null) {
                continue;
            }
            if (expected != null && !expected.equals(value)) {
                return false;
            }
            expected = value;
        }
        return true;
    }

    @NonNull
    private static Kind kindFromType(@Nullable String type) {
        if (type == null) {
            return Kind.UNKNOWN;
        }
        if ("User".equalsIgnoreCase(type)) {
            return Kind.DM;
        }
        if ("Bot".equalsIgnoreCase(type)) {
            return Kind.BOT;
        }
        if ("Group".equalsIgnoreCase(type)) {
            return Kind.GROUP;
        }
        if ("Channel".equalsIgnoreCase(type)) {
            return Kind.CHANNEL;
        }
        if ("Service".equalsIgnoreCase(type)) {
            return Kind.SERVICE;
        }
        return Kind.UNKNOWN;
    }

    @NonNull
    public static Kind kindFromGuid(@Nullable String guid) {
        if (guid == null || guid.isEmpty()) {
            return Kind.UNKNOWN;
        }
        switch (guid.charAt(0)) {
            case 'u':
                return Kind.DM;
            case 'b':
                return Kind.BOT;
            case 'c':
                return Kind.CHANNEL;
            case 'g':
                return Kind.GROUP;
            case 's':
                return Kind.SERVICE;
            default:
                return Kind.UNKNOWN;
        }
    }
}
