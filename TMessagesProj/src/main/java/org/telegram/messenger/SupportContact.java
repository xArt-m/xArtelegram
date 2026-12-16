package org.telegram.messenger;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

/** Opens the xArtelegram support account in an official Telegram app, else in the browser. */
public final class SupportContact {

    public static final String USERNAME = "@idofss";
    private static final String DOMAIN = "idofss";
    private static final String[] OFFICIAL_PACKAGES = {"org.telegram.messenger", "org.telegram.messenger.web"};

    private SupportContact() {}

    public static void open(Context context) {
        for (String officialPackage : OFFICIAL_PACKAGES) {
            Intent app = new Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?domain=" + DOMAIN));
            app.setPackage(officialPackage);
            app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(app);
                return;
            } catch (ActivityNotFoundException ignore) {
                // not installed, try the next one
            }
        }
        // A browser selector stops this app from catching its own t.me link.
        Intent web = new Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/" + DOMAIN));
        Intent browser = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER);
        web.setSelector(browser);
        web.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(web);
        } catch (ActivityNotFoundException e) {
            FileLog.e(e);
        }
    }
}
