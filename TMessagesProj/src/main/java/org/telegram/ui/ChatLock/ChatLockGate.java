package org.telegram.ui.ChatLock;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.view.View;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.Components.MediaActivity;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.BubbleActivity;
import org.telegram.ui.CalendarActivity;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.PhotoViewer;
import org.telegram.ui.ProfileActivity;
import org.telegram.ui.ProfileActivity2;
import org.telegram.ui.SecretMediaViewer;
import org.telegram.ui.Stories.StoryViewer;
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
            if (fragment instanceof ProfileActivity2) {
                if (args.containsKey("dialog_id")) {
                    return args.getLong("dialog_id");
                }
                if (args.containsKey("chat_id")) {
                    return -args.getLong("chat_id");
                }
                // No id is the own profile, which is not Saved Messages.
                return args.getLong("user_id", 0);
            }
            if (fragment instanceof MediaActivity || fragment instanceof CalendarActivity) {
                // A chat's shared media and its calendar of messages.
                return args.getLong("dialog_id", 0);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return 0;
    }

    /**
     * The locked chat that has to be unlocked before this screen is shown, or 0. Usually the screen's own chat; for
     * the comments of a channel post (a discussion group's thread), also the channel, whose post heads the thread.
     */
    static long lockedDialogFor(BaseFragment fragment) {
        if (fragment == null) {
            return 0;
        }
        int account = fragment.getCurrentAccount();
        long dialogId = dialogOf(fragment);
        if (dialogId != 0 && ChatLock.needsUnlock(account, dialogId)) {
            return dialogId;
        }
        if (fragment instanceof ChatActivity) {
            long channel = commentsChannelOf((ChatActivity) fragment);
            if (channel != 0 && channel != dialogId && ChatLock.needsUnlock(account, channel)) {
                return channel;
            }
        }
        return 0;
    }

    private static long commentsChannelOf(ChatActivity chat) {
        try {
            MessageObject thread = chat.getThreadMessage();
            if (thread == null || thread.messageOwner == null || thread.messageOwner.fwd_from == null) {
                return 0;
            }
            TLRPC.MessageFwdHeader fwd = thread.messageOwner.fwd_from;
            if (fwd.saved_from_peer != null) {
                return DialogObject.getPeerDialogId(fwd.saved_from_peer);
            }
            if (fwd.from_id instanceof TLRPC.TL_peerChannel) {
                return DialogObject.getPeerDialogId(fwd.from_id);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return 0;
    }

    /** A screen of a locked chat, unlocked or not (including the comments of a locked channel's post). */
    private static boolean isLockedScreen(BaseFragment f) {
        long dialogId = dialogOf(f);
        if (dialogId != 0 && ChatLock.isLocked(f.getCurrentAccount(), dialogId)) {
            return true;
        }
        if (f instanceof ChatActivity) {
            long channel = commentsChannelOf((ChatActivity) f);
            return channel != 0 && ChatLock.isLocked(f.getCurrentAccount(), channel);
        }
        return false;
    }

    private static boolean needsUnlock(BaseFragment fragment) {
        return lockedDialogFor(fragment) != 0;
    }

    // ------------------------------------------------------------------ opening

    /**
     * Called first thing in presentFragment / addFragmentToStack. True: the screen must not be created now; the PIN
     * popup is up and {@code retry} runs after the PIN.
     */
    public static boolean blockPresent(BaseFragment fragment, Activity activity, Runnable retry) {
        if (fragment == null || !ChatLock.state().hasAnyLocked()) {
            return false;
        }
        long locked = lockedDialogFor(fragment);
        if (locked == 0) {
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
        ChatLockSheet sheet = ChatLockSheet.unlock(context, fragment.getCurrentAccount(), locked, false, retry, null);
        if (sheet != null) {
            // If Telegram's return covers a chat while this is up, this open is asked again afterwards.
            sheet.setReopen(retry);
        }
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
        ChatLockSheet.unlock(context, below.getCurrentAccount(), lockedDialogFor(below), false, () -> {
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

    /**
     * Chats locked while Telegram was away. In each layout, the screen on top is judged by the topmost screen that
     * shows a chat (screens that show none, like statistics or the admin log, take the chat under them): if that chat
     * is locked, the top screen is hidden and the popup covers it. Cancelling closes the screens down through the
     * locked chat. One layout at a time (tablets have three).
     */
    static void onChatsLockedWhileAway(INavigationLayout... layouts) {
        final ArrayList<INavigationLayout> pending = new ArrayList<>();
        for (INavigationLayout l : layouts) {
            if (l != null && !pending.contains(l)) {
                pending.add(l);
            }
        }
        // A popup that was asking to open a chat (a tapped notification) is asked again after the cover.
        final Runnable interrupted = ChatLockSheet.interruptCurrent();
        closeOverlays();
        coverNext(pending, interrupted);
    }

    private static void coverNext(ArrayList<INavigationLayout> pending, Runnable afterAll) {
        while (!pending.isEmpty()) {
            final INavigationLayout layout = pending.remove(0);
            try {
                List<BaseFragment> stack = layout.getFragmentStack();
                if (stack.isEmpty()) {
                    continue;
                }
                final int lockedIndex = decidingIndex(stack);
                if (lockedIndex < 0) {
                    continue;
                }
                final BaseFragment locked = stack.get(lockedIndex);
                final BaseFragment top = stack.get(stack.size() - 1);
                final View view = top.getFragmentView();
                if (view != null) {
                    view.setVisibility(View.INVISIBLE);
                }
                Activity activity = top.getParentActivity();
                Runnable next = () -> coverNext(pending, afterAll);
                ChatLockSheet.unlock(activity != null ? activity : LaunchActivity.instance, locked.getCurrentAccount(), lockedDialogFor(locked), true, () -> {
                    if (view != null) {
                        view.setVisibility(View.VISIBLE);
                    }
                    next.run();
                }, () -> {
                    closeDownThrough(layout, top, locked, view);
                    next.run();
                });
                return;
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        if (afterAll != null) {
            afterAll.run();
        }
    }

    /** The topmost screen that shows a chat, if that chat needs its PIN; -1 otherwise. */
    private static int decidingIndex(List<BaseFragment> stack) {
        for (int i = stack.size() - 1; i >= 0; i--) {
            BaseFragment f = stack.get(i);
            if (dialogOf(f) == 0 && !(f instanceof ChatActivity && commentsChannelOf((ChatActivity) f) != 0)) {
                continue;
            }
            return needsUnlock(f) ? i : -1;
        }
        return -1;
    }

    /** Cancel: the screens from the top down through the locked chat (and its own screens right under it) go. */
    private static void closeDownThrough(INavigationLayout layout, BaseFragment top, BaseFragment locked, View view) {
        List<BaseFragment> stack = new ArrayList<>(layout.getFragmentStack());
        int lockedIndex = stack.indexOf(locked);
        if (stack.isEmpty() || stack.get(stack.size() - 1) != top || lockedIndex < 0) {
            if (view != null) {
                view.setVisibility(View.VISIBLE);
            }
            return;
        }
        int from = lockedIndex;
        while (from - 1 >= 1 && needsUnlock(stack.get(from - 1))) {
            from--;
        }
        if (from == 0) {
            // Nothing would be left (a bubble): the window closes.
            Activity activity = top.getParentActivity();
            if (activity instanceof BubbleActivity) {
                activity.finish();
                return;
            }
            from = 1;
        }
        for (int i = stack.size() - 2; i >= from; i--) {
            layout.removeFragmentFromStack(stack.get(i), true);
        }
        top.finishFragment(false);
    }

    /** Viewers drawn over the activity (photos, secret media, stories) would show over the cover. */
    private static void closeOverlays() {
        try {
            if (PhotoViewer.hasInstance() && PhotoViewer.getInstance().isVisible()) {
                PhotoViewer.getInstance().closePhoto(false, true);
            }
            if (SecretMediaViewer.hasInstance() && SecretMediaViewer.getInstance().isVisible()) {
                SecretMediaViewer.getInstance().closePhoto(false, false);
            }
            StoryViewer.closeGlobalInstances();
        } catch (Exception e) {
            FileLog.e(e);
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
        // The chat's own screens right under it (its profile, opened before the chat) go quietly, so Back does not
        // land on them and ask for the PIN that was just put on.
        INavigationLayout layout = chat.getParentLayout();
        if (layout != null) {
            List<BaseFragment> stack = new ArrayList<>(layout.getFragmentStack());
            int index = stack.indexOf(chat);
            for (int i = index - 1; i >= 1; i--) {
                BaseFragment f = stack.get(i);
                if (dialogOf(f) != dialogId || f.getCurrentAccount() != chat.getCurrentAccount()) {
                    break;
                }
                layout.removeFragmentFromStack(f, true);
            }
        }
        try {
            chat.getFragmentView().performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS, android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
        } catch (Exception ignore) {
        }
        chat.finishFragment();
        return true;
    }

    // ------------------------------------------------------------------ recent apps

    /**
     * BaseFragment.onResume: while a locked chat is anywhere in the stack, the recent apps preview shows no content
     * (Android 13+; screenshots stay allowed, and older Android has no such switch).
     */
    public static void onFragmentResumed(BaseFragment fragment) {
        if (Build.VERSION.SDK_INT < 33 || fragment == null) {
            return;
        }
        Activity activity = fragment.getParentActivity();
        if (activity == null) {
            return;
        }
        boolean hide = false;
        if (ChatLock.state().hasAnyLocked()) {
            ArrayList<INavigationLayout> layouts = new ArrayList<>();
            layouts.add(fragment.getParentLayout());
            if (activity instanceof LaunchActivity) {
                // Tablets: a locked chat in another pane counts too.
                LaunchActivity launch = (LaunchActivity) activity;
                layouts.add(launch.getActionBarLayout());
                layouts.add(launch.getRightActionBarLayout());
                layouts.add(launch.getLayersActionBarLayout());
            }
            for (INavigationLayout layout : layouts) {
                if (layout == null || hide) {
                    continue;
                }
                for (BaseFragment f : layout.getFragmentStack()) {
                    if (isLockedScreen(f)) {
                        hide = true;
                        break;
                    }
                }
            }
        }
        try {
            activity.setRecentsScreenshotEnabled(!hide);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }
}
