package org.telegram.ui.ProfileV2;

/**
 * The music's dance and the night club (Telegram-iOS {@code ProfileMusicClub}): while this peer's analysed music plays,
 * the club channel goes to 1 (in over 0.9 s, out over 0.6 s); the page turns it into the groove (every profile: the
 * avatar's pulse, the drops' dance) and the night (a coloured profile only: the dim, the light pools, the neon).
 */
public final class ProfileMusicClub {

    private ProfileMusicClub() {
    }

    /** How long the club channel takes to come in or leave, no bounce. */
    public static double duration(boolean isOn) {
        return isOn ? 0.9 : 0.6;
    }

    /**
     * How much the music is "in force": the club channel, times the drops' {@code shown} (edit mode, search,
     * selection), less as the photo expands (gone between 5 % and 60 %), and less as the page scrolls the drops in (gone
     * at their gone suction, from half of it). Android measures the scroll as the orbits' suction.
     */
    public static double groove(double club, double shown, double expand, double suction) {
        final double photo = ProfileCurve.smooth(ProfileCurve.ramp(Math.min(Math.max(expand, 0.0), 1.0), 0.05, 0.6));
        final double gone = ProfileGiftPlacement.GONE_SUCTION;
        final double scrolled = ProfileCurve.smooth(ProfileCurve.ramp(suction, gone * 0.5, gone));
        return Math.max(0.0, club) * Math.min(Math.max(shown, 0.0), 1.0) * (1.0 - photo) * (1.0 - scrolled);
    }

    /** How much the profile is in the night club: the groove on a coloured profile; a standard one is never dimmed. */
    public static double night(double groove, boolean isColorful) {
        return isColorful ? groove : 0.0;
    }

    /** The avatar's scale on the beat: 5 % of the ripple at the avatar, times the groove; still under Reduce Motion. */
    public static double avatarPulseScale(double ripple, double groove, boolean reduceMotion) {
        if (reduceMotion || groove <= 0.001) {
            return 1.0;
        }
        return 1.0 + 0.05 * ripple * groove;
    }

    /**
     * The beat's flash without gifts: the backdrop's centre (Android's header gradient has its second colour there), 30 %
     * towards white; white on a standard profile.
     */
    public static int flashFallback(boolean isColorful, int centerColor) {
        if (!isColorful) {
            return 0xFFFFFFFF;
        }
        final int r = (centerColor >> 16) & 0xFF;
        final int g = (centerColor >> 8) & 0xFF;
        final int b = centerColor & 0xFF;
        return 0xFF000000 | (Math.round(r + (255 - r) * 0.3f) << 16) | (Math.round(g + (255 - g) * 0.3f) << 8) | Math.round(b + (255 - b) * 0.3f);
    }
}
