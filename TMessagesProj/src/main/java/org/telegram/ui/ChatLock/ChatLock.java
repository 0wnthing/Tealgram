package org.telegram.ui.ChatLock;

import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatsWidgetProvider;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FeedWidgetProvider;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;

import java.util.List;

/**
 * Chat Lock for the rest of the app: everything outside this package asks here, with an account slot and a dialog id.
 * The state itself is {@link ChatLockState}; this class adds the account's user id, storage, the clock and the
 * {@link NotificationCenter#chatLockChanged} event.
 *
 * Questions other code asks:
 * <ul>
 * <li>{@link #isLocked}: the chat has Chat Lock on.</li>
 * <li>{@link #needsUnlock}: it is locked and the PIN has to be entered before it is shown.</li>
 * <li>{@link #shouldHidePreview}: list rows, notifications, search, widgets show "Locked chat" instead of its
 * messages.</li>
 * <li>{@link #allowsExternalReply}: a reply from a notification, a watch or the car, which would send into the chat
 * without opening it.</li>
 * </ul>
 */
public final class ChatLock {

    private static final String PREFS = "chat_lock";
    private static ChatLockState state;

    private ChatLock() {
    }

    public static synchronized ChatLockState state() {
        if (state == null) {
            final SharedPreferences prefs = ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            state = new ChatLockState(new ChatLockState.Storage() {
                @Override
                public String get(String key) {
                    return prefs.getString(key, null);
                }

                @Override
                public void put(String key, String value) {
                    prefs.edit().putString(key, value).apply();
                }

                @Override
                public void remove(String key) {
                    prefs.edit().remove(key).apply();
                }
            }, SystemClock::elapsedRealtime);
        }
        return state;
    }

    public static long accountKey(int account) {
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) {
            return 0;
        }
        return UserConfig.getInstance(account).getClientUserId();
    }

    /** Chats Chat Lock can lock: users, bots, groups, channels, secret chats, Saved Messages. Not folders. */
    public static boolean isSupported(long dialogId) {
        return dialogId != 0 && !DialogObject.isFolderDialogId(dialogId);
    }

    // ------------------------------------------------------------------ questions

    public static boolean hasPin() {
        return state().hasPin();
    }

    public static boolean isLocked(int account, long dialogId) {
        ChatLockState s = state();
        return s.hasAnyLocked() && s.isLocked(accountKey(account), dialogId);
    }

    public static boolean needsUnlock(int account, long dialogId) {
        ChatLockState s = state();
        return s.hasAnyLocked() && s.needsUnlock(accountKey(account), dialogId);
    }

    /** Cheap enough for list rows: false at once when nothing is locked. */
    public static boolean shouldHidePreview(int account, long dialogId) {
        ChatLockState s = state();
        return s.hasAnyLocked() && s.shouldHidePreview(accountKey(account), dialogId);
    }

    /** Never for a locked chat, whatever its previews say or whether it is open now. */
    public static boolean allowsExternalReply(int account, long dialogId) {
        return !isLocked(account, dialogId);
    }

    public static List<Long> getLockedChats(int account) {
        return state().getLocked(accountKey(account));
    }

    // ------------------------------------------------------------------ changes

    public static void setPin(int type, String secret) {
        state().setPin(type, secret);
        changed(false);
    }

    public static void setFingerprintEnabled(boolean enabled) {
        state().setFingerprintEnabled(enabled);
        changed(false);
    }

    public static void setLocked(int account, long dialogId, boolean lock) {
        if (isSupported(dialogId) && state().setLocked(accountKey(account), dialogId, lock)) {
            changed(true);
        }
    }

    public static void unlock(int account, long dialogId) {
        state().unlock(accountKey(account), dialogId);
        changed(false);
    }

    public static void lockNow(int account, long dialogId) {
        state().lockNow(accountKey(account), dialogId);
        changed(false);
    }

    public static void setChatHidePreview(int account, long dialogId, Boolean hide) {
        state().setChatHidePreview(accountKey(account), dialogId, hide);
        changed(true);
    }

    public static void setChatRelock(int account, long dialogId, int seconds) {
        state().setChatRelock(accountKey(account), dialogId, seconds);
        changed(false);
    }

    public static void setHidePreview(boolean hide) {
        state().setHidePreview(hide);
        changed(true);
    }

    public static void setRelock(int seconds) {
        state().setRelock(seconds);
        changed(false);
    }

    public static void turnOff() {
        state().turnOff();
        changed(true);
    }

    // ------------------------------------------------------------------ screens and the app

    public static void screenOpened(int account, long dialogId) {
        state().screenOpened(accountKey(account), dialogId);
    }

    public static void screenClosed(int account, long dialogId) {
        state().screenClosed(accountKey(account), dialogId);
    }

    private static boolean returningFromActivityResult;

    /** onActivityResult: it runs after onStart and just before onResume of the same return. */
    public static void onActivityResult() {
        returningFromActivityResult = true;
    }

    /** The activity stopped (Home, another app, the screen went off). */
    public static void onAppBackgrounded() {
        if (state().hasAnyLocked()) {
            state().appBackgrounded();
        }
    }

    /**
     * The activity resumed (onResume: an activity result is delivered just before it). Open chats whose Auto-lock ran
     * out are covered by the gate. Without a background before it (a permission dialog's pause) it does nothing.
     */
    public static void onAppForegrounded(org.telegram.ui.ActionBar.INavigationLayout... layouts) {
        boolean fromResult = returningFromActivityResult;
        returningFromActivityResult = false;
        List<long[]> lockedNow = state().appForegrounded(fromResult);
        if (!lockedNow.isEmpty()) {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.chatLockChanged);
            ChatLockGate.onChatsLockedWhileAway(layouts);
        }
    }

    // ------------------------------------------------------------------ data lifecycle

    public static void onDialogDeleted(int account, long dialogId) {
        long key = accountKey(account);
        if (key == 0) {
            return;
        }
        if (state().isLocked(key, dialogId) || state().getChatRelock(key, dialogId) >= 0 || state().getChatHidePreview(key, dialogId) != null) {
            state().removeDialog(key, dialogId);
            changed(false);
        }
    }

    public static void onDialogMigrated(int account, long from, long to) {
        long key = accountKey(account);
        if (key != 0) {
            state().migrateDialog(key, from, to);
            changed(false);
        }
    }

    /** Called with the user id as it was before the account was cleared. */
    public static void onAccountRemoved(long userId) {
        if (userId != 0) {
            state().removeAccount(userId);
            changed(false);
        }
    }

    private static void changed(boolean previews) {
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.chatLockChanged);
            if (previews) {
                for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                    if (UserConfig.getInstance(a).isClientActivated()) {
                        NotificationsController.getInstance(a).showNotifications();
                        MediaDataController.getInstance(a).buildShortcuts();
                    }
                }
                refreshWidgets();
            }
        });
    }

    /** Home-screen chat and feed widgets show message text: they are redrawn when what they may show changes. */
    private static void refreshWidgets() {
        try {
            Context context = ApplicationLoader.applicationContext;
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            for (Class<?> provider : new Class<?>[]{ChatsWidgetProvider.class, FeedWidgetProvider.class}) {
                int[] ids = manager.getAppWidgetIds(new ComponentName(context, provider));
                if (ids != null && ids.length > 0) {
                    manager.notifyAppWidgetViewDataChanged(ids, R.id.list_view);
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }
}
