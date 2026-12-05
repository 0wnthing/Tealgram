package org.telegram.ui.CustomizeScreenshot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Messages go to the next image when they don't fit; a message is never split. */
public class ScreenshotPagesTest {

    @Test
    public void noMessagesNoImages() {
        assertEquals(0, ScreenshotPages.split(new int[0], new int[0], 100).length);
    }

    @Test
    public void everythingFitsOnOneImage() {
        assertArrayEquals(new int[]{0}, ScreenshotPages.split(new int[]{0, 30, 60}, new int[]{28, 58, 100}, 100));
    }

    @Test
    public void whatDoesNotFitGoesToTheNextImage() {
        // 0..28, 30..58, 60..101: the third ends past 100
        assertArrayEquals(new int[]{0, 2}, ScreenshotPages.split(new int[]{0, 30, 60}, new int[]{28, 58, 101}, 100));
    }

    @Test
    public void aTallMessageGetsAnImageOfItsOwn() {
        assertArrayEquals(new int[]{0, 1, 2}, ScreenshotPages.split(new int[]{0, 20, 300}, new int[]{18, 290, 320}, 100));
    }

    @Test
    public void pagesStartAtTheirFirstMessage() {
        // each page measures from its own first message, not from the top of the list
        final int[] tops = {0, 50, 100, 150, 200};
        final int[] bottoms = {40, 90, 140, 190, 240};
        final int[] starts = ScreenshotPages.split(tops, bottoms, 100);
        assertArrayEquals(new int[]{0, 2, 4}, starts);
        assertEquals(2, ScreenshotPages.itemsOnPage(starts, 5, 0));
        assertEquals(1, ScreenshotPages.itemsOnPage(starts, 5, 2));
    }
}
