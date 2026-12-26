package org.telegram.messenger.shadservice.ui;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.shadservice.auth.AuthRepository;
import org.telegram.messenger.shadservice.diag.ShadDiagnostics;
import org.telegram.messenger.shadservice.errors.ShadException;
import org.telegram.messenger.shadservice.service.ShadAccountService;
import org.telegram.messenger.shadservice.session.ShadSession;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.LaunchActivity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Shad login screen (phone → optional passkey → SMS code), intended to be
 * presented by a Shad-aware LaunchActivity when no account exists. All network work runs
 * on a background executor; the UI only reflects server-confirmed results.
 * On success the app restarts into LaunchActivity. The host activity must
 * explicitly choose the Shad login/main fragment; this fragment does not
 * assume that the stock Telegram gate has already been replaced. A pending
 * device registration remains visible and retryable instead of being hidden.
 */
public class ShadLoginFragment extends BaseFragment {

    private enum Stage {PHONE, PASSWORD, CODE, RETRY_REGISTRATION}

    private Stage stage = Stage.PHONE;
    private AuthRepository.LoginAttempt attempt;
    private ShadSession pendingSession;
    private EditText phoneInput;
    private EditText passwordInput;
    private EditText codeInput;
    private Button actionButton;
    private TextView statusText;
    private ExecutorService bg;

    @NonNull
    private ExecutorService bg() {
        if (bg == null) {
            bg = Executors.newSingleThreadExecutor(new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "shad-login");
                    t.setDaemon(true);
                    return t;
                }
            });
        }
        return bg;
    }

    @Override
    protected View createView(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        int pad = (int) (24 * density);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.TOP);
        root.setPadding(pad, pad * 2, pad, pad);
        root.setBackgroundColor(Color.parseColor("#111114"));
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView title = new TextView(context);
        title.setText("X.Art Shad");
        title.setTextColor(Color.WHITE);
        title.setTextSize(28);
        root.addView(title);

        TextView subtitle = new TextView(context);
        subtitle.setText("Shad messenger");
        subtitle.setTextColor(Color.parseColor("#9A9AA3"));
        subtitle.setTextSize(15);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = (int) (6 * density);
        subLp.bottomMargin = (int) (28 * density);
        subtitle.setLayoutParams(subLp);
        root.addView(subtitle);

        phoneInput = makeInput(context, "Phone number", InputType.TYPE_CLASS_PHONE);
        root.addView(phoneInput);

        passwordInput = makeInput(context, "Account password (passkey)",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordInput.setVisibility(View.GONE);
        root.addView(passwordInput);

        codeInput = makeInput(context, "SMS code", InputType.TYPE_CLASS_NUMBER);
        codeInput.setVisibility(View.GONE);
        root.addView(codeInput);

        actionButton = new Button(context);
        actionButton.setText("Send code");
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = (int) (20 * density);
        actionButton.setLayoutParams(btnLp);
        actionButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onActionClicked();
            }
        });
        root.addView(actionButton);

        statusText = new TextView(context);
        statusText.setTextColor(Color.parseColor("#F2F2F5"));
        statusText.setTextSize(14);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = (int) (16 * density);
        statusText.setLayoutParams(stLp);
        root.addView(statusText);

        // A network-only registration failure is durable. Restore its pending
        // state instead of losing the retry after process death.
        try {
            ShadSession restored = ShadAccountService.getInstance(context).pendingSession();
            if (restored != null) {
                pendingSession = restored;
                stage = Stage.RETRY_REGISTRATION;
                actionButton.setText("Retry device registration");
                setStatus("Signed in, but device registration is pending. "
                        + "Reconnect and retry; the session is saved.");
            }
        } catch (Exception ignored) {
            // The normal phone/code flow remains available if local restore fails.
        }

        return root;
    }

    private EditText makeInput(Context context, String hint, int inputType) {
        float density = context.getResources().getDisplayMetrics().density;
        EditText et = new EditText(context);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#6E6E76"));
        et.setTextColor(Color.WHITE);
        et.setInputType(inputType);
        et.setSingleLine(true);
        et.setTextSize(17);
        et.setPadding((int) (12 * density), (int) (10 * density),
                (int) (12 * density), (int) (10 * density));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (14 * density);
        et.setLayoutParams(lp);
        return et;
    }

    private void onActionClicked() {
        final ShadAccountService service = ShadAccountService.getInstance(getContext());
        final AuthRepository repo = service.authRepository();
        if (stage == Stage.PHONE) {
            final String phone = phoneInput.getText().toString();
            setBusy(true);
            bg().execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        final AuthRepository.CodeResult r = repo.requestCode(phone, null);
                        AndroidUtilities.runOnUIThread(new Runnable() {
                            @Override
                            public void run() {
                                setBusy(false);
                                attempt = r.attempt;
                                if (r.needsPasskey) {
                                    stage = Stage.PASSWORD;
                                    passwordInput.setVisibility(View.VISIBLE);
                                    actionButton.setText("Continue with password");
                                    setStatus(r.passkeyHint != null && !r.passkeyHint.isEmpty()
                                            ? "Passkey required. Hint: " + r.passkeyHint
                                            : "This account has a passkey. Enter it to receive a code.");
                                } else {
                                    stage = Stage.CODE;
                                    codeInput.setVisibility(View.VISIBLE);
                                    actionButton.setText("Sign in");
                                    setStatus("Code sent.");
                                }
                            }
                        });
                    } catch (final ShadException e) {
                        fail(e.getMessage());
                    } catch (final Exception e) {
                        fail("Network error. Check connection and try again.");
                    }
                }
            });
        } else if (stage == Stage.PASSWORD) {
            final String phone = phoneInput.getText().toString();
            final String pass = passwordInput.getText().toString();
            setBusy(true);
            bg().execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        final AuthRepository.CodeResult r = repo.requestCode(phone, pass);
                        AndroidUtilities.runOnUIThread(new Runnable() {
                            @Override
                            public void run() {
                                setBusy(false);
                                attempt = r.attempt;
                                if (r.needsPasskey) {
                                    setStatus("Invalid passkey.");
                                } else {
                                    stage = Stage.CODE;
                                    codeInput.setVisibility(View.VISIBLE);
                                    actionButton.setText("Sign in");
                                    setStatus("Code sent.");
                                }
                            }
                        });
                    } catch (final ShadException e) {
                        fail(e.getMessage());
                    } catch (final Exception e) {
                        fail("Network error. Check connection and try again.");
                    }
                }
            });
        } else if (stage == Stage.RETRY_REGISTRATION) {
            final ShadSession pending = pendingSession;
            if (pending == null) {
                setStatus("No pending session. Request a new code.");
                return;
            }
            setBusy(true);
            bg().execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        service.retryDeviceRegistration(pending.serverUserGuid);
                        pendingSession = null;
                        AndroidUtilities.runOnUIThread(new Runnable() {
                            @Override
                            public void run() {
                                setBusy(false);
                                openMainAfterLogin();
                            }
                        });
                    } catch (final ShadException e) {
                        fail("Device registration is still pending. Reconnect and retry: "
                                + e.getMessage());
                    } catch (final Exception e) {
                        fail("Device registration is still pending. Reconnect and retry.");
                    }
                }
            });
        } else {
            final String code = codeInput.getText().toString();
            final AuthRepository.LoginAttempt att = attempt;
            if (att == null) {
                setStatus("Request a code first.");
                return;
            }
            setBusy(true);
            bg().execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        final ShadSession session = repo.signIn(att, code);
                        service.addAccount(session);
                        if (!session.deviceRegistered) {
                            pendingSession = session;
                            AndroidUtilities.runOnUIThread(new Runnable() {
                                @Override
                                public void run() {
                                    setBusy(false);
                                    stage = Stage.RETRY_REGISTRATION;
                                    actionButton.setText("Retry device registration");
                                    setStatus("Signed in, but device registration is pending. "
                                            + "Reconnect and retry; the session is saved.");
                                }
                            });
                            return;
                        }
                        pendingSession = null;
                        AndroidUtilities.runOnUIThread(new Runnable() {
                            @Override
                            public void run() {
                                setBusy(false);
                                openMainAfterLogin();
                            }
                        });
                    } catch (final ShadException e) {
                        fail(mapAuthError(e));
                    } catch (final Exception e) {
                        fail("Network error. Check connection and try again.");
                    }
                }
            });
        }
    }

    /** Restart only after a registered account is durable, or after retry succeeds. */
    private void openMainAfterLogin() {
        Context ctx = getContext();
        if (ctx != null) {
            Intent i = new Intent(ctx, LaunchActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            ctx.startActivity(i);
        }
    }

    private String mapAuthError(ShadException e) {
        if (e.serverStatus != null) {
            if (e.serverStatus.contains("CodeIsInvalid")) {
                return "Invalid code.";
            }
            if (e.serverStatus.contains("CodeIsExpired")) {
                return "Code expired. Request a new one.";
            }
            if (e.serverStatus.contains("InvalidPassKey")) {
                return "Invalid passkey.";
            }
        }
        if (e.kind == ShadException.FailureKind.CODE_INVALID) {
            return "Invalid code.";
        }
        if (e.kind == ShadException.FailureKind.CODE_EXPIRED) {
            return "Code expired. Request a new one.";
        }
        return e.getMessage() != null ? e.getMessage() : "Sign-in failed.";
    }

    private void setBusy(final boolean busy) {
        AndroidUtilities.runOnUIThread(new Runnable() {
            @Override
            public void run() {
                if (actionButton != null) {
                    actionButton.setEnabled(!busy);
                }
            }
        });
    }

    private void setStatus(final String text) {
        AndroidUtilities.runOnUIThread(new Runnable() {
            @Override
            public void run() {
                if (statusText != null) {
                    statusText.setText(text);
                }
            }
        });
    }

    private void fail(final String message) {
        ShadDiagnostics.log("shad-login", "result=fail");
        AndroidUtilities.runOnUIThread(new Runnable() {
            @Override
            public void run() {
                setBusy(false);
                if (statusText != null) {
                    statusText.setText(message);
                }
            }
        });
    }
}
