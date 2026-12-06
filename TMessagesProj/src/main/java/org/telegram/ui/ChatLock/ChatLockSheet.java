package org.telegram.ui.ChatLock;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.view.View;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;

import java.util.concurrent.Executor;

/**
 * The popup Chat Lock asks in: from the bottom, over whatever is on screen. Three uses:
 * <ul>
 * <li>{@link #unlock}: before a locked chat (or its profile) is shown; fingerprint first when it is on.</li>
 * <li>{@link #verify}: the current PIN before the Chat Lock page, a change of PIN or Turn Off.</li>
 * <li>{@link #create}: a new PIN (or password), typed twice.</li>
 * </ul>
 * With {@code cover} the popup sits on an opaque background: it is used for a chat that locked while Telegram was
 * away and is still on screen, so nothing of it shows behind the popup.
 */
public class ChatLockSheet extends BottomSheet {

    private static final int MODE_UNLOCK = 0;
    private static final int MODE_VERIFY = 1;
    private static final int MODE_CREATE = 2;

    private static ChatLockSheet showing;

    private final int mode;
    private final boolean cover;
    private final Context context;
    private final ChatLockPinView pinView;
    /** Whose cloud password "Forgot PIN?" asks for. */
    private int account = UserConfig.selectedAccount;
    /** What a reset through the cloud password leads to; null: a new PIN, then what the right PIN would have done. */
    private Runnable onCloudVerified;
    private Runnable onSuccess;
    private Runnable onCancel;
    private Runnable reopen;
    private boolean succeeded;
    private boolean biometricShown;
    /** MODE_CREATE: the first entry, waiting for the repeat. */
    private String firstEntry;
    private int createType = ChatLockState.PIN_TYPE_PIN;

    private final Runnable throttleTick = this::updateThrottle;

    private ChatLockSheet(Context context, int mode, boolean cover, Theme.ResourcesProvider resourcesProvider) {
        super(context, true, resourcesProvider);
        this.mode = mode;
        this.cover = cover;
        this.context = context;
        fixNavigationBar(Theme.getColor(Theme.key_dialogBackground, resourcesProvider));
        if (cover) {
            setDimBehindAlpha(255);
            setCanDismissWithTouchOutside(false);
        }
        pinView = new ChatLockPinView(context, resourcesProvider);
        // Scrolls when the screen is short (a phone in landscape, the keyboard up), so no key or link is cut off.
        android.widget.ScrollView scroll = new android.widget.ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(pinView, new android.widget.FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        setCustomView(scroll);
        if (Build.VERSION.SDK_INT >= 21 && getWindow() != null) {
            // The chat behind must not show in the recent apps preview while the popup is up.
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    // ------------------------------------------------------------------ entry points

    /** Asks for the chat PIN before a locked chat is shown. {@code onUnlocked} runs once, after the chat is unlocked. */
    public static ChatLockSheet unlock(Context context, int account, long dialogId, boolean cover, Runnable onUnlocked, Runnable onCancel) {
        if (!ChatLock.needsUnlock(account, dialogId)) {
            if (onUnlocked != null) {
                onUnlocked.run();
            }
            return null;
        }
        if (context == null) {
            return null;
        }
        ChatLockSheet sheet = new ChatLockSheet(context, MODE_UNLOCK, cover, null);
        sheet.account = account;
        String name = dialogName(account, dialogId);
        sheet.pinView.setTitle(name.isEmpty() ? LocaleController.getString(R.string.ChatLock) : LocaleController.formatString(R.string.ChatLockUnlockNamed, name));
        sheet.setupVerify(() -> {
            ChatLock.unlock(account, dialogId);
            if (onUnlocked != null) {
                onUnlocked.run();
            }
        }, onCancel);
        sheet.present();
        return sheet;
    }

    /** Asks for the current chat PIN. Without a PIN there is nothing to ask: {@code onOk} runs at once. */
    public static ChatLockSheet verify(Context context, Runnable onOk, Runnable onCancel) {
        return verify(context, onOk, onCancel, null);
    }

    /**
     * As {@link #verify(Context, Runnable, Runnable)}; {@code onCloudVerified}, when given, runs instead of
     * "new PIN, then {@code onOk}" after a reset through the cloud password (Turn Off needs no new PIN first).
     */
    public static ChatLockSheet verify(Context context, Runnable onOk, Runnable onCancel, Runnable onCloudVerified) {
        if (!ChatLock.hasPin()) {
            if (onOk != null) {
                onOk.run();
            }
            return null;
        }
        ChatLockSheet sheet = new ChatLockSheet(context, MODE_VERIFY, false, null);
        sheet.onCloudVerified = onCloudVerified;
        sheet.pinView.setTitle(LocaleController.getString(R.string.ChatLock));
        sheet.setupVerify(onOk, onCancel);
        sheet.present();
        return sheet;
    }

    /** Creates the chat PIN (or replaces it; ask {@link #verify} first). */
    public static ChatLockSheet create(Context context, Runnable onCreated, Runnable onCancel) {
        return create(context, false, onCreated, onCancel);
    }

    private static ChatLockSheet create(Context context, boolean cover, Runnable onCreated, Runnable onCancel) {
        ChatLockSheet sheet = new ChatLockSheet(context, MODE_CREATE, cover, null);
        sheet.onSuccess = onCreated;
        sheet.onCancel = onCancel;
        sheet.pinView.setListener(new ChatLockPinView.Listener() {
            @Override
            public void onEntered(String secret) {
                sheet.onCreateEntered(secret);
            }

            @Override
            public void onFingerprint() {
            }

            @Override
            public void onSwitch() {
                sheet.createType = sheet.createType == ChatLockState.PIN_TYPE_PIN ? ChatLockState.PIN_TYPE_PASSWORD : ChatLockState.PIN_TYPE_PIN;
                sheet.firstEntry = null;
                sheet.showCreateStep();
            }
        });
        sheet.showCreateStep();
        sheet.present();
        return sheet;
    }

    public static boolean isAnyShowing() {
        return showing != null && showing.isShowing();
    }

    /** Closes the popup on screen, as if the user cancelled. */
    public static void dismissCurrent() {
        if (showing != null) {
            showing.dismiss();
        }
    }

    /**
     * Closes the popup on screen without its success or cancel, and returns what asks for it again (the open it was
     * for), or null.
     */
    public static Runnable interruptCurrent() {
        ChatLockSheet sheet = showing;
        if (sheet == null || !sheet.isShowing()) {
            return null;
        }
        Runnable reopen = sheet.reopen;
        sheet.onSuccess = null;
        sheet.onCancel = null;
        sheet.dismiss();
        return reopen;
    }

    /** What to run if this popup is interrupted: the open it is asking for, which asks again. */
    public void setReopen(Runnable reopen) {
        this.reopen = reopen;
    }

    private void present() {
        if (showing != null && showing != this && showing.isShowing()) {
            showing.dismiss();
        }
        showing = this;
        show();
    }

    // ------------------------------------------------------------------ asking for the current PIN

    private void setupVerify(Runnable onOk, Runnable onCancel) {
        this.onSuccess = onOk;
        this.onCancel = onCancel;
        int type = ChatLock.state().getPinType();
        pinView.setPinType(type);
        pinView.setDoneText(LocaleController.getString(R.string.ChatLockUnlock));
        pinView.setSubtitle(LocaleController.getString(type == ChatLockState.PIN_TYPE_PASSWORD ? R.string.ChatLockEnterPassword : R.string.ChatLockEnterPin));
        boolean fingerprint = canUseFingerprint();
        pinView.setFingerprintVisible(fingerprint);
        pinView.setListener(new ChatLockPinView.Listener() {
            @Override
            public void onEntered(String secret) {
                ChatLockState.Verification v = ChatLock.state().verify(secret);
                if (v == ChatLockState.Verification.OK) {
                    succeed();
                } else if (v == ChatLockState.Verification.THROTTLED) {
                    pinView.clear();
                    updateThrottle();
                } else {
                    pinView.showError(LocaleController.getString(type == ChatLockState.PIN_TYPE_PASSWORD ? R.string.ChatLockWrongPassword : R.string.ChatLockWrong));
                    // Offered only once a try went wrong, so it does not crowd the popup otherwise.
                    pinView.setSwitchText(LocaleController.getString(type == ChatLockState.PIN_TYPE_PASSWORD ? R.string.ChatLockForgotPassword : R.string.ChatLockForgotPin));
                    if (ChatLock.state().retryLeftMs() > 0) {
                        AndroidUtilities.runOnUIThread(throttleTick, 900);
                    } else {
                        AndroidUtilities.runOnUIThread(pinView::restoreSubtitle, 1500);
                    }
                }
            }

            @Override
            public void onFingerprint() {
                showBiometric();
            }

            @Override
            public void onSwitch() {
                forgot();
            }
        });
        if (ChatLock.state().retryLeftMs() > 0) {
            // Still waiting after earlier wrong tries: the way out is offered at once.
            pinView.setSwitchText(LocaleController.getString(type == ChatLockState.PIN_TYPE_PASSWORD ? R.string.ChatLockForgotPassword : R.string.ChatLockForgotPin));
        }
        updateThrottle();
    }

    /** "Forgot PIN?": the account's cloud password instead; then a new PIN (the locked chats stay) and on as if unlocked. */
    private void forgot() {
        AndroidUtilities.hideKeyboard(pinView.getPasswordField());
        ChatLockCloudReset.start(context, account, () -> {
            if (!isShowing() || succeeded) {
                return;
            }
            Runnable done = onSuccess;
            Runnable cancel = onCancel;
            Runnable again = reopen;
            Runnable after = onCloudVerified != null ? onCloudVerified : () -> {
                ChatLockSheet sheet = create(context, cover, done, cancel);
                sheet.setReopen(again);
            };
            succeeded = true;
            onSuccess = after;
            onCancel = null;
            dismiss();
        });
    }

    private void updateThrottle() {
        AndroidUtilities.cancelRunOnUIThread(throttleTick);
        long left = ChatLock.state().retryLeftMs();
        if (left > 0) {
            int seconds = (int) Math.max(1, (left + 999) / 1000);
            pinView.setInputEnabled(false);
            pinView.setSubtitle(LocaleController.formatString(R.string.TooManyTries, LocaleController.formatPluralString("Seconds", seconds)));
            AndroidUtilities.runOnUIThread(throttleTick, 250);
        } else if (mode != MODE_CREATE) {
            pinView.setInputEnabled(true);
            int type = ChatLock.state().getPinType();
            pinView.setSubtitle(LocaleController.getString(type == ChatLockState.PIN_TYPE_PASSWORD ? R.string.ChatLockEnterPassword : R.string.ChatLockEnterPin));
        }
    }

    // ------------------------------------------------------------------ creating a PIN

    private void showCreateStep() {
        boolean password = createType == ChatLockState.PIN_TYPE_PASSWORD;
        pinView.setPinType(createType);
        pinView.setDoneText(LocaleController.getString(R.string.ChatLockNext));
        if (firstEntry == null) {
            pinView.setTitle(LocaleController.getString(password ? R.string.ChatLockCreatePassword : R.string.ChatLockCreatePin));
            pinView.setSubtitle(LocaleController.getString(R.string.ChatLockCreateInfo));
            pinView.setSwitchText(LocaleController.getString(password ? R.string.ChatLockUsePin : R.string.ChatLockUsePassword));
        } else {
            pinView.setTitle(LocaleController.getString(password ? R.string.ChatLockRepeatPassword : R.string.ChatLockRepeatPin));
            pinView.setSubtitle(LocaleController.getString(R.string.ChatLockCreateInfo));
            pinView.setSwitchText(null);
        }
        if (password) {
            AndroidUtilities.runOnUIThread(() -> {
                pinView.getPasswordField().requestFocus();
                AndroidUtilities.showKeyboard(pinView.getPasswordField());
            }, 200);
        } else {
            AndroidUtilities.hideKeyboard(pinView.getPasswordField());
        }
    }

    private void onCreateEntered(String secret) {
        if (firstEntry == null) {
            firstEntry = secret;
            showCreateStep();
            return;
        }
        if (!firstEntry.equals(secret)) {
            firstEntry = null;
            showCreateStep();
            pinView.showError(LocaleController.getString(R.string.ChatLockMismatch));
            return;
        }
        ChatLock.setPin(createType, secret);
        succeed();
    }

    // ------------------------------------------------------------------ fingerprint

    private static boolean canUseFingerprint() {
        if (Build.VERSION.SDK_INT < 23 || !ChatLock.state().isFingerprintEnabled()) {
            return false;
        }
        try {
            return BiometricManager.from(org.telegram.messenger.ApplicationLoader.applicationContext).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS;
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }

    public static boolean isFingerprintAvailable() {
        if (Build.VERSION.SDK_INT < 23) {
            return false;
        }
        try {
            return BiometricManager.from(org.telegram.messenger.ApplicationLoader.applicationContext).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS;
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }

    private void showBiometric() {
        Activity activity = AndroidUtilities.findActivity(getContext());
        if (!(activity instanceof FragmentActivity) || !canUseFingerprint() || ChatLock.state().retryLeftMs() > 0) {
            return;
        }
        try {
            Executor executor = ContextCompat.getMainExecutor(getContext());
            BiometricPrompt prompt = new BiometricPrompt((FragmentActivity) activity, executor, new BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                    if (isShowing()) {
                        succeed();
                    }
                }
            });
            BiometricPrompt.PromptInfo info = new BiometricPrompt.PromptInfo.Builder()
                    .setTitle(LocaleController.getString(R.string.ChatLock))
                    .setNegativeButtonText(LocaleController.getString(ChatLock.state().getPinType() == ChatLockState.PIN_TYPE_PASSWORD ? R.string.Cancel : R.string.UsePIN))
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    .build();
            prompt.authenticate(info);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    @Override
    public void show() {
        super.show();
        pinView.animateIn();
        if (mode != MODE_CREATE && !biometricShown && canUseFingerprint()) {
            biometricShown = true;
            AndroidUtilities.runOnUIThread(this::showBiometric, 250);
        } else if (mode != MODE_CREATE && ChatLock.state().getPinType() == ChatLockState.PIN_TYPE_PASSWORD) {
            AndroidUtilities.runOnUIThread(() -> {
                pinView.getPasswordField().requestFocus();
                AndroidUtilities.showKeyboard(pinView.getPasswordField());
            }, 200);
        }
    }

    // ------------------------------------------------------------------ the end

    private void succeed() {
        if (succeeded) {
            return;
        }
        succeeded = true;
        pinView.setInputEnabled(false);
        AndroidUtilities.hideKeyboard(pinView.getPasswordField());
        pinView.animateSuccess(() -> {
            if (isShowing()) {
                dismiss();
            }
        });
    }

    @Override
    public void dismissInternal() {
        super.dismissInternal();
        AndroidUtilities.cancelRunOnUIThread(throttleTick);
        if (showing == this) {
            showing = null;
        }
        Runnable run = succeeded ? onSuccess : onCancel;
        onSuccess = null;
        onCancel = null;
        if (run != null) {
            run.run();
        }
    }

    @Override
    protected boolean canDismissWithSwipe() {
        return dimBehindAlpha() < 255 && super.canDismissWithSwipe();
    }

    private int dimBehindAlpha() {
        return dimBehindAlpha;
    }

    // ------------------------------------------------------------------ names

    public static String dialogName(int account, long dialogId) {
        try {
            MessagesController mc = MessagesController.getInstance(account);
            if (dialogId == UserConfig.getInstance(account).getClientUserId()) {
                return LocaleController.getString(R.string.SavedMessages);
            }
            if (DialogObject.isEncryptedDialog(dialogId)) {
                TLRPC.EncryptedChat enc = mc.getEncryptedChat(DialogObject.getEncryptedChatId(dialogId));
                if (enc != null) {
                    TLRPC.User user = mc.getUser(enc.user_id);
                    return user == null ? "" : UserObject.getUserName(user);
                }
                return "";
            }
            return DialogObject.getName(account, dialogId);
        } catch (Exception e) {
            FileLog.e(e);
            return "";
        }
    }
}
