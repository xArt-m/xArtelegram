package org.telegram.messenger.shadservice.errors;

/**
 * Typed failure for every Shad service operation. Messages must never contain
 * secrets (no phone/code/token/key material) — server status strings such as
 * "CodeIsInvalid" are protocol facts and are safe to carry.
 */
public final class ShadException extends Exception {

    public enum FailureKind {
        NETWORK,
        PROTOCOL,
        INVALID_AUTH,
        INVALID_INPUT,
        CODE_INVALID,
        CODE_EXPIRED,
        PASSKEY_REQUIRED,
        RATE_LIMIT,
        SERVER,
        UNKNOWN
    }

    public final FailureKind kind;
    /** HTTP status code, or -1 when not applicable. */
    public final int httpStatus;
    /** Server status/status_det string when the server provided one, else null. */
    public final String serverStatus;

    public ShadException(FailureKind kind, String message) {
        this(kind, message, -1, null, null);
    }

    public ShadException(FailureKind kind, String message, int httpStatus, String serverStatus) {
        this(kind, message, httpStatus, serverStatus, null);
    }

    public ShadException(FailureKind kind, String message, int httpStatus, String serverStatus, Throwable cause) {
        super(message, cause);
        this.kind = kind != null ? kind : FailureKind.UNKNOWN;
        this.httpStatus = httpStatus;
        this.serverStatus = serverStatus;
    }

    public static ShadException network(String message, Throwable cause) {
        return new ShadException(FailureKind.NETWORK, message, -1, null, cause);
    }

    public static ShadException protocol(String message) {
        return new ShadException(FailureKind.PROTOCOL, message);
    }
}
