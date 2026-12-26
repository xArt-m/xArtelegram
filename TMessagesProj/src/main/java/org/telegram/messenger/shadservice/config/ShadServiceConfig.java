package org.telegram.messenger.shadservice.config;

/**
 * Static configuration for the Shad service layer.
 * Values are protocol facts only (see ARCHITECTURE_AUDIT.md section 6a):
 * DC discovery endpoint, wire api_version "6", and the client identity string
 * that was device-proven during the 2.1.2 login.
 */
public final class ShadServiceConfig {

    /** DC discovery endpoint (GET). Primary source of API hosts. */
    public static final String DC_DISCOVERY_URL = "https://shgetdcmess.iranlms.ir/";

    /** Outer wire protocol version. */
    public static final String API_VERSION = "6";

    /**
     * Client identity sent inside every request. "Main/4.4.26/Web" is the
     * identity string with which login succeeded on device (2.1.2).
     */
    public static final String DEFAULT_CLIENT_IDENTITY = "Main/4.4.26/Web";

    /**
     * Built-in API hosts used only if discovery yields nothing.
     * Discovery is primary; these are last-resort fallbacks.
     */
    /**
     * Last-resort API hosts, used ONLY when discovery is unreachable.
     * First six: device-proven legacy DC list. Last three: Esi098 live
     * getDCs snapshot (2026-11-06). Discovery results always take priority
     * and rotation happens only within the discovered set.
     */
    public static final String[] FALLBACK_HOSTS = {
            "shadmessenger60.iranlms.ir",
            "shadmessenger145.iranlms.ir",
            "shadmessenger40.iranlms.ir",
            "shadmessenger23.iranlms.ir",
            "shadmessenger57.iranlms.ir",
            "shadmessenger2.iranlms.ir",
            "shadmessenger125.iranlms.ir",
            "shadmessenger180.iranlms.ir",
            "shadmessenger152.iranlms.ir"
    };

    public static final String DEFAULT_HOST = FALLBACK_HOSTS[0];

    public static final int CONNECT_TIMEOUT_MS = 15000;
    public static final int READ_TIMEOUT_MS = 30000;
    public static final long DISCOVERY_CACHE_MS = 30L * 60L * 1000L;

    /** Client identity object sent inside every request (device-proven shape). */
    public static final String CLIENT_APP_NAME = "Main";
    public static final String CLIENT_APP_VERSION = "4.4.26";
    public static final String CLIENT_PLATFORM = "Web";
    public static final String CLIENT_PACKAGE = "web.shad.ir";
    public static final String CLIENT_LANG_CODE = "fa";

    /** Hard cap for any paginated listing (chats/contacts) per sync round. */
    public static final int MAX_PAGES = 50;

    private ShadServiceConfig() {
    }
}
