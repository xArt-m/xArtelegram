package org.telegram.messenger.shadservice.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.UUID;

/**
 * Local identity of one connected Shad account. The {@code localId} is a
 * client-generated stable key used for storage and routing; it is NOT a
 * protocol identifier. {@code serverUserGuid} is filled from the server
 * session once known. No other protocol fields are assumed here.
 */
public final class AppAccount {

    public final String localId;
    public final String phoneNumber;
    public String serverUserGuid;
    /** Best-known own display name (from getUserInfo self); may be empty. */
    public String displayNameHint = "";
    public final long createdAtMs;

    public AppAccount(@NonNull String phoneNumber) {
        this.localId = UUID.randomUUID().toString();
        this.phoneNumber = phoneNumber;
        this.createdAtMs = System.currentTimeMillis();
    }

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
