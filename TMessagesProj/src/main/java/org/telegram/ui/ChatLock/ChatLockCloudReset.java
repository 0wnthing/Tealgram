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
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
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

import java.util.ArrayList;
import java.util.List;

import static org.telegram.messenger.AndroidUtilities.dp;

/**
 * "Forgot PIN?": Telegram cloud passwords (two-step verification) stand in for the chat PIN. The PIN is shared by all
 * accounts, so every account that has locked chats must give its own cloud password, one after the other; otherwise
 * someone could add their own account and reset the owner's PIN with it. Each is checked by the server the way
 * Telegram's own password screens check it (SRP, {@code account.getPasswordSettings}), so the server's limits on tries
 * apply. If one of them has no cloud password there is no way back but logging out.
 */
public class ChatLockCloudReset {

    private ChatLockCloudReset() {
    }

    private static AlertDialog current;

    /** The accounts whose cloud password a reset needs: those with locked chats; with none, the current one. */
    static List<Integer> accountsToCheck() {
        List<Integer> accounts = new ArrayList<>();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.getInstance(a).isClientActivated() && !ChatLock.getLockedChats(a).isEmpty()) {
                accounts.add(a);
            }
        }
        if (accounts.isEmpty()) {
            accounts.add(UserConfig.selectedAccount);
        }
        return accounts;
    }

    /** {@code onVerified} runs once the cloud password of every account with locked chats was right. */
    public static void start(Context context, Runnable onVerified) {
        if (context == null) {
            return;
        }
        List<Integer> accounts = accountsToCheck();
        AlertDialog progress = new AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER);
        // Offline, the requests wait for a connection: the spinner can always be cancelled.
        progress.setCanCancel(true);
        int[] requests = new int[accounts.size()];
        progress.setOnCancelListener(d -> {
            if (current == progress) {
                current = null;
            }
            for (int i = 0; i < requests.length; i++) {
                if (requests[i] != 0) {
                    ConnectionsManager.getInstance(accounts.get(i)).cancelRequest(requests[i], true);
                }
            }
        });
        progress.showDelayed(300);
        current = progress;
        // All passwords first: if any account has none, nothing is asked at all.
        TL_account.Password[] passwords = new TL_account.Password[accounts.size()];
        int[] left = {accounts.size()};
        boolean[] failed = {false};
        for (int i = 0; i < accounts.size(); i++) {
            int index = i;
            requests[i] = fetchPassword(accounts.get(i), (password, error) -> {
                requests[index] = 0;
                if (failed[0] || current != progress) {
                    // Failed already, or the popup it was for went away meanwhile.
                    return;
                }
                if (password == null) {
                    failed[0] = true;
                    progress.dismiss();
                    showText(context, error != null ? error : LocaleController.getString(R.string.ErrorOccurred));
                    return;
                }
                passwords[index] = password;
                if (--left[0] > 0) {
                    return;
                }
                progress.dismiss();
                for (TL_account.Password p : passwords) {
                    if (!p.has_password) {
                        showText(context, LocaleController.getString(R.string.ChatLockForgotNoCloud));
                        return;
                    }
                    if (!TwoStepVerificationActivity.canHandleCurrentPassword(p, false)) {
                        AlertsCreator.showUpdateAppAlert(context, LocaleController.getString(R.string.UpdateAppAlert), true);
                        return;
                    }
                }
                askNext(context, accounts, passwords, 0, onVerified);
            });
        }
    }

    private static void askNext(Context context, List<Integer> accounts, TL_account.Password[] passwords, int index, Runnable onVerified) {
        if (index >= accounts.size()) {
            if (onVerified != null) {
                onVerified.run();
            }
            return;
        }
        String who = accounts.size() > 1 ? UserObject.getUserName(UserConfig.getInstance(accounts.get(index)).getCurrentUser()) : null;
        askPassword(context, accounts.get(index), passwords[index], who, () -> askNext(context, accounts, passwords, index + 1, onVerified));
    }

    /** Closes a cloud password dialog that is up (the popup it was for went away). */
    public static void dismissCurrent() {
        if (current != null) {
            AlertDialog dialog = current;
            current = null;
            dialog.dismiss();
        }
    }

    private interface PasswordCallback {
        void run(TL_account.Password password, String error);
    }

    private static int fetchPassword(int account, PasswordCallback callback) {
        return ConnectionsManager.getInstance(account).sendRequest(new TL_account.getPassword(), (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (response instanceof TL_account.Password) {
                TL_account.Password password = (TL_account.Password) response;
                TwoStepVerificationActivity.initPasswordNewAlgo(password);
                callback.run(password, null);
            } else {
                callback.run(null, error != null ? error.text : null);
            }
        }));
    }

    private static void askPassword(Context context, int account, TL_account.Password password, String who, Runnable onVerified) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(LocaleController.getString(R.string.ChatLockForgotTitle));
        builder.setPositiveButton(LocaleController.getString(R.string.ChatLockNext), null);
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        builder.setView(layout);

        TextView message = new TextView(context);
        CharSequence info = who == null ? LocaleController.getString(R.string.ChatLockForgotText) : LocaleController.formatString(R.string.ChatLockForgotTextAccount, who);
        message.setText(info);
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
        current = dialog;

        final TL_account.Password[] challenge = {password};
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
            check(account, challenge, text, true, result -> {
                busy[0] = false;
                loading.end();
                if (result == null) {
                    AndroidUtilities.hideKeyboard(field);
                    if (current != dialog) {
                        return;
                    }
                    current = null;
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
            if (current == dialog) {
                current = null;
            }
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

    private static void check(int account, TL_account.Password[] challenge, String text, boolean mayRefetch, CheckCallback callback) {
        final byte[] passwordBytes = AndroidUtilities.getStringBytes(text);
        final TL_account.Password password = challenge[0];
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
                            challenge[0] = fresh;
                            check(account, challenge, text, false, callback);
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
            ConnectionsManager.getInstance(account).sendRequest(req, delegate, ConnectionsManager.RequestFlagFailOnServerErrors);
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
