/*
 * xA Sh — Shad backend configuration.
 *
 * This file is part of the xA Sh application. The UI/architecture is derived from the
 * Telegram for Android open-source client (GPL v2 or later). The networking layer below
 * is an INDEPENDENT implementation for the Shad messenger and is NOT Telegram MTProto.
 *
 * IMPORTANT: The endpoints and method names below are taken from publicly documented,
 * UNOFFICIAL Shad client libraries and community references. They are NOT an official,
 * guaranteed-stable API. Every method MUST be validated against a real Shad account and
 * the verified server response before relying on it (see API_DOCUMENTATION.md).
 */

package org.telegram.messenger.shad;

public final class ShadConfig {

    private ShadConfig() {
    }

    /** Shad API protocol version used by the documented client libraries. */
    public static final int API_VERSION = 6;

    /** Client platform identifier reported to the Shad service. */
    public static final String PLATFORM = "shad_android";

    /** Application version reported to the Shad service. */
    public static final String APP_VERSION = "1.05";

    /**
     * Default Shad API base URL. Overridable at runtime via {@link #setBaseUrl(String)}
     * once the operator has verified the correct, current Shad endpoint.
     */
    public static final String DEFAULT_BASE_URL = "https://shadmessenger2.iranlms.ir/";

    private static volatile String baseUrl = DEFAULT_BASE_URL;

    public static void setBaseUrl(String url) {
        if (url != null && !url.trim().isEmpty()) {
            baseUrl = url.trim().endsWith("/") ? url.trim() : url.trim() + "/";
        }
    }

    public static String getBaseUrl() {
        return baseUrl;
    }

    /** Known Shad API method names (from public Shad client libraries). */
    public static final class Method {
        public static final String GET_USER_INFO = "getUserInfo";
        public static final String SEND_MESSAGE = "sendMessage";
        public static final String GET_CHATS = "getChats";
        public static final String GET_HISTORY = "getHistory";
        public static final String GET_UPDATES = "getUpdates";
        public static final String DELETE_MESSAGE = "deleteMessage";
        public static final String EDIT_MESSAGE = "editMessage";
        public static final String FORWARD_MESSAGE = "forwardMessage";
        public static final String UPLOAD_FILE = "uploadFile";
        public static final String DOWNLOAD_FILE = "downloadFile";
        public static final String SEND_FILE = "sendFile";
        public static final String GET_CONTACTS = "getContacts";
        public static final String GET_GROUPS = "getGroups";
        public static final String GET_CHANNELS = "getChannels";
        public static final String GET_MEMBERS = "getMembers";
        public static final String GET_SESSIONS = "getSessions";
        public static final String LOGOUT = "logout";
        public static final String SEARCH_MESSAGES = "searchMessages";
        public static final String GET_DCS = "getDCs";

        // Authentication / login
        public static final String REQUEST_CODE = "requestCode";
        public static final String SIGN_IN = "signIn";
        public static final String TWO_STEP_VERIFY = "twoStepVerify";
        public static final String REGISTER_DEVICE = "registerDevice";

        private Method() {
        }
    }

    /** Thrown when a Shad request fails or returns an error payload. */
    public static final class ShadException extends Exception {
        public final int code;

        public ShadException(String message) {
            this(message, -1);
        }

        public ShadException(String message, int code) {
            super(message);
            this.code = code;
        }
    }
}
