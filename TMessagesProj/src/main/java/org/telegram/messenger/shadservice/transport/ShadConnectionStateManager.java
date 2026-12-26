package org.telegram.messenger.shadservice.transport;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Real Shad connection state machine (drives the stock connection indicator
 * via {@code ConnectionsManager.getConnectionState()} mapping and
 * {@code NotificationCenter.didUpdateConnectionState} posts).
 *
 * <p>Rules: DNS or TCP success alone NEVER reports CONNECTED — only a valid
 * Shad API response (through {@link ShadTransport}) does. A successful server
 * is sticky: state stays CONNECTED across requests until a real failure.
 * WebSocket/storage health is tracked separately in later phases and never
 * overrides the API state.</p>
 */
public final class ShadConnectionStateManager {

    public enum State {
        DISCONNECTED,
        CHECKING,
        DISCOVERING,
        CONNECTING_API,
        CONNECTED,
        RECONNECTING,
        AUTH_REQUIRED,
        SERVER_UNAVAILABLE,
        PROTOCOL_ERROR
    }

    private volatile State state = State.CHECKING;
    private volatile String activeHost;
    private volatile long lastSuccessMs;
    private volatile long lastChangeMs = System.currentTimeMillis();
    private volatile boolean everConnected;
    private volatile String lastErrorDetail;

    @NonNull
    public State state() {
        return state;
    }

    @Nullable
    public String activeHost() {
        return activeHost;
    }

    public long lastSuccessMs() {
        return lastSuccessMs;
    }

    public long lastChangeMs() {
        return lastChangeMs;
    }

    @Nullable
    public String lastErrorDetail() {
        return lastErrorDetail;
    }

    public synchronized void onDiscoveryStart() {
        setState(State.DISCOVERING);
    }

    public synchronized void onDiscoveryResult(int apiHosts) {
        lastErrorDetail = "discovery apiHosts=" + apiHosts;
        if (state == State.DISCOVERING) {
            setState(State.CONNECTING_API);
        }
    }

    public synchronized void onConnectAttempt() {
        if (state != State.CONNECTED) {
            setState(everConnected ? State.RECONNECTING : State.CONNECTING_API);
        }
    }

    public synchronized void onRequestSuccess(@NonNull String host) {
        everConnected = true;
        activeHost = host;
        lastSuccessMs = System.currentTimeMillis();
        lastErrorDetail = null;
        setState(State.CONNECTED);
    }

    public synchronized void onAttemptFailure(@Nullable String detail) {
        if (detail != null) {
            lastErrorDetail = detail;
        }
    }

    public synchronized void onAllHostsFailed(@Nullable String detail) {
        if (detail != null) {
            lastErrorDetail = detail;
        }
        setState(everConnected ? State.RECONNECTING : State.SERVER_UNAVAILABLE);
    }

    public synchronized void onAuthError() {
        setState(State.AUTH_REQUIRED);
    }

    public synchronized void onProtocolError() {
        setState(State.PROTOCOL_ERROR);
    }

    private void setState(@NonNull State next) {
        if (state == next) {
            return;
        }
        state = next;
        lastChangeMs = System.currentTimeMillis();
        try {
            org.telegram.messenger.NotificationCenter.getInstance(0)
                    .postNotificationName(org.telegram.messenger.NotificationCenter.didUpdateConnectionState);
        } catch (Throwable ignored) {
            // NotificationCenter may not be ready during very early startup.
        }
        ShadDiagnosticsSafe.log("conn-state", "state=" + next.name()
                + " host=" + (activeHost != null ? activeHost : "-"));
    }

    /** Indirection so this class stays free of a hard diag dependency cycle. */
    private static final class ShadDiagnosticsSafe {
        static void log(String stage, String detail) {
            try {
                org.telegram.messenger.shadservice.diag.ShadDiagnostics.log(stage, detail);
            } catch (Throwable ignored) {
            }
        }
    }
}
