package org.telegram.ui.ProfileV2;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.os.Build;
import android.view.Choreographer;
import android.view.View;

import org.telegram.messenger.NotificationCenter;

/**
 * The music's dance on the profile (Telegram-iOS {@code ProfilePageCore+Music}): one ticker on the display's clock steps
 * the pulse ({@link ProfileMusicPulseSource}) and the club channel, and writes the dance: the avatar's beat, the drops'
 * pulse and neon (the orbits read {@link #orbitPulse()} and {@code night}), and the club's light over the header's
 * backdrop ({@link #drawClubLight}). It never relayouts the page, and it sleeps while nothing plays.
 */
public final class ProfileMusicDance implements NotificationCenter.NotificationCenterDelegate {

    /** What the dance reads from the page each frame. */
    public interface Host {
        /** Edit mode, search or selection: the club fades out over 0.2 s. */
        boolean isMusicHidden();

        /** The photo's expansion, 0…1. */
        float musicExpand();

        /** The page's scroll as the orbits' suction, 0…1. */
        float musicSuction();

        /** A coloured profile: only there the night dims the backdrop. */
        boolean isColorful();

        /** The backdrop's centre colour (the flash's colour without gifts). */
        int backdropCenterColor();

        /** The avatar on the backdrop's view, in pixels: x, y of its centre and its radius. Returns false without one. */
        boolean avatarOnBackdrop(float[] out);

        /** Converts the orbits view's pixels to the backdrop view's: the offset (x, y). */
        void orbitsOffsetOnBackdrop(float[] out);
    }

    private final int currentAccount;
    private final Host host;
    private final ProfileMusicPulseSource pulse;
    private final ProfileClubLight clubLight;
    private final View backdropView;
    private final View avatarImage;
    private final ProfileGiftOrbitsView orbits;

    private double club;
    private double clubVelocity;
    private double shown = 1.0;
    private double groove;
    private double night;
    private boolean attached;
    private boolean ticking;
    private long lastFrameNs = -1;
    private final float[] avatar = new float[3];
    private final float[] offset = new float[2];
    private final float[] lights = new float[ProfileClubLight.MAX_DROPS * ProfileClubLight.STRIDE];
    private boolean avatarScaled;

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            ticking = false;
            final double dt = lastFrameNs >= 0 ? Math.min(Math.max((frameTimeNanos - lastFrameNs) / 1e9, 0.0), 0.1) : 0.0;
            lastFrameNs = frameTimeNanos;
            if (step(dt)) {
                scheduleFrame();
            } else {
                lastFrameNs = -1;
            }
        }
    };

    public ProfileMusicDance(int currentAccount, long dialogId, float pxPerPt, Host host, View backdropView, View avatarImage, ProfileGiftOrbitsView orbits) {
        this.currentAccount = currentAccount;
        this.host = host;
        this.backdropView = backdropView;
        this.avatarImage = avatarImage;
        this.orbits = orbits;
        pulse = new ProfileMusicPulseSource(currentAccount, dialogId);
        pulse.onAnalysis = this::wake;
        clubLight = new ProfileClubLight(pxPerPt);
        if (orbits != null) {
            orbits.pulseProvider = pulse::orbitPulse;
        }
    }

    public void attach() {
        if (attached) {
            return;
        }
        attached = true;
        final NotificationCenter center = NotificationCenter.getInstance(currentAccount);
        center.addObserver(this, NotificationCenter.messagePlayingDidStart);
        center.addObserver(this, NotificationCenter.messagePlayingPlayStateChanged);
        center.addObserver(this, NotificationCenter.messagePlayingDidReset);
        center.addObserver(this, NotificationCenter.messagePlayingDidSeek);
        pulse.update();
        wake();
    }

    public void detach() {
        if (!attached) {
            return;
        }
        attached = false;
        final NotificationCenter center = NotificationCenter.getInstance(currentAccount);
        center.removeObserver(this, NotificationCenter.messagePlayingDidStart);
        center.removeObserver(this, NotificationCenter.messagePlayingPlayStateChanged);
        center.removeObserver(this, NotificationCenter.messagePlayingDidReset);
        center.removeObserver(this, NotificationCenter.messagePlayingDidSeek);
        pulse.release();
        Choreographer.getInstance().removeFrameCallback(frameCallback);
        ticking = false;
        lastFrameNs = -1;
        club = 0.0;
        clubVelocity = 0.0;
        apply();
    }

    /** The page on screen (resumed) or not: off screen the player's frames are not asked for. */
    public void setActive(boolean active) {
        pulse.setActive(active && attached);
        if (active) {
            wake();
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        pulse.update();
        wake();
    }

    public ProfileOrbitPulse orbitPulse() {
        return pulse.orbitPulse();
    }

    /** The music started, stopped or a frame came: the ticker runs while there is something to do. */
    public void wake() {
        if (!attached || !needsFrames()) {
            return;
        }
        if (orbits != null) {
            orbits.wakeForMusic();
        }
        scheduleFrame();
    }

    private void scheduleFrame() {
        if (!ticking) {
            ticking = true;
            Choreographer.getInstance().postFrameCallback(frameCallback);
        }
    }

    private boolean needsFrames() {
        final double target = pulse.isPlayingAnalysed() ? 1.0 : 0.0;
        return pulse.needsFrames() || Math.abs(club - target) > 0.001 || Math.abs(clubVelocity) > 0.001
            || Math.abs(shown - (host.isMusicHidden() ? 0.0 : 1.0)) > 0.001;
    }

    /** One frame: the pulse, the club channel (a critically damped spring of 0.9 s in, 0.6 s out), the dance. */
    private boolean step(double dt) {
        pulse.step(dt);
        final boolean isOn = pulse.isPlayingAnalysed();
        final double target = isOn ? 1.0 : 0.0;
        final double omega = 2.0 * Math.PI / ProfileMusicClub.duration(isOn);
        final double step = Math.min(Math.max(dt, 0.0), 1.0 / 30.0);
        clubVelocity += (omega * omega * (target - club) - 2.0 * omega * clubVelocity) * step;
        club += clubVelocity * step;
        if (Math.abs(club - target) < 0.001 && Math.abs(clubVelocity) < 0.001) {
            club = target;
            clubVelocity = 0.0;
        }
        // Edit mode, search and selection fade the club over 0.2 s.
        final double shownTarget = host.isMusicHidden() ? 0.0 : 1.0;
        final double fade = Math.min(Math.max(dt, 0.0), 0.1) / 0.2;
        shown = shown < shownTarget ? Math.min(shownTarget, shown + fade) : Math.max(shownTarget, shown - fade);
        apply();
        return attached && needsFrames();
    }

    private static boolean reduceMotion() {
        return Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled();
    }

    /** The dance this frame: the avatar's beat, the drops' neon, the club's light. */
    private void apply() {
        groove = ProfileMusicClub.groove(club, shown, host.musicExpand(), host.musicSuction());
        night = ProfileMusicClub.night(groove, host.isColorful());
        final boolean reduceMotion = reduceMotion();
        final ProfileOrbitPulse frame = pulse.orbitPulse();

        // The avatar beats from its centre: 5 % of the ripple, times the groove.
        if (avatarImage != null) {
            final float scale = (float) ProfileMusicClub.avatarPulseScale(frame.ripple(0.0), groove, reduceMotion);
            if (scale != 1f || avatarScaled) {
                avatarImage.setPivotX(scale != 1f ? avatarImage.getWidth() / 2f : 0f);
                avatarImage.setPivotY(scale != 1f ? avatarImage.getHeight() / 2f : 0f);
                avatarImage.setScaleX(scale);
                avatarImage.setScaleY(scale);
                avatarScaled = scale != 1f;
            }
        }
        if (orbits != null) {
            orbits.night = (float) night;
        }

        // The club's light over the backdrop: the drops' pools and the beat's flash behind the avatar.
        int count = 0;
        if (night > 0.001 && orbits != null) {
            count = orbits.getClubLights(lights);
            host.orbitsOffsetOnBackdrop(offset);
            for (int i = 0; i < count; i++) {
                lights[i * ProfileClubLight.STRIDE] += offset[0];
                lights[i * ProfileClubLight.STRIDE + 1] += offset[1];
            }
        }
        if (!host.avatarOnBackdrop(avatar)) {
            avatar[0] = backdropView.getWidth() / 2f;
            avatar[1] = 0f;
            avatar[2] = 0f;
        }
        final boolean wasVisible = clubLight.isVisible();
        // The music scales the beat and the bass: the flash eases in with it. A steady dim under Reduce Motion.
        final float beat = reduceMotion ? 0f : (float) (frame.on * frame.beat);
        final float bass = reduceMotion ? 0f : (float) (frame.on * frame.bass);
        clubLight.update(avatar[0], avatar[1], avatar[2], (float) night, beat, bass,
            ProfileMusicClub.flashFallback(host.isColorful(), host.backdropCenterColor()), lights, count);
        if (wasVisible || clubLight.isVisible()) {
            backdropView.invalidate();
        }
    }

    /** How much the profile is in the night club now. */
    public double night() {
        return night;
    }

    /** From the backdrop view's draw, after the backdrop and before anything over it. */
    public void drawClubLight(Canvas canvas, float width, float height) {
        clubLight.draw(canvas, width, height);
    }
}
