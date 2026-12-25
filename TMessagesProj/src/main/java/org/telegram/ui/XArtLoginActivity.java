/*
 * xA Sh — Shad login (phone -> code -> two-step verification).
 *
 * Step 1: enter phone, request code. Step 2: enter code, sign in. If the server then
 * requires two-step verification, step 3 appears; saved credentials from the encrypted
 * vault are offered for autofill but are only applied on explicit tap.
 * All network work runs off the UI thread; success starts that account's own update loop.
 */

package org.telegram.ui;

import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.shad.ShadAccount;
import org.telegram.messenger.shad.ShadAccountManager;
import org.telegram.messenger.shad.ShadAuth;
import org.telegram.messenger.shad.ShadConfig;
import org.telegram.messenger.shad.ShadSession;
import org.telegram.messenger.shad.ShadUpdates;
import org.telegram.messenger.xart.DigitNormalizer;
import org.telegram.messenger.xart.TwoFactorVault;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import java.util.List;

public class XArtLoginActivity extends BaseFragment {

    private ShadSession pendingSession;
    private EditText phoneField;
    private EditText codeField;
    private EditText passwordField;
    private TextView vaultHint;
    private Button actionButton;

    private static final int STEP_PHONE = 0;
    private static final int STEP_CODE = 1;
    private static final int STEP_PASSWORD = 2;
    private int step = STEP_PHONE;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);

        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setTitle(LocaleController.getString(R.string.XArtLoginTitle));
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        fragmentView = new ScrollView(context);
        ((ScrollView) fragmentView).setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(24), AndroidUtilities.dp(20), AndroidUtilities.dp(24));
        ((ScrollView) fragmentView).addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        phoneField = new EditText(context);
        phoneField.setHint(LocaleController.getString(R.string.XArtPhoneHint));
        phoneField.setInputType(InputType.TYPE_CLASS_PHONE);
        phoneField.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        root.addView(phoneField, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        codeField = new EditText(context);
        codeField.setHint(LocaleController.getString(R.string.XArtCodeHint));
        codeField.setInputType(InputType.TYPE_CLASS_NUMBER);
        codeField.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        codeField.setVisibility(View.GONE);
        root.addView(codeField, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0, AndroidUtilities.dp(12), 0, 0));

        passwordField = new EditText(context);
        passwordField.setHint(LocaleController.getString(R.string.XArtTwoStepHint));
        passwordField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordField.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        passwordField.setVisibility(View.GONE);
        root.addView(passwordField, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0, AndroidUtilities.dp(12), 0, 0));

        vaultHint = new TextView(context);
        vaultHint.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        vaultHint.setTextSize(13);
        vaultHint.setVisibility(View.GONE);
        root.addView(vaultHint, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0, AndroidUtilities.dp(8), 0, 0));

        actionButton = new Button(context);
        actionButton.setText(LocaleController.getString(R.string.XArtRequestCode));
        actionButton.setOnClickListener(v -> onActionClicked());
        root.addView(actionButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0, AndroidUtilities.dp(20), 0, 0));

        return fragmentView;
    }

    private void onActionClicked() {
        if (step == STEP_PHONE) {
            String phone = DigitNormalizer.normalize(phoneField.getText().toString());
            if (phone.length() < 10) {
                Toast.makeText(getContext(), R.string.XArtLoginFailed, Toast.LENGTH_SHORT).show();
                return;
            }
            pendingSession = ShadSession.create("acc_" + System.currentTimeMillis());
            actionButton.setEnabled(false);
            new Thread(() -> {
                try {
                    ShadAuth.requestCode(getContext(), pendingSession, phone);
                    AndroidUtilities.runOnUIThread(() -> {
                        step = STEP_CODE;
                        phoneField.setVisibility(View.GONE);
                        codeField.setVisibility(View.VISIBLE);
                        actionButton.setText(LocaleController.getString(R.string.XArtSignIn));
                        actionButton.setEnabled(true);
                    });
                } catch (ShadConfig.ShadException e) {
                    AndroidUtilities.runOnUIThread(() -> {
                        actionButton.setEnabled(true);
                        Toast.makeText(getContext(), e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            }).start();
        } else if (step == STEP_CODE) {
            String code = DigitNormalizer.normalize(codeField.getText().toString());
            if (code.isEmpty() || pendingSession == null) {
                return;
            }
            actionButton.setEnabled(false);
            new Thread(() -> {
                try {
                    ShadSession s = ShadAuth.signIn(getContext(), pendingSession, code);
                    if (s.authenticated || (s.auth != null && !s.auth.isEmpty())) {
                        finishLogin(s);
                    } else {
                        AndroidUtilities.runOnUIThread(() -> showPasswordStep());
                    }
                } catch (ShadConfig.ShadException e) {
                    AndroidUtilities.runOnUIThread(() -> {
                        actionButton.setEnabled(true);
                        Toast.makeText(getContext(), e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            }).start();
        } else {
            String password = passwordField.getText().toString();
            if (password.isEmpty() || pendingSession == null) {
                return;
            }
            actionButton.setEnabled(false);
            new Thread(() -> {
                try {
                    ShadSession s = ShadAuth.twoStepVerify(getContext(), pendingSession, password);
                    if (s.authenticated || (s.auth != null && !s.auth.isEmpty())) {
                        finishLogin(s);
                    } else {
                        // pass_key restart succeeded: a fresh code was sent, collect it again.
                        AndroidUtilities.runOnUIThread(() -> {
                            step = STEP_CODE;
                            passwordField.setVisibility(View.GONE);
                            codeField.setVisibility(View.VISIBLE);
                            codeField.setText("");
                            actionButton.setText(LocaleController.getString(R.string.XArtSignIn));
                            actionButton.setEnabled(true);
                        });
                    }
                } catch (ShadConfig.ShadException e) {
                    AndroidUtilities.runOnUIThread(() -> {
                        actionButton.setEnabled(true);
                        Toast.makeText(getContext(), e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            }).start();
        }
    }

    private void showPasswordStep() {
        step = STEP_PASSWORD;
        codeField.setVisibility(View.GONE);
        passwordField.setVisibility(View.VISIBLE);
        actionButton.setText(LocaleController.getString(R.string.XArtTwoStepVerify));
        actionButton.setEnabled(true);
        // Offer saved vault credentials (never applied silently).
        if (getContext() != null && pendingSession != null) {
            TwoFactorVault vault = new TwoFactorVault(getContext());
            List<TwoFactorVault.Credential> creds = vault.getForAccount(pendingSession.phoneNumber);
            if (!creds.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (TwoFactorVault.Credential c : creds) {
                    sb.append("• ").append(c.label).append("\n");
                }
                vaultHint.setText(sb.toString().trim());
                vaultHint.setVisibility(View.VISIBLE);
                vaultHint.setOnClickListener(v -> {
                    try {
                        if (!creds.isEmpty()) {
                            passwordField.setText(creds.get(0).decryptPassword());
                        }
                    } catch (Exception ignore) {
                    }
                });
            }
        }
    }

    private void finishLogin(ShadSession session) {
        try {
            ShadAccount account = ShadAccountManager.getInstance(getContext()).addAccount(session);
            ShadUpdates.getInstance().start(account);
            AndroidUtilities.runOnUIThread(() -> finishFragment());
        } catch (Exception e) {
            AndroidUtilities.runOnUIThread(() -> {
                actionButton.setEnabled(true);
                Toast.makeText(getContext(), e.getMessage(), Toast.LENGTH_LONG).show();
            });
        }
    }
}
