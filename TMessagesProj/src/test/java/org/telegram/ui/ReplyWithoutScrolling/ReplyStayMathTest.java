package org.telegram.ui.ReplyWithoutScrolling;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The decisions of Reply Without Scrolling. */
public class ReplyStayMathTest {

    @Test
    public void anOriginalOffScreenIsFar() {
        assertTrue(ReplyStayMath.isFar(false, 0, true, 1000, 800));
    }

    @Test
    public void aNewestMessageOffScreenMakesItFar() {
        assertTrue(ReplyStayMath.isFar(true, 300, false, 0, 800));
    }

    @Test
    public void farWhenTheOriginalWouldNotFitOnTheLastScreen() {
        // the original's top is 900 above the newest message's bottom; the list shows 800 without the keyboard
        assertTrue(ReplyStayMath.isFar(true, 100, true, 1000, 800));
        // exactly one screen still fits
        assertFalse(ReplyStayMath.isFar(true, 200, true, 1000, 800));
        assertFalse(ReplyStayMath.isFar(true, 600, true, 1000, 800));
    }

    @Test
    public void aFarReplyStaysWithAPlate() {
        assertEquals(ReplyStayMath.STAY_WITH_PLATE, ReplyStayMath.decide(true, true, false));
        assertEquals(ReplyStayMath.STAY_WITH_PLATE, ReplyStayMath.decide(true, true, true));
    }

    @Test
    public void aNearReplyIsTodaysSend() {
        assertEquals(ReplyStayMath.STOCK, ReplyStayMath.decide(true, false, false));
        assertEquals(ReplyStayMath.STOCK, ReplyStayMath.decide(true, false, true));
    }

    @Test
    public void aPlainMessageStaysOnlyAwayFromTheEnd() {
        assertEquals(ReplyStayMath.STAY, ReplyStayMath.decide(false, false, false));
        assertEquals(ReplyStayMath.STOCK, ReplyStayMath.decide(false, false, true));
    }

    @Test
    public void theCounterGoesUpOnlyWhenShown() {
        assertEquals(0, ReplyStayMath.counterAfterStay(0));
        assertEquals(4, ReplyStayMath.counterAfterStay(3));
    }

    @Test
    public void aSendThatStaysCountsOnceWhenTheListAlreadyCountedIt() {
        // the stock code counted the sent message (0 -> 1): with no counter shown it shows none
        assertEquals(0, ReplyStayMath.counterAfterStay(0, 1, 1));
        // a counter of 3 goes to 4, not 5
        assertEquals(4, ReplyStayMath.counterAfterStay(3, 4, 1));
        // an album of 3 still counts once
        assertEquals(4, ReplyStayMath.counterAfterStay(3, 6, 3));
        // incoming messages in the same batch still count
        assertEquals(6, ReplyStayMath.counterAfterStay(3, 6, 1));
        assertEquals(2, ReplyStayMath.counterAfterStay(0, 3, 1));
    }

    @Test
    public void anAlbumCountsAsOneReply() {
        assertEquals(1, ReplyStayMath.countReplies(new long[]{7, 7, 7}, 3));
        assertEquals(3, ReplyStayMath.countReplies(new long[]{0, 0, 0}, 3));
        assertEquals(3, ReplyStayMath.countReplies(new long[]{0, 7, 7, 9}, 4));
        assertEquals(0, ReplyStayMath.countReplies(new long[0], 0));
    }
}
