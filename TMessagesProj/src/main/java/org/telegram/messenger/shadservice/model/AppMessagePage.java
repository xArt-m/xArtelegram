package org.telegram.messenger.shadservice.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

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
        if (accountId.isEmpty() || objectGuid.isEmpty()) {
            throw new IllegalArgumentException("page account and conversation are required");
        }
        if (hasContinue && (nextMaxId == null || nextMaxId.isEmpty())) {
            throw new IllegalArgumentException("a continuing page requires a cursor");
        }
        List<AppMessage> copy = new ArrayList<>(messages.size());
        for (AppMessage message : messages) {
            if (message == null || !accountId.equals(message.accountId)
                    || !objectGuid.equals(message.chatGuid)) {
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
