/*
 * Reply Without Scrolling: the chat stays where it is after you send, and a reply to a message far up shows under it.
 *
 * Concept and original Telegram-iOS implementation by riveaux (https://t.me/riveaux),
 * https://github.com/riveauxmia/telegram-reply-without-scrolling. Written anew for Telegram-Android; see README.md next
 * to this file.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.ReplyWithoutScrolling;

import android.content.SharedPreferences;

import org.telegram.messenger.BuildVars;
import org.telegram.messenger.MessagesController;

/**
 * The switch for Reply Without Scrolling. When it is off, sending scrolls the chat to its end as today and no message
 * gets a "Your reply" plate:
 * <ul>
 * <li>the server's kill switch, {@code android_killswitch_disable_reply_without_scrolling} in the app configuration
 * ({@code AppGlobalConfig.replyWithoutScrollingKillswitch}), read at every send and every bind of a message;</li>
 * <li>a local switch, {@link #setLocallyDisabled}, in the debug menu, for testing the fallback on a device.</li>
 * </ul>
 */
public final class ReplyWithoutScrolling {

    private static final String DISABLED_KEY = "replyWithoutScrollingDisabled";

    private ReplyWithoutScrolling() {
    }

    /** Whether a send on {@code account} keeps the chat in place and whether plates are drawn. */
    public static boolean isEnabled(int account) {
        if (isLocallyDisabled()) {
            return false;
        }
        try {
            return !MessagesController.getInstance(account).config.replyWithoutScrollingKillswitch.get();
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
