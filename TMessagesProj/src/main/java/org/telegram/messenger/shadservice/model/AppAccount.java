package org.telegram.messenger.shadservice.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Local identity of one Shad account. For connected accounts {@code localId}
 * is the server user GUID used as the storage/routing key. No account data
 * is shared between different {@code localId} values.
 */
public final class AppAccount {

    public final String localId;
    public final String phoneNumber;
    public String serverUserGuid;
    /** Best-known own display name (from getUserInfo self); may be empty. */
    public String displayNameHint = "";
    public final long createdAtMs;

    public AppAccount(@NonNull String localId, @Nullable String phoneNumber,
                      @Nullable String serverUserGuid, long createdAtMs) {
        this.localId = localId;
        this.phoneNumber = phoneNumber;
        this.serverUserGuid = serverUserGuid;
        this.createdAtMs = createdAtMs;
    }

    /** Stable dedupe/routing key part: accountId|chatGuid|messageId. */
    @NonNull
    public static String messageKey(@NonNull String accountId, @Nullable String chatGuid,
                                    @Nullable String messageId) {
        return accountId + "|" + (chatGuid != null ? chatGuid : "") + "|" + (messageId != null ? messageId : "");
    }
}
