/*
 * xA Sh — Android notifications per Shad account.
 *
 * One notification channel per account; every notification shows sender, connected
 * account and preview, and deep-links into the exact conversation under the exact
 * account. Honours per-account enabled flags stored in SharedPreferences.
 */

package org.telegram.messenger.xart;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;

import org.telegram.messenger.shad.ShadAccount;

public final class XArtNotifications {

    private static final String PREFS = "xart_notifications";

    private XArtNotifications() {
    }

    @NonNull
    private static String channelId(@NonNull String accountId) {
        return "xart_sh_account_" + accountId;
    }

    public static boolean isEnabled(@NonNull Context context, @NonNull String accountId) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled_" + accountId, true);
    }

    public static void setEnabled(@NonNull Context context, @NonNull String accountId, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled_" + accountId, enabled).apply();
    }

    public static void ensureChannel(@NonNull Context context, @NonNull ShadAccount account) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null || nm.getNotificationChannel(channelId(account.getId())) != null) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(channelId(account.getId()),
                "xArt Sh · " + account.getLabel(), NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("New Shad messages for this account");
        nm.createNotificationChannel(ch);
    }

    public static void show(@NonNull Context context, @NonNull ShadAccount account, @NonNull String senderName,
                            @NonNull String preview, @NonNull String chatGuid, int iconRes) {
        if (!isEnabled(context, account.getId())) {
            return;
        }
        ensureChannel(context, account);
        Intent intent = new Intent(context, org.telegram.ui.LaunchActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        intent.putExtra("xart_account_id", account.getId());
        intent.putExtra("xart_chat_guid", chatGuid);
        int requestCode = (account.getId() + chatGuid).hashCode();
        PendingIntent pi = PendingIntent.getActivity(context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder b = new NotificationCompat.Builder(context, channelId(account.getId()))
                .setSmallIcon(iconRes != 0 ? iconRes : android.R.drawable.ic_dialog_email)
                .setContentTitle(senderName)
                .setContentText(DigitNormalizer.normalize(preview))
                .setStyle(new NotificationCompat.BigTextStyle().bigText(DigitNormalizer.normalize(preview)))
                .setSubText("Account: " + account.getLabel())
                .setAutoCancel(true)
                .setContentIntent(pi);
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(requestCode, b.build());
        }
    }
}
