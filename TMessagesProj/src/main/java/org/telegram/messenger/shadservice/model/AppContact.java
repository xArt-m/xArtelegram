package org.telegram.messenger.shadservice.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

/**
 * Application-level contact: a Shad server contact scoped to ONE account
 * (the same person may be a contact of several accounts — each account's
 * record stays separate; unified views merge read-only and dedupe by
 * {@code userGuid}). Fields mirror the evidenced user shape; the payload
 * unwrap ({@code contact.user}) follows shadism {@code types/user.py}.
 */
public final class AppContact {

    public String accountId;
    public String userGuid;
    public String firstName;
    public String lastName;
    public String username;
    public String phone;
    public String avatarUrl;
    public boolean deleted;

    @NonNull
    public String displayName() {
        String joined = AppUser.joinName(firstName, lastName);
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

    @Nullable
    public static AppContact fromJson(@Nullable JSONObject data, @Nullable String accountId) {
        if (data != null && accountId != null) {
            String payloadAccount = AppUser.str(data, "account_id", "accountId");
            if (payloadAccount != null && !accountId.equals(payloadAccount)) {
                return null;
            }
        }
        JSONObject u = AppUser.unwrapUser(data);
        if (u == null) {
            return null;
        }
        AppContact c = new AppContact();
        c.accountId = accountId;
        c.userGuid = AppUser.str(u, "user_guid", "guid");
        if (c.userGuid == null) {
            return null;
        }
        c.firstName = AppUser.str(u, "first_name");
        c.lastName = AppUser.str(u, "last_name");
        String name = AppUser.str(u, "name");
        if ((c.firstName == null || c.firstName.isEmpty())
                && (c.lastName == null || c.lastName.isEmpty())
                && name != null && !name.isEmpty()) {
            c.firstName = name;
        }
        c.username = AppUser.str(u, "username");
        c.phone = AppUser.str(u, "phone", "phone_number");
        c.avatarUrl = AppUser.extractAvatarUrl(u.opt("avatar_thumbnail"));
        c.deleted = AppUser.optBool(u, "is_deleted");
        return c;
    }
}
