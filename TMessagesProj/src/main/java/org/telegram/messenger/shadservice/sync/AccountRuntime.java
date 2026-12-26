package org.telegram.messenger.shadservice.sync;

import androidx.annotation.NonNull;

import org.telegram.messenger.shadservice.session.ShadSession;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Per-account isolation unit (condition 6).
 *
 * <p>Each account owns exactly one runtime: its own serial executor (strict
 * per-account ordering), its own session reference, and its own health/backoff
 * state. No static or shared mutable session state exists in the service
 * layer, so adding an account can never duplicate another account's requests,
 * mix its messages, or block/disrupt its synchronization. A failure inside
 * this runtime is contained here (see {@link #markFailure()}).</p>
 *
 * <p>Phase 3 ships the container + executor; the polling loop that will run
 * on this executor arrives in Phase 6.</p>
 */
public final class AccountRuntime {

    public final String accountId;
    public final ShadSession session;

    private final ExecutorService executor;
    private volatile boolean closed;
    private volatile int consecutiveFailures;
    private volatile long lastFailureAtMs;
    private volatile long lastSuccessAtMs;

    public AccountRuntime(@NonNull String accountId, @NonNull ShadSession session) {
        if (accountId.isEmpty() || !accountId.equals(session.serverUserGuid)) {
            throw new IllegalArgumentException("runtime account and session must have the same server GUID");
        }
        this.accountId = accountId;
        this.session = session;
        this.executor = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "shad-account-" + accountId);
                t.setDaemon(true);
                return t;
            }
        });
    }

    /** Queue work on THIS account's serial executor. */
    public void execute(@NonNull Runnable task) {
        if (!closed) {
            executor.execute(task);
        }
    }

    public boolean isClosed() {
        return closed;
    }

    public void markSuccess() {
        consecutiveFailures = 0;
        lastSuccessAtMs = System.currentTimeMillis();
    }

    public void markFailure() {
        consecutiveFailures++;
        lastFailureAtMs = System.currentTimeMillis();
    }

    public int consecutiveFailures() {
        return consecutiveFailures;
    }

    public long lastFailureAtMs() {
        return lastFailureAtMs;
    }

    public long lastSuccessAtMs() {
        return lastSuccessAtMs;
    }

    /** Stop accepting work and shut the executor down (other accounts unaffected). */
    public void close() {
        closed = true;
        executor.shutdownNow();
    }
}
