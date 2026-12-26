/*
 * xA Sh — a single authenticated Shad account.
 *
 * Binds a {@link ShadSession} to live state (connection status, unread counters,
 * the polling loop) so the UI can treat each account independently. One account
 * losing connectivity must never affect the others.
 */

package org.telegram.messenger.shad;

import androidx.annotation.NonNull;

public final class ShadAccount {

    public enum Status {
        DISCONNECTED,
        CONNECTING,
        CONNECTED,
        ERROR
    }

    @NonNull
    public final ShadSession session;
    public Status status = Status.DISCONNECTED;
    public int unreadCount;
    public long lastSyncTime;
    public String lastError;

    public ShadAccount(@NonNull ShadSession session) {
        this.session = session;
    }

    @NonNull
    public String getId() {
        return session.accountId;
    }

    @NonNull
    public String getLabel() {
        return session.phoneNumber != null && !session.phoneNumber.isEmpty()
                ? session.phoneNumber
                : (session.userGuid != null ? session.userGuid : session.accountId);
    }
}
