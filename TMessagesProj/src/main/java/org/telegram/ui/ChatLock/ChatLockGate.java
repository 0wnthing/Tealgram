package org.telegram.ui.ChatLock;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.view.View;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.BubbleActivity;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.ProfileActivity;
import org.telegram.ui.TopicsFragment;

import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/**
 * Stands in front of every way into a locked chat. The screens that show a chat's messages are the chat itself, its
 * profile (shared media) and its forum topics; {@link #dialogOf} names their chat.
 *
 * <ul>
 * <li><b>Opening</b> ({@link #blockPresent}): every route into a chat (the list, search, notifications, links,
 * shares, forwards, bubbles, restored screens) ends in {@code ActionBarLayout.presentFragment} or
 * {@code addFragmentToStack}. A locked chat's screen is not created there: the PIN popup is shown, and the same call
 * runs once more after the PIN.</li>
 * <li><b>Coming back</b> ({@link #blockReveal}): a chat that locked while Telegram was in the background but stayed in
 * the stack under another screen asks before Back, a swipe back or predictive back shows it.</li>
 * <li><b>On screen when Telegram returns</b> ({@link #onChatsLockedWhileAway}): its screen is hidden and the PIN popup
 * covers it; cancelling closes it.</li>
 * <li><b>Open or left</b>: {@link #attach}/{@link #detach} count a chat's screens, so the chat stays open while
 * anything (a photo, the comments, a permission dialog) is above it, and Auto-lock counts from the moment the last
 * one closes.</li>
 * </ul>
 */
public final class ChatLockGate {

    private ChatLockGate() {
    }

    /** Screens counted as open, with their account and chat. */
    private static final WeakHashMap<BaseFragment, long[]> attached = new WeakHashMap<>();

    // ------------------------------------------------------------------ which chat a screen shows

    /** The chat a screen shows the messages of, or 0. Works before {@code onFragmentCreate}: it reads the arguments. */
    public static long dialogOf(BaseFragment fragment) {
        if (fragment == null) {
            return 0;
        }
        if (fragment instanceof ChatLockChatSettingsActivity) {
            return ((ChatLockChatSettingsActivity) fragment).getDialogId();
        }
        Bundle args = fragment.getArguments();
        if (args == null) {
            return 0;
        }
        try {
            if (fragment instanceof ChatActivity) {
                int mode = args.getInt("chatMode", 0);
                if (mode == ChatActivity.MODE_QUICK_REPLIES || mode == ChatActivity.MODE_EDIT_BUSINESS_LINK || mode == ChatActivity.MODE_WELCOME_MESSAGES) {
                    return 0;
                }
                long userId = args.getLong("user_id", 0);
                long chatId = args.getLong("chat_id", 0);
                int encId = args.getInt("enc_id", 0);
                if (encId != 0) {
                    return DialogObject.makeEncryptedDialogId(encId);
                }
                if (userId != 0) {
                    return userId;
                }
                if (chatId != 0) {
                    return -chatId;
                }
                return 0;
            }
            if (fragment instanceof ProfileActivity) {
                long userId = args.getLong("user_id", 0);
                long chatId = args.getLong("chat_id", 0);
                long dialogId = args.getLong("dialog_id", 0);
                if (userId != 0) {
                    if (DialogObject.isEncryptedDialog(dialogId)) {
                        return dialogId;
                    }
                    long self = UserConfig.getInstance(fragment.getCurrentAccount()).getClientUserId();
                    if (userId == self && !args.getBoolean("saved", false)) {
                        // The own profile (Settings, My Profile) is not Saved Messages.
                        return 0;
                    }
                    return userId;
                }
                return chatId != 0 ? -chatId : 0;
            }
            if (fragment instanceof TopicsFragment) {
                long chatId = args.getLong("chat_id", 0);
                return chatId != 0 ? -chatId : 0;
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return 0;
    }

    private static boolean needsUnlock(BaseFragment fragment) {
        long dialogId = dialogOf(fragment);
        return dialogId != 0 && ChatLock.needsUnlock(fragment.getCurrentAccount(), dialogId);
    }

    // ------------------------------------------------------------------ opening

    /**
     * Called first thing in presentFragment / addFragmentToStack. True: the screen must not be created now; the PIN
     * popup is up and {@code retry} runs after the PIN.
     */
    public static boolean blockPresent(BaseFragment fragment, Activity activity, Runnable retry) {
        if (fragment == null || !ChatLock.state().hasAnyLocked() || !needsUnlock(fragment)) {
            return false;
        }
        if (ChatLockSheet.isAnyShowing()) {
            // Already asking (a double tap, two routes at once): the second one is dropped.
            return true;
        }
        Activity context = activity != null ? activity : LaunchActivity.instance;
        if (context == null) {
            return true;
        }
        ChatLockSheet.unlock(context, fragment.getCurrentAccount(), dialogOf(fragment), false, retry, null);
        return true;
    }

    /** A screen of a chat exists: the chat counts as open until its last screen is destroyed. */
    public static void attach(BaseFragment fragment) {
        if (fragment == null || attached.containsKey(fragment)) {
            return;
        }
        long dialogId = dialogOf(fragment);
        if (dialogId == 0) {
            return;
        }
        int account = fragment.getCurrentAccount();
        attached.put(fragment, new long[]{account, dialogId});
        ChatLock.screenOpened(account, dialogId);
    }

    /** BaseFragment.onFragmentDestroy. */
    public static void detach(BaseFragment fragment) {
        long[] entry = attached.remove(fragment);
        if (entry != null) {
            ChatLock.screenClosed((int) entry[0], entry[1]);
        }
    }

    // ------------------------------------------------------------------ coming back

    /**
     * Back is about to show {@code below}. If that is a chat that locked while it was under {@code top}, the PIN is
     * asked first: true, and {@code proceed} runs after the PIN if the same two screens are still on top. Cancelling
     * closes the locked screens under {@code top} instead, then goes back.
     */
    public static boolean blockReveal(INavigationLayout layout, BaseFragment top, BaseFragment below, Activity activity, Runnable proceed) {
        if (below == null || !ChatLock.state().hasAnyLocked() || !needsUnlock(below)) {
            return false;
        }
        if (ChatLockSheet.isAnyShowing()) {
            return true;
        }
        Activity context = activity != null ? activity : LaunchActivity.instance;
        if (context == null) {
            return true;
        }
        ChatLockSheet.unlock(context, below.getCurrentAccount(), dialogOf(below), false, () -> {
            if (stillOnTop(layout, top, below)) {
                proceed.run();
            }
        }, () -> {
            if (!stillOnTop(layout, top, below)) {
                return;
            }
            // Not now: the locked chat is taken out from under, and Back goes on to what is under it.
            removeLockedUnder(layout, top);
            if (layout.getFragmentStack().size() > 1) {
                proceed.run();
            }
        });
        return true;
    }

    /** Swipe back and predictive back: nothing of the screen below may be drawn if it is locked. */
    public static boolean revealsLockedChat(BaseFragment below) {
        return below != null && ChatLock.state().hasAnyLocked() && needsUnlock(below);
    }

    private static boolean stillOnTop(INavigationLayout layout, BaseFragment top, BaseFragment below) {
        List<BaseFragment> stack = layout.getFragmentStack();
        int n = stack.size();
        return n >= 2 && stack.get(n - 1) == top && stack.get(n - 2) == below && !top.isFinished;
    }

    private static void removeLockedUnder(INavigationLayout layout, BaseFragment top) {
        List<BaseFragment> stack = new ArrayList<>(layout.getFragmentStack());
        for (int i = stack.size() - 2; i >= 0; i--) {
            BaseFragment f = stack.get(i);
            if (!needsUnlock(f)) {
                break;
            }
            layout.removeFragmentFromStack(f, true);
        }
    }

    // ------------------------------------------------------------------ Telegram came back

    /** Chats locked while Telegram was away; the one on screen is hidden and asks. */
    static void onChatsLockedWhileAway(INavigationLayout layout) {
        try {
            if (layout == null) {
                return;
            }
            List<BaseFragment> stack = layout.getFragmentStack();
            if (stack.isEmpty()) {
                return;
            }
            final BaseFragment top = stack.get(stack.size() - 1);
            if (!needsUnlock(top)) {
                return;
            }
            ChatLockSheet.dismissCurrent();
            final View view = top.getFragmentView();
            if (view != null) {
                view.setVisibility(View.INVISIBLE);
            }
            Activity activity = top.getParentActivity();
            ChatLockSheet.unlock(activity != null ? activity : LaunchActivity.instance, top.getCurrentAccount(), dialogOf(top), true, () -> {
                if (view != null) {
                    view.setVisibility(View.VISIBLE);
                }
            }, () -> closeLockedFromTop(layout, top, view));
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    private static void closeLockedFromTop(INavigationLayout layout, BaseFragment top, View view) {
        List<BaseFragment> stack = new ArrayList<>(layout.getFragmentStack());
        if (stack.isEmpty() || stack.get(stack.size() - 1) != top) {
            if (view != null) {
                view.setVisibility(View.VISIBLE);
            }
            return;
        }
        // The locked screens right under the top one go silently, then the top one closes.
        for (int i = stack.size() - 2; i >= 1; i--) {
            BaseFragment f = stack.get(i);
            if (!needsUnlock(f)) {
                break;
            }
            layout.removeFragmentFromStack(f, true);
        }
        if (layout.getFragmentStack().size() > 1) {
            top.finishFragment(false);
        } else {
            // Nothing to go back to (a bubble): the window closes.
            Activity activity = top.getParentActivity();
            if (activity instanceof BubbleActivity) {
                activity.finish();
            } else {
                top.finishFragment(false);
            }
        }
    }

    // ------------------------------------------------------------------ locking by hand

    /**
     * A long press on a locked chat's back button when there is no history to go back through: the chat locks and
     * closes. False when the chat is not locked or has history (Telegram's history menu shows instead).
     */
    public static boolean lockAndClose(BaseFragment chat, boolean hasHistory) {
        long dialogId = dialogOf(chat);
        if (hasHistory || dialogId == 0 || !ChatLock.isLocked(chat.getCurrentAccount(), dialogId)) {
            return false;
        }
        ChatLock.lockNow(chat.getCurrentAccount(), dialogId);
        try {
            chat.getFragmentView().performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS, android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
        } catch (Exception ignore) {
        }
        chat.finishFragment();
        return true;
    }

    // ------------------------------------------------------------------ recent apps

    /** BaseFragment.onResume: a locked chat on screen keeps its content out of the recent apps preview (Android 13+). */
    public static void onFragmentResumed(BaseFragment fragment) {
        if (Build.VERSION.SDK_INT < 33 || fragment == null) {
            return;
        }
        Activity activity = fragment.getParentActivity();
        if (activity == null) {
            return;
        }
        long dialogId = dialogOf(fragment);
        boolean hide = dialogId != 0 && ChatLock.isLocked(fragment.getCurrentAccount(), dialogId);
        try {
            activity.setRecentsScreenshotEnabled(!hide);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }
}
