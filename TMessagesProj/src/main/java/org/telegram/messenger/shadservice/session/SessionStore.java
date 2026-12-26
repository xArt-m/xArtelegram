package org.telegram.messenger.shadservice.session;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.shadservice.errors.ShadException;

import java.util.List;

/**
 * Secure per-account session persistence (SPEC §6).
 *
 * <p>Phase 3 ships this interface only. The encrypted implementation lands in
 * Phase 4 together with its dependency-gated step (AndroidX Security Crypto
 * is not present in the current build). Implementations must store sessions
 * encrypted at rest, keyed by the LOCAL account id (never by phone number),
 * and must never write secrets to logs.</p>
 */
public interface SessionStore {

    void save(@NonNull String accountId, @NonNull ShadSession session) throws ShadException;

    @Nullable
    ShadSession load(@NonNull String accountId);

    void delete(@NonNull String accountId);

    @NonNull
    List<String> accountIds();
}
