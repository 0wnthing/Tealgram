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
 * The cut-out ranges of one text, as a sorted list of disjoint, non-adjacent half-open ranges packed in an int array:
 * {@code [start0, end0, start1, end1, ...]}. Pure, so it is unit-tested.
 */
public final class ScreenshotCuts {

    public static final int[] EMPTY = new int[0];

    private ScreenshotCuts() {
    }

    /**
     * Cutting the same text again brings it back: when every character of {@code [start, end)} is already cut, the
     * range is restored (subtracted); otherwise it is cut (added, merged with what touches it).
     */
    public static int[] toggle(int[] ranges, int start, int end) {
        if (ranges == null) {
            ranges = EMPTY;
        }
        if (start < 0) {
            start = 0;
        }
        if (end <= start) {
            return ranges;
        }
        return covers(ranges, start, end) ? subtract(ranges, start, end) : add(ranges, start, end);
    }

    /** Whether every character of {@code [start, end)} is inside the ranges. */
    public static boolean covers(int[] ranges, int start, int end) {
        if (ranges == null || end <= start) {
            return false;
        }
        for (int i = 0; i + 1 < ranges.length; i += 2) {
            if (ranges[i] <= start && end <= ranges[i + 1]) {
                return true; // ranges are disjoint and never adjacent, so a covered range lies in one of them
            }
        }
        return false;
    }

    public static int[] add(int[] ranges, int start, int end) {
        if (ranges == null) {
            ranges = EMPTY;
        }
        if (end <= start) {
            return ranges;
        }
        final int[] out = new int[ranges.length + 2];
        int n = 0;
        int i = 0;
        // ranges ending before the new one starts (not touching it)
        while (i + 1 < ranges.length && ranges[i + 1] < start) {
            out[n++] = ranges[i];
            out[n++] = ranges[i + 1];
            i += 2;
        }
        // ranges overlapping or touching the new one merge into it
        int s = start, e = end;
        while (i + 1 < ranges.length && ranges[i] <= end) {
            s = Math.min(s, ranges[i]);
            e = Math.max(e, ranges[i + 1]);
            i += 2;
        }
        out[n++] = s;
        out[n++] = e;
        while (i + 1 < ranges.length) {
            out[n++] = ranges[i];
            out[n++] = ranges[i + 1];
            i += 2;
        }
        return trim(out, n);
    }

    public static int[] subtract(int[] ranges, int start, int end) {
        if (ranges == null || ranges.length == 0 || end <= start) {
            return ranges == null ? EMPTY : ranges;
        }
        final int[] out = new int[ranges.length + 2];
        int n = 0;
        for (int i = 0; i + 1 < ranges.length; i += 2) {
            final int s = ranges[i], e = ranges[i + 1];
            if (e <= start || s >= end) {
                out[n++] = s;
                out[n++] = e;
                continue;
            }
            if (s < start) {
                out[n++] = s;
                out[n++] = start;
            }
            if (e > end) {
                out[n++] = end;
                out[n++] = e;
            }
        }
        return trim(out, n);
    }

    /** The ranges that fit a text of {@code length} characters (a text can only get shorter by a new layout). */
    public static int[] clamp(int[] ranges, int length) {
        if (ranges == null || ranges.length == 0) {
            return EMPTY;
        }
        final int[] out = new int[ranges.length];
        int n = 0;
        for (int i = 0; i + 1 < ranges.length; i += 2) {
            final int s = Math.max(0, ranges[i]);
            final int e = Math.min(length, ranges[i + 1]);
            if (e > s) {
                out[n++] = s;
                out[n++] = e;
            }
        }
        return trim(out, n);
    }

    public static boolean isEmpty(int[] ranges) {
        return ranges == null || ranges.length < 2;
    }

    private static int[] trim(int[] array, int n) {
        if (n == 0) {
            return EMPTY;
        }
        if (n == array.length) {
            return array;
        }
        final int[] out = new int[n];
        System.arraycopy(array, 0, out, 0, n);
        return out;
    }
}
