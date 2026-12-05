package org.telegram.ui.ProfileV2;

import java.util.List;

/**
 * The music analysed as it plays (Telegram-iOS {@code ProfileMusicLiveAnalysis}): no second decode of the track, the
 * player hands over what it decodes ({@link ProfileMusicTap}). The player decodes ahead of what is heard, so the frames
 * arrive before their time. It keeps the last 24 s; every second it fits the tempo and the phase on the last 10 s.
 * <ul>
 * <li>The grid stays continuous under the position: a fit within 4 % of the tempo moves the period and the phase only
 * 30 % of the way, keeping the beat nearest the playhead where it was; a different tempo is taken once two fits agree.</li>
 * <li>The bass and the energy are smoothed as the frames arrive, against a normalisation re-fitted each second and eased,
 * so they do not step.</li>
 * <li>A jump in the stream's time (a seek, a new track) starts over.</li>
 * </ul>
 * Android's player decodes a few hundred milliseconds ahead where iOS's decodes about 2 s: the lead is the source's to
 * set ({@link #lead}).
 */
public final class ProfileMusicLiveAnalysis {

    private static final class Grid {
        double period;
        double anchor;
        int anchorIndex;
        int barPhase;

        Grid(double period, double anchor, int anchorIndex, int barPhase) {
            this.period = period;
            this.anchor = anchor;
            this.anchorIndex = anchorIndex;
            this.barPhase = barPhase;
        }

        int index(double t) {
            return anchorIndex + (int) Math.floor((t - anchor) / period + 1e-9);
        }

        double time(int k) {
            return anchor + (k - anchorIndex) * period;
        }
    }

    private static final double KEEP_SECONDS = 24.0;
    private static final double WINDOW_SECONDS = 10.0;
    private static final double INTERVAL = 1.0;
    /** About 2.4 s: the least a fit reads (the whole-track analysis's 200 frames, and a margin). */
    static final int MINIMUM_FRAMES = 210;

    public final double framesPerSecond;
    /** How far ahead of what is heard the player decodes (seconds): the grid is kept continuous at the playhead. */
    public double lead = 0.5;

    private int count;
    private double[] times = new double[0];
    private float[] bassDB = new float[0];
    private float[] levelDB = new float[0];
    private float[] flux = new float[0];
    /** The smoothed envelopes, from the first fit on (they need its normalisation). */
    private float[] bass = new float[0];
    private float[] energy = new float[0];
    private int smoothedCount;
    private float[] bassRange;
    private float[] levelRange;
    private float bassValue;
    private float energyValue;
    private Grid grid;
    private double pendingPeriod;
    private int pendingCount;
    /** The last fit's onsets: the beats' strengths. */
    private double onsetStart;
    private float[] onset;
    private double lastFitTime = Double.NEGATIVE_INFINITY;

    public ProfileMusicLiveAnalysis(double framesPerSecond) {
        this.framesPerSecond = framesPerSecond;
    }

    /** The tempo the grid keeps (bpm), or 0 before there is one. */
    public double tempo() {
        return grid != null ? 60.0 / grid.period : 0.0;
    }

    /** The newest frame's time, or NaN without one. */
    public double newestTime() {
        return count > 0 ? times[count - 1] : Double.NaN;
    }

    public void reset() {
        count = 0;
        smoothedCount = 0;
        bassRange = null;
        levelRange = null;
        bassValue = 0f;
        energyValue = 0f;
        grid = null;
        pendingCount = 0;
        onset = null;
        lastFitTime = Double.NEGATIVE_INFINITY;
    }

    private void ensureCapacity(int size) {
        if (times.length >= size) {
            return;
        }
        final int capacity = Math.max(size, times.length * 2 + 64);
        times = java.util.Arrays.copyOf(times, capacity);
        bassDB = java.util.Arrays.copyOf(bassDB, capacity);
        levelDB = java.util.Arrays.copyOf(levelDB, capacity);
        flux = java.util.Arrays.copyOf(flux, capacity);
        bass = java.util.Arrays.copyOf(bass, capacity);
        energy = java.util.Arrays.copyOf(energy, capacity);
    }

    /** The player's frames, in the stream's order. */
    public void append(List<ProfileAudioFeatureExtractor.Frame> frames) {
        final double rate = framesPerSecond;
        for (int f = 0; f < frames.size(); f++) {
            final ProfileAudioFeatureExtractor.Frame frame = frames.get(f);
            if (count > 0) {
                final double dt = frame.time - times[count - 1];
                if (dt <= 0.5 / rate || dt > 0.25) {
                    reset();
                }
            }
            ensureCapacity(count + 1);
            times[count] = frame.time;
            bassDB[count] = frame.bassDB;
            levelDB[count] = frame.levelDB;
            flux[count] = frame.flux;
            count++;
            smoothPending();
        }
        // Keep the last 24 s, dropped in blocks.
        final int keep = (int) (KEEP_SECONDS * rate);
        if (count > keep + 256) {
            final int drop = count - keep;
            final int remaining = count - drop;
            System.arraycopy(times, drop, times, 0, remaining);
            System.arraycopy(bassDB, drop, bassDB, 0, remaining);
            System.arraycopy(levelDB, drop, levelDB, 0, remaining);
            System.arraycopy(flux, drop, flux, 0, remaining);
            final int smoothedDrop = Math.min(drop, smoothedCount);
            System.arraycopy(bass, smoothedDrop, bass, 0, smoothedCount - smoothedDrop);
            System.arraycopy(energy, smoothedDrop, energy, 0, smoothedCount - smoothedDrop);
            smoothedCount -= smoothedDrop;
            count = remaining;
        }
        if (count > 0 && times[count - 1] - lastFitTime >= INTERVAL && count >= MINIMUM_FRAMES) {
            fit();
        }
    }

    /** Smooths the frames not smoothed yet, once a normalisation exists. */
    private void smoothPending() {
        if (bassRange == null || levelRange == null) {
            return;
        }
        final double rate = framesPerSecond;
        while (smoothedCount < count) {
            final int i = smoothedCount;
            bassValue = ProfileBeatMath.smoothStep(bassValue, ProfileBeatMath.normalized(bassDB[i], bassRange), 0.02, 0.18, rate);
            energyValue = ProfileBeatMath.smoothStep(energyValue, ProfileBeatMath.normalized(levelDB[i], levelRange), 0.05, 0.4, rate);
            bass[i] = bassValue;
            energy[i] = energyValue;
            smoothedCount++;
        }
    }

    private void fit() {
        final double rate = framesPerSecond;
        final int end = count;
        final int start = Math.max(0, end - (int) (WINDOW_SECONDS * rate));
        final double now = times[end - 1];
        lastFitTime = now;

        // The normalisation over everything kept, eased after the first.
        final float[] newBass = ProfileBeatMath.range(bassDB, 0, count);
        final float[] newLevel = ProfileBeatMath.range(levelDB, 0, count);
        if (bassRange != null && levelRange != null) {
            bassRange = new float[] { bassRange[0] + (newBass[0] - bassRange[0]) * 0.3f, bassRange[1] + (newBass[1] - bassRange[1]) * 0.3f };
            levelRange = new float[] { levelRange[0] + (newLevel[0] - levelRange[0]) * 0.3f, levelRange[1] + (newLevel[1] - levelRange[1]) * 0.3f };
        } else {
            bassRange = newBass;
            levelRange = newLevel;
            smoothPending();
        }

        final float[] values = ProfileBeatMath.onsetEnvelope(flux, start, end, rate);
        final double windowStart = times[start];
        onsetStart = windowStart;
        onset = values;
        final int lag = ProfileBeatMath.tempoLag(values, rate);
        if (lag < 0) {
            return;
        }
        final double[] fitted = ProfileBeatMath.combFit(values, lag);
        final double period = fitted[0] / rate;
        final double anchor = windowStart + fitted[1] / rate;
        // The player decodes ahead of what is heard: the grid is kept continuous there, under the playhead, not at the
        // newest frame.
        final boolean isNew = grid == null;
        updateGrid(period, anchor, Math.max(windowStart, now - lead));

        // The strong beat of each bar: the one of four with the most bass, over the window.
        if (grid != null) {
            final float[] sums = new float[4];
            final int first = grid.index(windowStart) + 1;
            final int last = grid.index(now);
            for (int k = first; k <= last; k++) {
                final int i = frameIndex(grid.time(k));
                if (i >= 0 && i < smoothedCount) {
                    sums[((k % 4) + 4) % 4] += bass[i];
                }
            }
            // The strong beat moves only for a clearly stronger one (15 %), so the accent does not hop between fits.
            int best = 0;
            for (int b = 1; b < 4; b++) {
                if (sums[b] > sums[best]) {
                    best = b;
                }
            }
            if (isNew || sums[best] > sums[grid.barPhase] * 1.15f) {
                grid.barPhase = best;
            }
        }
    }

    private void updateGrid(double period, double anchor, double now) {
        if (grid == null) {
            grid = new Grid(period, anchor, 0, 0);
            pendingCount = 0;
            return;
        }
        final int k = grid.index(now);
        final double beat = grid.time(k);
        if (Math.abs(period / grid.period - 1.0) < 0.04) {
            // The fit's beat nearest the grid's, and the grid moved 30 % of the way to it.
            final double fitted = anchor + Math.rint((beat - anchor) / period) * period;
            grid.period += (period - grid.period) * 0.3;
            grid.anchor = beat + (fitted - beat) * 0.3;
            grid.anchorIndex = k;
            pendingCount = 0;
        } else {
            if (pendingCount > 0 && Math.abs(period / pendingPeriod - 1.0) < 0.04) {
                pendingPeriod = period;
                pendingCount++;
            } else {
                pendingPeriod = period;
                pendingCount = 1;
            }
            if (pendingCount >= 2) {
                // A new tempo: the fit's grid from its beat at or before now, the count going on.
                final double fitted = anchor + Math.floor((now - anchor) / period) * period;
                grid = new Grid(period, fitted, k, grid.barPhase);
                pendingCount = 0;
            }
        }
    }

    /** The frame at or before {@code t}, or -1. */
    private int frameIndex(double t) {
        if (count == 0 || t < times[0]) {
            return -1;
        }
        int lo = 0;
        int hi = count - 1;
        while (lo < hi) {
            final int mid = (lo + hi + 1) / 2;
            if (times[mid] <= t) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo;
    }

    private float strength(double t) {
        if (onset == null) {
            return 0.5f;
        }
        final double x = (t - onsetStart) * framesPerSecond;
        if (!(x >= 0.0 && x < onset.length - 1)) {
            return 0.5f;
        }
        return Math.min(Math.max(ProfileBeatMath.at(onset, x), Math.max(ProfileBeatMath.at(onset, x - 1), ProfileBeatMath.at(onset, x + 1))), 1f);
    }

    /**
     * The music at {@code t} seconds into the stream; null where nothing is known (before the first fit, outside the
     * frames kept, before a seek's place has its own music).
     */
    public ProfileMusicPulse sample(double t) {
        if (grid == null) {
            return null;
        }
        final int i = frameIndex(t);
        if (i < 0 || i + 1 >= smoothedCount) {
            return null;
        }
        final float f = (float) Math.min(Math.max((t - times[i]) / Math.max(times[i + 1] - times[i], 1e-6), 0.0), 1.0);
        final double b = bass[i] * (1f - f) + bass[i + 1] * f;
        final double e = energy[i] * (1f - f) + energy[i + 1] * f;
        final int k = grid.index(t);
        final double first = times[0];
        // The beat at or before `t` and the two before it, while they are in the music kept.
        final double[] beatTimes = new double[3];
        final float[] accents = new float[3];
        int n = 0;
        for (int j = k - 2; j <= k; j++) {
            final double time = grid.time(j);
            if (time < first) {
                continue;
            }
            beatTimes[n] = time;
            accents[n] = ProfileBeatMath.accent(((j % 4) + 4) % 4 == grid.barPhase, strength(time));
            n++;
        }
        if (n == 0) {
            final ProfileMusicPulse pulse = new ProfileMusicPulse();
            pulse.bass = b;
            pulse.energy = e;
            return pulse;
        }
        return ProfileBeatMath.pulse(t, b, e, beatTimes, accents, n - 1, k, grid.period);
    }
}
