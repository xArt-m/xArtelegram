package org.telegram.messenger.shadservice.ui;

import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.shadservice.auth.AuthRepository;
import org.telegram.messenger.shadservice.errors.ShadException;
import org.telegram.messenger.shadservice.service.ShadAccountService;
import org.telegram.messenger.shadservice.session.ShadSession;

/**
 * Real Shad login UI.  This fragment deliberately does not use LoginActivity,
 * TLRPC, or ConnectionsManager: every network operation goes through
 * AuthRepository and every successful result is a ShadSession.
 *
 * <p>Login attempts are not saved.  A process restart must request a new code;
 * tmp_session, RSA keys, passkeys, and verification codes are never put in a
 * Bundle or SharedPreferences.</p>
 */
public final class ShadLoginFragment extends ShadBaseFragment {

    private enum Stage { PHONE, PASSKEY, CODE }

    private Stage stage = Stage.PHONE;
    private EditText phoneField;
    private EditText secretField;
    private Button primaryButton;
    private Button resendButton;
    private TextView statusText;
    private ProgressBar progressBar;

    private AuthRepository.LoginAttempt attempt;
    private String phone;
    private String passKey;
    private boolean busy;
    private int requestGeneration;

    @Override
    protected View createView(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        int padding = (int) (24 * density);

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(padding, padding * 2, padding, padding);
        scroll.addView(content, new FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(context);
        title.setText("xA Sh login");
        title.setTextSize(28);
        content.addView(title);

        TextView explanation = new TextView(context);
        explanation.setText("Sign in with your Shad phone number. "
                + "This does not create a Telegram account.");
        explanation.setTextSize(16);
        LinearLayout.LayoutParams explanationParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        explanationParams.topMargin = (int) (12 * density);
        content.addView(explanation, explanationParams);

        phoneField = new EditText(context);
        phoneField.setHint("Phone number");
        phoneField.setInputType(InputType.TYPE_CLASS_PHONE);
        phoneField.setSingleLine(true);
        LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fieldParams.topMargin = (int) (24 * density);
        content.addView(phoneField, fieldParams);

        secretField = new EditText(context);
        secretField.setSingleLine(true);
        secretField.setVisibility(View.GONE);
        content.addView(secretField, fieldParams);

        primaryButton = new Button(context);
        primaryButton.setText("Request code");
        primaryButton.setOnClickListener(v -> onPrimaryPressed());
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        buttonParams.topMargin = (int) (20 * density);
        content.addView(primaryButton, buttonParams);

        resendButton = new Button(context);
        resendButton.setText("Resend code");
        resendButton.setVisibility(View.GONE);
        resendButton.setOnClickListener(v -> {
            if (stage == Stage.CODE && phone != null) {
                requestCode(phone, passKey);
            }
        });
        content.addView(resendButton, buttonParams);

        statusText = new TextView(context);
        statusText.setText("Request a code from the Shad server.");
        statusText.setTextSize(16);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = (int) (20 * density);
        content.addView(statusText, statusParams);

        progressBar = new ProgressBar(context);
        progressBar.setVisibility(View.GONE);
        content.addView(progressBar, buttonParams);

        updateControls();
        return scroll;
    }

    private void onPrimaryPressed() {
        if (busy || secretField == null) {
            return;
        }
        if (stage == Stage.PHONE) {
            try {
                phone = AuthRepository.normalizePhone(phoneField.getText().toString());
            } catch (ShadException e) {
                showError(e);
                return;
            }
            requestCode(phone, null);
        } else if (stage == Stage.PASSKEY) {
            String value = secretField.getText().toString();
            if (value.isEmpty()) {
                statusText.setText("Enter the Shad account passkey.");
                return;
            }
            requestCode(phone, value);
        } else {
            String code = secretField.getText().toString().trim();
            if (code.isEmpty()) {
                statusText.setText("Enter the verification code.");
                return;
            }
            signIn(code);
        }
    }

    private void requestCode(String requestedPhone, String requestedPassKey) {
        if (busy) {
            return;
        }
        busy = true;
        final int generation = ++requestGeneration;
        final String requestPassKey = requestedPassKey;
        updateControls();
        statusText.setText("Contacting the Shad server…");
        Utilities.globalQueue.postRunnable(() -> {
            try {
                final AuthRepository.CodeResult result = ShadAccountService
                        .getInstance(ApplicationLoader.applicationContext)
                        .authRepository().requestCode(requestedPhone, requestPassKey);
                AndroidUtilities.runOnUIThread(() -> {
                    if (!isCurrent(generation)) {
                        return;
                    }
                    busy = false;
                    attempt = result.attempt;
                    if (result.needsPasskey) {
                        passKey = null;
                        stage = Stage.PASSKEY;
                        statusText.setText("The Shad server requires an account passkey.");
                    } else {
                        passKey = requestPassKey;
                        stage = Stage.CODE;
                        statusText.setText("The server accepted the code request. Enter the code you received.");
                    }
                    showStage();
                });
            } catch (final Exception e) {
                AndroidUtilities.runOnUIThread(() -> {
                    if (!isCurrent(generation)) {
                        return;
                    }
                    busy = false;
                    showError(e);
                });
            }
        });
    }

    private void signIn(String code) {
        if (busy || attempt == null || phone == null) {
            return;
        }
        busy = true;
        final int generation = ++requestGeneration;
        updateControls();
        statusText.setText("Completing Shad sign-in…");
        Utilities.globalQueue.postRunnable(() -> {
            try {
                ShadAccountService service = ShadAccountService
                        .getInstance(ApplicationLoader.applicationContext);
                ShadSession session = service.authRepository().signIn(attempt, code);
                // Persist before reporting success.  A network-only registration
                // failure is represented by session.deviceRegistered=false and
                // is handled honestly by ShadAccountFragment.
                service.addAccount(session);
                AndroidUtilities.runOnUIThread(() -> {
                    if (!isCurrent(generation)) {
                        return;
                    }
                    busy = false;
                    attempt = null;
                    passKey = null;
                    presentFragment(new ShadAccountFragment(), true);
                });
            } catch (final Exception e) {
                AndroidUtilities.runOnUIThread(() -> {
                    if (!isCurrent(generation)) {
                        return;
                    }
                    busy = false;
                    showError(e);
                });
            }
        });
    }

    private boolean isCurrent(int generation) {
        return generation == requestGeneration && getParentActivity() != null && fragmentView != null;
    }

    private void showStage() {
        if (phoneField == null) {
            return;
        }
        phoneField.setVisibility(stage == Stage.PHONE ? View.VISIBLE : View.GONE);
        secretField.setVisibility(stage == Stage.PHONE ? View.GONE : View.VISIBLE);
        secretField.setText("");
        if (stage == Stage.PASSKEY) {
            secretField.setHint("Shad account passkey");
            secretField.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            primaryButton.setText("Continue");
            resendButton.setVisibility(View.GONE);
        } else if (stage == Stage.CODE) {
            secretField.setHint("Verification code");
            secretField.setInputType(InputType.TYPE_CLASS_NUMBER);
            primaryButton.setText("Sign in");
            resendButton.setVisibility(View.VISIBLE);
        } else {
            primaryButton.setText("Request code");
            resendButton.setVisibility(View.GONE);
        }
        updateControls();
    }

    private void updateControls() {
        if (primaryButton == null) {
            return;
        }
        primaryButton.setEnabled(!busy);
        resendButton.setEnabled(!busy);
        phoneField.setEnabled(!busy);
        secretField.setEnabled(!busy);
        progressBar.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private void showError(Exception error) {
        if (statusText == null) {
            return;
        }
        updateControls();
        if (error instanceof ShadException) {
            statusText.setText(error.getMessage() == null
                    ? "Shad request failed." : error.getMessage());
        } else {
            statusText.setText("Shad request failed: " + error.getClass().getSimpleName());
        }
    }

    @Override
    public boolean onBackPressed(boolean invoked) {
        if (busy) {
            return false;
        }
        requestGeneration++;
        if (stage != Stage.PHONE) {
            attempt = null;
            passKey = null;
            phone = null;
            stage = Stage.PHONE;
            if (statusText != null) {
                statusText.setText("Request a code from the Shad server.");
            }
            showStage();
            return false;
        }
        return true;
    }

    @Override
    public void onFragmentDestroy() {
        requestGeneration++;
        attempt = null;
        passKey = null;
        phone = null;
        super.onFragmentDestroy();
    }
}
