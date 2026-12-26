/*
 * xA Sh — application identity.
 *
 * Single source of truth for the rebranded identity. The UI/architecture is derived
 * from the Telegram for Android open-source client (GPL v2 or later); this metadata
 * establishes the independent xA Sh identity on top of it.
 */

package org.telegram.messenger.xart;

public final class XArtShConstants {

    private XArtShConstants() {
    }

    public static final String APP_NAME = "xA Sh";
    public static final String APP_NAME_FULL = "xArt Sh";
    public static final String APP_VERSION_NAME = "1.05";
    public static final int APP_VERSION_CODE = 105;
    public static final String PACKAGE_ID = "com.xart.sh.manager";

    /** Support / questions / legal redirects go to this Telegram contact. */
    public static final String SUPPORT_USER = "idofss";
    public static final String SUPPORT_URL = "https://t.me/idofss";

    /** Theme compatibility: xA Sh accepts standard Telegram .attheme files (see Theme.kt). */
    public static final boolean TELEGRAM_THEME_COMPATIBLE = true;
}
