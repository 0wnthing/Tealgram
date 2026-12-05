/*
 * Swipe to Unread Chats: pull up at the end of any chat to preview a chat with new messages, swipe through the
 * previews or slide along the avatars, then tap to open it.
 *
 * Concept and original Telegram-iOS implementation by riveaux (https://t.me/riveaux),
 * https://github.com/riveauxmia/telegram-swipe-to-unread-chats. Ported to Telegram for Android; see README.md next to
 * this file.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.SwipeToUnread;

import android.content.SharedPreferences;

import org.telegram.messenger.BuildVars;
import org.telegram.messenger.MessagesController;

/**
 * The switch for Swipe to Unread Chats. When it is off, pulling up at the end of a chat is today's pull to the next
 * unread channel (in channels) or topic (in topics), untouched, and other chats have no pull at all:
 * <ul>
 * <li>the server's kill switch, {@code android_killswitch_disable_swipe_to_unread} in the app configuration
 * ({@code AppGlobalConfig.swipeToUnreadKillswitch}), read at the start of every pull;</li>
 * <li>a local switch, {@link #setLocallyDisabled}, in the debug menu, for testing the fallback on a device.</li>
 * </ul>
 */
public final class SwipeToUnread {

    private static final String DISABLED_KEY = "swipeToUnreadDisabled";

    private SwipeToUnread() {
    }

    /** Whether a pull starting now on {@code account} may open the panel of unread chats. */
    public static boolean isEnabled(int account) {
        if (isLocallyDisabled()) {
            return false;
        }
        try {
            return !MessagesController.getInstance(account).config.swipeToUnreadKillswitch.get();
        } catch (Exception e) {
            return true;
        }
    }

    public static boolean isLocallyDisabled() {
        // the switch is in the debug menu of debug builds only: a release build never reads it, so a stale switch can't keep the feature off
        return BuildVars.DEBUG_VERSION && MessagesController.getGlobalMainSettings().getBoolean(DISABLED_KEY, false);
    }

    public static void setLocallyDisabled(boolean disabled) {
        final SharedPreferences.Editor editor = MessagesController.getGlobalMainSettings().edit();
        if (disabled) {
            editor.putBoolean(DISABLED_KEY, true);
        } else {
            editor.remove(DISABLED_KEY);
        }
        editor.apply();
    }
}
