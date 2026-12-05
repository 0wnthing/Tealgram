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
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.Forum.ForumUtilities;

import java.util.ArrayList;

/**
 * The row of avatars at the bottom of the panel: "All unread" first (when there is more than one chat), then the chats.
 * The selected avatar is the largest; drag the row to go through the chats (the avatar passing the centre becomes the
 * preview), flick it, or tap an avatar. Tapping the selected avatar opens its chat. Geometry: {@link SwipeToUnreadRowMath}.
 * In right-to-left languages the row runs from right to left.
 */
@SuppressLint("ViewConstructor")
final class SwipeToUnreadRowView extends View {

    interface Listener {
        /** The selected item changed (the finger dragged it, a tap, or {@link #select}). */
        void onRowSelected(int index, boolean fromUser);

        /** The selected item was tapped. */
        void onRowOpen(int index);

        /** A finger is on the row (no card preparation meanwhile). */
        void onRowTouch(boolean down);
    }

    private final Theme.ResourcesProvider resourcesProvider;
    private final ArrayList<SwipeToUnreadCandidate> candidates;
    private final boolean hasList;
    private final ImageReceiver[] images;
    private final Listener listener;
    private final boolean rtl = LocaleController.isRTL;
    private final Drawable listIcon;

    private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint badgeText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint namePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint namePill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    // nothing is allocated per frame while the row moves: badge texts are made once, the list icon's filter and the
    // ellipsized name only when their input changes
    private final String[] badgeTexts;
    private final String listBadgeText;
    private PorterDuffColorFilter listIconFilter;
    private int listIconColor;
    private int nameCacheIndex = -1;
    private float nameCacheWidth = -1;
    private CharSequence nameCacheText;
    private float nameCacheTextWidth;

    private float position;
    private int selected;
    private ValueAnimator settle;
    private float nameAlpha = 1f;

    private final int touchSlop;
    private VelocityTracker velocityTracker;
    private float downX, downY;
    private float dragStart;
    private boolean dragging;
    private boolean tracking;

    SwipeToUnreadRowView(Context context, ArrayList<SwipeToUnreadCandidate> candidates, int initialIndex, Theme.ResourcesProvider resourcesProvider, Listener listener) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        this.candidates = candidates;
        this.hasList = candidates.size() > 1;
        this.listener = listener;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        images = new ImageReceiver[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            final SwipeToUnreadCandidate c = candidates.get(i);
            final ImageReceiver image = new ImageReceiver(this);
            if (c.topic != null) {
                ForumUtilities.setTopicIcon(context, image, c.topic, false, true, resourcesProvider);
            } else if (c.avatarObject() != null) {
                final AvatarDrawable avatarDrawable = new AvatarDrawable();
                avatarDrawable.setInfo(c.avatarObject());
                image.setForUserOrChat(c.avatarObject(), avatarDrawable);
            }
            images[i] = image;
        }
        badgeTexts = new String[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            final int count = candidates.get(i).unreadCount;
            badgeTexts[i] = count > 0 ? (count > 999 ? "999+" : String.valueOf(count)) : "";
        }
        listBadgeText = String.valueOf(candidates.size());

        final Drawable icon = ContextCompat.getDrawable(context, R.drawable.msg_list);
        listIcon = icon == null ? null : icon.mutate();

        badgeText.setTypeface(AndroidUtilities.bold());
        badgeStroke.setStyle(Paint.Style.STROKE);
        namePaint.setTypeface(AndroidUtilities.bold());
        namePaint.setTextSize(AndroidUtilities.dp(14));

        selected = Math.max(0, Math.min(getCount() - 1, initialIndex));
        position = selected;
        setFocusable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        updateContentDescription();
    }

    int getCount() {
        return candidates.size() + (hasList ? 1 : 0);
    }

    boolean hasList() {
        return hasList;
    }

    int getSelected() {
        return selected;
    }

    boolean isTracking() {
        return tracking || settle != null;
    }

    /** The candidate of item {@code index}, or null for "All unread". */
    SwipeToUnreadCandidate candidateAt(int index) {
        final int i = index - (hasList ? 1 : 0);
        return i >= 0 && i < candidates.size() ? candidates.get(i) : null;
    }

    int indexOf(SwipeToUnreadCandidate candidate) {
        for (int i = 0; i < candidates.size(); i++) {
            if (candidates.get(i).same(candidate)) {
                return i + (hasList ? 1 : 0);
            }
        }
        return -1;
    }

    /** Moves the selection (e.g. after the card was swiped); the row slides to it. */
    void select(int index, boolean animated) {
        index = Math.max(0, Math.min(getCount() - 1, index));
        if (index != selected) {
            selected = index;
            updateContentDescription();
            listener.onRowSelected(index, false);
        }
        animateTo(index, animated);
    }

    void setNameAlpha(float alpha) {
        nameAlpha = alpha;
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        for (ImageReceiver image : images) {
            image.onAttachedToWindow();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        for (ImageReceiver image : images) {
            image.onDetachedFromWindow();
        }
        cancelSettle();
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    // region drawing

    private float avatarCenterY() {
        return AndroidUtilities.dp(8 + SwipeToUnreadRowMath.SIZES[0] / 2f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final float cx = getWidth() / 2f;
        final float cy = avatarCenterY();
        final boolean dark = Theme.isCurrentThemeDark();
        final int count = getCount();
        // farthest first, so the selected avatar is on top
        for (int pass = 4; pass >= 0; pass--) {
            for (int i = 0; i < count; i++) {
                final float d = i - position;
                final int ring = Math.min(4, Math.round(Math.abs(d)));
                if (ring != pass) {
                    continue;
                }
                final float alpha = SwipeToUnreadRowMath.alpha(d);
                if (alpha <= 0.01f) {
                    continue;
                }
                final float size = AndroidUtilities.dp(SwipeToUnreadRowMath.size(d));
                final float x = cx + (rtl ? -1 : 1) * AndroidUtilities.dp(SwipeToUnreadRowMath.offset(d));
                if (x + size / 2f < 0 || x - size / 2f > getWidth()) {
                    continue;
                }
                drawItem(canvas, i, x, cy, size, alpha, dark);
            }
        }
        drawName(canvas, cx, cy + AndroidUtilities.dp(SwipeToUnreadRowMath.SIZES[0] / 2f + 8));
    }

    private void drawItem(Canvas canvas, int index, float x, float y, float size, float alpha, boolean dark) {
        final float scale = size / AndroidUtilities.dp(SwipeToUnreadRowMath.SIZES[0]);
        // a plate under each avatar, so a transparent topic icon or a dark avatar reads on any background
        circlePaint.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));
        circlePaint.setAlpha((int) (255 * alpha * (dark ? 0.55f : 0.85f)));
        canvas.drawCircle(x, y, size / 2f, circlePaint);
        final SwipeToUnreadCandidate candidate = candidateAt(index);
        if (candidate == null) {
            if (listIcon != null) {
                final int iconSize = (int) (AndroidUtilities.dp(26) * scale);
                final int iconColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
                if (listIconFilter == null || listIconColor != iconColor) {
                    listIconColor = iconColor;
                    listIconFilter = new PorterDuffColorFilter(iconColor, PorterDuff.Mode.SRC_IN);
                    listIcon.setColorFilter(listIconFilter);
                }
                listIcon.setAlpha((int) (255 * alpha));
                listIcon.setBounds((int) (x - iconSize / 2f), (int) (y - iconSize / 2f), (int) (x + iconSize / 2f), (int) (y + iconSize / 2f));
                listIcon.draw(canvas);
            }
            drawBadge(canvas, x, y, size, alpha, listBadgeText, false);
            return;
        }
        final ImageReceiver image = images[index - (hasList ? 1 : 0)];
        final float inset = candidate.topic != null ? size * 0.2f : AndroidUtilities.dp(3) * scale;
        final float imageSize = size - inset * 2;
        image.setImageCoords(x - imageSize / 2f, y - imageSize / 2f, imageSize, imageSize);
        image.setRoundRadius((int) (imageSize / 2f));
        image.setAlpha(alpha);
        image.draw(canvas);
        image.setAlpha(1f);
        drawBadge(canvas, x, y, size, alpha, badgeTexts[index - (hasList ? 1 : 0)], candidate.muted);
    }

    private void drawBadge(Canvas canvas, float x, float y, float size, float alpha, String text, boolean muted) {
        final float scale = size / AndroidUtilities.dp(SwipeToUnreadRowMath.SIZES[0]);
        if (scale < 0.5f) {
            return;
        }
        badgeText.setTextSize(AndroidUtilities.dp(12) * scale);
        final float h = text.isEmpty() ? AndroidUtilities.dp(12) * scale : AndroidUtilities.dp(20) * scale;
        final float textWidth = text.isEmpty() ? 0 : badgeText.measureText(text);
        final float w = text.isEmpty() ? h : Math.max(h, textWidth + AndroidUtilities.dp(10) * scale);
        // on the top corner, the reading direction's end
        final float bx = x + (rtl ? -1 : 1) * (size * 0.36f);
        final float by = y - size * 0.36f;
        rect.set(bx - w / 2f, by - h / 2f, bx + w / 2f, by + h / 2f);
        badgeStroke.setStrokeWidth(AndroidUtilities.dp(2) * scale);
        badgeStroke.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));
        badgeStroke.setAlpha((int) (255 * alpha));
        canvas.drawRoundRect(rect, h / 2f, h / 2f, badgeStroke);
        badgePaint.setColor(Theme.getColor(muted ? Theme.key_chats_unreadCounterMuted : Theme.key_chats_unreadCounter, resourcesProvider));
        badgePaint.setAlpha((int) (255 * alpha));
        canvas.drawRoundRect(rect, h / 2f, h / 2f, badgePaint);
        if (!text.isEmpty()) {
            badgeText.setColor(Theme.getColor(Theme.key_chats_unreadCounterText, resourcesProvider));
            badgeText.setAlpha((int) (255 * alpha));
            canvas.drawText(text, rect.centerX() - textWidth / 2f, rect.centerY() - (badgeText.descent() + badgeText.ascent()) / 2f, badgeText);
        }
    }

    private void drawName(Canvas canvas, float cx, float top) {
        if (nameAlpha <= 0f) {
            return;
        }
        final int index = Math.max(0, Math.min(getCount() - 1, Math.round(position)));
        final SwipeToUnreadCandidate candidate = candidateAt(index);
        final String name = candidate == null ? LocaleController.getString(R.string.SwipeToUnreadAll) : candidate.shortTitle;
        final float maxWidth = getWidth() - AndroidUtilities.dp(64);
        if (nameCacheIndex != index || nameCacheWidth != maxWidth || nameCacheText == null) {
            nameCacheIndex = index;
            nameCacheWidth = maxWidth;
            nameCacheText = TextUtils.ellipsize(name, namePaint, Math.max(0, maxWidth), TextUtils.TruncateAt.END);
            nameCacheTextWidth = namePaint.measureText(nameCacheText, 0, nameCacheText.length());
        }
        final CharSequence text = nameCacheText;
        final float width = nameCacheTextWidth;
        final float h = AndroidUtilities.dp(24);
        // fades while the row moves between two chats
        final float settled = 1f - Math.min(1f, Math.abs(position - index) * 2.5f);
        final float alpha = nameAlpha * settled;
        if (alpha <= 0.01f) {
            return;
        }
        rect.set(cx - width / 2f - AndroidUtilities.dp(10), top, cx + width / 2f + AndroidUtilities.dp(10), top + h);
        namePill.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));
        namePill.setAlpha((int) (255 * alpha * 0.9f));
        canvas.drawRoundRect(rect, h / 2f, h / 2f, namePill);
        namePaint.setColor(Theme.getColor(candidate != null && candidate.isSecret() ? Theme.key_chats_secretName : Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
        namePaint.setAlpha((int) (255 * alpha));
        canvas.drawText(text, 0, text.length(), cx - width / 2f, rect.centerY() - (namePaint.descent() + namePaint.ascent()) / 2f, namePaint);
    }

    // endregion

    // region touch

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final int action = event.getActionMasked();
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain();
        }
        velocityTracker.addMovement(event);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                dragging = false;
                tracking = true;
                cancelSettle();
                dragStart = position;
                listener.onRowTouch(true);
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE: {
                final float dx = event.getX() - downX;
                if (!dragging && Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(event.getY() - downY)) {
                    dragging = true;
                    downX = event.getX();
                    dragStart = position;
                }
                if (dragging) {
                    position = SwipeToUnreadRowMath.dragPosition(dragStart, (event.getX() - downX) / AndroidUtilities.density, rtl, getCount() - 1);
                    updateSelectionFromPosition(true);
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                tracking = false;
                if (dragging) {
                    velocityTracker.computeCurrentVelocity(1000);
                    final float velocity = velocityTracker.getXVelocity() / AndroidUtilities.density;
                    final int target = SwipeToUnreadRowMath.settleTarget(position, action == MotionEvent.ACTION_UP ? velocity : 0, rtl, getCount() - 1);
                    if (target != selected) {
                        selected = target;
                        updateContentDescription();
                        haptic();
                        listener.onRowSelected(target, true);
                    }
                    animateTo(target, true);
                } else if (action == MotionEvent.ACTION_UP) {
                    final int hit = SwipeToUnreadRowMath.hit((event.getX() - getWidth() / 2f) / AndroidUtilities.density, position, rtl, getCount());
                    if (hit >= 0 && Math.abs(event.getY() - avatarCenterY()) < AndroidUtilities.dp(SwipeToUnreadRowMath.SIZES[0])) {
                        if (hit == selected) {
                            listener.onRowOpen(hit);
                        } else {
                            selected = hit;
                            updateContentDescription();
                            haptic();
                            listener.onRowSelected(hit, true);
                            animateTo(hit, true);
                        }
                    } else {
                        animateTo(selected, true);
                    }
                }
                dragging = false;
                velocityTracker.recycle();
                velocityTracker = null;
                listener.onRowTouch(false);
                return true;
            }
        }
        return true;
    }

    private void updateSelectionFromPosition(boolean fromUser) {
        final int index = Math.max(0, Math.min(getCount() - 1, Math.round(position)));
        if (index != selected) {
            selected = index;
            updateContentDescription();
            if (fromUser) {
                haptic();
            }
            listener.onRowSelected(index, fromUser);
        }
    }

    private void haptic() {
        try {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
        } catch (Exception ignore) {
        }
    }

    private void cancelSettle() {
        if (settle != null) {
            final ValueAnimator animator = settle;
            settle = null;
            animator.cancel();
        }
    }

    private void animateTo(int index, boolean animated) {
        cancelSettle();
        if (!animated || Math.abs(position - index) < 0.001f) {
            position = index;
            invalidate();
            return;
        }
        // upstream: the row settles with cubic-bezier(0, 0.4, 0, 1) over 450 ms
        final ValueAnimator animator = ValueAnimator.ofFloat(position, index);
        animator.setDuration(450);
        animator.setInterpolator(new CubicBezierInterpolator(0, 0.4, 0, 1));
        animator.addUpdateListener(a -> {
            position = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (settle == animation) {
                    settle = null;
                    position = index;
                    invalidate();
                    listener.onRowTouch(false);
                }
            }
        });
        settle = animator;
        animator.start();
    }

    // endregion

    // region accessibility

    private void updateContentDescription() {
        final SwipeToUnreadCandidate candidate = candidateAt(selected);
        final String name = candidate == null ? LocaleController.getString(R.string.SwipeToUnreadAll) : candidate.title;
        setContentDescription(LocaleController.formatString(R.string.SwipeToUnreadRowA11y, name, selected + 1, getCount()));
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClickable(true);
        info.setScrollable(true);
        if (selected < getCount() - 1) {
            info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
        }
        if (selected > 0) {
            info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        }
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD && selected < getCount() - 1) {
            select(selected + 1, true);
            announceForAccessibility(getContentDescription());
            return true;
        }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD && selected > 0) {
            select(selected - 1, true);
            announceForAccessibility(getContentDescription());
            return true;
        }
        if (action == AccessibilityNodeInfo.ACTION_CLICK) {
            listener.onRowOpen(selected);
            return true;
        }
        return super.performAccessibilityAction(action, arguments);
    }

    // endregion
}
