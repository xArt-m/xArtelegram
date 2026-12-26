package org.telegram.messenger.shadservice.session;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.security.PrivateKey;
import java.util.Arrays;

/**
 * In-memory Shad session for one account. Holds secret material
 * (decrypted auth key bytes, RSA private key) — instances must NEVER be
 * logged or written anywhere except through {@link SessionStore}.
 *
 * <p>Session shape follows the v6 contract: {auth, guid, private_key,
 * user_agent} plus the account phone number for display/recovery.</p>
 */
public final class ShadSession {

    public final String serverUserGuid;
    public final String phoneNumber;
    public final String userAgent;
    public final String privateKeyPem;

    private final byte[] authKey;
    private volatile PrivateKey parsedPrivateKey;

    public ShadSession(@NonNull String serverUserGuid, @Nullable String phoneNumber,
                       @NonNull String userAgent, @NonNull String privateKeyPem,
                       @NonNull byte[] authKey) {
        this.serverUserGuid = serverUserGuid;
        this.phoneNumber = phoneNumber;
        this.userAgent = userAgent;
        this.privateKeyPem = privateKeyPem;
        this.authKey = authKey.clone();
    }

    /** Defensive copy of the decrypted auth key bytes. */
    @NonNull
    public byte[] getAuthKey() {
        return authKey.clone();
    }

    /** Lazily parsed RSA private key (parsed once, then cached). */
    @Nullable
    public PrivateKey getPrivateKey() {
        PrivateKey k = parsedPrivateKey;
        if (k != null) {
            return k;
        }
        try {
            k = org.telegram.messenger.shadservice.crypto.WireCrypto.parsePrivateKey(privateKeyPem);
        } catch (Exception e) {
            return null;
        }
        parsedPrivateKey = k;
        return k;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ShadSession)) {
            return false;
        }
        ShadSession other = (ShadSession) o;
        return serverUserGuid.equals(other.serverUserGuid)
                && Arrays.equals(authKey, other.authKey);
    }

    @Override
    public int hashCode() {
        return serverUserGuid.hashCode() * 31 + Arrays.hashCode(authKey);
    }

    /** Deliberately secret-free representation. */
    @Override
    public String toString() {
        return "ShadSession{guidPresent=" + !serverUserGuid.isEmpty()
                + ", authLen=" + authKey.length + "}";
    }
}
