/*
 * Swipe to Unread Chats. Concept and original Telegram-iOS implementation by riveaux (https://t.me/riveaux),
 * https://github.com/riveauxmia/telegram-swipe-to-unread-chats. Ported to Telegram for Android; see README.md.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.SwipeToUnread;

import android.app.Dialog;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ChatActivity;

import java.util.ArrayList;

/**
 * A live preview of one chat: a real {@link ChatActivity} in preview mode, as a long press in the chat list shows it
 * (upstream uses the same: a {@code ChatController} in previewing mode), hosted in a card of the panel instead of the
 * navigation stack.
 * <p>
 * Unlike the chat list's preview it is never resumed: a resumed chat registers itself as the open chat for
 * notifications, the raise-to-ear sensor and the bulletins, and saves its draft when paused, all of which belong to the
 * chat the panel sits on. Not resumed, it also reads nothing, however far it is scrolled: messages are marked as read
 * only by a resumed chat that is not in preview mode, mentions only out of preview mode, and reactions and poll votes
 * only after an open animation, which it never has. The panel scrolls its list (scrollBy, fling) and lets its page-down
 * button work, but no other press reaches it (a tap opens the chat), so nothing in it is played, voted on or opened. It cannot open
 * screens, show dialogs or close the chat under it either: those calls end the panel instead.
 */
final class SwipeToUnreadPreview {

    final SwipeToUnreadCandidate candidate;
    private final PreviewChat fragment;
    private final View view;
    private boolean destroyed;

    private SwipeToUnreadPreview(SwipeToUnreadCandidate candidate, PreviewChat fragment, View view) {
        this.candidate = candidate;
        this.fragment = fragment;
        this.view = view;
    }

    View getView() {
        return view;
    }

    /** The chat's list is being dragged or flung. */
    boolean isScrolling() {
        final RecyclerView list = destroyed ? null : fragment.getChatListView();
        return list != null && list.getScrollState() != RecyclerView.SCROLL_STATE_IDLE;
    }

    /**
     * Scrolls the chat's list by {@code dy} pixels, as a finger moving up by {@code dy} would. The panel drives the
     * list itself instead of handing it the finger: a finger on the preview's own views never scrolled it on devices,
     * and this way no message ever sees a press either.
     */
    void scrollBy(int dy) {
        final RecyclerView list = destroyed ? null : fragment.getChatListView();
        if (list != null && dy != 0) {
            list.scrollBy(0, dy);
        }
    }

    /** Flings the chat's list as a lifted finger moving at {@code velocityY} px/s would. */
    void fling(float velocityY) {
        final RecyclerView list = destroyed ? null : fragment.getChatListView();
        if (list != null) {
            list.fling(0, (int) -velocityY);
        }
    }

    /** Stops a fling of the chat's list. Returns whether it was moving. */
    boolean stopScroll() {
        final RecyclerView list = destroyed ? null : fragment.getChatListView();
        if (list == null || list.getScrollState() == RecyclerView.SCROLL_STATE_IDLE) {
            return false;
        }
        list.stopScroll();
        return true;
    }

    /** Whether a point of {@code parent} is on the chat's page-down button (shown once the chat is scrolled up). */
    boolean isPageDownButtonAt(View parent, float x, float y) {
        if (destroyed) {
            return false;
        }
        parent.getLocationInWindow(location);
        return fragment.isPageDownButtonUnder(location[0] + x, location[1] + y);
    }

    private final int[] location = new int[2];

    /** Builds the preview (≈50–150 ms on the main thread: call it when nothing moves), or null if the chat can't be shown. */
    @Nullable
    static SwipeToUnreadPreview create(BaseFragment host, SwipeToUnreadCandidate candidate, Runnable onWantsClose) {
        if (!candidate.hasLivePreview() || host.getParentActivity() == null || host.getParentLayout() == null) {
            return null;
        }
        try {
            final Bundle args = new Bundle();
            final PreviewChat fragment;
            if (candidate.topic != null) {
                if (candidate.chat == null || candidate.topic.topicStartMessage == null) {
                    return null;
                }
                // ForumUtilities.getChatActivityForTopic, with this fragment class
                final TLRPC.TL_forumTopic topic = candidate.topic;
                args.putLong("chat_id", candidate.chat.id);
                if (topic.read_inbox_max_id == 0) {
                    args.putInt("message_id", topic.id);
                }
                args.putInt("unread_count", topic.unread_count);
                args.putBoolean("historyPreloaded", false);
                fragment = new PreviewChat(args, onWantsClose);
                final ArrayList<MessageObject> messageObjects = new ArrayList<>();
                messageObjects.add(new MessageObject(host.getCurrentAccount(), topic.topicStartMessage, false, false));
                fragment.setThreadMessages(messageObjects, candidate.chat, topic.id, topic.read_inbox_max_id, topic.read_outbox_max_id, topic);
            } else {
                if (candidate.user != null) {
                    args.putLong("user_id", candidate.user.id);
                } else if (candidate.chat != null) {
                    args.putLong("chat_id", candidate.chat.id);
                } else {
                    return null;
                }
                fragment = new PreviewChat(args, onWantsClose);
            }
            // the order ActionBarLayout.presentFragment uses for a preview
            if (!fragment.onFragmentCreate()) {
                return null;
            }
            fragment.setInPreviewMode(true);
            fragment.setParentLayout(host.getParentLayout());
            View view = fragment.getFragmentView();
            if (view == null) {
                view = fragment.performCreateView(host.getParentActivity());
            }
            if (view == null) {
                fragment.onFragmentDestroy();
                return null;
            }
            AndroidUtilities.removeFromParent(view);
            fragment.openedInstantly();
            // no open animation will end: let go of the global animation lock it took in onFragmentCreate, or heavy
            // animations everywhere would wait for it
            fragment.onRebuiltBehind();
            return new SwipeToUnreadPreview(candidate, fragment, view);
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
    }

    void destroy() {
        if (destroyed) {
            return;
        }
        destroyed = true;
        fragment.closing = true;
        AndroidUtilities.removeFromParent(view);
        try {
            fragment.onFragmentDestroy();
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    /** The preview's chat: everything that would leave the preview ends the panel instead. */
    private static final class PreviewChat extends ChatActivity {

        private final Runnable onWantsClose;
        boolean closing;

        PreviewChat(Bundle args, Runnable onWantsClose) {
            super(args);
            this.onWantsClose = onWantsClose;
        }

        private void wantsClose() {
            if (!closing && onWantsClose != null) {
                closing = true;
                AndroidUtilities.runOnUIThread(onWantsClose);
            }
        }

        @Override
        protected boolean allowPresentFragment() {
            return false;
        }

        @Override
        protected boolean isOffscreenPreview() {
            return true;
        }

        @Override
        public void onFragmentDestroy() {
            super.onFragmentDestroy();
            // MessagesController keeps one entry per open chat id, not a count: this preview's teardown just removed the
            // entry of any other screen of the same chat. That is the chat opened from this very card (it is created
            // while the preview still lives, and the preview goes when the chat under the panel goes), or the same
            // chat further down the stack. Without the entry that chat gets no mention-count updates and its new
            // messages come without a prebuilt layout. Put it back for them.
            try {
                if (getParentLayout() == null || getParentLayout().getFragmentStack() == null) {
                    return;
                }
                for (BaseFragment other : getParentLayout().getFragmentStack()) {
                    if (other != this && other instanceof ChatActivity && !other.isFinished && !(other instanceof PreviewChat)) {
                        final ChatActivity chat = (ChatActivity) other;
                        if (chat.getDialogId() == getDialogId() && chat.getChatMode() == MODE_DEFAULT && (!chat.isThreadChat() || chat.isTopic)) {
                            getMessagesController().setLastCreatedDialogId(getDialogId(), false, true);
                            return;
                        }
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }

        @Override
        public boolean finishFragment(boolean animated) {
            // the chat was deleted, left or blocked while previewed: never close the chat under the panel
            wantsClose();
            return false;
        }

        @Override
        public void removeSelfFromStack(boolean immediate) {
            wantsClose();
        }

        @Override
        public Dialog showDialog(Dialog dialog, boolean allowInTransition, Dialog.OnDismissListener onDismissListener) {
            return null;
        }

        @Override
        public void setNavigationBarColor(int color) {
        }
    }
}
