package org.telegram.messenger;

/**
 * xArt Sh feature constants.
 *
 * Removed in the Shad reconstruction: forced verification badges for every
 * user, fabricated "team" verified marks, and automatic joining of Telegram
 * channels. Verification/Premium indicators now render only from actual
 * server-provided user state; Shad profiles must never inherit fake badges.
 */
public final class XArtFeatures {

    /** Username of the in-app support account (no @). */
    public static final String SUPPORT_USERNAME = "iDofss";
    /** Username of the official xArt group (no @). */
    public static final String GROUP_USERNAME = "NftArtGap";

    private XArtFeatures() {
    }
}
