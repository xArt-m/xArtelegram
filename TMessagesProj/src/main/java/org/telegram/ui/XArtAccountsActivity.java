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
            String status = account.status.name();
            String text = label + "\n" + status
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
        add.setOnClickListener(v -> presentFragment(new org.telegram.messenger.shadservice.ui.ShadLoginFragment())); // xA Sh rebuild: add Shad account
        container.addView(add, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0, AndroidUtilities.dp(8), 0, 0));
    }

    @Override
    public void onResume() {
        super.onResume();
        rebuildList();
    }
}
