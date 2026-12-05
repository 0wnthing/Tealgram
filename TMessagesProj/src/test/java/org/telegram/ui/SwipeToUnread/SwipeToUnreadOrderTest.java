package org.telegram.ui.SwipeToUnread;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

/** The order of the row: topics first (freshest first), chats in list order, muted ones last, the stock pull's pick first. */
public class SwipeToUnreadOrderTest {

    private static int[] order(boolean[] topic, int[] date, boolean[] muted, int preferred) {
        return SwipeToUnreadOrder.order(topic, date, muted, preferred, SwipeToUnreadOrder.LIMIT);
    }

    @Test
    public void chatsKeepTheChatListOrder() {
        final boolean[] no = {false, false, false};
        assertArrayEquals(new int[]{0, 1, 2}, order(no, new int[3], no, -1));
    }

    @Test
    public void mutedChatsGoLastInTheirOwnOrder() {
        final boolean[] topic = {false, false, false, false};
        final boolean[] muted = {true, false, true, false};
        assertArrayEquals(new int[]{1, 3, 0, 2}, order(topic, new int[4], muted, -1));
    }

    @Test
    public void thePreferredChatComesFirst() {
        final boolean[] topic = {false, false, false};
        final boolean[] muted = {false, false, false};
        assertArrayEquals(new int[]{2, 0, 1}, order(topic, new int[3], muted, 2));
    }

    @Test
    public void aMutedPreferredChatStaysWithTheMuted() {
        final boolean[] topic = {false, false, false};
        final boolean[] muted = {false, true, false};
        assertArrayEquals(new int[]{0, 2, 1}, order(topic, new int[3], muted, 1));
    }

    @Test
    public void topicsComeFirstFreshestFirst() {
        final boolean[] topic = {false, true, true, false, true};
        final int[] date = {0, 100, 300, 0, 200};
        final boolean[] muted = new boolean[5];
        assertArrayEquals(new int[]{2, 4, 1, 0, 3}, order(topic, date, muted, -1));
    }

    @Test
    public void mutedTopicsGoAfterUnmutedChats() {
        final boolean[] topic = {true, false, true};
        final int[] date = {500, 0, 100};
        final boolean[] muted = {true, false, false};
        assertArrayEquals(new int[]{2, 1, 0}, order(topic, date, muted, -1));
    }

    @Test
    public void aTopicIsNeverThePreferredChat() {
        final boolean[] topic = {false, true};
        final int[] date = {0, 10};
        final boolean[] muted = new boolean[2];
        assertArrayEquals(new int[]{1, 0}, order(topic, date, muted, 1));
    }

    @Test
    public void theRowIsCappedAfterOrdering() {
        final boolean[] topic = new boolean[4];
        final boolean[] muted = {true, false, false, false};
        assertArrayEquals(new int[]{1, 2}, SwipeToUnreadOrder.order(topic, new int[4], muted, -1, 2));
    }

    @Test
    public void nothingToOffer() {
        assertArrayEquals(new int[0], order(new boolean[0], new int[0], new boolean[0], -1));
    }
}
