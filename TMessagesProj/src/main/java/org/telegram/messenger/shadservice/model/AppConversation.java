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
 * {@code avatar_thumbnail}, {@code is_deleted}; fallback
 * {@code object_guid} + {@code title}/{@code first_name}. Kind fallback by
 * GUID prefix (u/b/c/g/s) follows MAXRubika {@code getChatInfo} dispatch.</p>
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
        AppConversation c = new AppConversation();
        c.accountId = accountId;
        JSONObject user = data.optJSONObject("user");
        JSONObject group = data.optJSONObject("group");
        JSONObject channel = data.optJSONObject("channel");
        JSONObject bot = data.optJSONObject("bot");
        if (user != null) {
            c.kind = Kind.DM;
            c.objectGuid = AppUser.str(data, "object_guid");
            c.peerUserGuid = AppUser.str(user, "user_guid", "guid");
            if (c.objectGuid == null) {
                c.objectGuid = c.peerUserGuid;
            }
            String joined = AppUser.joinName(AppUser.str(user, "first_name"), AppUser.str(user, "last_name"));
            c.title = !joined.isEmpty() ? joined : AppUser.str(user, "name");
            c.username = AppUser.str(user, "username");
            c.phone = AppUser.str(user, "phone", "phone_number");
            c.deleted = AppUser.optBool(user, "is_deleted");
            c.avatarUrl = AppUser.extractAvatarUrl(user.opt("avatar_thumbnail"));
        } else if (group != null) {
            c.kind = Kind.GROUP;
            c.objectGuid = AppUser.str(group, "group_guid");
            c.title = AppUser.str(group, "group_title", "title");
            c.description = AppUser.str(group, "description");
            c.username = AppUser.str(group, "username");
            c.voiceChatId = AppUser.str(group, "voice_chat_id");
            long members = AppAttachment.optLong(group, "count_members", -1L);
            c.memberCount = members >= 0 ? (int) members : -1;
        } else if (channel != null) {
            c.kind = Kind.CHANNEL;
            c.objectGuid = AppUser.str(channel, "channel_guid");
            c.title = AppUser.str(channel, "channel_title", "title");
            c.description = AppUser.str(channel, "description");
            c.username = AppUser.str(channel, "username");
        } else if (bot != null) {
            c.kind = Kind.BOT;
            c.objectGuid = AppUser.str(data, "object_guid");
            c.peerUserGuid = AppUser.str(bot, "bot_guid", "user_guid", "guid");
            if (c.objectGuid == null) {
                c.objectGuid = c.peerUserGuid;
            }
            String joined = AppUser.joinName(AppUser.str(bot, "first_name"), AppUser.str(bot, "last_name"));
            c.title = !joined.isEmpty() ? joined : AppUser.str(bot, "title", "name");
            c.username = AppUser.str(bot, "username");
            c.avatarUrl = AppUser.extractAvatarUrl(bot.opt("avatar_thumbnail"));
        } else {
            c.objectGuid = AppUser.str(data, "object_guid");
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
        }
        if (c.objectGuid == null) {
            return null;
        }
        long unseen = AppAttachment.optLong(data, "count_unseen", -1L);
        c.unseenCount = unseen >= 0 ? (int) unseen : 0;
        c.deleted = c.deleted || AppUser.optBool(data, "is_deleted");
        if (c.avatarUrl == null) {
            c.avatarUrl = AppUser.extractAvatarUrl(data.opt("avatar_thumbnail"));
        }
        JSONObject last = data.optJSONObject("last_message");
        if (last != null) {
            AppMessage lm = AppMessage.fromJson(last, accountId);
            if (lm != null && lm.chatGuid == null) {
                lm.chatGuid = c.objectGuid;
            }
            c.lastMessage = lm;
        }
        return c;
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
