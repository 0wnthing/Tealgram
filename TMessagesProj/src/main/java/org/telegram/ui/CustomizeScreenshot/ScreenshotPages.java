/*
 * Customize Screenshot: hide whole messages or cut out phrases before sharing a screenshot of a chat.
 *
 * Concept and original Telegram-iOS implementation by patso_o (https://t.me/patso_o),
 * https://github.com/patsoooo/Telegram-Customize-Screenshot. Ported to Telegram for Android; see README.md next to
 * this file.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.CustomizeScreenshot;

/**
 * How the messages are split into images. An image is as tall as its messages and at most {@code maxHeight}; the
 * messages that don't fit go to the next image. A message (or an album) is never split: one taller than
 * {@code maxHeight} gets an image of its own, as tall as it is. Pure, so it is unit-tested.
 */
public final class ScreenshotPages {

    private ScreenshotPages() {
    }

    /**
     * @param tops    the top of each item, top to bottom (items don't overlap: {@code bottoms[i] <= tops[i + 1]})
     * @param bottoms the bottom of each item
     * @return the index of the first item of each page; empty when there are no items
     */
    public static int[] split(int[] tops, int[] bottoms, int maxHeight) {
        final int count = tops == null ? 0 : Math.min(tops.length, bottoms.length);
        if (count == 0) {
            return new int[0];
        }
        final int[] starts = new int[count];
        int pages = 0;
        int i = 0;
        while (i < count) {
            starts[pages++] = i;
            final int pageTop = tops[i];
            int j = i + 1;
            while (j < count && bottoms[j] - pageTop <= maxHeight) {
                j++;
            }
            i = j;
        }
        final int[] out = new int[pages];
        System.arraycopy(starts, 0, out, 0, pages);
        return out;
    }

    /** The number of items on page {@code page}. */
    public static int itemsOnPage(int[] starts, int itemCount, int page) {
        final int end = page + 1 < starts.length ? starts[page + 1] : itemCount;
        return end - starts[page];
    }
}
