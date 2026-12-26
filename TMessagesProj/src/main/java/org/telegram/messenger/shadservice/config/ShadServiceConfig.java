package org.telegram.messenger.shadservice.config;

/**
 * Static configuration for the Shad service layer.
 * Values are protocol facts only (see ARCHITECTURE_AUDIT.md section 6a):
 * DC discovery endpoint, wire api_version "6", and the client identity string
 * that was device-proven during the 2.1.2 login.
 */
public final class ShadServiceConfig {

    /**
     * DC discovery endpoint. Called with POST + the PLAIN IranLMS envelope
     * {"api_version":"4","method":"getDCs","data":{},"client":{...}} exactly as
     * documented in the public API reference. A plain GET returns nothing useful
     * and was the reason discovery always came back empty (endless rotation).
     */
    public static final String DC_DISCOVERY_URL = "https://shgetdcmess.iranlms.ir/";

    /** Discovery is a separate, unencrypted call with its own api_version. */
    public static final String DISCOVERY_API_VERSION = "4";
    public static final String DISCOVERY_METHOD = "getDCs";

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
    public static final String[] FALLBACK_HOSTS = {
            "shadmessenger125.iranlms.ir",
            "shadmessenger180.iranlms.ir",
            "shadmessenger152.iranlms.ir"
    };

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
