/*
 * xA Sh — Accounts tab.
 *
 * Lists every connected Shad account (no hardcoded limit). Tap to make an account
 * active, long-press to remove it, button at the bottom to add a new account via the
 * phone -> code -> 2FA login flow. Built on Telegram's BaseFragment/simpleActionBar
 * so it inherits the original glass header, theme engine and transitions.
 */

package org.telegram.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.shad.ShadAccount;
import org.telegram.messenger.shad.ShadAccountManager;
import org.telegram.messenger.shad.ShadUpdates;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

public class XArtAccountsActivity extends BaseFragment implements MainTabsActivity.TabFragmentDelegate {

    private LinearLayout container;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);

        simpleActionBar.setTitle(LocaleController.getString(R.string.MainTabsAccounts));
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                // tab root: no back action
            }
        });

        fragmentView = new ScrollView(context);
        ((ScrollView) fragmentView).setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));

        container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(16),
                AndroidUtilities.dp(16), AndroidUtilities.dp(16));
        ((ScrollView) fragmentView).addView(container, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        rebuildList();
        return fragmentView;
    }

    private void rebuildList() {
        if (container == null || getContext() == null) {
            return;
        }
        container.removeAllViews();
        ShadAccountManager manager = ShadAccountManager.getInstance(getContext());
        ShadAccount active = manager.getActive();

        if (manager.isEmpty()) {
            TextView empty = new TextView(getContext());
            empty.setText(LocaleController.getString(R.string.XArtNoAccounts));
            empty.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            empty.setTextSize(15);
            container.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        for (ShadAccount account : manager.getAll()) {
            boolean isActive = active != null && active.getId().equals(account.getId());
            TextView row = new TextView(getContext());
            String label = account.getLabel();
            // xA Sh: show the REAL state of each account (API + live channel + host),
            // never a cosmetic "Connected". Data comes from the account runtime,
            // the live WebSocket manager and the host registry.
            String apiState = apiStateLabel(account);
            String liveState = org.telegram.messenger.shadservice.realtime.ShadRealtime
                    .getInstance().describe(account.getId());
            String host = org.telegram.messenger.shadservice.transport.HostRegistry.get().pinnedHost();
            String lastSync = account.lastSyncTime > 0
                    ? android.text.format.DateFormat.getTimeFormat(getContext())
                        .format(new java.util.Date(account.lastSyncTime))
                    : "—";
            String text = label + "\n"
                    + "API: " + apiState
                    + "\nLive: " + liveState
                    + "\nServer: " + (host != null ? host : "—")
                    + "\nLast sync: " + lastSync
                    + (account.unreadCount > 0 ? " · " + account.unreadCount + " " + LocaleController.getString(R.string.XArtUnread) : "")
                    + (isActive ? "\n● " + LocaleController.getString(R.string.XArtAccountActive) : "");
            row.setText(text);
            row.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            row.setTextSize(16);
            row.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
            row.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(14), AndroidUtilities.dp(14), AndroidUtilities.dp(14));
            row.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
            row.setOnClickListener(v -> {
                manager.setActive(account.getId());
                rebuildList();
            });
            row.setOnLongClickListener(v -> {
                new AlertDialog.Builder(getContext())
                        .setTitle(LocaleController.getString(R.string.XArtRemoveAccount))
                        .setMessage(label)
                        .setPositiveButton(R.string.XArtRemoveAccount, (d, w) -> {
                            ShadUpdates.getInstance().stop(account.getId());
                            manager.removeAccount(account.getId());
                            rebuildList();
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                return true;
            });
            container.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0, 0, 0, AndroidUtilities.dp(8)));
        }

        TextView add = new TextView(getContext());
        add.setText(LocaleController.getString(R.string.XArtAddAccount));
        add.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        add.setTextSize(16);
        add.setGravity(Gravity.CENTER);
        add.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(16), AndroidUtilities.dp(14), AndroidUtilities.dp(16));
        add.setOnClickListener(v -> presentFragment(new LoginActivity())); // add Shad account (stock login UI, Shad backend)
        container.addView(add, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0, AndroidUtilities.dp(8), 0, 0));

        // Real, live network status: discovery result, sockets, storages and the
        // live channel of each account. Never tokens, never session secrets.
        TextView net = new TextView(getContext());
        net.setText(LocaleController.getString(R.string.XArtNetworkStatus)
                + "\n" + org.telegram.messenger.shadservice.transport.HostRegistry.get().describe());
        net.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        net.setTextSize(13);
        net.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(14), AndroidUtilities.dp(14), AndroidUtilities.dp(14));
        net.setOnClickListener(v -> showNetworkStatus(manager));
        container.addView(net, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0, AndroidUtilities.dp(12), 0, 0));
    }

    /** Full network report assembled from live objects (no secrets). */
    private void showNetworkStatus(@NonNull ShadAccountManager manager) {
        StringBuilder sb = new StringBuilder();
        org.telegram.messenger.shadservice.transport.HostRegistry registry =
                org.telegram.messenger.shadservice.transport.HostRegistry.get();
        long discoveredAt = registry.discoveredAtMs();
        sb.append("Discovery: ").append(discoveredAt > 0
                ? android.text.format.DateFormat.getTimeFormat(getContext()).format(new java.util.Date(discoveredAt))
                : LocaleController.getString(R.string.XArtNetworkNotDiscovered)).append('\n');
        sb.append("API hosts: ").append(registry.discoveredApiHosts()).append('\n');
        sb.append("Active API: ").append(registry.pinnedHost() != null ? registry.pinnedHost() : "—").append('\n');
        sb.append("Sockets: ").append(registry.discoveredSockets()).append('\n');
        java.util.Map<String, String> storages = registry.discoveredStorages();
        sb.append("Storage: ").append(storages.isEmpty() ? "—"
                : storages.size() + " DCs, e.g. " + storages.values().iterator().next()).append('\n');
        for (ShadAccount account : manager.getAll()) {
            sb.append('\n').append(account.getLabel()).append('\n');
            sb.append("  API: ").append(apiStateLabel(account)).append('\n');
            sb.append("  Live: ").append(org.telegram.messenger.shadservice.realtime.ShadRealtime
                    .getInstance().describe(account.getId())).append('\n');
            sb.append("  Last sync: ").append(account.lastSyncTime > 0
                    ? android.text.format.DateFormat.getTimeFormat(getContext()).format(new java.util.Date(account.lastSyncTime))
                    : "—").append('\n');
        }
        new AlertDialog.Builder(getContext())
                .setTitle(LocaleController.getString(R.string.XArtNetworkStatus))
                .setMessage(sb.toString())
                .setPositiveButton("OK", null)
                .show();
    }

    /**
     * @return an honest label for the API connection state of this account.
     * The API answer (a validated Shad response) is the authority; the live
     * WebSocket is reported separately and never downgrades the API state.
     */
    private String apiStateLabel(@NonNull ShadAccount account) {
        org.telegram.messenger.shadservice.connection.ShadConnectionState state;
        switch (account.status) {
            case CONNECTED:
                state = org.telegram.messenger.shadservice.connection.ShadConnectionState.CONNECTED;
                break;
            case CONNECTING:
                state = org.telegram.messenger.shadservice.connection.ShadConnectionState.RECONNECTING;
                break;
            case ERROR:
                state = account.lastError != null && account.lastError.contains("AUTH")
                        ? org.telegram.messenger.shadservice.connection.ShadConnectionState.AUTHENTICATION_REQUIRED
                        : org.telegram.messenger.shadservice.connection.ShadConnectionState.PROTOCOL_ERROR;
                break;
            case DISCONNECTED:
            default:
                state = org.telegram.messenger.shadservice.connection.ShadConnectionState.DISCONNECTED;
                break;
        }
        return state.label() + (account.lastError != null && account.status != ShadAccount.Status.CONNECTED
                ? " (" + account.lastError + ")" : "");
    }

    private final Runnable refreshRunnable = new Runnable() {
        @Override
        public void run() {
            rebuildList();
            AndroidUtilities.runOnUIThread(this, 2000);
        }
    };

    @Override
    public void onResume() {
        super.onResume();
        rebuildList();
        // States change on the network threads; refresh the list cheaply so the
        // user always sees the CURRENT state instead of a stale snapshot.
        AndroidUtilities.runOnUIThread(refreshRunnable, 2000);
    }

    @Override
    public void onPause() {
        super.onPause();
        AndroidUtilities.cancelRunOnUIThread(refreshRunnable);
    }
}
