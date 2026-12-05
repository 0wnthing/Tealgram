/*
 * Swipe to Unread Chats. Concept and original Telegram-iOS implementation by riveaux (https://t.me/riveaux),
 * https://github.com/riveauxmia/telegram-swipe-to-unread-chats. Ported to Telegram for Android; see README.md.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.SwipeToUnread;

/**
 * The geometry of the row of avatars, in dp, free of Android types so it can be unit-tested.
 * <p>
 * From upstream's {@code ConceptsTopicSwipePanel}: the selected avatar is the largest, its neighbours get smaller and
 * fainter with the distance; the row moves with the finger at a fractional position (one chat per {@link #PITCH} of
 * finger), with a rubber band past the ends, and settles on the nearest chat, a flick carrying it
 * {@link #FLING_SECONDS} further. Upstream's sizes are 66, 48, 38, 30 and 24 pt; here they are 0.9 of that, since an
 * Android avatar row is denser.
 */
public final class SwipeToUnreadRowMath {

    public static final float[] SIZES = {58f, 44f, 34f, 27f, 22f};
    public static final float[] ALPHAS = {1f, 0.9f, 0.6f, 0.35f, 0.15f};
    public static final float GAP = 8f;
    /** Finger travel for one chat. */
    public static final float PITCH = 56f;
    /** How far a flick carries the row, in seconds of its velocity. */
    public static final float FLING_SECONDS = 0.15f;

    private SwipeToUnreadRowMath() {
    }

    /** The diameter of an item {@code distance} items away from the selected position (fractional, either sign). */
    public static float size(float distance) {
        return level(SIZES, Math.abs(distance));
    }

    /** The opacity of an item {@code distance} items away; it fades out one step past the last level. */
    public static float alpha(float distance) {
        final float d = Math.abs(distance);
        final int last = ALPHAS.length - 1;
        if (d <= last) {
            return level(ALPHAS, d);
        }
        return Math.max(0f, ALPHAS[last] * (1f - (d - last)));
    }

    /** The offset of an item's centre from the row's centre, in dp, along the reading direction. */
    public static float offset(float distance) {
        final float d = Math.abs(distance);
        final int whole = (int) Math.floor(d);
        float sum = 0f;
        for (int i = 0; i < whole; i++) {
            sum += step(i);
        }
        sum += (d - whole) * step(whole);
        return distance < 0 ? -sum : sum;
    }

    /** From the centre of item {@code i} to the centre of item {@code i + 1} away from the selection. */
    private static float step(int i) {
        return size(i) / 2f + GAP + size(i + 1) / 2f;
    }

    private static float level(float[] values, float d) {
        final int last = values.length - 1;
        if (d >= last) {
            return values[last];
        }
        final int i = (int) Math.floor(d);
        final float t = d - i;
        return values[i] + (values[i + 1] - values[i]) * t;
    }

    /**
     * The row's position while the finger drags it.
     *
     * @param start     the position when the drag began
     * @param dx        the finger's travel in dp, screen direction
     * @param rtl       right-to-left layout: the row runs the other way
     * @param max       the last item's index
     */
    public static float dragPosition(float start, float dx, boolean rtl, int max) {
        final float raw = start - (rtl ? -dx : dx) / PITCH;
        if (raw < 0) {
            return -rubber(-raw);
        }
        if (raw > max) {
            return max + rubber(raw - max);
        }
        return raw;
    }

    /** Upstream's rubber band past the ends: never more than half an item. */
    public static float rubber(float x) {
        return 0.5f * x / (1f + x);
    }

    /** Where the row settles after the finger lifts with {@code velocityX} dp/s (screen direction). */
    public static int settleTarget(float position, float velocityX, boolean rtl, int max) {
        final float projected = position - (rtl ? -velocityX : velocityX) * FLING_SECONDS / PITCH;
        return Math.max(0, Math.min(max, Math.round(projected)));
    }

    /**
     * The item under a tap {@code x} dp from the row's centre (screen direction), or -1 between items.
     */
    public static int hit(float x, float position, boolean rtl, int count) {
        final float along = rtl ? -x : x;
        int best = -1;
        float bestDistance = Float.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            final float d = i - position;
            if (alpha(d) <= 0.05f) {
                continue;
            }
            final float distance = Math.abs(offset(d) - along);
            if (distance <= size(d) / 2f + GAP / 2f && distance < bestDistance) {
                best = i;
                bestDistance = distance;
            }
        }
        return best;
    }
}
