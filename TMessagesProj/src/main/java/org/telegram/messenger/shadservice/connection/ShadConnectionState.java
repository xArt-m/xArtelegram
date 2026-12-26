package org.telegram.messenger.shadservice.connection;

import androidx.annotation.NonNull;

/**
 * xA Sh — real connection states (single vocabulary for network, sync and UI).
 *
 * <p>The distinction matters: a valid API answer means CONNECTED even if the
 * WebSocket is down, and a WebSocket failure alone must never mark the whole
 * service as disconnected (see the master directive, "connection status").</p>
 */
public enum ShadConnectionState {

    DISCONNECTED,
    CHECKING_CONNECTION,
    DISCOVERING_SERVERS,
    CONNECTING_TO_API,
    CONNECTED,
    RECONNECTING,
    AUTHENTICATION_REQUIRED,
    SERVER_UNAVAILABLE,
    PROTOCOL_ERROR;

    /** Short, non-technical label for the accounts/settings screen. */
    @NonNull
    public String label() {
        switch (this) {
            case CONNECTED:
                return "Connected";
            case CHECKING_CONNECTION:
                return "Checking connection";
            case DISCOVERING_SERVERS:
                return "Discovering Shad servers";
            case CONNECTING_TO_API:
                return "Connecting to Shad API";
            case RECONNECTING:
                return "Reconnecting";
            case AUTHENTICATION_REQUIRED:
                return "Authentication required";
            case SERVER_UNAVAILABLE:
                return "Shad server unavailable";
            case PROTOCOL_ERROR:
                return "Protocol error";
            case DISCONNECTED:
            default:
                return "Disconnected";
        }
    }

    public boolean isUsable() {
        return this == CONNECTED;
    }
}
