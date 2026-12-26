package org.telegram.messenger.shadservice.realtime;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;
import org.telegram.messenger.shad.ShadAccount;
import org.telegram.messenger.shad.ShadSession;
import org.telegram.messenger.shad.ShadUpdates;
import org.telegram.messenger.shadservice.connection.ShadConnectionState;
import org.telegram.messenger.shadservice.crypto.WireCrypto;
import org.telegram.messenger.shadservice.diag.ShadDiagnostics;
import org.telegram.messenger.shadservice.transport.HostRegistry;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * xA Sh — per-account live update channel.
 *
 * <p>What this does (and deliberately does not do):</p>
 * <ul>
 *   <li>Opens ONE Shad update WebSocket per account, taken from the real
 *       {@code getDCs} discovery result ({@code default_sockets}). No hardcoded
 *       socket hosts, no guessing.</li>
 *   <li>Performs the documented handshake
 *       {@code {"api_version":"5","auth":…,"data":"","method":"handShake"}} and the
 *       documented {@code "{}"} keep-alive.</li>
 *   <li>A push is only a <em>signal</em>: it triggers an immediate (throttled)
 *       state-based {@code getChatsUpdates} poll through {@link ShadUpdates}.
 *       The WebSocket is never the sole source of truth, because the reference
 *       documentation warns that some updates may not be pushed. Missed updates
 *       are therefore always recovered by the poll, and duplicates are already
 *       de-duplicated by the poller.</li>
 *   <li>Failures are isolated per account and reconnected with exponential
 *       backoff; a dead socket never marks the account disconnected — the API
 *       connection state stays authoritative.</li>
 * </ul>
 */
public final class ShadRealtime {

    private static final long NUDGE_THROTTLE_MS = 400;
    private static final long RECONNECT_BASE_MS = 3000;
    private static final long RECONNECT_MAX_MS = 60000;

    private static ShadRealtime instance;

    @NonNull
    public static synchronized ShadRealtime getInstance() {
        if (instance == null) {
            instance = new ShadRealtime();
        }
        return instance;
    }

    private static final class Live {
        final ShadAccount account;
        ShadWebSocket socket;
        ScheduledFuture<?> pending;
        int attempt;
        volatile boolean stopped;
        volatile ShadConnectionState state = ShadConnectionState.DISCONNECTED;
        volatile String lastError;
        volatile String host;
        volatile long lastPushMs;

        Live(@NonNull ShadAccount account) {
            this.account = account;
        }
    }

    private final Map<String, Live> byAccount = new HashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
    private final Map<String, Long> lastNudgeMs = new HashMap<>();

    private ShadRealtime() {
    }

    // ------------------------------------------------------------- lifecycle

    public synchronized void attach(@NonNull ShadAccount account) {
        detach(account.getId());
        Live live = new Live(account);
        byAccount.put(account.getId(), live);
        scheduleConnect(live, 0);
    }

    public synchronized void detach(@NonNull String accountId) {
        Live live = byAccount.remove(accountId);
        if (live != null) {
            live.stopped = true;
            live.state = ShadConnectionState.DISCONNECTED;
            if (live.pending != null) {
                live.pending.cancel(false);
                live.pending = null;
            }
            if (live.socket != null) {
                live.socket.close();
                live.socket = null;
            }
        }
        lastNudgeMs.remove(accountId);
    }

    public void detachAll() {
        List<String> ids;
        synchronized (this) {
            ids = new ArrayList<>(byAccount.keySet());
        }
        for (String id : ids) {
            detach(id);
        }
    }

    // ----------------------------------------------------------------- state

    @NonNull
    public synchronized ShadConnectionState stateOf(@NonNull String accountId) {
        Live live = byAccount.get(accountId);
        return live != null ? live.state : ShadConnectionState.DISCONNECTED;
    }

    @Nullable
    public synchronized String hostOf(@NonNull String accountId) {
        Live live = byAccount.get(accountId);
        return live != null ? live.host : null;
    }

    public synchronized boolean isLive(@NonNull String accountId) {
        Live live = byAccount.get(accountId);
        return live != null && live.socket != null && live.socket.isOpen();
    }

    /** Diagnostics/UI only — never contains the auth token. */
    @NonNull
    public synchronized String describe(@NonNull String accountId) {
        Live live = byAccount.get(accountId);
        if (live == null) {
            return "not attached";
        }
        return live.state.label()
                + (live.host != null ? " · " + live.host : "")
                + (live.lastError != null ? " · " + live.lastError : "");
    }

    // --------------------------------------------------------------- connect

    private void scheduleConnect(@NonNull Live live, long delayMs) {
        if (live.stopped) {
            return;
        }
        live.pending = scheduler.schedule(() -> connect(live), delayMs, TimeUnit.MILLISECONDS);
    }

    private void connect(@NonNull Live live) {
        if (live.stopped) {
            return;
        }
        final ShadSession session = live.account.session;
        final String auth;
        try {
            if (session == null || session.auth == null || session.auth.isEmpty()) {
                live.state = ShadConnectionState.AUTHENTICATION_REQUIRED;
                live.lastError = "no auth token";
                return;
            }
            auth = session.decodeAuth != null && !session.decodeAuth.isEmpty()
                    ? session.decodeAuth
                    : WireCrypto.transformV6(session.auth);
        } catch (Throwable t) {
            live.state = ShadConnectionState.AUTHENTICATION_REQUIRED;
            live.lastError = "auth transform failed";
            return;
        }

        List<String> sockets = HostRegistry.get().discoveredSockets();
        if (sockets.isEmpty()) {
            // Discovery produced no socket pool yet: stay honest, retry later.
            live.state = ShadConnectionState.SERVER_UNAVAILABLE;
            live.lastError = "no socket host from getDCs";
            live.attempt++;
            scheduleConnect(live, backoffMs(live.attempt));
            return;
        }
        String socketUrl = sockets.get(live.attempt % sockets.size());
        if (!socketUrl.startsWith("ws://") && !socketUrl.startsWith("wss://")
                && !socketUrl.startsWith("http://") && !socketUrl.startsWith("https://")) {
            socketUrl = "wss://" + socketUrl;
        }
        live.host = socketUrl;
        live.state = live.attempt == 0
                ? ShadConnectionState.CONNECTING_TO_API
                : ShadConnectionState.RECONNECTING;

        final String url = socketUrl;
        ShadWebSocket socket = new ShadWebSocket(url, new ShadWebSocket.Listener() {
            @Override
            public void onOpen(@NonNull ShadWebSocket ws) {
                live.state = ShadConnectionState.CONNECTED;
                live.lastError = null;
                live.attempt = 0;
                JSONObject handshake = new JSONObject();
                try {
                    handshake.put("api_version", "5");
                    handshake.put("auth", auth);
                    handshake.put("data", "");
                    handshake.put("method", "handShake");
                } catch (Exception ignore) {
                }
                ws.sendText(handshake.toString());
                ShadDiagnostics.log("ws-live", "account=" + live.account.getId()
                        + " url=" + url + " handshake-sent");
            }

            @Override
            public void onText(@NonNull ShadWebSocket ws, @NonNull String text) {
                live.lastPushMs = System.currentTimeMillis();
                // A push is a SIGNAL, not the data: the state-based poll below is
                // still the authority (documented risk of missed pushes).
                boolean looksLikeUpdate = text.contains("message_updates")
                        || text.contains("new_message")
                        || text.contains("\"chats\"")
                        || text.contains("\"message\"")
                        || text.contains("state");
                if (looksLikeUpdate) {
                    nudgePoll(live.account.getId());
                }
            }

            @Override
            public void onClosed(@NonNull ShadWebSocket ws, @NonNull String reason) {
                if (live.stopped) {
                    return;
                }
                live.state = ShadConnectionState.RECONNECTING;
                live.lastError = reason;
                live.attempt++;
                ShadDiagnostics.log("ws-live", "account=" + live.account.getId()
                        + " closed=" + reason + " retry=" + live.attempt);
                scheduleConnect(live, backoffMs(live.attempt));
            }
        });
        live.socket = socket;
        socket.connect();
    }

    private static long backoffMs(int attempt) {
        long delay = RECONNECT_BASE_MS * (1L << Math.min(attempt, 5));
        return Math.min(delay, RECONNECT_MAX_MS);
    }

    private void nudgePoll(@NonNull String accountId) {
        long now = System.currentTimeMillis();
        synchronized (this) {
            Long last = lastNudgeMs.get(accountId);
            if (last != null && now - last < NUDGE_THROTTLE_MS) {
                return;
            }
            lastNudgeMs.put(accountId, now);
        }
        try {
            ShadUpdates.getInstance().requestImmediatePoll(accountId);
        } catch (Throwable t) {
            ShadDiagnostics.log("ws-live", "nudge failed: " + t.getClass().getSimpleName());
        }
    }
}
