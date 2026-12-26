/*
 * xA Sh — Shad backend configuration.
 *
 * Protocol facts below (hosts, API version 6, client meta profile, method names)
 * were cross-checked in two independent public third-party Shad client
 * implementations (Python "shadism" and PHP "shad-serializer-laravel"), which
 * agree on the wire format. They are NOT an official guaranteed API and have not
 * been verified against a live Shad account from this environment — see
 * API_DOCUMENTATION.md (capability matrix) and KNOWN_ISSUES.md.
 */

package org.telegram.messenger.shad;

import androidx.annotation.NonNull;

public final class ShadConfig {

    private ShadConfig() {
    }

    /** Shad API protocol version. */
    public static final int API_VERSION = 6;

    /** Application version reported in diagnostics (not the wire client meta). */
    public static final String APP_VERSION = "2.1.3";

    /**
     * Client meta profile sent inside every encrypted payload. Both inspected
     * reference implementations use the documented Web client profile; an
     * Android-native profile has never been verified against the live service,
     * so xA Sh follows the verified-by-reference profile for now.
     */
    public static final String CLIENT_APP_NAME = "Main";
    public static final String CLIENT_APP_VERSION = "4.4.26";
    public static final String CLIENT_PLATFORM = "Web";
    public static final String CLIENT_PACKAGE = "web.shad.ir";
    public static final String CLIENT_LANG_CODE = "fa";

    /** Messenger hosts used by the reference implementations (failover list). */
    public static final String[] DEFAULT_HOSTS = {
            "shadmessenger60.iranlms.ir",
            "shadmessenger145.iranlms.ir",
            "shadmessenger40.iranlms.ir",
            "shadmessenger23.iranlms.ir",
            "shadmessenger57.iranlms.ir",
            "shadmessenger2.iranlms.ir"
    };

    private static volatile String overrideHost;

    /** Force a specific API host (e.g. after verifying a current endpoint). */
    public static void setBaseUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            return;
        }
        String u = url.trim();
        u = u.replaceFirst("^https?://", "").replaceFirst("/.*$", "");
        if (!u.isEmpty()) {
            overrideHost = u;
        }
    }

    @NonNull
    public static String getBaseUrl() {
        return "https://" + getHost() + "/";
    }

    @NonNull
    public static String getHost() {
        return overrideHost != null ? overrideHost : DEFAULT_HOSTS[0];
    }

    /** Shad RPC method names, cross-checked across the reference implementations. */
    public static final class Method {
        public static final String SEND_CODE = "sendCode";
        public static final String SIGN_IN = "signIn";
        public static final String REGISTER_DEVICE = "registerDevice";
        public static final String GET_USER_INFO = "getUserInfo";
        public static final String GET_GROUP_INFO = "getGroupInfo";
        public static final String GET_CHANNEL_INFO = "getChannelInfo";
        public static final String UPDATE_PROFILE = "updateProfile";
        public static final String GET_CHATS = "getChats";
        public static final String GET_CHATS_UPDATES = "getChatsUpdates";
        public static final String GET_MESSAGES = "getMessages";
        public static final String GET_MESSAGES_UPDATES = "getMessagesUpdates";
        public static final String SEND_MESSAGE = "sendMessage";
        public static final String EDIT_MESSAGE = "editMessage";
        public static final String DELETE_MESSAGES = "deleteMessages";
        public static final String FORWARD_MESSAGES = "forwardMessages";
        public static final String SEEN_CHATS = "seenChats";
        public static final String SEND_CHAT_ACTIVITY = "sendChatActivity";
        public static final String ACTION_ON_MESSAGE_REACTION = "actionOnMessageReaction";
        public static final String REQUEST_SEND_FILE = "requestSendFile";
        public static final String GET_AVATARS = "getAvatars";
        public static final String GET_CONTACTS = "getContacts";
        public static final String SEARCH_GLOBAL_OBJECTS = "searchGlobalObjects";
        public static final String DELETE_CHAT_HISTORY = "deleteChatHistory";
        public static final String CHECK_TWO_STEP_PASSCODE = "checkTwoStepPasscode";
        public static final String TURN_OFF_TWO_STEP = "turnOffTwoStep";

        private Method() {
        }
    }

    /** Typed failure classification for per-account health reporting. */
    public enum FailureKind {
        NETWORK,
        SERVER,
        AUTH_EXPIRED,
        RATE_LIMIT,
        PROTOCOL,
        PASSWORD_REQUIRED,
        INVALID_INPUT,
        CODE_IS_INVALID,
        CODE_EXPIRED,
        INVALID_PASSKEY,
        PROTOCOL_MISMATCH,
        UNKNOWN
    }

    /** Thrown when a Shad request fails or returns a non-OK status. */
    public static final class ShadException extends Exception {
        public final int code;
        public final FailureKind kind;
        public final String serverStatus;

        public ShadException(String message) {
            this(message, -1, FailureKind.UNKNOWN, null);
        }

        public ShadException(String message, int code) {
            this(message, code, FailureKind.UNKNOWN, null);
        }

        public ShadException(@NonNull FailureKind kind, @NonNull String message, String serverStatus) {
            this(message, -1, kind, serverStatus);
        }

        public ShadException(String message, int code, @NonNull FailureKind kind, String serverStatus) {
            super(message);
            this.code = code;
            this.kind = kind;
            this.serverStatus = serverStatus;
        }

        public boolean isAuthExpired() {
            return kind == FailureKind.AUTH_EXPIRED;
        }
    }
}
