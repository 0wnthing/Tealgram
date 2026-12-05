package org.telegram.ui.CustomizeScreenshot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Cutting a phrase, cutting it again to bring it back, and merging cuts that touch. */
public class ScreenshotCutsTest {

    private static int[] r(int... v) {
        return v;
    }

    @Test
    public void cutsARange() {
        assertArrayEquals(r(2, 5), ScreenshotCuts.toggle(ScreenshotCuts.EMPTY, 2, 5));
    }

    @Test
    public void cuttingTheSameTextAgainBringsItBack() {
        final int[] cut = ScreenshotCuts.toggle(null, 2, 5);
        assertArrayEquals(ScreenshotCuts.EMPTY, ScreenshotCuts.toggle(cut, 2, 5));
    }

    @Test
    public void cuttingInsideACutRestoresOnlyThatPart() {
        assertArrayEquals(r(0, 3, 6, 10), ScreenshotCuts.toggle(r(0, 10), 3, 6));
        assertArrayEquals(r(4, 10), ScreenshotCuts.toggle(r(0, 10), 0, 4));
        assertArrayEquals(r(0, 7), ScreenshotCuts.toggle(r(0, 10), 7, 10));
    }

    @Test
    public void aPartlyCutSelectionIsCutWhole() {
        assertArrayEquals(r(0, 8), ScreenshotCuts.toggle(r(0, 4), 2, 8));
        assertArrayEquals(r(1, 9, 10, 12), ScreenshotCuts.toggle(r(2, 4, 6, 8, 10, 12), 1, 9));
    }

    @Test
    public void touchingCutsMerge() {
        assertArrayEquals(r(0, 8), ScreenshotCuts.toggle(r(0, 4), 4, 8));
        assertArrayEquals(r(0, 12), ScreenshotCuts.toggle(r(0, 4, 8, 12), 4, 8));
    }

    @Test
    public void separateCutsStaySorted() {
        assertArrayEquals(r(1, 2, 5, 6, 9, 10), ScreenshotCuts.toggle(r(1, 2, 9, 10), 5, 6));
        assertArrayEquals(r(1, 2, 9, 10, 20, 30), ScreenshotCuts.toggle(r(1, 2, 9, 10), 20, 30));
        assertArrayEquals(r(0, 1, 2, 3), ScreenshotCuts.toggle(r(2, 3), 0, 1));
    }

    @Test
    public void anEmptySelectionChangesNothing() {
        assertArrayEquals(r(2, 5), ScreenshotCuts.toggle(r(2, 5), 7, 7));
        assertArrayEquals(r(2, 5), ScreenshotCuts.toggle(r(2, 5), 8, 3));
    }

    @Test
    public void coversOnlyWhenEveryCharacterIsCut() {
        assertTrue(ScreenshotCuts.covers(r(0, 10), 2, 8));
        assertFalse(ScreenshotCuts.covers(r(0, 4, 5, 10), 2, 8));
        assertFalse(ScreenshotCuts.covers(ScreenshotCuts.EMPTY, 0, 1));
    }

    @Test
    public void clampDropsWhatNoLongerFits() {
        assertArrayEquals(r(1, 4, 6, 8), ScreenshotCuts.clamp(r(1, 4, 6, 10, 12, 14), 8));
        assertArrayEquals(ScreenshotCuts.EMPTY, ScreenshotCuts.clamp(r(9, 12), 8));
    }
}
