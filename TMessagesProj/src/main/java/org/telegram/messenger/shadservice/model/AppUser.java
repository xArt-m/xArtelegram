package org.telegram.messenger.shadservice.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

/**
 * Application-level user model. Every field is evidenced by shadism
 * {@code types/user.py} (User.from_dict): user_guid/guid, first_name,
 * last_name, name, username, bio, phone, is_verified, is_deleted,
 * avatar_thumbnail, online_status{type}. No field is assumed beyond that
 * evidence; anything missing stays null/false.
 */
public final class AppUser {

    public String userGuid;
    public String firstName;
    public String lastName;
    public String username;
    public String bio;
    public String phone;
    public boolean verified;
    public boolean deleted;
    public String avatarUrl;
    public String onlineStatusType;

    @NonNull
    public String displayName() {
        String joined = joinName(firstName, lastName);
        if (!joined.isEmpty()) {
            return joined;
        }
        if (username != null && !username.isEmpty()) {
            return username;
        }
        if (phone != null && !phone.isEmpty()) {
            return phone;
        }
        return userGuid != null ? userGuid : "";
    }

    @NonNull
    public static String joinName(@Nullable String first, @Nullable String last) {
        String f = first != null ? first.trim() : "";
        String l = last != null ? last.trim() : "";
        if (f.isEmpty()) {
            return l;
        }
        return l.isEmpty() ? f : f + " " + l;
    }

    /** Unwrap data / user / contact.user envelopes the way shadism does. */
    @Nullable
    public static JSONObject unwrapUser(@Nullable JSONObject data) {
        if (data == null) {
            return null;
        }
        JSONObject cur = data;
        JSONObject next;
        if ((next = cur.optJSONObject("user")) != null) {
            cur = next;
        }
        JSONObject contact = cur.optJSONObject("contact");
        if (contact != null) {
            next = contact.optJSONObject("user");
            cur = next != null ? next : contact;
        }
        if ((next = cur.optJSONObject("data")) != null) {
            cur = next;
            if ((next = cur.optJSONObject("user")) != null) {
                cur = next;
            }
        }
        return cur;
    }

    @Nullable
    public static AppUser fromJson(@Nullable JSONObject data) {
        JSONObject u = unwrapUser(data);
        if (u == null) {
            return null;
        }
        AppUser out = new AppUser();
        out.userGuid = str(u, "user_guid", "guid");
        out.firstName = str(u, "first_name");
        out.lastName = str(u, "last_name");
        String name = str(u, "name");
        if ((out.firstName == null || out.firstName.isEmpty())
                && (out.lastName == null || out.lastName.isEmpty())
                && name != null && !name.isEmpty()) {
            out.firstName = name;
        }
        out.username = str(u, "username");
        out.bio = str(u, "bio");
        out.phone = str(u, "phone", "phone_number");
        out.verified = optBool(u, "is_verified");
        out.deleted = optBool(u, "is_deleted");
        out.avatarUrl = extractAvatarUrl(u.opt("avatar_thumbnail"));
        JSONObject online = u.optJSONObject("online_status");
        out.onlineStatusType = online != null ? str(online, "type") : null;
        return out;
    }

    /** avatar_thumbnail may be a URL string or an object carrying one. */
    @Nullable
    static String extractAvatarUrl(@Nullable Object v) {
        if (v instanceof String) {
            String s = (String) v;
            return s.isEmpty() ? null : s;
        }
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            String s = str(o, "link", "url", "src", "avatar_url");
            return (s != null && !s.isEmpty()) ? s : null;
        }
        return null;
    }

    @Nullable
    public static String str(@NonNull JSONObject o, @NonNull String... keys) {
        for (String k : keys) {
            Object v = o.opt(k);
            if (v instanceof String) {
                String s = (String) v;
                if (!s.isEmpty()) {
                    return s;
                }
            } else if (v instanceof Number) {
                return String.valueOf(v);
            }
        }
        return null;
    }

    static boolean optBool(@NonNull JSONObject o, @NonNull String key) {
        Object v = o.opt(key);
        if (v instanceof Boolean) {
            return (Boolean) v;
        }
        if (v instanceof String) {
            return "true".equalsIgnoreCase((String) v) || "1".equals(v);
        }
        if (v instanceof Number) {
            return ((Number) v).intValue() != 0;
        }
        return false;
    }
}
