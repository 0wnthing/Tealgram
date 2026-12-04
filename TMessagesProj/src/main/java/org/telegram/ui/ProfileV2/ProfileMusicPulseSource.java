package org.telegram.ui.ProfileV2;

import android.os.SystemClock;

import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;

import java.util.ArrayList;

/**
 * The music's pulse for the profile (Telegram-iOS {@code ProfileMusicPulseSource}): the frames of this peer's playing
 * track as the music player decodes it ({@link ProfileMusicTap}, on demand: no second decode of the track), analysed as
 * they come ({@link ProfileMusicLiveAnalysis}), sampled each frame at the playout's position. Where the analysis knows
 * nothing yet (the first seconds, just after a seek), no pulse: no club, no dance.
 */
public final class ProfileMusicPulseSource implements ProfileMusicTap.Listener {

    private final int currentAccount;
    private final long dialogId;
    private ProfileMusicLiveAnalysis live;
    /** This peer's playing track (its document), and the one the frames are subscribed for; 0 for none. */
    private long item;
    private long subscribedItem;
    /** The page is on screen and resumed: only then are the frames asked for. */
    private boolean isActive = true;
    /** The club holds while a fresh subscription catches up with the playhead: coming back to the page dipped it. */
    private double holdUntil;
    private boolean isPlaying;
    /** The analysis covered the position at the last step. */
    private boolean isCovered;
    /** How much the music is "on": it eases in with a playing, analysed track and out after. */
    private double level;
    /** Frames arrived: the page wakes its clock. */
    public Runnable onAnalysis;

    private ProfileOrbitPulse currentOrbit = ProfileOrbitPulse.SILENCE;
    private ProfileMusicPulse currentMusic = new ProfileMusicPulse();

    public ProfileMusicPulseSource(int currentAccount, long dialogId) {
        this.currentAccount = currentAccount;
        this.dialogId = dialogId;
    }

    private static double now() {
        return SystemClock.elapsedRealtime() / 1000.0;
    }

    /** Re-reads the music player: whether it plays this peer's saved music. On every player notification. */
    public void update() {
        final MediaController controller = MediaController.getInstance();
        final MessagesController.SavedMusicList list = controller.currentSavedMusicList;
        final MessageObject playing = controller.getPlayingMessageObject();
        final boolean isThisPeer = list != null && list.currentAccount == currentAccount && list.dialogId == dialogId
            && playing != null && playing.isMusic() && playing.getDocument() != null && controller.isPlayingMessage(playing);
        item = isThisPeer ? playing.getDocument().id : 0;
        isPlaying = isThisPeer && !controller.isMessagePaused();
        updateSubscription();
    }

    /** The page's visibility: off screen the frames are not asked for. */
    public void setActive(boolean active) {
        if (isActive != active) {
            isActive = active;
            updateSubscription();
        }
    }

    public void release() {
        isActive = false;
        item = 0;
        updateSubscription();
    }

    private void updateSubscription() {
        final long wanted = isActive ? item : 0;
        if (wanted == subscribedItem) {
            return;
        }
        final boolean isResuming = subscribedItem == 0 && wanted != 0;
        if (subscribedItem != 0) {
            ProfileMusicTap.removeListener(this);
        }
        subscribedItem = wanted;
        if (isResuming && isPlaying && level > 0.5) {
            holdUntil = now() + 1.0;
        }
        // Another item, or frames that stopped coming: the analysis starts over with the next ones.
        if (live != null) {
            live.reset();
        }
        isCovered = false;
        if (wanted != 0) {
            ProfileMusicTap.addListener(this);
        }
    }

    @Override
    public void onFrames(ArrayList<ProfileAudioFeatureExtractor.Frame> frames, double framesPerSecond) {
        if (subscribedItem == 0) {
            return;
        }
        if (live == null || Math.abs(live.framesPerSecond - framesPerSecond) > 1e-6) {
            live = new ProfileMusicLiveAnalysis(framesPerSecond);
        }
        // How far ahead of the playout the player decodes: the grid is kept continuous at the playhead.
        final double heard = ProfileMusicTap.heardTime();
        if (!Double.isNaN(heard) && !frames.isEmpty()) {
            final double lead = frames.get(frames.size() - 1).time - heard;
            if (lead >= 0.0 && lead < 4.0) {
                live.lead = lead;
            }
        }
        live.append(frames);
        if (onAnalysis != null) {
            onAnalysis.run();
        }
    }

    /** This peer's track has an analysis at the player's position (the last step's). */
    public boolean hasAnalysis() {
        return isCovered;
    }

    /** This peer's track plays and its analysis covers the position (or a fresh subscription is catching up). */
    public boolean isPlayingAnalysed() {
        return isPlaying && (isCovered || now() < holdUntil);
    }

    /** Whether the clock should keep running for the music. */
    public boolean needsFrames() {
        return (isPlaying && subscribedItem != 0) || level > 0.001;
    }

    public ProfileOrbitPulse orbitPulse() {
        return currentOrbit;
    }

    public ProfileMusicPulse musicPulse() {
        return currentMusic;
    }

    /**
     * The pulse this frame: the level eases (τ 0.35 s) to 1 while this peer's analysed track plays, to 0 otherwise; the
     * analysis is sampled at the playout's position.
     */
    public void step(double dt) {
        ProfileMusicPulse sample = null;
        if (live != null && subscribedItem != 0) {
            final double heard = ProfileMusicTap.heardTime();
            if (!Double.isNaN(heard)) {
                sample = live.sample(heard);
            }
        }
        isCovered = sample != null;
        final double target = isPlayingAnalysed() ? 1.0 : 0.0;
        level += (target - level) * (1.0 - Math.exp(-Math.min(Math.max(dt, 0.0), 0.1) / 0.35));
        if (level <= 0.001 || sample == null) {
            currentOrbit = ProfileOrbitPulse.SILENCE;
            currentMusic = new ProfileMusicPulse();
            return;
        }
        currentMusic = sample;
        currentOrbit = sample.toOrbit(level);
    }
}
