/*
 * Multi-Action Swipe. The capsule, its animations and haptics are adapted from ConceptsSwipeActions.java of
 * https://github.com/riveauxmia/telegram-multi-action-swipe by riveaux (https://t.me/riveaux), which ports the iOS
 * ConceptsSwipeRail.swift of the same repository.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.MultiActionSwipe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;

/**
 * One swipe's capsule of three slots, drawn above the chat. Swipe a message left to the reply threshold and the
 * capsule grows out of the reply circle: Forward above, Reply in the middle, a type-dependent action below. Without
 * lifting the finger, slide up or down and release on a slot. Back past the threshold the capsule collapses, and
 * releasing then is the stock swipe (no reply).
 * <p>
 * ChatActivity creates one when a swipe starts ({@link #update} with every move, {@link #release} on the finger's
 * release); the view adds itself to the chat when the threshold is first reached and removes itself after its collapse.
 * The actions are the message menu's own: {@link Delegate#getSlots} builds them from the long-press menu, so a swipe
 * never offers what the menu does not (protected content, secret chats, channels).
 */
@SuppressLint("ViewConstructor")
public class MultiActionSwipeView extends View {

    /** {@link #release} results. */
    public static final int RELEASE_STOCK = 0, RELEASE_REPLY = 1, RELEASE_HANDLED = 2;

    public static final class Slot {
        /** The menu option it performs (ChatActivity.OPTION_*); unused for Reply. */
        public final int option;
        public final CharSequence title;
        public final boolean reply;
        /** A dimmed slot is shown but does nothing (the menu doesn't offer it for this message). */
        public final boolean enabled;
        final Drawable icon;

        public Slot(Context context, int option, CharSequence title, int iconRes, boolean reply, boolean enabled) {
            this.option = option;
            this.title = title == null ? "" : title;
            this.reply = reply;
            this.enabled = enabled;
            final Drawable d = ContextCompat.getDrawable(context, iconRes);
            this.icon = d == null ? null : d.mutate();
        }
    }

    public interface Delegate {
        /** Top, center (Reply) and bottom slots for {@code cell}'s message, or null for the stock swipe. */
        @Nullable
        Slot[] getSlots(ChatMessageCell cell);

        /** An enabled slot other than Reply was released on. */
        void onPerform(MessageObject message, Slot slot);

        /** A dimmed slot was released on. */
        void onRejected(MessageObject message, Slot slot);

        /** The visible part of the list, in the list's coordinates: {@code out[0]} top, {@code out[1]} bottom. */
        void getVisibleListBounds(float[] out);

        Paint getServicePaint();

        boolean hasGradientService();
    }

    private static final int CENTER = 1;

    private static final float ITEM = 38;          // dp, a slot's circle, as on iOS
    private static final float PADDING = 5;
    private static final float SPACING = 7;
    private static final float WIDTH = ITEM + PADDING * 2;
    private static final float THRESHOLD = 50;     // dp, the stock swipe-to-reply's threshold
    private static final float DEAD_ZONE = 14;
    private static final float HYSTERESIS = 6;
    private static final float PITCH = ITEM + SPACING;
    private static final float CIRCLE = 32;        // dp, the stock reply circle
    private static final float EDGE_MARGIN = 8;

    private static final CubicBezierInterpolator EASE = new CubicBezierInterpolator(0, 0.4, 0, 1);

    private final ViewGroup host;
    private final View listView;
    private final ChatMessageCell cell;
    private final Theme.ResourcesProvider resourcesProvider;
    private final Delegate delegate;
    private final MultiActionSwipeTrack track;

    private Slot[] slots;
    private MessageObject message;
    private boolean resolved, unavailable;

    private final Paint capsulePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final int[] loc = new int[2];
    private final int[] hostLoc = new int[2];
    private final float[] bounds = new float[2];

    private boolean finished, hideStockButton;
    private boolean capsuleShown, thumbRevealed;
    private int selectedOffset;
    private float lastCenterX, lastCenterY;
    private float pinnedX = Float.NaN, pinnedY = Float.NaN;

    // animation clocks (ms, uptime)
    private long showTime = -1, collapseTime = -1, thumbMoveTime = -1, pulseTime = -1, labelTime = -1;
    private float collapseDuration = 350, collapseFromWidth, collapseFromHeight, collapseFromSpread, collapseFromAlpha;
    private boolean collapseRemove;
    private float thumbFrom, thumbTo, thumbAlpha, thumbAlphaFrom, thumbAlphaTarget;
    private long thumbAlphaTime = -1;
    private int labelIndex = -1;
    private long labelHideTime = -1;
    private int labelHideIndex = -1;

    public MultiActionSwipeView(ViewGroup host, View listView, ChatMessageCell cell, Theme.ResourcesProvider resourcesProvider, Delegate delegate) {
        super(host.getContext());
        this.host = host;
        this.listView = listView;
        this.cell = cell;
        this.resourcesProvider = resourcesProvider;
        this.delegate = delegate;
        this.track = new MultiActionSwipeTrack(dp(THRESHOLD), dp(HYSTERESIS), dp(DEAD_ZONE), dp(PITCH), 1, 1);
        setWillNotDraw(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public ChatMessageCell getCell() {
        return cell;
    }

    public boolean isFinished() {
        return finished;
    }

    /** While the capsule stands in for it, ChatActivity doesn't draw the stock reply circle. */
    public boolean hidesReplyButton(View slidingView) {
        return slidingView == cell && hideStockButton;
    }

    // region gesture

    /** A move of the swipe: {@code dx} is the bubble's offset (0 or less), {@code y} the finger's y in the list. */
    public void update(int dx, float y) {
        if (finished || unavailable) {
            return;
        }
        computeCenter();
        final int result = track.update(-dx, y);
        if ((result & MultiActionSwipeTrack.ARMED) != 0) {
            if (!resolve()) {
                return;
            }
            attach();
            setCapsuleShown(true);
            // Reply is selected at once: its grey circle shows on the threshold, as on iOS
            thumbRevealed = true;
            thumbFrom = thumbTo = 0;
            thumbMoveTime = -1;
            setThumbAlpha(1f);
        } else if ((result & MultiActionSwipeTrack.DISARMED) != 0) {
            thumbRevealed = false;
            setSelected(0, false);
            haptic(HapticFeedbackConstants.KEYBOARD_TAP);
            setCapsuleShown(false);
        }
        if (track.isArmed() && (result & MultiActionSwipeTrack.SELECTION_CHANGED) != 0) {
            setSelected(track.getSelected(), true);
        }
        invalidate();
    }

    /**
     * The finger's release ({@code performed}) or the gesture's cancel. Returns {@link #RELEASE_STOCK} when the stock
     * swipe decides (the capsule never opened), {@link #RELEASE_REPLY} when Reply was chosen, and
     * {@link #RELEASE_HANDLED} when an action ran, a dimmed slot was chosen or the gesture was cancelled.
     */
    public int release(boolean performed) {
        if (finished) {
            return RELEASE_STOCK;
        }
        if (unavailable || !track.isArmed()) {
            finish();
            return RELEASE_STOCK;
        }
        final Slot selected = performed ? slots[CENTER + track.getSelected()] : null;
        finish();
        if (selected == null) {
            return RELEASE_HANDLED;
        }
        if (selected.reply) {
            return RELEASE_REPLY;
        }
        if (!selected.enabled) {
            haptic(Build.VERSION.SDK_INT >= 30 ? HapticFeedbackConstants.REJECT : HapticFeedbackConstants.LONG_PRESS);
            delegate.onRejected(message, selected);
            return RELEASE_HANDLED;
        }
        haptic(Build.VERSION.SDK_INT >= 30 ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.KEYBOARD_TAP);
        delegate.onPerform(message, selected);
        return RELEASE_HANDLED;
    }

    /** Ends the swipe without an action (the chat paused, text selection started). */
    public void cancel() {
        if (!finished) {
            finish();
        }
    }

    private boolean resolve() {
        if (!resolved) {
            resolved = true;
            message = cell.getMessageObject();
            Slot[] s = null;
            try {
                s = message == null ? null : delegate.getSlots(cell);
            } catch (Exception e) {
                org.telegram.messenger.FileLog.e(e);
            }
            if (s == null || s.length != 3 || s[CENTER] == null || !s[CENTER].reply || s[0] == null || s[2] == null) {
                unavailable = true;
            } else {
                slots = s;
                setupPaints();
            }
        }
        return !unavailable;
    }

    private void attach() {
        if (getParent() == null) {
            host.addView(this, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        }
    }

    private void setupPaints() {
        final int submenu = Theme.getColor(Theme.key_actionBarDefaultSubmenuBackground, resourcesProvider);
        final boolean dark = ColorUtils.calculateLuminance(submenu) < 0.5f;
        capsulePaint.setColor(submenu);
        if (Build.VERSION.SDK_INT >= 28) {
            // shadows of shapes are drawn by the hardware renderer from Android 9; below it the capsule has none
            capsulePaint.setShadowLayer(dp(10), 0, dp(2), 0x26000000);
        }
        final int iconColor = Theme.getColor(Theme.key_actionBarDefaultSubmenuItemIcon, resourcesProvider);
        for (Slot slot : slots) {
            if (slot.icon != null) {
                slot.icon.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.SRC_IN));
            }
        }
        // the selected slot: a grey fill, like a menu item's highlight
        thumbPaint.setColor(ColorUtils.setAlphaComponent(dark ? Color.WHITE : iconColor, 0x1f));
        labelPaint.setTextSize(dp(13));
        labelPaint.setTypeface(AndroidUtilities.bold());
        labelPaint.setColor(Theme.getColor(Theme.key_chat_serviceText, resourcesProvider));
    }

    private void setSelected(int offset, boolean animated) {
        final int previous = selectedOffset;
        if (offset != 0 && !thumbRevealed) {
            thumbRevealed = true;
            thumbFrom = previous;
            setThumbAlpha(1f);
        }
        if (previous != offset) {
            thumbFrom = currentThumbOffset();
            thumbTo = offset;
            thumbMoveTime = animated ? now() : -1;
            pulseTime = animated && capsuleShown && !growing() ? now() : -1;
            if (track.isArmed()) {
                showLabel(CENTER + offset);
            }
        }
        selectedOffset = offset;
    }

    private void setThumbAlpha(float target) {
        thumbAlphaFrom = thumbAlpha;
        thumbAlphaTarget = target;
        thumbAlphaTime = now();
    }

    private void showLabel(int index) {
        if (labelIndex == index) {
            return;
        }
        if (labelIndex >= 0) {
            labelHideIndex = labelIndex;
            labelHideTime = now();
        }
        labelIndex = index;
        // the labels wait for the capsule to grow (~0.18 s), as on iOS; the slot's tick comes with its label
        final long wait = showTime > 0 ? Math.max(0, showTime + 180 - now()) : 0;
        labelTime = now() + wait;
        if (index == CENTER && wait > 0) {
            return; // Reply on the threshold: the stock swipe already ticked
        }
        AndroidUtilities.runOnUIThread(() -> {
            if (!finished && labelIndex == index && track.isArmed()) {
                tick();
            }
        }, wait);
    }

    private void hideLabel() {
        if (labelIndex >= 0) {
            labelHideIndex = labelIndex;
            labelHideTime = now();
        }
        labelIndex = -1;
    }

    private void setCapsuleShown(boolean shown) {
        if (shown == capsuleShown) {
            return;
        }
        capsuleShown = shown;
        if (shown) {
            pinnedX = lastCenterX;
            pinnedY = lastCenterY;
            showTime = now();
            collapseTime = -1;
            hideStockButton = true;
            thumbAlpha = 0;
            thumbAlphaTarget = 0;
            thumbFrom = thumbTo = 0;
            showLabel(CENTER);
        } else {
            startCollapse(350, false);
            hideLabel();
            AndroidUtilities.runOnUIThread(() -> {
                if (!capsuleShown && !finished) {
                    hideStockButton = false;
                    pinnedX = pinnedY = Float.NaN;
                }
            }, 200);
        }
    }

    private void startCollapse(float duration, boolean remove) {
        final long time = now();
        final float[] size = capsuleSize(time);
        collapseFromWidth = size[0];
        collapseFromHeight = size[1];
        collapseFromSpread = spread(time);
        collapseFromAlpha = capsuleAlpha(time);
        collapseTime = time;
        collapseDuration = duration;
        collapseRemove = remove;
        setThumbAlpha(0f);
    }

    private void finish() {
        finished = true;
        if (capsuleShown) {
            capsuleShown = false;
            startCollapse(300, true);
            hideLabel();
        } else {
            collapseRemove = true;
            if (collapseTime < 0) {
                remove();
                return;
            }
        }
        AndroidUtilities.runOnUIThread(this::remove, 420);
        invalidate();
    }

    private void remove() {
        hideStockButton = false;
        if (getParent() instanceof ViewGroup) {
            ((ViewGroup) getParent()).removeView(this);
        }
    }

    private void tick() {
        // a light tick per slot, like a slider's step
        haptic(Build.VERSION.SDK_INT >= 34 ? HapticFeedbackConstants.SEGMENT_TICK : HapticFeedbackConstants.CLOCK_TICK);
    }

    private void haptic(int constant) {
        try {
            listView.performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
        } catch (Exception ignore) {
        }
    }

    // endregion

    // region animations (time to value; drawn every frame while something moves)

    private static float dp(float v) {
        return AndroidUtilities.dp(v);
    }

    private static long now() {
        return SystemClock.uptimeMillis();
    }

    private boolean growing() {
        return showTime > 0 && collapseTime < 0 && now() - showTime < 1000;
    }

    /** The capsule's growth, a spring as on iOS: width without overshoot, height (and the icons' spread) with a bounce (ζ = 0.55). */
    private float[] growProgress(long time) {
        if (showTime < 0) {
            return new float[]{0, 0};
        }
        final double t = (time - showTime) / 1000.0;
        if (t >= 1.0) {
            return new float[]{1, 1};
        }
        final double omega = Math.sqrt(200.0);
        final double zeta = 0.55;
        final double wd = omega * Math.sqrt(1 - zeta * zeta);
        final double q = 1 - Math.exp(-zeta * omega * t) * (Math.cos(wd * t) + zeta * omega / wd * Math.sin(wd * t));
        final double p = 1 - (1 + omega * t) * Math.exp(-omega * t);
        return new float[]{(float) p, (float) q};
    }

    private float collapseT(long time) {
        if (collapseTime < 0) {
            return -1;
        }
        return Math.min(1f, (time - collapseTime) / collapseDuration);
    }

    private float pulse(long time) {
        if (pulseTime < 0) {
            return 0;
        }
        final double t = (time - pulseTime) / 1000.0;
        if (t >= 0.6) {
            return 0;
        }
        return (float) (0.11 * Math.exp(-7.0 * t) * Math.sin(12.2 * t));
    }

    private float fullHeight() {
        return dp(ITEM) * 3 + dp(SPACING) * 2 + dp(PADDING) * 2;
    }

    private float[] capsuleSize(long time) {
        final float ct = collapseT(time);
        if (ct >= 0) {
            final float q = Math.min(1f, ct / 0.45f);
            final float flight = collapseRemove ? 1f - 0.45f * ct : 1f;
            final float w = (collapseFromWidth + (dp(CIRCLE) - collapseFromWidth) * q) * flight;
            final float h = (collapseFromHeight + (dp(CIRCLE) - collapseFromHeight) * q) * flight;
            return new float[]{w, h};
        }
        final float[] g = growProgress(time);
        final float w = dp(CIRCLE) + (dp(WIDTH) - dp(CIRCLE)) * g[0];
        final float h = dp(CIRCLE) + (fullHeight() - dp(CIRCLE)) * g[1];
        return new float[]{w, h * (1 + pulse(time))};
    }

    private float spread(long time) {
        final float ct = collapseT(time);
        if (ct >= 0) {
            return collapseFromSpread * (1f - Math.min(1f, ct / 0.45f));
        }
        return growProgress(time)[1];
    }

    private float capsuleAlpha(long time) {
        final float ct = collapseT(time);
        if (ct >= 0) {
            final float fade = Math.max(0f, 1f - ct / 0.6f);
            return collapseFromAlpha * fade * fade;
        }
        if (showTime < 0) {
            return 0;
        }
        return Math.min(1f, (time - showTime) / 180f);
    }

    private float currentThumbOffset() {
        if (thumbMoveTime < 0) {
            return thumbTo;
        }
        final float t = Math.min(1f, (now() - thumbMoveTime) / 300f);
        return thumbFrom + (thumbTo - thumbFrom) * EASE.getInterpolation(t);
    }

    // endregion

    // region drawing

    /**
     * The stock reply circle's center (as ChatActivity's drawReplyButton places it) in the list's coordinates, kept
     * inside the visible part of the list so a tall message's capsule isn't cut by the action bar or the input field.
     */
    private void computeCenter() {
        if (cell.getParent() == null) {
            return;
        }
        final MessageObject m = cell.getMessageObject();
        final float tx = cell.getSlidingOffsetX();
        final float x = listView.getMeasuredWidth() + tx * (m != null && m.isOut() ? 0.5f : 1f);
        float y = cell.getTop() + cell.getMeasuredHeight() / 2f;
        bounds[0] = 0;
        bounds[1] = listView.getMeasuredHeight();
        delegate.getVisibleListBounds(bounds);
        final float half = fullHeight() / 2f + dp(EDGE_MARGIN);
        if (bounds[1] - bounds[0] > half * 2) {
            y = Math.max(bounds[0] + half, Math.min(bounds[1] - half, y));
        }
        lastCenterX = x;
        lastCenterY = y;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (slots == null) {
            return;
        }
        final long time = now();
        computeCenter();
        final boolean collapsing = collapseTime >= 0;
        if (!collapsing && Float.isNaN(pinnedX)) {
            return;
        }
        // from the list's coordinates to this view's
        listView.getLocationInWindow(loc);
        getLocationInWindow(hostLoc);
        final float cx = (collapsing && collapseRemove || Float.isNaN(pinnedX) ? lastCenterX : pinnedX) + loc[0] - hostLoc[0];
        final float cy = (collapsing && collapseRemove || Float.isNaN(pinnedY) ? lastCenterY : pinnedY) + loc[1] - hostLoc[1];

        final float alpha = capsuleAlpha(time);
        final float[] size = capsuleSize(time);
        final float spread = spread(time);
        final float pulse = collapsing ? 0 : pulse(time);
        boolean animating = false;

        // the stock circle's grey backing fades out over 0.3 s while the capsule grows
        if (!collapsing && showTime > 0 && time - showTime < 300) {
            final float pa = 1f - (time - showTime) / 300f;
            final Paint service = delegate.getServicePaint();
            if (service != null) {
                Theme.applyServiceShaderMatrixForView(this, host, resourcesProvider);
                final int was = service.getAlpha();
                service.setAlpha((int) (was * 0.6f * pa));
                canvas.drawCircle(cx, cy, dp(CIRCLE) / 2f, service);
                service.setAlpha(was);
            }
            animating = true;
        }

        if (alpha > 0.005f) {
            rect.set(cx - size[0] / 2f, cy - size[1] / 2f, cx + size[0] / 2f, cy + size[1] / 2f);
            final int wasAlpha = capsulePaint.getAlpha();
            capsulePaint.setAlpha((int) (255 * alpha));
            canvas.drawRoundRect(rect, size[0] / 2f, size[0] / 2f, capsulePaint);
            capsulePaint.setAlpha(wasAlpha);

            // the selection
            final float thumbA = thumbAlphaTime < 0 ? thumbAlphaTarget : thumbAlphaFrom + (thumbAlphaTarget - thumbAlphaFrom) * Math.min(1f, (time - thumbAlphaTime) / (thumbAlphaTarget > 0 ? 300f : collapseDuration * 0.4f));
            thumbAlpha = thumbA;
            if (thumbA > 0.005f) {
                final float off = currentThumbOffset();
                final float ty = cy + off * dp(PITCH) * spread * (1 + pulse);
                final int was = thumbPaint.getAlpha();
                thumbPaint.setAlpha((int) (was * thumbA * Math.min(1f, alpha * 1.5f)));
                canvas.drawCircle(cx, ty, dp(ITEM) / 2f, thumbPaint);
                thumbPaint.setAlpha(was);
            }

            // the icons appear from the center out; collapsing, they gather in the center and fade
            for (int i = 0; i < slots.length; i++) {
                final Slot slot = slots[i];
                if (slot.icon == null) {
                    continue;
                }
                final float iy = cy + (i - CENTER) * dp(PITCH) * spread * (1 + pulse);
                float ia;
                float scale = 1f;
                if (collapsing) {
                    ia = Math.max(0f, 1f - collapseT(time) / 0.5f);
                } else {
                    final long delay = i == CENTER ? 0 : (long) (40 + Math.abs(i - CENTER) * 30);
                    final float t = Math.max(0f, Math.min(1f, (time - showTime - delay) / 250f));
                    ia = t;
                    scale = 0.8f + 0.2f * EASE.getInterpolation(t);
                }
                if (!slot.enabled) {
                    ia *= 0.4f;
                }
                if (ia <= 0.005f) {
                    continue;
                }
                final int s = (int) (dp(24) * scale);
                slot.icon.setBounds((int) (cx - s / 2f), (int) (iy - s / 2f), (int) (cx + s / 2f), (int) (iy + s / 2f));
                slot.icon.setAlpha((int) (255 * ia * Math.min(1f, alpha * 1.5f)));
                slot.icon.draw(canvas);
            }
        }

        // the labels, left of the capsule on a service plate (like a date), with a bounce in
        if (labelHideIndex >= 0 && labelHideTime > 0) {
            final float t = Math.min(1f, (time - labelHideTime) / 120f);
            if (t < 1f) {
                drawLabel(canvas, labelHideIndex, cx, cy, spread, pulse, 1f - t, 1f);
                animating = true;
            } else {
                labelHideIndex = -1;
            }
        }
        if (labelIndex >= 0 && !collapsing && time >= labelTime) {
            final float t = (time - labelTime) / 1000f;
            final float la = Math.min(1f, t / 0.12f);
            // a spring 0.85 → 1 (stiffness 500, damping 36: ζ ≈ 0.8)
            final double omega = Math.sqrt(500.0);
            final double zeta = 36.0 / (2 * omega);
            final double wd = omega * Math.sqrt(1 - zeta * zeta);
            final double x = Math.exp(-zeta * omega * t) * (Math.cos(wd * t) + zeta * omega / wd * Math.sin(wd * t));
            final float scale = (float) (1 - 0.15 * x);
            drawLabel(canvas, labelIndex, cx, cy, spread, pulse, la, scale);
            if (t < 0.6f) {
                animating = true;
            }
        } else if (labelIndex >= 0 && !collapsing) {
            animating = true;
        }

        if (collapsing) {
            if (collapseT(time) < 1f) {
                animating = true;
            } else if (!collapseRemove) {
                collapseTime = -1;
                showTime = -1;
            }
        } else if (growing() || pulseTime > 0 && time - pulseTime < 600 || thumbMoveTime > 0 && time - thumbMoveTime < 300 || thumbAlphaTime > 0 && time - thumbAlphaTime < 400) {
            animating = true;
        }
        if (animating || track.isArmed() && !finished) {
            invalidate();
        }
    }

    private void drawLabel(Canvas canvas, int index, float cx, float cy, float spread, float pulse, float alpha, float scale) {
        final Slot slot = slots[index];
        if (TextUtils.isEmpty(slot.title)) {
            return;
        }
        final float iy = cy + (index - CENTER) * dp(PITCH) * spread * (1 + pulse);
        final String title = slot.title.toString();
        final float textWidth = labelPaint.measureText(title);
        final float h = dp(24);
        final float w = textWidth + dp(20);
        final float right = cx - dp(WIDTH) / 2f - dp(8);
        canvas.save();
        canvas.scale(scale, scale, right - w / 2f, iy);
        rect.set(right - w, iy - h / 2f, right, iy + h / 2f);
        final Paint service = delegate.getServicePaint();
        if (service != null) {
            Theme.applyServiceShaderMatrixForView(this, host, resourcesProvider);
            final int was = service.getAlpha();
            service.setAlpha((int) (was * alpha));
            canvas.drawRoundRect(rect, h / 2f, h / 2f, service);
            service.setAlpha(was);
        }
        if (delegate.hasGradientService() && Theme.chat_actionBackgroundGradientDarkenPaint != null) {
            final Paint darken = Theme.chat_actionBackgroundGradientDarkenPaint;
            final int wasD = darken.getAlpha();
            darken.setAlpha((int) (wasD * alpha));
            canvas.drawRoundRect(rect, h / 2f, h / 2f, darken);
            darken.setAlpha(wasD);
        }
        final int wasT = labelPaint.getAlpha();
        labelPaint.setAlpha((int) (255 * alpha));
        final Paint.FontMetrics fm = labelPaint.getFontMetrics();
        // centered on the plate, so right-to-left titles sit the same way
        labelPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(title, right - w / 2f, iy - (fm.ascent + fm.descent) / 2f, labelPaint);
        labelPaint.setTextAlign(Paint.Align.LEFT);
        labelPaint.setAlpha(wasT);
        canvas.restore();
    }

    // endregion
}
