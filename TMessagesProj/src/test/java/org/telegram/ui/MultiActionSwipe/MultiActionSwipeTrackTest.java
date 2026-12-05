package org.telegram.ui.MultiActionSwipe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The selection model of Multi-Action Swipe, in dp-like units: threshold 50, hysteresis 6, dead zone 14, pitch 45. */
public class MultiActionSwipeTrackTest {

    private static MultiActionSwipeTrack track() {
        return new MultiActionSwipeTrack(50, 6, 14, 45, 1, 1);
    }

    @Test
    public void staysClosedBeforeTheReplyThreshold() {
        final MultiActionSwipeTrack t = track();
        assertEquals(0, t.update(30, 100));
        assertEquals(0, t.update(49.9f, 300));
        assertFalse(t.isArmed());
        assertEquals(0, t.getSelected());
    }

    @Test
    public void opensAtTheThresholdOnReply() {
        final MultiActionSwipeTrack t = track();
        t.update(30, 100);
        final int r = t.update(50, 100);
        assertTrue((r & MultiActionSwipeTrack.ARMED) != 0);
        assertTrue(t.isArmed());
        assertEquals(0, t.getSelected());
    }

    @Test
    public void theDeadZoneKeepsAPlainReply() {
        final MultiActionSwipeTrack t = track();
        t.update(60, 100);
        assertEquals(0, t.update(70, 113));
        assertEquals(0, t.update(70, 87));
        assertEquals(0, t.getSelected());
    }

    @Test
    public void upIsForwardDownIsTheBottomAction() {
        final MultiActionSwipeTrack t = track();
        t.update(60, 100);
        assertEquals(MultiActionSwipeTrack.SELECTION_CHANGED, t.update(60, 86));
        assertEquals(-1, t.getSelected());
        t.update(60, 100);
        assertEquals(0, t.getSelected());
        t.update(60, 114);
        assertEquals(1, t.getSelected());
    }

    @Test
    public void cannotGoPastTheLastSlot() {
        final MultiActionSwipeTrack t = track();
        t.update(60, 100);
        t.update(60, 400);
        assertEquals(1, t.getSelected());
        t.update(60, -400);
        assertEquals(-1, t.getSelected());
    }

    @Test
    public void hysteresisOnTheWayBack() {
        final MultiActionSwipeTrack t = track();
        t.update(60, 100);
        t.update(60, 115); // past 14: bottom
        assertEquals(1, t.getSelected());
        t.update(60, 110); // 10 > 14 - 6: still bottom
        assertEquals(1, t.getSelected());
        t.update(60, 107); // 7 < 8: back to Reply
        assertEquals(0, t.getSelected());
    }

    @Test
    public void crossingToTheOtherSideStartsFromItsFirstSlot() {
        final MultiActionSwipeTrack t = track();
        t.update(60, 100);
        t.update(60, 130);
        assertEquals(1, t.getSelected());
        t.update(60, 80);
        assertEquals(-1, t.getSelected());
    }

    @Test
    public void closesBelowTheThresholdWithHysteresisAndResets() {
        final MultiActionSwipeTrack t = track();
        t.update(60, 100);
        t.update(60, 80);
        assertEquals(-1, t.getSelected());
        assertEquals(0, t.update(46, 80)); // 46 >= 50 - 6: still open
        assertTrue(t.isArmed());
        final int r = t.update(43, 80);
        assertTrue((r & MultiActionSwipeTrack.DISARMED) != 0);
        assertTrue((r & MultiActionSwipeTrack.SELECTION_CHANGED) != 0);
        assertFalse(t.isArmed());
        assertEquals(0, t.getSelected());
        // Reopening anchors at the new y: Reply again.
        t.update(55, 300);
        assertTrue(t.isArmed());
        assertEquals(0, t.getSelected());
    }

    @Test
    public void moreSlotsStepByPitch() {
        final MultiActionSwipeTrack t = new MultiActionSwipeTrack(50, 6, 14, 45, 2, 2);
        t.update(60, 0);
        t.update(60, 20);
        assertEquals(1, t.getSelected());
        t.update(60, 58);
        assertEquals(1, t.getSelected());
        t.update(60, 59);
        assertEquals(2, t.getSelected());
    }
}
