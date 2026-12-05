/*
 * Multi-Action Swipe: after Reply, keep the finger down and slide up for Forward or down for Copy / Save / Add to
 * Favorites / Save to Files.
 *
 * Concept and original Telegram-Android and Telegram-iOS implementation by riveaux (https://t.me/riveaux),
 * https://github.com/riveauxmia/telegram-multi-action-swipe. Adapted to this codebase; see README.md next to this file.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.MultiActionSwipe;

import android.content.SharedPreferences;

import org.telegram.messenger.BuildVars;
import org.telegram.messenger.MessagesController;

/**
 * The switch for Multi-Action Swipe. When it is off, swiping a message left is today's swipe-to-reply, untouched:
 * <ul>
 * <li>the server's kill switch, {@code android_killswitch_disable_multi_action_swipe} in the app configuration
 * ({@code AppGlobalConfig.multiActionSwipeKillswitch}), read at the start of every swipe;</li>
 * <li>a local switch, {@link #setLocallyDisabled}, in the debug menu, for testing the fallback on a device.</li>
 * </ul>
 */
public final class MultiActionSwipe {

    private static final String DISABLED_KEY = "multiActionSwipeDisabled";

    private MultiActionSwipe() {
    }

    /** Whether a swipe starting now on {@code account} gets the extra actions. */
    public static boolean isEnabled(int account) {
        if (isLocallyDisabled()) {
            return false;
        }
        try {
            return !MessagesController.getInstance(account).config.multiActionSwipeKillswitch.get();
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
