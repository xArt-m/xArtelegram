/*
 * xArt Sh — real Shad account login (phone -> code -> session).
 *
 * This screen implements the actual Shad authentication sequence used by
 * the reference Shad clients: sendCode (SMS, with optional two-step pass
 * key when the server answers SendPassKey), then signIn with an RSA
 * keypair; the decrypted auth token is stored only in the encrypted
 * SecureSessionStore. There is no fake/demo login path.
 *
 * Part of xArt Sh, derived from the Telegram Android source (GPL v2+, LICENSE).
 */
package org.telegram.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.R;
import org.telegram.messenger.shad.PhoneNumberNormalizer;
import org.telegram.messenger.shad.ShadAccountRegistry;
import org.telegram.messenger.shad.ShadApiClient;
import org.telegram.messenger.shad.ShadModels;
import org.telegram.messenger.shad.ShadSyncEngine;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Adds a real Shad account (no Telegram authentication involved). */
public class ShadLoginActivity extends Activity {

    /** Set when launched by LaunchActivity as the first-run gate. */
    public static final String EXTRA_FROM_LAUNCHER = "shad_from_launcher";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private EditText phoneEdit;
    private EditText passKeyEdit;
    private EditText codeEdit;
    private Button actionButton;
    private TextView statusText;
    private ProgressBar progressBar;
    private LinearLayout accountsLayout;

    private ShadApiClient client;
    private String phoneE164;
    private String phoneCodeHash;
    private boolean codeStep;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(Color.WHITE);
        root.setPadding(dp(24), dp(56), dp(24), dp(24));

        TextView title = new TextView(this);
        title.setText(R.string.ShadLoginTitle);
        title.setTextSize(24);
        title.setTextColor(Color.BLACK);
        root.addView(title, matchWrap());

        TextView subtitle = new TextView(this);
        subtitle.setText(R.string.ShadLoginSubtitle);
        subtitle.setTextSize(14);
        subtitle.setTextColor(Color.GRAY);
        root.addView(subtitle, matchWrap());

        phoneEdit = new EditText(this);
        phoneEdit.setHint(R.string.ShadLoginPhoneHint);
        phoneEdit.setInputType(InputType.TYPE_CLASS_PHONE);
        root.addView(phoneEdit, matchWrap());

        passKeyEdit = new EditText(this);
        passKeyEdit.setHint(R.string.ShadLoginPassKeyHint);
        passKeyEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passKeyEdit.setVisibility(View.GONE);
        root.addView(passKeyEdit, matchWrap());

        codeEdit = new EditText(this);
        codeEdit.setHint(R.string.ShadLoginCodeHint);
        codeEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        codeEdit.setVisibility(View.GONE);
        root.addView(codeEdit, matchWrap());

        actionButton = new Button(this);
        actionButton.setText(R.string.ShadLoginContinue);
        actionButton.setOnClickListener(v -> onActionClicked());
        root.addView(actionButton, matchWrap());

        statusText = new TextView(this);
        statusText.setTextColor(Color.DKGRAY);
        statusText.setTextSize(14);
        root.addView(statusText, matchWrap());

        progressBar = new ProgressBar(this);
        progressBar.setVisibility(View.GONE);
        root.addView(progressBar, matchWrap());

        TextView accountsTitle = new TextView(this);
        accountsTitle.setText(R.string.ShadAccounts);
        accountsTitle.setTextSize(18);
        accountsTitle.setTextColor(Color.BLACK);
        root.addView(accountsTitle, matchWrap());

        accountsLayout = new LinearLayout(this);
        accountsLayout.setOrientation(LinearLayout.VERTICAL);
        root.addView(accountsLayout, matchWrap());
        refreshAccountsList();

        ScrollView scrollView = new ScrollView(this);
        scrollView.addView(root);
        setContentView(scrollView);
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private LinearLayout.LayoutParams matchWrap() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(12);
        return params;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    private void onActionClicked() {
        if (!codeStep) {
            requestCode();
        } else {
            signIn();
        }
    }

    private void setBusy(boolean busy) {
        progressBar.setVisibility(busy ? View.VISIBLE : View.GONE);
        actionButton.setEnabled(!busy);
        phoneEdit.setEnabled(!busy);
    }

    private void showStatus(String text) {
        statusText.setText(text);
    }

    /** Normalizes Persian/Arabic/Persian-typed input to +98 E.164 form. */
    static String toE164(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = PhoneNumberNormalizer.toEnglishDigits(raw).trim();
        StringBuilder digits = new StringBuilder();
        boolean plus = cleaned.startsWith("+");
        for (int i = 0; i < cleaned.length(); i++) {
            char c = cleaned.charAt(i);
            if (c >= '0' && c <= '9') {
                digits.append(c);
            }
        }
        String d = digits.toString();
        if (plus && d.startsWith("98")) {
            return "+" + d;
        }
        if (d.length() == 11 && d.startsWith("0")) {
            return "+98" + d.substring(1);
        }
        if (d.length() == 10 && d.startsWith("9")) {
            return "+98" + d;
        }
        if (d.length() == 12 && d.startsWith("98")) {
            return "+" + d;
        }
        return null;
    }

    private void requestCode() {
        String e164 = toE164(phoneEdit.getText().toString());
        if (e164 == null) {
            showStatus(getString(R.string.ShadLoginInvalidPhone));
            return;
        }
        String passKey = passKeyEdit.getVisibility() == View.VISIBLE
                ? passKeyEdit.getText().toString().trim() : null;
        if (passKey != null && passKey.isEmpty()) {
            passKey = null;
        }
        setBusy(true);
        showStatus(getString(R.string.ShadLoginSendingCode));
        final String passKeyFinal = passKey;
        executor.execute(() -> {
            try {
                if (client == null) {
                    client = new ShadApiClient();
                    client.newLoginPublicKey();
                }
                phoneE164 = e164;
                client.setPhoneNumber(e164);
                JSONObject data = client.sendCode(e164, passKeyFinal);
                String status = data.optString("status", "");
                if ("SendPassKey".equals(status)) {
                    String hint = data.optString("hint_pass_key", null);
                    runOnUiThread(() -> {
                        setBusy(false);
                        passKeyEdit.setVisibility(View.VISIBLE);
                        showStatus(hint != null && !hint.isEmpty()
                                ? getString(R.string.ShadLoginPassKeyNeeded) + " (" + hint + ")"
                                : getString(R.string.ShadLoginPassKeyNeeded));
                    });
                    return;
                }
                if ("InvalidPassKey".equals(status)) {
                    runOnUiThread(() -> {
                        setBusy(false);
                        showStatus(getString(R.string.ShadLoginInvalidPassKey));
                    });
                    return;
                }
                String hash = data.optString("phone_code_hash", null);
                if (hash == null || hash.isEmpty()) {
                    runOnUiThread(() -> {
                        setBusy(false);
                        showStatus(getString(R.string.ShadLoginNoCodeHash));
                    });
                    return;
                }
                phoneCodeHash = hash;
                runOnUiThread(() -> {
                    setBusy(false);
                    codeStep = true;
                    codeEdit.setVisibility(View.VISIBLE);
                    actionButton.setText(R.string.ShadLoginVerify);
                    showStatus(getString(R.string.ShadLoginCodeSent));
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    setBusy(false);
                    showStatus(formatError(e));
                });
            }
        });
    }

    private void signIn() {
        String code = PhoneNumberNormalizer.toEnglishDigits(codeEdit.getText().toString());
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c >= '0' && c <= '9') {
                digits.append(c);
            }
        }
        if (digits.length() == 0 || phoneCodeHash == null || client == null) {
            showStatus(getString(R.string.ShadLoginEnterCode));
            return;
        }
        setBusy(true);
        showStatus(getString(R.string.ShadLoginVerifying));
        final String codeFinal = digits.toString();
        executor.execute(() -> {
            try {
                client.signIn(phoneE164, codeFinal, phoneCodeHash);
                ShadAccountRegistry registry = ShadAccountRegistry.getInstance();
                registry.init(ApplicationLoader.applicationContext);
                ShadModels.ShadAccount account = registry.addLoggedInAccount(client);
                ShadSyncEngine.getInstance().startAccount(account.localId);
                org.telegram.messenger.shad.ShadUiBridge.onAccountAdded(account.localId);
                runOnUiThread(() -> {
                    setBusy(false);
                    Toast.makeText(ShadLoginActivity.this,
                            R.string.ShadLoginSuccess, Toast.LENGTH_LONG).show();
                    if (getIntent() != null
                            && getIntent().getBooleanExtra(EXTRA_FROM_LAUNCHER, false)) {
                        // First-run login: enter the app shell now that the
                        // bridge has activated the synthetic slot-0 user.
                        Intent intent = new Intent(ShadLoginActivity.this, LaunchActivity.class);
                        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                        startActivity(intent);
                    }
                    finish();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    setBusy(false);
                    showStatus(formatError(e));
                });
            }
        });
    }

    private void refreshAccountsList() {
        if (accountsLayout == null) {
            return;
        }
        accountsLayout.removeAllViews();
        ShadAccountRegistry registry = ShadAccountRegistry.getInstance();
        registry.init(ApplicationLoader.applicationContext);
        java.util.List<ShadModels.ShadAccount> accounts = registry.getAccounts();
        if (accounts.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.ShadNoAccounts);
            empty.setTextColor(Color.GRAY);
            accountsLayout.addView(empty, matchWrap());
            return;
        }
        for (ShadModels.ShadAccount account : accounts) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);

            TextView label = new TextView(this);
            String name = account.displayName != null && !account.displayName.isEmpty()
                    ? account.displayName : account.phoneNumber;
            label.setText(name + " \u00b7 " + account.connectionState);
            label.setTextColor(Color.BLACK);
            label.setTextSize(15);
            row.addView(label, matchWrap());

            LinearLayout buttons = new LinearLayout(this);
            Button reconnect = new Button(this);
            reconnect.setText(R.string.ShadReconnectAccount);
            reconnect.setOnClickListener(v -> {
                ShadSyncEngine.getInstance().startAccount(account.localId);
                Toast.makeText(this, R.string.ShadSyncingAccount, Toast.LENGTH_SHORT).show();
            });
            buttons.addView(reconnect);
            Button remove = new Button(this);
            remove.setText(R.string.ShadRemoveAccount);
            remove.setOnClickListener(v -> confirmRemove(account));
            buttons.addView(remove);
            row.addView(buttons, matchWrap());

            accountsLayout.addView(row, matchWrap());
        }
    }

    private void confirmRemove(ShadModels.ShadAccount account) {
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.ShadRemoveAccount)
                .setMessage(R.string.ShadRemoveAccountConfirm)
                .setPositiveButton(android.R.string.yes, (d, w) -> {
                    executor.execute(() -> {
                        org.telegram.messenger.shad.ShadUiBridge.removeAccountEverywhere(account.localId);
                        runOnUiThread(() -> {
                            refreshAccountsList();
                            Toast.makeText(this, R.string.ShadAccountRemoved, Toast.LENGTH_SHORT).show();
                        });
                    });
                })
                .setNegativeButton(android.R.string.no, null)
                .show();
    }

    private String formatError(Exception e) {
        if (e instanceof ShadApiClient.ShadApiException) {
            ShadApiClient.ShadApiException apiError = (ShadApiClient.ShadApiException) e;
            return String.format(Locale.US, "%s (%s)", apiError.statusDet,
                    e.getMessage() == null ? "" : e.getMessage());
        }
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }
}
