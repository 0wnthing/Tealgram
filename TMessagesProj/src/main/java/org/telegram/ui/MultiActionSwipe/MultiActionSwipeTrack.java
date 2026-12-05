/*
 * Multi-Action Swipe. Selection model adapted from ConceptsSwipeActions / ConceptsSwipeRail by riveaux
 * (https://t.me/riveaux), https://github.com/riveauxmia/telegram-multi-action-swipe.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.MultiActionSwipe;

/**
 * Which slot a swipe points at, from the pull (how far the bubble is pulled left) and the finger's y. No Android
 * dependencies, so it is unit-tested on the JVM.
 * <ul>
 * <li><b>Arm.</b> The slots open when the pull reaches the reply threshold (the stock swipe-to-reply's 50 dp) and close
 * when it falls {@code hysteresis} below it. Releasing while closed is the stock swipe.</li>
 * <li><b>Select.</b> Vertical movement counts from the y where the slots opened. Inside the dead zone the selection is
 * the center (Reply); each {@code pitch} past it moves one slot. Going down a level needs {@code hysteresis} less
 * movement than going up did, so the selection doesn't flicker on a boundary. Crossing over to the other side starts
 * that side from its first slot.</li>
 * </ul>
 * All lengths are in the same unit (pixels on a device).
 */
public final class MultiActionSwipeTrack {

    /** {@link #update} result bits. */
    public static final int ARMED = 1, DISARMED = 2, SELECTION_CHANGED = 4;

    private final float threshold, hysteresis, deadZone, pitch;
    private final int slotsAbove, slotsBelow;

    private boolean armed;
    private float anchorY;
    private int level;
    private int sign;
    private int selected;

    /**
     * @param slotsAbove slots above the center (Reply): 1 for Forward
     * @param slotsBelow slots below the center: 1 for Copy / Save
     */
    public MultiActionSwipeTrack(float threshold, float hysteresis, float deadZone, float pitch, int slotsAbove, int slotsBelow) {
        this.threshold = threshold;
        this.hysteresis = hysteresis;
        this.deadZone = deadZone;
        this.pitch = pitch;
        this.slotsAbove = slotsAbove;
        this.slotsBelow = slotsBelow;
    }

    /**
     * @param pull how far the bubble is pulled, positive (the stock swipe's {@code -dx})
     * @param y    the finger's y
     * @return a combination of {@link #ARMED}, {@link #DISARMED} and {@link #SELECTION_CHANGED}
     */
    public int update(float pull, float y) {
        int result = 0;
        if (!armed && pull >= threshold) {
            armed = true;
            anchorY = y;
            level = 0;
            sign = 0;
            selected = 0;
            result |= ARMED;
        } else if (armed && pull < threshold - hysteresis) {
            armed = false;
            level = 0;
            sign = 0;
            if (selected != 0) {
                result |= SELECTION_CHANGED;
            }
            selected = 0;
            return result | DISARMED;
        }
        if (!armed) {
            return result;
        }
        final float d = y - anchorY;
        final float magnitude = Math.abs(d);
        final int direction = d < 0 ? -1 : 1;
        if (sign != 0 && direction != sign) {
            level = 0;
        }
        final int maxLevel = direction < 0 ? slotsAbove : slotsBelow;
        int l = Math.min(level, maxLevel);
        while (l < maxLevel && magnitude >= boundary(l + 1)) {
            l++;
        }
        while (l > 0 && magnitude < boundary(l) - hysteresis) {
            l--;
        }
        level = l;
        sign = l == 0 ? 0 : direction;
        final int offset = l == 0 ? 0 : direction * l;
        if (offset != selected) {
            selected = offset;
            result |= SELECTION_CHANGED;
        }
        return result;
    }

    /** Where level {@code level} (1 and up) starts. */
    private float boundary(int level) {
        return deadZone + (level - 1) * pitch;
    }

    public boolean isArmed() {
        return armed;
    }

    /** The selected slot relative to the center: negative is above (-1 is Forward), 0 is Reply, positive is below. */
    public int getSelected() {
        return selected;
    }
}
