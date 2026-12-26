package org.telegram.messenger.shadservice.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One real getMessages response page, scoped to one Shad account/chat. */
public final class AppMessagePage {

    public final String accountId;
    public final String objectGuid;
    public final List<AppMessage> messages;
    /** Server cursor for the next FromMax page; null when not supplied. */
    @Nullable
    public final String nextMaxId;
    public final boolean hasContinue;

    public AppMessagePage(@NonNull String accountId, @NonNull String objectGuid,
                          @NonNull List<AppMessage> messages, @Nullable String nextMaxId,
                          boolean hasContinue) {
        if (accountId == null || objectGuid == null || messages == null
                || accountId.trim().isEmpty() || objectGuid.trim().isEmpty()) {
            throw new IllegalArgumentException("page account, conversation, and messages are required");
        }
        if (nextMaxId != null && (nextMaxId.trim().isEmpty() || nextMaxId.length() > 256)) {
            throw new IllegalArgumentException("invalid page cursor");
        }
        if (hasContinue && nextMaxId == null) {
            throw new IllegalArgumentException("a continuing page requires a cursor");
        }
        List<AppMessage> copy = new ArrayList<>(messages.size());
        Set<String> messageIds = new HashSet<>();
        for (AppMessage message : messages) {
            if (message == null || message.messageId == null || message.messageId.isEmpty()
                    || !messageIds.add(message.messageId)) {
                throw new IllegalArgumentException("page contains a missing or duplicate message id");
            }
            if (!accountId.equals(message.accountId) || !objectGuid.equals(message.chatGuid)) {
                throw new IllegalArgumentException("page contains a cross-account/chat message");
            }
            copy.add(message);
        }
        this.accountId = accountId;
        this.objectGuid = objectGuid;
        this.messages = Collections.unmodifiableList(copy);
        this.nextMaxId = nextMaxId;
        this.hasContinue = hasContinue;
    }
}
