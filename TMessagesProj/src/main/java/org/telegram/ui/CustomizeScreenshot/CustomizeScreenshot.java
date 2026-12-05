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

import android.content.SharedPreferences;

import org.telegram.messenger.BuildVars;
import org.telegram.messenger.MessagesController;

/**
 * The switch for Customize Screenshot. When it is off, a screenshot of a chat shows nothing, as before:
 * <ul>
 * <li>the server's kill switch, {@code android_killswitch_disable_customize_screenshot} in the app configuration
 * ({@code AppGlobalConfig.customizeScreenshotKillswitch}), read at each screenshot;</li>
 * <li>a local switch, {@link #setLocallyDisabled}, in the debug menu, for testing on a device.</li>
 * </ul>
 */
public final class CustomizeScreenshot {

    private static final String DISABLED_KEY = "customizeScreenshotDisabled";

    private CustomizeScreenshot() {
    }

    /** Whether a screenshot taken now on {@code account} may offer "Customize". */
    public static boolean isEnabled(int account) {
        if (isLocallyDisabled()) {
            return false;
        }
        try {
            return !MessagesController.getInstance(account).config.customizeScreenshotKillswitch.get();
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
