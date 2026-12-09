/*
 * Swipe to Unread Chats. Concept and original Telegram-iOS implementation by riveaux (https://t.me/riveaux),
 * https://github.com/riveauxmia/telegram-swipe-to-unread-chats. Ported to Telegram for Android; see README.md.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.SwipeToUnread;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.CubicBezierInterpolator;

import java.util.ArrayList;
import java.util.HashSet;

/**
 * The panel over the chat: a blurred, dimmed picture of the chat, the card with the selected chat's live preview, and
 * the row of avatars at the bottom (upstream's {@code ConceptsTopicSwipePanel}).
 * <ul>
 * <li>Swipe the card sideways: it follows the finger and the next (or previous) chat's card comes in beside it; past a
 * third of its width, or flicked, it moves on to that chat.</li>
 * <li>Drag or tap the row: the card shows the chat under the centre.</li>
 * <li>Tap the card (or the selected avatar): the card grows and the chat opens over it.</li>
 * <li>Tap outside the card and the row, or Back: the panel goes away.</li>
 * </ul>
 * Live previews are built only when nothing moves (the finger is off and no animation runs): the selected chat's first,
 * then its neighbours, at most three kept. Until then the card shows the chat's avatar, name and unread count.
 */
@SuppressLint("ViewConstructor")
final class SwipeToUnreadPanel extends FrameLayout implements SwipeToUnreadRowView.Listener {

    interface Delegate {
        void onPanelOpen(SwipeToUnreadCandidate candidate);

        void onPanelDismiss();

        @Nullable
        SwipeToUnreadPreview buildPreview(SwipeToUnreadCandidate candidate);

        /** A preview was destroyed (see {@link SwipeToUnreadSession.Host#onPreviewDestroyed}). */
        void onPreviewDestroyed();
    }

    private static final int MAX_PREVIEWS = 3;
    private static final float ROW_HEIGHT = 8 + 58 + 8 + 24 + 10;
    private static final CubicBezierInterpolator EASE = new CubicBezierInterpolator(0, 0.4, 0, 1);

    private final Theme.ResourcesProvider resourcesProvider;
    private final Delegate delegate;
    private final ArrayList<SwipeToUnreadCandidate> candidates;
    private final SwipeToUnreadRowView row;
    private CardSlot current;
    private CardSlot spare;
    private SwipeToUnreadListView listView;
    private final ArrayList<SwipeToUnreadPreview> previews = new ArrayList<>();
    private final HashSet<String> failedPreviews = new HashSet<>();
    private final boolean rtl = LocaleController.isRTL;
    private final int bottomInset;

    @Nullable
    private final Bitmap blur;
    private final Paint blurPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect blurDst = new Rect();
    private final Paint dimPaint = new Paint();
    private float appear;

    private boolean interactive;
    /** The pulling finger lifted: from now on every touch is the panel's. */
    private boolean pinned;
    private boolean closing;
    private boolean opening;
    private boolean destroyed;
    private ValueAnimator appearAnimator;

    // the card's drag
    private final int touchSlop;
    private VelocityTracker velocityTracker;
    private float downX, downY;
    private boolean downInCard;
    private boolean cardDragging;
    /** The finger went down on the selected card's live preview (and has not turned into the card's drag). */
    private boolean previewTouch;
    private final int maxFlingVelocity;
    private boolean previewTouchMoved;
    /** That finger stopped the preview's fling: lifting it is no tap. */
    private boolean previewTouchStoppedScroll;
    private boolean previewTouchOnPageDown;
    /** A vertical drag on the selected card's live preview: the panel scrolls the chat's list by it. */
    private boolean previewScrolling;
    private float lastScrollY;
    /** The finger that went down on the card stopped the preview's fling: lifting it is no tap. */
    private boolean downStoppedScroll;
    private float cardOffset;
    private int peekIndex = -1;
    private ValueAnimator flipAnimator;

    SwipeToUnreadPanel(Context context, ArrayList<SwipeToUnreadCandidate> candidates, @Nullable Bitmap blur, int bottomInset, Theme.ResourcesProvider resourcesProvider, Delegate delegate) {
        super(context);
        this.candidates = candidates;
        this.blur = blur;
        this.bottomInset = bottomInset;
        this.resourcesProvider = resourcesProvider;
        this.delegate = delegate;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        maxFlingVelocity = ViewConfiguration.get(context).getScaledMaximumFlingVelocity();
        setWillNotDraw(false);
        setClipChildren(false);
        // the panel takes every touch once it stands; until the finger that pulled it lifts, the list keeps that finger
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);

        current = new CardSlot(context);
        spare = new CardSlot(context);
        spare.setVisibility(INVISIBLE);
        addView(spare);
        addView(current);

        row = new SwipeToUnreadRowView(context, candidates, candidates.size() > 1 ? 1 : 0, resourcesProvider, this);
        addView(row);

        current.bind(row.getSelected());
    }

    // region layout

    private int cardLeft() {
        return AndroidUtilities.dp(12);
    }

    private int cardTop() {
        return AndroidUtilities.statusBarHeight + AndroidUtilities.dp(8);
    }

    private int rowTop(int height) {
        return height - bottomInset - AndroidUtilities.dp(ROW_HEIGHT);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final int height = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(width, height);
        final int cardWidth = Math.max(1, width - cardLeft() * 2);
        final int cardHeight = Math.max(1, rowTop(height) - cardTop() - AndroidUtilities.dp(4));
        final int cardWidthSpec = MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.EXACTLY);
        final int cardHeightSpec = MeasureSpec.makeMeasureSpec(cardHeight, MeasureSpec.EXACTLY);
        current.measure(cardWidthSpec, cardHeightSpec);
        spare.measure(cardWidthSpec, cardHeightSpec);
        row.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(ROW_HEIGHT), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        final int width = r - l;
        final int height = b - t;
        final int left = cardLeft();
        final int top = cardTop();
        current.layout(left, top, left + current.getMeasuredWidth(), top + current.getMeasuredHeight());
        spare.layout(left, top, left + spare.getMeasuredWidth(), top + spare.getMeasuredHeight());
        final int rowTop = rowTop(height);
        row.layout(0, rowTop, width, rowTop + row.getMeasuredHeight());
        applyCardOffset();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int alpha = (int) (255 * Math.max(0, Math.min(1, appear)));
        if (blur != null && !blur.isRecycled()) {
            blurDst.set(0, 0, getWidth(), getHeight());
            blurPaint.setAlpha(alpha);
            canvas.drawBitmap(blur, null, blurDst, blurPaint);
        }
        final boolean dark = Theme.isCurrentThemeDark();
        dimPaint.setColor(blur == null ? (dark ? 0xb0000000 : 0x80000000) : (dark ? 0x66000000 : 0x40000000));
        dimPaint.setAlpha((int) ((dimPaint.getColor() >>> 24) * appear));
        canvas.drawRect(0, 0, getWidth(), getHeight(), dimPaint);
    }

    // endregion

    // region appearing

    /** Shows the panel (the finger that pulled is still down: the panel waits for it to lift, {@link #setPinned}). */
    void animateIn() {
        cancelAppear();
        appear = 0f;
        current.setAlpha(0f);
        current.setScaleX(0.92f);
        current.setScaleY(0.92f);
        current.setTranslationY(AndroidUtilities.dp(40));
        row.setAlpha(0f);
        row.setTranslationY(AndroidUtilities.dp(24));
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(300);
        animator.setInterpolator(EASE);
        animator.addUpdateListener(a -> {
            final float t = (float) a.getAnimatedValue();
            appear = Math.min(1f, t * 1.5f);
            current.setAlpha(t);
            current.setScaleX(0.92f + 0.08f * t);
            current.setScaleY(0.92f + 0.08f * t);
            current.setTranslationY(AndroidUtilities.dp(40) * (1f - t));
            row.setAlpha(t);
            row.setTranslationY(AndroidUtilities.dp(24) * (1f - t));
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (appearAnimator == animation) {
                    appearAnimator = null;
                    schedulePrepare(60);
                }
            }
        });
        appearAnimator = animator;
        animator.start();
    }

    /** The finger that pulled the panel lifted: it stays, and takes touches from now on. */
    void setPinned() {
        pinned = true;
        interactive = true;
        schedulePrepare(60);
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        row.announceForAccessibility(row.getContentDescription());
    }

    /** Hides the panel, then {@code onGone} (previews destroyed, panel removed). */
    void animateOut(Runnable onGone) {
        if (closing) {
            return;
        }
        closing = true;
        interactive = false;
        cancelPrepare();
        cancelAppear();
        cancelFlip();
        final float fromAppear = appear;
        final float fromCard = current.getAlpha();
        final float fromSpare = spare.getAlpha();
        final float fromRow = row.getAlpha();
        final ValueAnimator animator = ValueAnimator.ofFloat(1f, 0f);
        animator.setDuration(220);
        animator.setInterpolator(CubicBezierInterpolator.DEFAULT);
        animator.addUpdateListener(a -> {
            final float t = (float) a.getAnimatedValue();
            appear = fromAppear * t;
            current.setAlpha(fromCard * t);
            spare.setAlpha(fromSpare * t);
            current.setScaleX(0.94f + 0.06f * t);
            current.setScaleY(0.94f + 0.06f * t);
            row.setAlpha(fromRow * t);
            row.setTranslationY(AndroidUtilities.dp(24) * (1f - t));
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                onGone.run();
            }
        });
        appearAnimator = animator;
        animator.start();
    }

    /** The chat opens over the panel: the card grows to the screen and the row and the picture fade. */
    void animateOpen() {
        opening = true;
        interactive = false;
        cancelPrepare();
        cancelFlip();
        cardOffset = 0;
        peekIndex = -1;
        applyCardOffset();
        final float scale = getWidth() / (float) Math.max(1, current.getWidth());
        final float dy = getHeight() / 2f - (current.getTop() + current.getHeight() / 2f);
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(280);
        animator.setInterpolator(EASE);
        animator.addUpdateListener(a -> {
            final float t = (float) a.getAnimatedValue();
            current.setScaleX(1f + (scale - 1f) * t);
            current.setScaleY(1f + (scale - 1f) * t);
            current.setTranslationY(dy * t);
            current.setRadius(AndroidUtilities.dp(16) * (1f - t));
            row.setAlpha(1f - t);
        });
        appearAnimator = animator;
        animator.start();
    }

    /** Opening didn't happen (the chat can't be opened): back to the card. */
    void cancelOpen() {
        opening = false;
        cancelAppear();
        final float fromScale = current.getScaleX();
        final float fromY = current.getTranslationY();
        final ValueAnimator animator = ValueAnimator.ofFloat(1f, 0f);
        animator.setDuration(250);
        animator.setInterpolator(EASE);
        animator.addUpdateListener(a -> {
            final float t = (float) a.getAnimatedValue();
            current.setScaleX(1f + (fromScale - 1f) * t);
            current.setScaleY(1f + (fromScale - 1f) * t);
            current.setTranslationY(fromY * t);
            current.setRadius(AndroidUtilities.dp(16) * (1f - t));
            row.setAlpha(1f - t);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (appearAnimator == animation) {
                    appearAnimator = null;
                    interactive = true;
                }
            }
        });
        appearAnimator = animator;
        animator.start();
    }

    private void cancelAppear() {
        if (appearAnimator != null) {
            final ValueAnimator animator = appearAnimator;
            appearAnimator = null;
            animator.removeAllListeners();
            animator.cancel();
        }
    }

    boolean isDestroyed() {
        return destroyed;
    }

    /** Ends at once: previews destroyed. The panel itself is removed by the caller. */
    void destroy() {
        destroyed = true;
        closing = true;
        interactive = false;
        cancelPrepare();
        cancelAppear();
        cancelFlip();
        current.unbind();
        spare.unbind();
        for (SwipeToUnreadPreview preview : previews) {
            preview.destroy();
        }
        previews.clear();
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
        if (blur != null && !blur.isRecycled()) {
            // onDraw skips a recycled picture; the panel is removed right after this
            blur.recycle();
        }
    }

    // endregion

    // region touches

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (!interactive) {
            // appearing: the pulling finger belongs to the list; later (closing, opening) nothing reaches the chat
            return pinned || closing || opening;
        }
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            previewTouch = false;
            previewTouchMoved = false;
        }
        if (previewTouch && !cardDragging) {
            // a touch on the live preview: the chat's list scrolls under it (and its page-down button works, as in the
            // chat list's long-press preview), but no message is ever pressed: a tap opens the chat instead
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(ev.getX() - downX) > touchSlop || Math.abs(ev.getY() - downY) > touchSlop) {
                        previewTouchMoved = true;
                    }
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    previewTouchMoved = true;
                    break;
                case MotionEvent.ACTION_UP: {
                    final boolean tap = !previewTouchMoved && !previewTouchStoppedScroll && ev.getEventTime() - ev.getDownTime() < ViewConfiguration.getLongPressTimeout();
                    final boolean listDragging = previewTouchMoved && current.preview != null && current.preview.isScrolling();
                    recycleVelocityTracker();
                    if (listDragging || previewTouchOnPageDown && tap) {
                        // a scroll: the list has taken the finger and gets the lift for its fling (no message saw it);
                        // or a tap on the page-down button. previewTouch still set: the card lets the lift through.
                        final boolean r = super.dispatchTouchEvent(ev);
                        previewTouch = false;
                        schedulePrepare(150);
                        return r;
                    }
                    final MotionEvent cancel = MotionEvent.obtain(ev);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    previewTouch = false;
                    if (tap) {
                        openSelected();
                    }
                    schedulePrepare(150);
                    return true;
                }
                case MotionEvent.ACTION_CANCEL: {
                    recycleVelocityTracker();
                    final boolean r = super.dispatchTouchEvent(ev);
                    previewTouch = false;
                    schedulePrepare(150);
                    return r;
                }
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                final boolean inRow = ev.getY() >= row.getTop();
                final boolean inCard = isInCard(ev.getX(), ev.getY());
                if (inRow || inCard && current.isList()) {
                    return false;
                }
                if (inCard && current.preview != null && flipAnimator == null
                        && !current.preview.isPageDownButtonAt(this, ev.getX(), ev.getY())) {
                    // the panel takes the finger and scrolls the preview's list itself (onTouchEvent): a finger handed
                    // to the preview's own views never scrolled it on a device, and no message ever sees a press
                    return true;
                }
                if (inCard && current.preview != null && flipAnimator == null) {
                    // on the page-down button: it gets the finger (a tap jumps down) until the finger moves
                    downX = ev.getX();
                    downY = ev.getY();
                    downInCard = true;
                    cardDragging = false;
                    previewTouch = true;
                    previewTouchStoppedScroll = current.preview.isScrolling();
                    previewTouchOnPageDown = current.preview.isPageDownButtonAt(this, ev.getX(), ev.getY());
                    if (velocityTracker == null) {
                        velocityTracker = VelocityTracker.obtain();
                    }
                    velocityTracker.clear();
                    velocityTracker.addMovement(ev);
                    cancelPrepare();
                    return false;
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!previewTouch || cardDragging) {
                    return false;
                }
                if (velocityTracker != null) {
                    velocityTracker.addMovement(ev);
                }
                final float dx = ev.getX() - downX;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(ev.getY() - downY)) {
                    // sideways: the card's drag, as on a static card (the list sees a cancel)
                    cardDragging = true;
                    previewTouch = false;
                    downX = ev.getX();
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                final float dy = ev.getY() - downY;
                if (Math.abs(dy) > touchSlop && Math.abs(dy) >= Math.abs(dx)) {
                    // the finger left the page-down button upwards or downwards: the panel scrolls the list
                    previewTouch = false;
                    downInCard = true;
                    previewScrolling = true;
                    lastScrollY = ev.getY();
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                return false;
            }
        }
        return false;
    }

    private boolean isInCard(float x, float y) {
        return x >= current.getLeft() && x <= current.getRight() && y >= current.getTop() && y <= current.getBottom();
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!interactive) {
            return true;
        }
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain();
        }
        velocityTracker.addMovement(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                downInCard = isInCard(downX, downY) && !current.isList();
                cardDragging = false;
                previewScrolling = false;
                lastScrollY = downY;
                // a finger on a flinging preview only stops it
                downStoppedScroll = downInCard && current.preview != null && current.preview.stopScroll();
                if (downInCard && current.preview != null) {
                    cancelPrepare();
                }
                if (downInCard && flipAnimator != null) {
                    // catch the card mid-flip
                    cancelFlip();
                    cardDragging = true;
                    downX = event.getX() - cardOffset;
                }
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (!downInCard) {
                    return true;
                }
                final float dx = event.getX() - downX;
                final float dy = event.getY() - downY;
                if (!cardDragging && !previewScrolling && Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                    cardDragging = true;
                    downX = event.getX();
                    getParent().requestDisallowInterceptTouchEvent(true);
                } else if (!cardDragging && !previewScrolling && current.preview != null && Math.abs(dy) > touchSlop && Math.abs(dy) >= Math.abs(dx)) {
                    // up and down on a live preview: read the chat, as in the chat list's long-press preview
                    previewScrolling = true;
                    lastScrollY = event.getY();
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (cardDragging) {
                    dragCard(event.getX() - downX);
                } else if (previewScrolling) {
                    if (current.preview != null) {
                        current.preview.scrollBy((int) (lastScrollY - event.getY()));
                    }
                    lastScrollY = event.getY();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                final boolean up = event.getActionMasked() == MotionEvent.ACTION_UP;
                final boolean moved = Math.abs(event.getX() - downX) > touchSlop || Math.abs(event.getY() - downY) > touchSlop;
                if (cardDragging) {
                    velocityTracker.computeCurrentVelocity(1000);
                    settleCard(up ? velocityTracker.getXVelocity() : 0);
                } else if (previewScrolling) {
                    if (up && current.preview != null) {
                        velocityTracker.computeCurrentVelocity(1000, maxFlingVelocity);
                        current.preview.fling(velocityTracker.getYVelocity());
                    }
                } else if (up && !moved) {
                    if (downInCard && !downStoppedScroll) {
                        openSelected();
                    } else if (!isInCard(downX, downY)) {
                        delegate.onPanelDismiss();
                    }
                }
                cardDragging = false;
                previewScrolling = false;
                downStoppedScroll = false;
                velocityTracker.recycle();
                velocityTracker = null;
                schedulePrepare(150);
                return true;
            }
        }
        return true;
    }

    private void openSelected() {
        final SwipeToUnreadCandidate candidate = current.candidate;
        if (candidate != null) {
            delegate.onPanelOpen(candidate);
        }
    }

    // endregion

    // region the card's drag

    /** The item a drag in this direction brings in, or -1: no flip onto "All unread" (the row reaches it). */
    private int neighbourFor(float dx) {
        if (dx == 0) {
            return -1;
        }
        final int step = ((dx < 0) != rtl) ? 1 : -1;
        final int index = row.getSelected() + step;
        final int first = row.hasList() ? 1 : 0;
        if (index < first || index >= row.getCount()) {
            return -1;
        }
        return index;
    }

    private void dragCard(float dx) {
        final int neighbour = neighbourFor(dx);
        if (neighbour < 0) {
            // nothing that way: a rubber band
            cardOffset = dx * 0.25f;
            if (peekIndex >= 0) {
                peekIndex = -1;
                spare.unbind();
            }
        } else {
            cardOffset = dx;
            if (peekIndex != neighbour) {
                peekIndex = neighbour;
                spare.bind(neighbour);
            }
        }
        applyCardOffset();
    }

    private void applyCardOffset() {
        if (opening) {
            return;
        }
        final float width = Math.max(1, current.getWidth());
        final float progress = Math.min(1f, Math.abs(cardOffset) / width);
        current.setTranslationX(cardOffset);
        current.setScaleX(1f - 0.06f * progress);
        current.setScaleY(1f - 0.06f * progress);
        if (peekIndex >= 0 && cardOffset != 0) {
            spare.setVisibility(VISIBLE);
            spare.setAlpha(1f);
            spare.setTranslationY(0);
            spare.setTranslationX(cardOffset - Math.signum(cardOffset) * (width + AndroidUtilities.dp(12)));
            spare.setScaleX(0.94f + 0.06f * progress);
            spare.setScaleY(0.94f + 0.06f * progress);
        } else {
            spare.setVisibility(INVISIBLE);
        }
    }

    private void settleCard(float velocityX) {
        final float width = Math.max(1, current.getWidth());
        final boolean flick = Math.abs(velocityX) > AndroidUtilities.dp(800) && Math.signum(velocityX) == Math.signum(cardOffset);
        final boolean commit = peekIndex >= 0 && (Math.abs(cardOffset) > width / 3f || flick);
        final float target = commit ? Math.signum(cardOffset) * (width + AndroidUtilities.dp(12)) : 0;
        final int toIndex = peekIndex;
        cancelFlip();
        final ValueAnimator animator = ValueAnimator.ofFloat(cardOffset, target);
        // upstream: 300 ms for a flick, 450 ms otherwise, on the panel's easing curve
        animator.setDuration(flick ? 300 : 400);
        animator.setInterpolator(EASE);
        animator.addUpdateListener(a -> {
            cardOffset = (float) a.getAnimatedValue();
            applyCardOffset();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (flipAnimator != animation) {
                    return;
                }
                flipAnimator = null;
                if (commit) {
                    final CardSlot old = current;
                    current = spare;
                    spare = old;
                    current.bringToFront();
                    row.bringToFront();
                    cardOffset = 0;
                    peekIndex = -1;
                    spare.unbind();
                    applyCardOffset();
                    row.select(toIndex, true);
                } else {
                    cardOffset = 0;
                    peekIndex = -1;
                    spare.unbind();
                    applyCardOffset();
                }
                schedulePrepare(150);
            }
        });
        if (commit) {
            try {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
            } catch (Exception ignore) {
            }
        }
        flipAnimator = animator;
        animator.start();
    }

    private void cancelFlip() {
        if (flipAnimator != null) {
            final ValueAnimator animator = flipAnimator;
            flipAnimator = null;
            animator.removeAllListeners();
            animator.cancel();
        }
    }

    // endregion

    // region the row

    @Override
    public void onRowSelected(int index, boolean fromUser) {
        if (current.index == index || closing || opening) {
            return;
        }
        cancelFlip();
        cardOffset = 0;
        peekIndex = -1;
        spare.unbind();
        current.bind(index);
        applyCardOffset();
        // a quick fade on the swap (upstream: 0.2 s)
        current.setAlpha(0.55f);
        current.animate().alpha(1f).setDuration(160).start();
        schedulePrepare(150);
    }

    @Override
    public void onRowOpen(int index) {
        if (!interactive) {
            return;
        }
        if (current.index != index) {
            onRowSelected(index, true);
        }
        final SwipeToUnreadCandidate candidate = row.candidateAt(index);
        if (candidate != null) {
            delegate.onPanelOpen(candidate);
        }
    }

    @Override
    public void onRowTouch(boolean down) {
        if (!down) {
            schedulePrepare(150);
        }
    }

    /** "All unread": a row of the list was tapped. */
    private void openFromList(SwipeToUnreadCandidate candidate) {
        if (interactive) {
            delegate.onPanelOpen(candidate);
        }
    }

    // endregion

    // region live previews

    private final Runnable prepareRunnable = this::prepareStep;

    private void schedulePrepare(long delay) {
        if (closing || opening) {
            return;
        }
        AndroidUtilities.cancelRunOnUIThread(prepareRunnable);
        AndroidUtilities.runOnUIThread(prepareRunnable, delay);
    }

    private void cancelPrepare() {
        AndroidUtilities.cancelRunOnUIThread(prepareRunnable);
    }

    private boolean isBusy() {
        return appearAnimator != null || flipAnimator != null || cardDragging || previewTouch || previewScrolling || row.isTracking() || current.getAlpha() < 1f
            || current.preview != null && current.preview.isScrolling();
    }

    /** One preview per step, when nothing moves: the selected chat's, then the next and the previous chat's. */
    private void prepareStep() {
        if (closing || opening || getParent() == null) {
            return;
        }
        if (!pinned) {
            // the pulling finger still holds the chat: building a chat screen now (50-150 ms) would stall the rubber
            // band, and the pull may still be taken back. setPinned starts the builds.
            return;
        }
        if (isBusy()) {
            schedulePrepare(150);
            return;
        }
        final int selected = row.getSelected();
        final int[] order = {selected, selected + 1, selected - 1};
        for (int index : order) {
            final SwipeToUnreadCandidate candidate = row.candidateAt(index);
            if (candidate == null || !candidate.hasLivePreview() || findPreview(candidate) != null || failedPreviews.contains(key(candidate))) {
                continue;
            }
            final SwipeToUnreadPreview preview = delegate.buildPreview(candidate);
            if (preview == null) {
                failedPreviews.add(key(candidate));
            } else {
                previews.add(preview);
                trimPreviews();
                if (current.index == index) {
                    current.attachPreview(preview, true);
                }
            }
            // one per step: building one takes a frame or more
            schedulePrepare(250);
            return;
        }
    }

    private static String key(SwipeToUnreadCandidate candidate) {
        return candidate.dialogId + "_" + candidate.topicId();
    }

    @Nullable
    private SwipeToUnreadPreview findPreview(SwipeToUnreadCandidate candidate) {
        for (SwipeToUnreadPreview preview : previews) {
            if (preview.candidate.same(candidate)) {
                return preview;
            }
        }
        return null;
    }

    private void trimPreviews() {
        while (previews.size() > MAX_PREVIEWS) {
            SwipeToUnreadPreview farthest = null;
            int farthestDistance = -1;
            for (SwipeToUnreadPreview preview : previews) {
                if (preview == current.preview || preview == spare.preview) {
                    continue;
                }
                final int index = row.indexOf(preview.candidate);
                final int distance = index < 0 ? Integer.MAX_VALUE : Math.abs(index - row.getSelected());
                if (distance > farthestDistance) {
                    farthestDistance = distance;
                    farthest = preview;
                }
            }
            if (farthest == null) {
                return;
            }
            previews.remove(farthest);
            farthest.destroy();
            delegate.onPreviewDestroyed();
        }
    }

    // endregion

    /** One card: a live preview, the static card, or the list of all unread chats. */
    private final class CardSlot extends FrameLayout {

        private final SwipeToUnreadCardView card;
        int index = -1;
        @Nullable
        SwipeToUnreadCandidate candidate;
        @Nullable
        SwipeToUnreadPreview preview;
        private float radius = AndroidUtilities.dp(16);

        CardSlot(Context context) {
            super(context);
            setClipToOutline(true);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            setElevation(AndroidUtilities.dp(6));
            card = new SwipeToUnreadCardView(context, resourcesProvider);
            addView(card, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }

        void setRadius(float radius) {
            this.radius = radius;
            invalidateOutline();
        }

        boolean isList() {
            return listView != null && listView.getParent() == this;
        }

        void bind(int index) {
            this.index = index;
            detachPreview();
            candidate = row.candidateAt(index);
            if (candidate == null) {
                if (listView == null) {
                    listView = new SwipeToUnreadListView(getContext(), candidates, resourcesProvider, SwipeToUnreadPanel.this::openFromList);
                }
                AndroidUtilities.removeFromParent(listView);
                addView(listView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
                card.setVisibility(INVISIBLE);
                setContentDescription(LocaleController.getString(R.string.SwipeToUnreadAll));
                return;
            }
            if (isList()) {
                removeView(listView);
            }
            card.bind(candidate);
            card.setVisibility(VISIBLE);
            card.setAlpha(1f);
            setContentDescription(LocaleController.formatString(R.string.SwipeToUnreadOpen, candidate.title));
            final SwipeToUnreadPreview cached = findPreview(candidate);
            if (cached != null) {
                attachPreview(cached, false);
            }
        }

        void attachPreview(SwipeToUnreadPreview preview, boolean animated) {
            if (this.preview == preview) {
                return;
            }
            detachPreview();
            // the other card may hold it (a flip in progress): it moves here
            if (spare != this && spare.preview == preview) {
                spare.detachPreview();
            } else if (current != this && current.preview == preview) {
                current.detachPreview();
            }
            this.preview = preview;
            final View view = preview.getView();
            AndroidUtilities.removeFromParent(view);
            view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            if (animated) {
                view.setAlpha(0f);
                view.animate().alpha(1f).setDuration(180).withEndAction(() -> {
                    if (this.preview == preview) {
                        card.setVisibility(INVISIBLE);
                    }
                }).start();
            } else {
                view.setAlpha(1f);
                card.setVisibility(INVISIBLE);
            }
        }

        private void detachPreview() {
            if (preview != null) {
                final View view = preview.getView();
                view.animate().cancel();
                if (view.getParent() == this) {
                    removeView(view);
                }
                preview = null;
            }
            card.setVisibility(VISIBLE);
        }

        void unbind() {
            detachPreview();
            if (isList()) {
                removeView(listView);
            }
            index = -1;
            candidate = null;
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            // the list and a live preview get touches (the panel keeps a preview's taps); the static card does not
            return !isList() && (preview == null || !previewTouch && !cardDragging);
        }
    }
}
