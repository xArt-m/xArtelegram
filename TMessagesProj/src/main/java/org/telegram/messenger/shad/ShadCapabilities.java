/*
 * xArt Sh — capability registry. Every UI feature must consult this registry
 * (or the ShadApiClient) so nothing unsupported is presented as working.
 * States describe verification level in xArt Sh, not the reference library:
 *  - SUPPORTED_AND_TESTED: verified end-to-end against the real Shad service
 *    from xArt Sh itself. (None yet — see SHAD_API_MATRIX.md.)
 *  - SUPPORTED_BUT_UNTESTED: real Shad method implemented from the verified
 *    wire protocol, not yet exercised with a live account from this app.
 *  - PARTIALLY_SUPPORTED: implemented with known limits.
 *  - UNSUPPORTED_BY_SHAD: Shad offers no equivalent; UI must not show it.
 *  - NOT_IMPLEMENTED: Shad may support it; xArt Sh does not implement it yet.
 *
 * Part of xArt Sh, derived from the Telegram Android source (GPL v2+, LICENSE).
 */
package org.telegram.messenger.shad;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** Single source of truth for what xArt Sh can honestly claim to support. */
public final class ShadCapabilities {

    public enum FeatureState {
        SUPPORTED_AND_TESTED,
        SUPPORTED_BUT_UNTESTED,
        PARTIALLY_SUPPORTED,
        UNSUPPORTED_BY_SHAD,
        NOT_IMPLEMENTED
    }

    public enum Feature {
        LOGIN_SEND_CODE,
        LOGIN_SIGN_IN,
        SESSION_RESTORE,
        PROFILE_GET_ME,
        CHAT_LIST,
        MESSAGE_HISTORY,
        MESSAGE_SEND_TEXT,
        MESSAGE_REPLY,
        MESSAGE_EDIT,
        MESSAGE_DELETE,
        MESSAGE_FORWARD,
        MESSAGE_PIN,
        MESSAGE_REACTION_ADD,
        MESSAGE_REACTION_REMOVE,
        MESSAGE_SEEN,
        MESSAGE_SEARCH_SERVER,
        MEDIA_UPLOAD_FILE,
        MEDIA_DOWNLOAD_FILE,
        MEDIA_SEND_IMAGE_VIDEO_VOICE_FILE,
        PROFILE_IMAGE_DOWNLOAD,
        CONTACTS_LIST,
        CONTACTS_LAST_ONLINE,
        CHATS_UPDATES_POLL,
        WEBSOCKET_UPDATES,
        DEVICE_REGISTER,
        PUSH_NOTIFICATIONS,
        STORIES,
        PREMIUM_BADGE,
        VERIFIED_BADGE_FABRICATED,
        TELEGRAM_PROXY,
        VOICE_CALLS,
        STICKER_SUBSCRIPTIONS,
        GIFTS_STARS_WALLET
    }

    private static final Map<Feature, FeatureState> STATES;

    static {
        EnumMap<Feature, FeatureState> map = new EnumMap<>(Feature.class);
        map.put(Feature.LOGIN_SEND_CODE, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.LOGIN_SIGN_IN, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.SESSION_RESTORE, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.PROFILE_GET_ME, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.CHAT_LIST, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MESSAGE_HISTORY, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MESSAGE_SEND_TEXT, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MESSAGE_REPLY, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MESSAGE_EDIT, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MESSAGE_DELETE, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MESSAGE_FORWARD, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MESSAGE_PIN, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MESSAGE_REACTION_ADD, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MESSAGE_REACTION_REMOVE, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MESSAGE_SEEN, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MESSAGE_SEARCH_SERVER, FeatureState.NOT_IMPLEMENTED);
        map.put(Feature.MEDIA_UPLOAD_FILE, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MEDIA_DOWNLOAD_FILE, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.MEDIA_SEND_IMAGE_VIDEO_VOICE_FILE, FeatureState.PARTIALLY_SUPPORTED);
        map.put(Feature.PROFILE_IMAGE_DOWNLOAD, FeatureState.PARTIALLY_SUPPORTED);
        map.put(Feature.CONTACTS_LIST, FeatureState.NOT_IMPLEMENTED);
        map.put(Feature.CONTACTS_LAST_ONLINE, FeatureState.NOT_IMPLEMENTED);
        map.put(Feature.CHATS_UPDATES_POLL, FeatureState.SUPPORTED_BUT_UNTESTED);
        map.put(Feature.WEBSOCKET_UPDATES, FeatureState.NOT_IMPLEMENTED);
        map.put(Feature.DEVICE_REGISTER, FeatureState.NOT_IMPLEMENTED);
        map.put(Feature.PUSH_NOTIFICATIONS, FeatureState.NOT_IMPLEMENTED);
        // Telegram-only surfaces: Shad has no equivalent here; never fake them.
        map.put(Feature.STORIES, FeatureState.UNSUPPORTED_BY_SHAD);
        map.put(Feature.PREMIUM_BADGE, FeatureState.UNSUPPORTED_BY_SHAD);
        map.put(Feature.VERIFIED_BADGE_FABRICATED, FeatureState.UNSUPPORTED_BY_SHAD);
        map.put(Feature.TELEGRAM_PROXY, FeatureState.UNSUPPORTED_BY_SHAD);
        map.put(Feature.VOICE_CALLS, FeatureState.NOT_IMPLEMENTED);
        map.put(Feature.STICKER_SUBSCRIPTIONS, FeatureState.UNSUPPORTED_BY_SHAD);
        map.put(Feature.GIFTS_STARS_WALLET, FeatureState.UNSUPPORTED_BY_SHAD);
        STATES = Collections.unmodifiableMap(map);
    }

    private ShadCapabilities() {
    }

    public static FeatureState stateOf(Feature feature) {
        FeatureState state = STATES.get(feature);
        return state == null ? FeatureState.NOT_IMPLEMENTED : state;
    }

    public static boolean isUsableFromUi(Feature feature) {
        FeatureState state = stateOf(feature);
        return state == FeatureState.SUPPORTED_AND_TESTED
                || state == FeatureState.SUPPORTED_BUT_UNTESTED
                || state == FeatureState.PARTIALLY_SUPPORTED;
    }

    public static Map<Feature, FeatureState> all() {
        return STATES;
    }
}
