package org.telegram.ui.ChatLock;

import android.content.Context;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SRPHelper;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.RequestDelegate;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.TwoStepVerificationActivity;

import static org.telegram.messenger.AndroidUtilities.dp;

/**
 * "Forgot PIN?": the account's Telegram cloud password (two-step verification) stands in for the chat PIN. It is
 * checked by the server the way Telegram's own password screens check it (SRP, {@code account.getPasswordSettings}),
 * so the server's own limits on tries apply. Without a cloud password there is no way back but logging out.
 */
public class ChatLockCloudReset {

    private ChatLockCloudReset() {
    }

    /** {@code onVerified} runs once the cloud password of {@code account} is right. */
    public static void start(Context context, int account, Runnable onVerified) {
        if (context == null) {
            return;
        }
        AlertDialog progress = new AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER);
        progress.setCanCancel(false);
        progress.showDelayed(300);
        fetchPassword(account, (password, error) -> {
            progress.dismiss();
            if (password == null) {
                showText(context, error != null ? error : LocaleController.getString(R.string.ErrorOccurred));
            } else if (!password.has_password) {
                showText(context, LocaleController.getString(R.string.ChatLockForgotNoCloud));
            } else if (!TwoStepVerificationActivity.canHandleCurrentPassword(password, false)) {
                AlertsCreator.showUpdateAppAlert(context, LocaleController.getString(R.string.UpdateAppAlert), true);
            } else {
                askPassword(context, account, password, onVerified);
            }
        });
    }

    private interface PasswordCallback {
        void run(TL_account.Password password, String error);
    }

    private static void fetchPassword(int account, PasswordCallback callback) {
        ConnectionsManager.getInstance(account).sendRequest(new TL_account.getPassword(), (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (response instanceof TL_account.Password) {
                TL_account.Password password = (TL_account.Password) response;
                TwoStepVerificationActivity.initPasswordNewAlgo(password);
                callback.run(password, null);
            } else {
                callback.run(null, error != null ? error.text : null);
            }
        }), ConnectionsManager.RequestFlagWithoutLogin);
    }

    private static void askPassword(Context context, int account, TL_account.Password password, Runnable onVerified) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(LocaleController.getString(R.string.ChatLockForgotTitle));
        builder.setPositiveButton(LocaleController.getString(R.string.ChatLockNext), null);
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        builder.setView(layout);

        TextView message = new TextView(context);
        message.setText(LocaleController.getString(R.string.ChatLockForgotText));
        message.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        message.setPadding(dp(23), dp(12), dp(23), dp(6));
        ThemeBind.textColor(message, Theme.key_dialogTextBlack);
        layout.addView(message, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AlertsCreator.ThemedCursorEditText field = new AlertsCreator.ThemedCursorEditText(context);
        field.setBackground(null);
        ThemeBind.lineColors(field, Theme.key_dialogInputField, Theme.key_dialogInputFieldActivated, Theme.key_text_RedBold);
        field.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        ThemeBind.textColor(field, Theme.key_dialogTextBlack);
        field.setHintText(LocaleController.getString(R.string.LoginPassword));
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setTransformationMethod(PasswordTransformationMethod.getInstance());
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        field.setCursorColorKey(Theme.key_windowBackgroundWhiteBlackText, null);
        field.setCursorSize(dp(20));
        field.setCursorWidth(1.5f);
        field.setPadding(0, dp(4), 0, 0);
        layout.addView(field, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 36, Gravity.TOP | Gravity.LEFT, 24, 6, 24, 8));

        AlertDialog dialog = builder.create();
        dialog.setDismissDialogByButtons(false);
        dialog.setOnShowListener(d -> AndroidUtilities.runOnUIThread(() -> {
            field.requestFocus();
            AndroidUtilities.showKeyboard(field);
        }));
        dialog.show();

        final TL_account.Password[] current = {password};
        final boolean[] busy = {false};
        Runnable submit = () -> {
            if (busy[0]) {
                return;
            }
            String text = field.getText() == null ? "" : field.getText().toString();
            if (text.isEmpty()) {
                AndroidUtilities.shakeViewSpring(field, 3);
                return;
            }
            busy[0] = true;
            org.telegram.messenger.browser.Browser.Progress loading = dialog.makeButtonLoading(AlertDialog.BUTTON_POSITIVE, false, true);
            loading.init();
            check(account, current, text, true, result -> {
                busy[0] = false;
                loading.end();
                if (result == null) {
                    AndroidUtilities.hideKeyboard(field);
                    dialog.dismiss();
                    if (onVerified != null) {
                        onVerified.run();
                    }
                } else if (result.isEmpty()) {
                    field.setText("");
                    AndroidUtilities.shakeViewSpring(field, 3);
                    message.setText(LocaleController.getString(R.string.ChatLockWrongPassword));
                    ThemeBind.textColor(message, Theme.key_text_RedBold);
                } else {
                    message.setText(result);
                    ThemeBind.textColor(message, Theme.key_text_RedBold);
                }
            });
        };
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> submit.run());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            AndroidUtilities.hideKeyboard(field);
            dialog.dismiss();
        });
        field.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit.run();
                return true;
            }
            return false;
        });
    }

    private interface CheckCallback {
        /** null: right; "": wrong password; otherwise a message to show. */
        void run(String result);
    }

    private static void check(int account, TL_account.Password[] current, String text, boolean mayRefetch, CheckCallback callback) {
        final byte[] passwordBytes = AndroidUtilities.getStringBytes(text);
        final TL_account.Password password = current[0];
        Utilities.globalQueue.postRunnable(() -> {
            if (!(password.current_algo instanceof TLRPC.TL_passwordKdfAlgoSHA256SHA256PBKDF2HMACSHA512iter100000SHA256ModPow)) {
                AndroidUtilities.runOnUIThread(() -> callback.run(""));
                return;
            }
            TLRPC.TL_passwordKdfAlgoSHA256SHA256PBKDF2HMACSHA512iter100000SHA256ModPow algo = (TLRPC.TL_passwordKdfAlgoSHA256SHA256PBKDF2HMACSHA512iter100000SHA256ModPow) password.current_algo;
            byte[] x = SRPHelper.getX(passwordBytes, algo);
            TL_account.getPasswordSettings req = new TL_account.getPasswordSettings();
            req.password = SRPHelper.startCheck(x, password.srp_id, password.srp_B, algo);
            if (req.password == null) {
                AndroidUtilities.runOnUIThread(() -> callback.run(LocaleController.getString(R.string.ErrorOccurred)));
                return;
            }
            RequestDelegate delegate = (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                if (error == null) {
                    callback.run(null);
                } else if ("SRP_ID_INVALID".equals(error.text) && mayRefetch) {
                    // The server's challenge expired: fetch a new one and check again, once.
                    fetchPassword(account, (fresh, error2) -> {
                        if (fresh == null) {
                            callback.run(LocaleController.getString(R.string.ErrorOccurred));
                        } else {
                            current[0] = fresh;
                            check(account, current, text, false, callback);
                        }
                    });
                } else if ("PASSWORD_HASH_INVALID".equals(error.text)) {
                    callback.run("");
                } else if (error.text != null && error.text.startsWith("FLOOD_WAIT")) {
                    int time = Utilities.parseInt(error.text);
                    String timeString = time < 60 ? LocaleController.formatPluralString("Seconds", time) : LocaleController.formatPluralString("Minutes", time / 60);
                    callback.run(LocaleController.formatString(R.string.FloodWaitTime, timeString));
                } else {
                    callback.run(error.text != null ? error.text : LocaleController.getString(R.string.ErrorOccurred));
                }
            });
            ConnectionsManager.getInstance(account).sendRequest(req, delegate, ConnectionsManager.RequestFlagFailOnServerErrors | ConnectionsManager.RequestFlagWithoutLogin);
        });
    }

    private static void showText(Context context, String text) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(LocaleController.getString(R.string.ChatLockForgotTitle));
        builder.setMessage(text);
        builder.setPositiveButton(LocaleController.getString(R.string.OK), null);
        builder.show();
    }
}
