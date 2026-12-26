package org.telegram.messenger.shadservice.ui;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.shadservice.model.AppAccount;
import org.telegram.messenger.shadservice.service.ShadAccountService;
import org.telegram.messenger.shadservice.session.ShadSession;
import org.telegram.messenger.Utilities;

import java.util.List;

/**
 * Minimal, honest post-login shell for a restored Shad session.
 *
 * <p>This is deliberately not MainTabsActivity: there is no Telegram user or
 * MTProto session to activate.  It shows only state returned by the Shad
 * account service and can retry a registration interrupted by a network error.
 * Messaging synchronization is a separate, live-device verification gate.</p>
 */
public final class ShadAccountFragment extends ShadBaseFragment {

    private TextView statusText;
    private Button retryButton;
    private boolean busy;

    @Override
    protected View createView(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        int pad = (int) (24 * density);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(pad, pad * 2, pad, pad);
        root.setBackgroundColor(Color.parseColor("#111114"));

        TextView title = new TextView(context);
        title.setText("xA Sh");
        title.setTextColor(Color.WHITE);
        title.setTextSize(28);
        root.addView(title);

        statusText = new TextView(context);
        statusText.setTextColor(Color.parseColor("#F2F2F5"));
        statusText.setTextSize(16);
        statusText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = (int) (20 * density);
        statusText.setLayoutParams(statusParams);
        root.addView(statusText);

        retryButton = new Button(context);
        retryButton.setText("Retry device registration");
        retryButton.setOnClickListener(v -> retryRegistration());
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        retryParams.topMargin = (int) (20 * density);
        retryButton.setLayoutParams(retryParams);
        root.addView(retryButton);

        refresh();
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        Context context = getContext();
        if (statusText == null || context == null) {
            return;
        }
        ShadAccountService service = ShadAccountService.getInstance(context);
        List<AppAccount> accounts = service.accounts();
        if (accounts.isEmpty()) {
            statusText.setText("No Shad account is connected.");
            retryButton.setVisibility(View.GONE);
            return;
        }
        AppAccount account = accounts.get(0);
        ShadSession session = service.sessionFor(account.localId);
        boolean registered = session != null && session.deviceRegistered;
        String phone = account.phoneNumber == null || account.phoneNumber.isEmpty()
                ? "" : "  •  +" + account.phoneNumber;
        statusText.setText((registered ? "Shad account connected" : "Shad sign-in succeeded; device registration is pending")
                + phone + "\nServer user: " + account.serverUserGuid);
        retryButton.setVisibility(registered || busy ? View.GONE : View.VISIBLE);
        retryButton.setEnabled(!busy);
    }

    private void retryRegistration() {
        Context context = getContext();
        if (busy || context == null) {
            return;
        }
        final ShadAccountService service = ShadAccountService.getInstance(context);
        final ShadSession pending = service.pendingSession();
        if (pending == null) {
            refresh();
            return;
        }
        busy = true;
        retryButton.setEnabled(false);
        statusText.setText("Retrying device registration…");
        Utilities.globalQueue.postRunnable(() -> {
            final String error;
            try {
                service.retryDeviceRegistration(pending.serverUserGuid);
                error = null;
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            AndroidUtilities.runOnUIThread(() -> {
                busy = false;
                if (error != null && statusText != null) {
                    statusText.setText("Device registration is still pending: " + error);
                    retryButton.setVisibility(View.VISIBLE);
                    retryButton.setEnabled(true);
                } else {
                    refresh();
                }
            });
        });
    }
}
