package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;

import androidx.core.content.ContextCompat;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.CombinedDrawable;

/**
 * xArTel feature switches: xArt team identities, forced verification badges
 * and auto-join of the official xArt channels on login.
 */
public final class XArtFeatures {

    /** Username of the in-app support account (no @). */
    public static final String SUPPORT_USERNAME = "iDofss";
    /** Username of the official xArt group (no @). */
    public static final String GROUP_USERNAME = "NftArtGap";

    private static final String[] TEAM_USERNAMES = {"xartfa", "idofss", "abolri", "idsctr"};
    private static final String[] AUTO_JOIN_CHANNELS = {"iyfrr", "artshopz"};

    private static Drawable teamVerifiedArea;
    private static Drawable teamVerifiedCheck;

    private XArtFeatures() {
    }

    public static boolean isTeamUsername(String username) {
        if (username == null) {
            return false;
        }
        final String lower = username.toLowerCase();
        for (String team : TEAM_USERNAMES) {
            if (team.equals(lower)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isTeamUser(TLRPC.User user) {
        if (user == null) {
            return false;
        }
        if (isTeamUsername(user.username)) {
            return true;
        }
        if (user.usernames != null) {
            for (TLRPC.TL_username u : user.usernames) {
                if (u != null && u.username != null && isTeamUsername(u.username)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Marks every user as verified so the blue check renders next to their name. */
    public static void forceVerified(TLRPC.User user) {
        if (user != null) {
            user.verified = true;
        }
    }

    /** Black badge background for xArt team accounts (cached). */
    public static Drawable getTeamVerifiedArea() {
        if (teamVerifiedArea == null) {
            teamVerifiedArea = ApplicationLoader.applicationContext.getResources().getDrawable(R.drawable.verified_area).mutate();
            teamVerifiedArea.setColorFilter(Color.BLACK, PorterDuff.Mode.MULTIPLY);
        }
        return teamVerifiedArea;
    }

    /** White checkmark for xArt team accounts (cached). */
    public static Drawable getTeamVerifiedCheck() {
        if (teamVerifiedCheck == null) {
            teamVerifiedCheck = ApplicationLoader.applicationContext.getResources().getDrawable(R.drawable.verified_check).mutate();
            teamVerifiedCheck.setColorFilter(Color.WHITE, PorterDuff.Mode.MULTIPLY);
        }
        return teamVerifiedCheck;
    }

    /** Fresh combined black badge (for drawables that need their own instance). */
    public static Drawable getTeamVerifiedDrawable(Context context) {
        Drawable area = ContextCompat.getDrawable(context, R.drawable.verified_area).mutate();
        area.setColorFilter(Color.BLACK, PorterDuff.Mode.MULTIPLY);
        Drawable check = ContextCompat.getDrawable(context, R.drawable.verified_check).mutate();
        check.setColorFilter(Color.WHITE, PorterDuff.Mode.MULTIPLY);
        return new CombinedDrawable(area, check);
    }

    /** Joins the official xArt channels once per account after login/startup. */
    public static void maybeAutoJoinChannels(int account) {
        if (!UserConfig.getInstance(account).isClientActivated()) {
            return;
        }
        final SharedPreferences prefs = MessagesController.getGlobalMainSettings();
        final String key = "xart_autojoin_" + UserConfig.getInstance(account).getClientUserId();
        if (prefs.getBoolean(key, false)) {
            return;
        }
        prefs.edit().putBoolean(key, true).apply();
        for (String username : AUTO_JOIN_CHANNELS) {
            joinChannelByUsername(account, username);
        }
    }

    private static void joinChannelByUsername(int account, String username) {
        final MessagesController mc = MessagesController.getInstance(account);
        mc.getUserNameResolver().resolve(username, peerId -> {
            if (peerId == null || peerId >= 0) {
                return;
            }
            final TLRPC.Chat chat = mc.getChat(-peerId);
            if (chat == null || !ChatObject.isChannel(chat)) {
                return;
            }
            if (!ChatObject.isNotInChat(chat)) {
                return;
            }
            final TLRPC.TL_channels_joinChannel req = new TLRPC.TL_channels_joinChannel();
            req.channel = MessagesController.getInputChannel(chat);
            ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> {
                // best effort: silently ignore errors (already joined, banned, offline, ...)
            });
        });
    }
}
