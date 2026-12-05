package org.telegram.ui.ProfileV2;

import android.content.SharedPreferences;

import org.telegram.messenger.BuildVars;
import org.telegram.messenger.MessagesController;

/**
 * Profile v2 on Android: a port of Telegram-iOS's Profile v2 profile screen, starting with its gifts orbiting the avatar
 * ({@link ProfileGiftOrbitsView}). Today's profile is the fallback, as on iOS:
 * <ul>
 * <li>the server's kill switch, {@code android_killswitch_disable_profile_v2} in the app configuration (iOS:
 * {@code ios_killswitch_disable_profile_v2}), read at every profile open, so it takes effect at the next open;</li>
 * <li>a local switch, {@link #setLocallyDisabled}, for testing the fallback on a device.</li>
 * </ul>
 */
public final class ProfileV2 {

    private static final String DISABLED_KEY = "profileV2Disabled";

    private ProfileV2() {
    }

    /** Whether the profile opening now on {@code account} is Profile v2. */
    public static boolean isEnabled(int account) {
        if (isLocallyDisabled()) {
            return false;
        }
        try {
            return !MessagesController.getInstance(account).config.profileV2Killswitch.get();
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
