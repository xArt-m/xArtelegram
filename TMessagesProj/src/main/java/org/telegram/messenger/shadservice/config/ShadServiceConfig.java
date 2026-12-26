package org.telegram.messenger.shadservice.config;

/**
 * Static configuration for the candidate Shad v6 service layer.
 * The discovery endpoint and client identity come from public Shad web
 * protocol references. They have not been live-verified by this checkout;
 * do not treat these constants as proof of a successful server login.
 */
public final class ShadServiceConfig {

    /** DC discovery endpoint. Primary source of API hosts. */
    public static final String DC_DISCOVERY_URL = "https://shgetdcmess.iranlms.ir/";

    /** Plain service-metadata endpoint used before the first encrypted RPC. */
    public static final String SERVICE_BASE_INFO_URL = "https://shservicesbase.iranlms.ir/";

    /** Outer wire protocol version. */
    public static final String API_VERSION = "6";

    /**
     * Client identity sent inside every request. This is the public web
     * reference profile; Android device-profile verification is still pending.
     */
    public static final String DEFAULT_CLIENT_IDENTITY = "Main/4.4.26/Web";

    /**
     * Discovery is mandatory. There is deliberately no built-in API host list:
     * a stale or guessed endpoint must never receive credentials or messages.
     */
    public static final int DISCOVERY_MAX_ATTEMPTS = 2;
    public static final long DISCOVERY_BACKOFF_MS = 500L;

    /** RSA size used by the maintained Shad client implementation. */
    public static final int RSA_KEY_SIZE_BITS = 2048;

    /** Web-compatible registerDevice profile from public protocol references. */
    public static final String DEVICE_MODEL = "Chrome";
    public static final String SYSTEM_VERSION = "Linux";
    public static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    public static final int CONNECT_TIMEOUT_MS = 15000;
    public static final int READ_TIMEOUT_MS = 30000;
    public static final long DISCOVERY_CACHE_MS = 30L * 60L * 1000L;

    /** Client identity object sent inside every request (reference shape). */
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
