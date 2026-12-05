/*
 * Swipe to Unread Chats. Concept and original Telegram-iOS implementation by riveaux (https://t.me/riveaux),
 * https://github.com/riveauxmia/telegram-swipe-to-unread-chats. Ported to Telegram for Android; see README.md.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.SwipeToUnread;

import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;

/**
 * One chat's Swipe to Unread Chats (upstream's {@code ConceptsTopicSwipeSession}): the chats to offer, and the panel
 * through its states.
 * <ul>
 * <li>{@link #STATE_IDLE}: the stock pull. {@link #offersPull} says whether this chat may be pulled at all (any chat
 * with an unread chat to offer; channels and topics always could) and the capsule shows {@link #first()}.</li>
 * <li>{@link #STATE_TRACKING}: the pull reached the stock threshold (the capsule's haptic): the panel is up while the
 * finger still holds. Pulled back under 85 % of the threshold, it goes away (upstream's margin against jitter).</li>
 * <li>{@link #STATE_PINNED}: the finger lifted: the panel stays and takes touches.</li>
 * <li>{@link #STATE_OPENING}: a chat is opening over it; the chat under it is replaced as the stock pull does.</li>
 * </ul>
 * The chat ({@code ChatActivity}) feeds the pull in and lets the panel take the release instead of the stock
 * "open the next channel".
 */
public final class SwipeToUnreadSession implements SwipeToUnreadPanel.Delegate {

    public static final int STATE_IDLE = 0;
    public static final int STATE_TRACKING = 1;
    public static final int STATE_PINNED = 2;
    public static final int STATE_OPENING = 3;

    /** Under this share of the threshold, a panel that is up while the finger holds goes away. */
    private static final float CANCEL_PROGRESS = 0.85f;
    /** The chat list changes all the time; the row is read again at most this often while pulling. */
    private static final long CANDIDATES_TTL_MS = 1000;

    public interface Host {
        BaseFragment getFragment();

        /** Where the panel goes: over everything of the chat, header and input included. */
        ViewGroup getPanelContainer();

        long getCurrentDialogId();

        long getCurrentTopicId();

        int getFolderId();

        int getFilterId();

        /** The chat the stock pull would offer, kept first in the row (0: none). */
        long getPreferredDialogId();

        /** The navigation bar (or other bottom inset) under the panel. */
        int getBottomInset();

        Theme.ResourcesProvider getResourcesProvider();

        /** The chat is resumed (on screen, not under another screen, the app in the foreground). */
        boolean isResumed();

        /** Opens the chat in place of this one; false if it can't be opened (an alert may be shown). */
        boolean openCandidate(SwipeToUnreadCandidate candidate);

        /** A live preview was destroyed: the chat restores what the preview's teardown may have touched. */
        void onPreviewDestroyed();
    }

    private final Host host;
    private final int account;
    private int state = STATE_IDLE;
    private ArrayList<SwipeToUnreadCandidate> candidates = new ArrayList<>();
    private long candidatesTime;
    @Nullable
    private SwipeToUnreadPanel panel;
    /** A panel still fading out after a dismiss (it is ended at once if a new one comes up meanwhile). */
    @Nullable
    private SwipeToUnreadPanel closingPanel;
    private boolean destroyed;

    public SwipeToUnreadSession(int account, Host host) {
        this.account = account;
        this.host = host;
    }

    public int getState() {
        return state;
    }

    /** The panel is on screen (Back, the swipe back and the chat's own gestures are its now). */
    public boolean isShowing() {
        return state != STATE_IDLE;
    }

    /**
     * Whether a pull starting now opens the panel at the threshold. Read once, when the pull starts; refreshes the
     * chats to offer.
     */
    public boolean offersPull() {
        if (destroyed || !SwipeToUnread.isEnabled(account)) {
            return false;
        }
        if (state == STATE_IDLE) {
            refreshCandidates(false);
        }
        return !candidates.isEmpty();
    }

    /** The chat the pull's capsule shows: the row's first. */
    @Nullable
    public SwipeToUnreadCandidate first() {
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private void refreshCandidates(boolean force) {
        final long now = SystemClock.elapsedRealtime();
        if (!force && now - candidatesTime < CANDIDATES_TTL_MS) {
            return;
        }
        candidatesTime = now;
        candidates = SwipeToUnreadSource.load(account, host.getCurrentDialogId(), host.getCurrentTopicId(), host.getFolderId(), host.getFilterId(), host.getPreferredDialogId());
    }

    /** Every change of the pull; {@code progress} is the stock one (1 at the threshold), {@code dragging}: a finger holds. */
    public void onPull(float progress, boolean dragging) {
        if (destroyed) {
            return;
        }
        if (state == STATE_IDLE) {
            // not while paused: the panel would come up over another screen (or after onHostPause took it down)
            if (dragging && progress >= 1f && !candidates.isEmpty() && host.isResumed() && SwipeToUnread.isEnabled(account)) {
                beginTracking();
            }
        } else if (state == STATE_TRACKING) {
            if (progress < CANCEL_PROGRESS) {
                dismiss(true);
            }
        }
    }

    /**
     * The pulling finger lifted ({@code up}) or the gesture was cancelled. True: the panel took it, and the stock
     * "open the next channel" must not run (the chat only springs back).
     */
    public boolean consumeRelease(boolean up) {
        switch (state) {
            case STATE_TRACKING:
                if (up && panel != null) {
                    state = STATE_PINNED;
                    panel.setPinned();
                } else {
                    dismiss(true);
                }
                return true;
            case STATE_PINNED:
            case STATE_OPENING:
                return true;
            default:
                return false;
        }
    }

    private void beginTracking() {
        final ViewGroup container = host.getPanelContainer();
        if (container == null || host.getFragment().getParentActivity() == null || container.getWidth() <= 0) {
            return;
        }
        // pulled back under the margin and over the threshold again: the old panel (and its previews) ends now, so it is
        // neither drawn into the new picture nor kept alongside the new panel
        finishClosingPanel();
        // the picture under the panel: the chat as it is now, blurred (DialogsActivity's preview does the same)
        Bitmap blur = null;
        try {
            blur = AndroidUtilities.makeBlurBitmap(container, 8f, 9);
        } catch (Throwable e) {
            FileLog.e(e);
        }
        final SwipeToUnreadPanel panel = new SwipeToUnreadPanel(container.getContext(), candidates, blur, host.getBottomInset(), host.getResourcesProvider(), this);
        // centred vertically: the chat's layout puts any child with the default (top) gravity under its header
        container.addView(panel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT | Gravity.CENTER_VERTICAL));
        this.panel = panel;
        state = STATE_TRACKING;
        panel.animateIn();
    }

    /** Back: the panel goes away. True if it was up. */
    public boolean onBackPressed() {
        if (state == STATE_PINNED || state == STATE_TRACKING) {
            dismiss(true);
            return true;
        }
        return state == STATE_OPENING;
    }

    /** The chat's size or orientation changed: the panel's picture, insets and previews are stale, so it goes. */
    public void onHostConfigurationChanged() {
        if (state == STATE_TRACKING || state == STATE_PINNED) {
            dismiss(false);
        }
    }

    /** The chat was paused (another screen, the app in the background): the panel goes, unless it is opening a chat. */
    public void onHostPause() {
        if (state == STATE_TRACKING || state == STATE_PINNED) {
            dismiss(false);
        }
    }

    public void dismiss(boolean animated) {
        final SwipeToUnreadPanel panel = this.panel;
        this.panel = null;
        state = STATE_IDLE;
        // the next pull reads the chats again (one may have been read meanwhile)
        candidatesTime = 0;
        if (panel == null) {
            return;
        }
        if (animated && panel.getParent() != null) {
            finishClosingPanel();
            closingPanel = panel;
            panel.animateOut(() -> removePanel(panel));
        } else {
            removePanel(panel);
        }
    }

    private void finishClosingPanel() {
        final SwipeToUnreadPanel closing = closingPanel;
        closingPanel = null;
        if (closing != null) {
            removePanel(closing);
        }
    }

    private void removePanel(SwipeToUnreadPanel panel) {
        if (closingPanel == panel) {
            closingPanel = null;
        }
        if (panel.isDestroyed()) {
            return;
        }
        panel.destroy();
        AndroidUtilities.removeFromParent(panel);
        host.onPreviewDestroyed();
    }

    /** The chat is destroyed. */
    public void destroy() {
        destroyed = true;
        dismiss(false);
        // a panel still fading out goes with the chat, previews included, not 220 ms after it
        finishClosingPanel();
    }

    // region SwipeToUnreadPanel.Delegate

    @Override
    public void onPanelOpen(SwipeToUnreadCandidate candidate) {
        if (state != STATE_PINNED || panel == null) {
            return;
        }
        state = STATE_OPENING;
        panel.animateOpen();
        boolean opened = false;
        try {
            opened = host.openCandidate(candidate);
        } catch (Exception e) {
            FileLog.e(e);
        }
        if (!opened && panel != null && state == STATE_OPENING) {
            state = STATE_PINNED;
            panel.cancelOpen();
        }
    }

    @Override
    public void onPanelDismiss() {
        if (state == STATE_PINNED) {
            dismiss(true);
        }
    }

    /**
     * A new gesture began on the chat (its first finger down). A panel still waiting for the pulling finger to lift
     * missed that lift (the pull was reset under it): left up, it would stand over the chat without taking touches.
     */
    public void onNewGesture() {
        if (state == STATE_TRACKING) {
            dismiss(true);
        }
    }

    @Nullable
    @Override
    public SwipeToUnreadPreview buildPreview(SwipeToUnreadCandidate candidate) {
        if (destroyed || panel == null) {
            return null;
        }
        // a preview asking to close (its chat was deleted, left or blocked) ends the panel
        return SwipeToUnreadPreview.create(host.getFragment(), candidate, () -> {
            if (state == STATE_PINNED || state == STATE_TRACKING) {
                dismiss(true);
            }
        });
    }

    @Override
    public void onPreviewDestroyed() {
        host.onPreviewDestroyed();
    }

    // endregion
}
