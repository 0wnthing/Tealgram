/*
 * Swipe to Unread Chats. Concept and original Telegram-iOS implementation by riveaux (https://t.me/riveaux),
 * https://github.com/riveauxmia/telegram-swipe-to-unread-chats. Ported to Telegram for Android; see README.md.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.SwipeToUnread;

import java.util.ArrayList;
import java.util.Collections;

/**
 * The order of the row of unread chats, kept free of Android and Telegram types so it can be unit-tested.
 * <p>
 * As upstream: the chats in the order of the chat list the chat was opened from (pinned first, then the freshest), muted
 * ones after all the others, and the chat the stock pull would have offered (the next unread channel) first when it is
 * not muted. Here the unread topics of the forum the chat belongs to come before the chats (the freshest first), since
 * the stock pull in a topic offers the next topic.
 */
public final class SwipeToUnreadOrder {

    /** At most this many chats in the row (upstream: 30). */
    public static final int LIMIT = 30;

    private SwipeToUnreadOrder() {
    }

    /**
     * @param isTopic   per entry: a topic of the current forum (sorted by {@code date}) or a chat (kept in list order)
     * @param date      per entry: the date of the last message, used for topics only
     * @param muted     per entry: notifications are off
     * @param preferred the index of the entry the stock pull would offer, or -1
     * @param limit     the most entries to return
     * @return indices into the arrays, in row order
     */
    public static int[] order(boolean[] isTopic, int[] date, boolean[] muted, int preferred, int limit) {
        final int n = muted.length;
        final ArrayList<Integer> topics = new ArrayList<>();
        final ArrayList<Integer> chats = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            (isTopic[i] ? topics : chats).add(i);
        }
        // stable: topics of the same date keep the order they came in
        Collections.sort(topics, (a, b) -> Integer.compare(date[b], date[a]));
        if (preferred >= 0 && preferred < n && !isTopic[preferred] && !muted[preferred]) {
            chats.remove((Integer) preferred);
            chats.add(0, preferred);
        }
        final ArrayList<Integer> result = new ArrayList<>(n);
        for (int pass = 0; pass < 2; pass++) {
            final boolean wantMuted = pass == 1;
            for (int i : topics) {
                if (muted[i] == wantMuted) {
                    result.add(i);
                }
            }
            for (int i : chats) {
                if (muted[i] == wantMuted) {
                    result.add(i);
                }
            }
        }
        final int count = Math.max(0, Math.min(limit, result.size()));
        final int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            out[i] = result.get(i);
        }
        return out;
    }
}
