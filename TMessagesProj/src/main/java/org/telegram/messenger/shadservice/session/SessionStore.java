package org.telegram.messenger.shadservice.session;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.shadservice.errors.ShadException;

import java.util.List;

/**
 * Secure per-account session persistence (SPEC §6).
 *
 * <p>Implementations must store sessions encrypted at rest, keyed by the LOCAL
 * account id (never by phone number), reject records whose stored server GUID
 * differs from that id, and never write secrets to logs. The AndroidKeyStore
 * implementation is present; live restoration still requires a device test.</p>
 */
public interface SessionStore {

    void save(@NonNull String accountId, @NonNull ShadSession session) throws ShadException;

    @Nullable
    ShadSession load(@NonNull String accountId);

    void delete(@NonNull String accountId);

    @NonNull
    List<String> accountIds();
}
