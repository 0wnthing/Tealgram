package org.telegram.ui.ProfileV2;

import java.util.ArrayList;
import java.util.List;

/**
 * A whole track's beat analysis (Telegram-iOS {@code ProfileMusicAnalysis}, the prototype's {@code Analysis}), over the
 * stream's frames. The app analyses the music live as the player plays it ({@link ProfileMusicLiveAnalysis}); this is
 * the reference the tests check the steps against.
 */
public final class ProfileMusicAnalysis {

    /** Frames a second. */
    public final double rate;
    public final float[] bass;
    public final float[] energy;
    /** Seconds. */
    public final double[] beats;
    public final float[] accents;
    public final double tempo;

    /** The whole track at once (the tests' click tracks); null where there is too little music or no tempo. */
    public static ProfileMusicAnalysis of(float[] samples, double sampleRate) {
        final ProfileAudioFeatureExtractor extractor = new ProfileAudioFeatureExtractor(sampleRate);
        return of(extractor.append(samples), extractor.framesPerSecond());
    }

    public static ProfileMusicAnalysis of(List<ProfileAudioFeatureExtractor.Frame> frames, double rate) {
        final int n = frames.size();
        if (n <= 200) {
            return null;
        }
        final float[] bassDB = new float[n];
        final float[] levelDB = new float[n];
        final float[] flux = new float[n];
        for (int i = 0; i < n; i++) {
            bassDB[i] = frames.get(i).bassDB;
            levelDB[i] = frames.get(i).levelDB;
            flux[i] = frames.get(i).flux;
        }
        final float[] onset = ProfileBeatMath.onsetEnvelope(flux, 0, n, rate);
        final int lag = ProfileBeatMath.tempoLag(onset, rate);
        if (lag < 0) {
            return null;
        }
        return new ProfileMusicAnalysis(bassDB, levelDB, onset, lag, rate);
    }

    private static float[] smooth(float[] x, float[] range, double attack, double release, double rate) {
        final float[] y = new float[x.length];
        float v = 0f;
        for (int i = 0; i < x.length; i++) {
            v = ProfileBeatMath.smoothStep(v, ProfileBeatMath.normalized(x[i], range), attack, release, rate);
            y[i] = v;
        }
        return y;
    }

    private ProfileMusicAnalysis(float[] bassDB, float[] levelDB, float[] onset, int lag, double rate) {
        this.rate = rate;
        final float[] bass = smooth(bassDB, ProfileBeatMath.range(bassDB, 0, bassDB.length), 0.02, 0.18, rate);
        this.bass = bass;
        this.energy = smooth(levelDB, ProfileBeatMath.range(levelDB, 0, levelDB.length), 0.05, 0.4, rate);
        final double[] fit = ProfileBeatMath.combFit(onset, lag);
        final double period = fit[0];
        this.tempo = 60.0 * rate / period;

        final ArrayList<Double> beatList = new ArrayList<>();
        final ArrayList<Float> strength = new ArrayList<>();
        for (double x = fit[1]; x < onset.length - 1; x += period) {
            beatList.add(x / rate);
            strength.add(Math.min(Math.max(ProfileBeatMath.at(onset, x), Math.max(ProfileBeatMath.at(onset, x - 1), ProfileBeatMath.at(onset, x + 1))), 1f));
        }
        final double[] beats = new double[beatList.size()];
        for (int i = 0; i < beats.length; i++) {
            beats[i] = beatList.get(i);
        }
        // The strong beat of each bar: the one of four with the most bass.
        int barPhase = 0;
        float barBest = -1f;
        for (int b = 0; b < 4; b++) {
            float s = 0f;
            for (int i = b; i < beats.length; i += 4) {
                s += bass[Math.min((int) (beats[i] * rate), bass.length - 1)];
            }
            if (s > barBest) {
                barBest = s;
                barPhase = b;
            }
        }
        this.beats = beats;
        this.accents = new float[beats.length];
        for (int i = 0; i < beats.length; i++) {
            accents[i] = ProfileBeatMath.accent(i % 4 == barPhase, strength.get(i));
        }
    }

    /** Seconds of music the analysis read. */
    public double duration() {
        return bass.length / rate;
    }

    /** Whether {@code t} is inside the analysed music (a second before the start counts). */
    public boolean covers(double t) {
        return t >= -1.0 && t <= duration();
    }

    /** The music at {@code t} seconds into the track. */
    public ProfileMusicPulse sample(double t) {
        final ProfileMusicPulse pulse = new ProfileMusicPulse();
        final double x = t * rate;
        final int i = (int) x;
        if (x < 0 || i + 1 >= bass.length || beats.length == 0) {
            return pulse;
        }
        final float f = (float) (x - i);
        pulse.bass = bass[i] * (1f - f) + bass[i + 1] * f;
        pulse.energy = energy[i] * (1f - f) + energy[i + 1] * f;
        if (t < beats[0]) {
            return pulse;
        }
        int lo = 0;
        int hi = beats.length - 1;
        while (lo < hi) {
            final int mid = (lo + hi + 1) / 2;
            if (beats[mid] <= t) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return ProfileBeatMath.pulse(t, pulse.bass, pulse.energy, beats, accents, lo, lo, 60.0 / tempo);
    }
}
