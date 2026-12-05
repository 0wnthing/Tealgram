/*
 * Reply Without Scrolling, after riveaux's concept (https://github.com/riveauxmia/telegram-reply-without-scrolling).
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.ReplyWithoutScrolling;

/** The decisions of Reply Without Scrolling, free of Android so they can be unit tested. */
public final class ReplyStayMath {

    /** What a send does. */
    public static final int STOCK = 0;
    /** The chat stays where it is (the keyboard closes). */
    public static final int STAY = 1;
    /** The chat stays where it is and the original gets a "Your reply" plate. */
    public static final int STAY_WITH_PLATE = 2;

    private ReplyStayMath() {
    }

    /**
     * Whether the original of a reply is far: the distance from the top of its bubble to the bottom of the newest message
     * is larger than the list's visible height without the keyboard (the keyboard closes after the send). An original
     * that is not on screen, or a newest message that is not laid out, counts as far.
     */
    public static boolean isFar(boolean sourceFound, float sourceTop, boolean newestFound, float newestBottom, float visibleHeightWithoutKeyboard) {
        if (!sourceFound || !newestFound) {
            return true;
        }
        return newestBottom - sourceTop > visibleHeightWithoutKeyboard;
    }

    /**
     * What a send does, as in the concept:
     * <ul>
     * <li>a reply to a far original stays, and the original gets the plate;</li>
     * <li>a reply to a near original is today's send (the chat goes to its end, where both are seen);</li>
     * <li>a plain message stays when the chat is away from its end, otherwise it is today's send.</li>
     * </ul>
     */
    public static int decide(boolean isReply, boolean far, boolean atEnd) {
        if (isReply) {
            return far ? STAY_WITH_PLATE : STOCK;
        }
        return atEnd ? STOCK : STAY;
    }

    /**
     * The extra unread counter of the "scroll down" button: one more for a message that stays, only when the button
     * already shows a counter (it is visual only and goes away with the counter when the chat reaches its end).
     */
    public static int counterAfterStay(int counter) {
        return counter > 0 ? counter + 1 : counter;
    }

    /**
     * The same when the sent messages were added to the loaded list: the stock code has already counted every new
     * message, the sent ones included ({@code after}), so they are taken back out and the send counts once, and only when
     * the counter was showing before ({@code before > 0}).
     */
    public static int counterAfterStay(int before, int after, int sent) {
        final int others = Math.max(0, after - before - sent);
        return before + others + (before > 0 && sent > 0 ? 1 : 0);
    }

    /**
     * How many replies a plate counts: an album sent as a reply is one reply. {@code groupIds[i]} is 0 for a single
     * message.
     */
    public static int countReplies(long[] groupIds, int size) {
        int count = 0;
        for (int i = 0; i < size; i++) {
            final long group = groupIds[i];
            boolean seen = false;
            if (group != 0) {
                for (int j = 0; j < i; j++) {
                    if (groupIds[j] == group) {
                        seen = true;
                        break;
                    }
                }
            }
            if (!seen) {
                count++;
            }
        }
        return count;
    }
}
