package org.telegram.ui.SwipeToUnread;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The row of avatars, in dp. */
public class SwipeToUnreadRowMathTest {

    private static final float E = 1e-4f;

    @Test
    public void theSelectedAvatarIsTheLargestAndTheOthersShrink() {
        assertEquals(58f, SwipeToUnreadRowMath.size(0), E);
        assertEquals(44f, SwipeToUnreadRowMath.size(1), E);
        assertEquals(44f, SwipeToUnreadRowMath.size(-1), E);
        assertEquals(51f, SwipeToUnreadRowMath.size(0.5f), E);
        assertEquals(22f, SwipeToUnreadRowMath.size(9), E);
    }

    @Test
    public void avatarsFadeOutPastTheLastLevel() {
        assertEquals(1f, SwipeToUnreadRowMath.alpha(0), E);
        assertEquals(0.15f, SwipeToUnreadRowMath.alpha(4), E);
        assertEquals(0.075f, SwipeToUnreadRowMath.alpha(4.5f), E);
        assertEquals(0f, SwipeToUnreadRowMath.alpha(5), E);
        assertEquals(0f, SwipeToUnreadRowMath.alpha(-7), E);
    }

    @Test
    public void neighboursSitEdgeToEdgeWithTheGap() {
        // 58 / 2 + 8 + 44 / 2
        assertEquals(59f, SwipeToUnreadRowMath.offset(1), E);
        assertEquals(-59f, SwipeToUnreadRowMath.offset(-1), E);
        // + 44 / 2 + 8 + 34 / 2
        assertEquals(106f, SwipeToUnreadRowMath.offset(2), E);
        assertEquals(0f, SwipeToUnreadRowMath.offset(0), E);
    }

    @Test
    public void offsetIsContinuousAndGrowing() {
        float last = -Float.MAX_VALUE;
        for (float d = -6; d <= 6; d += 0.05f) {
            final float o = SwipeToUnreadRowMath.offset(d);
            assertTrue(o >= last);
            last = o;
        }
    }

    @Test
    public void dragMovesOneChatPerPitch() {
        assertEquals(2f, SwipeToUnreadRowMath.dragPosition(1, -56, false, 5), E);
        assertEquals(0f, SwipeToUnreadRowMath.dragPosition(1, 56, false, 5), E);
        // right to left: the row runs the other way
        assertEquals(2f, SwipeToUnreadRowMath.dragPosition(1, 56, true, 5), E);
    }

    @Test
    public void dragPastTheEndsIsARubberBand() {
        final float before = SwipeToUnreadRowMath.dragPosition(0, 10 * 56, false, 3);
        assertTrue(before < 0 && before > -0.5f);
        final float after = SwipeToUnreadRowMath.dragPosition(3, -10 * 56, false, 3);
        assertTrue(after > 3 && after < 3.5f);
    }

    @Test
    public void settlesOnTheNearestAndAFlickCarriesFurther() {
        assertEquals(2, SwipeToUnreadRowMath.settleTarget(2.4f, 0, false, 5));
        assertEquals(3, SwipeToUnreadRowMath.settleTarget(2.6f, 0, false, 5));
        // a flick to the left (negative velocity) moves on in a left-to-right row
        assertEquals(4, SwipeToUnreadRowMath.settleTarget(2.4f, -500, false, 5));
        assertEquals(0, SwipeToUnreadRowMath.settleTarget(1f, 5000, false, 5));
        assertEquals(5, SwipeToUnreadRowMath.settleTarget(4f, -5000, false, 5));
        assertEquals(0, SwipeToUnreadRowMath.settleTarget(1f, -1000, true, 5));
    }

    @Test
    public void tapsHitTheAvatarUnderThem() {
        assertEquals(2, SwipeToUnreadRowMath.hit(0, 2, false, 5));
        assertEquals(3, SwipeToUnreadRowMath.hit(59, 2, false, 5));
        assertEquals(1, SwipeToUnreadRowMath.hit(-59, 2, false, 5));
        assertEquals(1, SwipeToUnreadRowMath.hit(59, 2, true, 5));
        assertEquals(-1, SwipeToUnreadRowMath.hit(300, 0, false, 2));
    }
}
