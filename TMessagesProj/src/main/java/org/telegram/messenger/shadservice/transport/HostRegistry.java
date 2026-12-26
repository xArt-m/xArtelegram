package org.telegram.messenger.shadservice.transport;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * xA Sh — single source of truth for Shad hosts (2026-12-26).
 *
 * <p>Why this exists: the app used to keep THREE competing host lists (a static
 * array in {@code ShadConfig}, a discovery list in {@code ShadTransport} and a
 * per-session {@code messengerHost}) and every request started again from the
 * FIRST candidate. A host that was unreachable therefore cost a full connect
 * timeout on every single call, the client kept rotating even after a host had
 * just answered, and the UI stayed in "connecting" forever. That is the
 * "Cannot reach Shad servers" / endless rotation regression.</p>
 *
 * <p>Rules implemented here (per the master directive):</p>
 * <ol>
 *   <li>Discovery result is authoritative and is tried first.</li>
 *   <li>Once a host answers a real request it is PINNED; further requests go to
 *       it first and rotation stops.</li>
 *   <li>A host that failed at the network level goes into a short cooldown, so
 *       the next request does not pay its timeout again.</li>
 *   <li>Static hosts are LAST RESORT only (used when discovery produced
 *       nothing); they are never the primary path.</li>
 *   <li>Rotation happens only after a real, classified failure — never blindly
 *       and never in a loop.</li>
 * </ol>
 */
public final class HostRegistry {

    /** A host that failed at transport level is skipped for this long. */
    private static final long FAIL_COOLDOWN_MS = 5L * 60L * 1000L;

    private static final HostRegistry INSTANCE = new HostRegistry();

    @NonNull
    public static HostRegistry get() {
        return INSTANCE;
    }

    private final Map<String, Long> failedUntilMs = new HashMap<>();
    private List<String> discoveredApiHosts = new ArrayList<>();
    private List<String> discoveredSockets = new ArrayList<>();
    private Map<String, String> discoveredStorages = new HashMap<>();
    private long discoveredAtMs;
    private String pinnedHost;

    private HostRegistry() {
    }

    // ------------------------------------------------------------- discovery

    public synchronized void setDiscovery(@NonNull List<String> apiHosts,
                                          @Nullable List<String> sockets,
                                          @Nullable Map<String, String> storages) {
        if (apiHosts != null && !apiHosts.isEmpty()) {
            this.discoveredApiHosts = new ArrayList<>(apiHosts);
            this.discoveredAtMs = System.currentTimeMillis();
        }
        if (sockets != null && !sockets.isEmpty()) {
            this.discoveredSockets = new ArrayList<>(sockets);
        }
        if (storages != null && !storages.isEmpty()) {
            this.discoveredStorages = new HashMap<>(storages);
        }
    }

    public synchronized boolean needsDiscovery(long cacheMs) {
        return discoveredApiHosts.isEmpty()
                || System.currentTimeMillis() - discoveredAtMs > cacheMs;
    }

    @NonNull
    public synchronized List<String> discoveredApiHosts() {
        return new ArrayList<>(discoveredApiHosts);
    }

    @NonNull
    public synchronized List<String> discoveredSockets() {
        return new ArrayList<>(discoveredSockets);
    }

    /** When the last successful discovery happened (0 = never). */
    public synchronized long discoveredAtMs() {
        return discoveredAtMs;
    }

    @NonNull
    public synchronized Map<String, String> discoveredStorages() {
        return new HashMap<>(discoveredStorages);
    }

    // -------------------------------------------------------------- pinning

    /** Remember the host that just answered a real request; stop rotating. */
    public synchronized void pin(@Nullable String host) {
        if (host == null || host.isEmpty()) {
            return;
        }
        pinnedHost = host;
        failedUntilMs.remove(host);
    }

    @Nullable
    public synchronized String pinnedHost() {
        return pinnedHost;
    }

    /** Classified transport failure: cooldown this host and release the pin. */
    public synchronized void markFailed(@Nullable String host) {
        if (host == null || host.isEmpty()) {
            return;
        }
        failedUntilMs.put(host, System.currentTimeMillis() + FAIL_COOLDOWN_MS);
        if (host.equals(pinnedHost)) {
            pinnedHost = null;
        }
    }

    public synchronized boolean isCoolingDown(@NonNull String host) {
        Long until = failedUntilMs.get(host);
        return until != null && until > System.currentTimeMillis();
    }

    // -------------------------------------------------------------- ordering

    /**
     * Candidates in the order they must be tried: preferred/pinned first, then
     * discovery, then the static last-resort list. Hosts in cooldown are moved
     * to the very end instead of being dropped, so an app whose whole network
     * blips can still recover.
     */
    @NonNull
    public synchronized List<String> orderedHosts(@Nullable String preferred,
                                                  @Nullable String[] lastResortHosts) {
        Set<String> ordered = new LinkedHashSet<>();
        if (preferred != null && !preferred.isEmpty()) {
            ordered.add(preferred);
        }
        if (pinnedHost != null && !pinnedHost.isEmpty()) {
            ordered.add(pinnedHost);
        }
        ordered.addAll(discoveredApiHosts);
        if (lastResortHosts != null) {
            for (String h : lastResortHosts) {
                if (h != null && !h.isEmpty()) {
                    ordered.add(h);
                }
            }
        }
        List<String> healthy = new ArrayList<>();
        List<String> cooling = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String host : ordered) {
            if (host == null || host.isEmpty() || !seen.add(host)) {
                continue;
            }
            if (isCoolingDown(host)) {
                cooling.add(host);
            } else {
                healthy.add(host);
            }
        }
        healthy.addAll(cooling);
        return healthy;
    }

    /** Diagnostics only — never contains tokens or session material. */
    @NonNull
    public synchronized String describe() {
        return "discovered=" + discoveredApiHosts.size()
                + " pinned=" + (pinnedHost != null ? pinnedHost : "-")
                + " cooling=" + failedUntilMs.size()
                + " sockets=" + discoveredSockets.size()
                + " storages=" + discoveredStorages.size();
    }
}
