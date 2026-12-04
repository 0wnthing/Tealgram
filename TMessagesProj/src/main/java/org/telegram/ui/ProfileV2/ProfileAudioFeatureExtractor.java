package org.telegram.ui.ProfileV2;

import java.util.ArrayList;

/**
 * An audio stream's analysis frames as it goes (Telegram-iOS {@code AudioFeatureExtractor}): an FFT of 2048 with a hop
 * of 512 (86 frames a second at 44.1 kHz), a Hann window. Each frame has the power of the bass (30-160 Hz) and of the
 * whole band up to 9 kHz in dB, and the spectral flux (the rise of the log magnitudes since the previous frame). Only
 * less than a frame of samples is kept, never the stream. A seek or a new stream starts it over ({@link #reset}).
 * <p>
 * iOS takes its magnitudes from vDSP's packed real FFT, which are twice a standard DFT's: they are doubled here so the
 * decibels and the flux match.
 */
public final class ProfileAudioFeatureExtractor {

    public static final int FRAME_LENGTH = 2048;
    public static final int HOP = 512;
    private static final int HALF = FRAME_LENGTH / 2;
    private static final int LOG2 = 11;

    /** One analysis frame, at {@code time} seconds into the stream (the frame's first sample). */
    public static final class Frame {
        public final double time;
        public final float bassDB;
        public final float levelDB;
        public final float flux;

        public Frame(double time, float bassDB, float levelDB, float flux) {
            this.time = time;
            this.bassDB = bassDB;
            this.levelDB = levelDB;
            this.flux = flux;
        }
    }

    public final double sampleRate;
    private final int bassLo;
    private final int bassHi;
    private final int topBin;
    private final float[] window = new float[FRAME_LENGTH];
    private final double[] re = new double[FRAME_LENGTH];
    private final double[] im = new double[FRAME_LENGTH];
    private final double[] cos = new double[HALF];
    private final double[] sin = new double[HALF];
    private final int[] reversed = new int[FRAME_LENGTH];
    private final float[] previous = new float[HALF];
    /** Samples not yet past every frame that reads them; {@code consumed} of them are behind the next frame's start. */
    private float[] pending = new float[FRAME_LENGTH * 4];
    private int pendingCount;
    private int consumed;
    /** The stream's time at {@code pending[0]}. */
    private double pendingStartTime;

    public ProfileAudioFeatureExtractor(double sampleRate) {
        if (!(sampleRate > 0.0)) {
            throw new IllegalArgumentException("sampleRate");
        }
        this.sampleRate = sampleRate;
        final double binHz = sampleRate / FRAME_LENGTH;
        bassLo = Math.max((int) (30.0 / binHz), 1);
        bassHi = Math.max((int) (160.0 / binHz), 2);
        topBin = Math.min((int) (9000.0 / binHz), HALF - 1);
        // vDSP_HANN_NORM: 0.5·(1 − cos(2πn/N)).
        for (int n = 0; n < FRAME_LENGTH; n++) {
            window[n] = (float) (0.5 * (1.0 - Math.cos(2.0 * Math.PI * n / FRAME_LENGTH)));
        }
        for (int k = 0; k < HALF; k++) {
            cos[k] = Math.cos(-2.0 * Math.PI * k / FRAME_LENGTH);
            sin[k] = Math.sin(-2.0 * Math.PI * k / FRAME_LENGTH);
        }
        for (int i = 0; i < FRAME_LENGTH; i++) {
            reversed[i] = Integer.reverse(i) >>> (32 - LOG2);
        }
    }

    /** Frames a second. */
    public double framesPerSecond() {
        return sampleRate / HOP;
    }

    /** The samples held now (a bound on memory, for the tests). */
    public int bufferedSampleCount() {
        return pendingCount;
    }

    /** The stream time the next sample continues from. */
    public double nextSampleTime() {
        return pendingStartTime + pendingCount / sampleRate;
    }

    /** Starts over at {@code time}: the samples held and the previous spectrum are dropped. */
    public void reset(double time) {
        pendingCount = 0;
        consumed = 0;
        pendingStartTime = time;
        for (int i = 0; i < HALF; i++) {
            previous[i] = 0f;
        }
    }

    /** Mono samples continuing the stream; the frames they complete are added to {@code out}. */
    public void append(float[] samples, int offset, int count, ArrayList<Frame> out) {
        if (pendingCount + count > pending.length) {
            int size = pending.length;
            while (size < pendingCount + count) {
                size *= 2;
            }
            final float[] grown = new float[size];
            System.arraycopy(pending, 0, grown, 0, pendingCount);
            pending = grown;
        }
        System.arraycopy(samples, offset, pending, pendingCount, count);
        pendingCount += count;
        while (consumed + FRAME_LENGTH <= pendingCount) {
            final double time = pendingStartTime + consumed / sampleRate;
            out.add(process(consumed, time));
            consumed += HOP;
        }
        // Drop what every frame is past, so the buffer stays under a frame and a hop or so.
        if (consumed >= FRAME_LENGTH) {
            System.arraycopy(pending, consumed, pending, 0, pendingCount - consumed);
            pendingCount -= consumed;
            pendingStartTime += consumed / sampleRate;
            consumed = 0;
        }
    }

    /** The whole of {@code samples}; the frames they complete. */
    public ArrayList<Frame> append(float[] samples) {
        final ArrayList<Frame> out = new ArrayList<>();
        append(samples, 0, samples.length, out);
        return out;
    }

    /** One frame's features: the bass and the level in dB, the spectral flux. */
    private Frame process(int start, double time) {
        for (int n = 0; n < FRAME_LENGTH; n++) {
            final int r = reversed[n];
            re[r] = pending[start + n] * window[n];
            im[r] = 0.0;
        }
        // An in-place radix-2 FFT on the bit-reversed input.
        for (int size = 2; size <= FRAME_LENGTH; size <<= 1) {
            final int halfSize = size >> 1;
            final int step = FRAME_LENGTH / size;
            for (int i = 0; i < FRAME_LENGTH; i += size) {
                for (int j = 0; j < halfSize; j++) {
                    final double wr = cos[j * step];
                    final double wi = sin[j * step];
                    final int a = i + j;
                    final int b = a + halfSize;
                    final double tr = re[b] * wr - im[b] * wi;
                    final double ti = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - tr;
                    im[b] = im[a] - ti;
                    re[a] += tr;
                    im[a] += ti;
                }
            }
        }
        float low = 0f;
        float all = 0f;
        float rise = 0f;
        for (int k = 1; k <= topBin; k++) {
            final float m = (float) (2.0 * Math.sqrt(re[k] * re[k] + im[k] * im[k]));
            final float power = m * m;
            all += power;
            if (k >= bassLo && k <= bassHi) {
                low += power;
            }
            final float l = (float) Math.log1p(m);
            rise += Math.max(0f, l - previous[k]);
            previous[k] = l;
        }
        return new Frame(time, (float) (10.0 * Math.log10(low + 1e-6)), (float) (10.0 * Math.log10(all + 1e-6)), rise);
    }
}
