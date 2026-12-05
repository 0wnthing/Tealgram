package org.telegram.ui.ProfileV2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** The beat analysis, ported from Telegram-iOS {@code ProfileMusicAnalysisTests}. */
public class ProfileMusicAnalysisTest {

    private static final double RATE = 44100.0;

    /** A click track: a 20 ms burst of low tone and noise every beat, over a quiet hum. */
    static float[] clickTrack(double seconds, double bpm) {
        final int count = (int) (seconds * RATE);
        final float[] samples = new float[count];
        final double period = 60.0 / bpm;
        long seed = 1;
        for (int i = 0; i < count; i++) {
            final double t = i / RATE;
            samples[i] = (float) (0.02 * Math.sin(2.0 * Math.PI * 220.0 * t));
            final double since = t % period;
            if (since < 0.02) {
                seed = seed * 6364136223846793005L + 1442695040888963407L;
                final double noise = (seed >>> 11) / (double) (1L << 53) - 0.5;
                final double envelope = 1.0 - since / 0.02;
                samples[i] += (float) (envelope * (0.8 * Math.sin(2.0 * Math.PI * 80.0 * t) + 0.4 * noise));
            }
        }
        return samples;
    }

    private static float[] concat(float[] a, float[] b) {
        final float[] r = new float[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private static ArrayList<ProfileAudioFeatureExtractor.Frame> liveFrames(float[] samples, double startTime) {
        final ProfileAudioFeatureExtractor extractor = new ProfileAudioFeatureExtractor(RATE);
        extractor.reset(startTime);
        return extractor.append(samples);
    }

    private interface Probe {
        void probe(double newest);
    }

    /** Feeds the frames half a second at a time; after each step the probe sees the newest frame's time. */
    private static void feed(ProfileMusicLiveAnalysis live, List<ProfileAudioFeatureExtractor.Frame> frames, Probe probe) {
        final int step = 43;
        for (int i = 0; i < frames.size(); ) {
            final int end = Math.min(frames.size(), i + step);
            live.append(frames.subList(i, end));
            probe.probe(frames.get(end - 1).time);
            i = end;
        }
    }

    /** iOS's player decodes 2 s ahead; the live tests read the analysis there, as iOS's do. */
    private static ProfileMusicLiveAnalysis live() {
        final ProfileMusicLiveAnalysis live = new ProfileMusicLiveAnalysis(RATE / 512.0);
        live.lead = 2.0;
        return live;
    }

    @Test
    public void fft_matchesDirectDft() {
        // A tone in bin 20 at full scale: its magnitude (vDSP's scale: twice the DFT's) under a Hann window is N/2.
        final int n = ProfileAudioFeatureExtractor.FRAME_LENGTH;
        final float[] tone = new float[n];
        for (int i = 0; i < n; i++) {
            tone[i] = (float) Math.sin(2.0 * Math.PI * 20.0 * i / n);
        }
        final ProfileAudioFeatureExtractor extractor = new ProfileAudioFeatureExtractor(RATE);
        final ArrayList<ProfileAudioFeatureExtractor.Frame> frames = extractor.append(tone);
        assertEquals(1, frames.size());
        // Bins 19-21 hold the tone under the Hann window: (N/4)² + 2·(N/8)² of power at vDSP's scale.
        final double expected = 10.0 * Math.log10(Math.pow(n / 2.0, 2) + 2.0 * Math.pow(n / 4.0, 2));
        assertEquals(expected, frames.get(0).levelDB, 0.05);
    }

    @Test
    public void clickTrack_120bpm() {
        final ProfileMusicAnalysis analysis = ProfileMusicAnalysis.of(clickTrack(30.0, 120.0), RATE);
        assertNotNull(analysis);
        assertEquals(120.0, analysis.tempo, 2.0);
        assertTrue(analysis.beats.length > 50);
        for (int i = 1; i < Math.min(analysis.beats.length, 20); i++) {
            assertEquals(0.5, analysis.beats[i] - analysis.beats[i - 1], 0.02);
        }
    }

    @Test
    public void short_isNull() {
        assertNull(ProfileMusicAnalysis.of(new float[44100], RATE));
    }

    @Test
    public void sample_beatShape() {
        final ProfileMusicAnalysis analysis = ProfileMusicAnalysis.of(clickTrack(30.0, 120.0), RATE);
        assertNotNull(analysis);
        assertTrue(analysis.beats.length > 10);
        final double beat = analysis.beats[8];
        final ProfileMusicPulse early = analysis.sample(beat + 0.02);
        final ProfileMusicPulse peak = analysis.sample(beat + 0.08);
        final ProfileMusicPulse late = analysis.sample(beat + 0.4);
        assertTrue(peak.beat > early.beat);
        assertTrue(peak.beat > late.beat);
        assertEquals(0.08, peak.since, 0.03);
        assertEquals(3, peak.recent.size());
        assertTrue(peak.bass <= 1.0);
        assertTrue(peak.energy >= 0.0);
    }

    @Test
    public void extractor_chunks_matchWholeArray() {
        final float[] samples = clickTrack(20.0, 120.0);
        final ProfileAudioFeatureExtractor whole = new ProfileAudioFeatureExtractor(RATE);
        final ArrayList<ProfileAudioFeatureExtractor.Frame> wholeFrames = whole.append(samples);
        final ProfileAudioFeatureExtractor chunked = new ProfileAudioFeatureExtractor(RATE);
        chunked.reset(0.0);
        final int[] sizes = { 1152, 4096, 333, 2048, 7000, 1 };
        final ArrayList<ProfileAudioFeatureExtractor.Frame> frames = new ArrayList<>();
        int maxBuffered = 0;
        for (int start = 0, index = 0; start < samples.length; index++) {
            final int end = Math.min(samples.length, start + sizes[index % sizes.length]);
            chunked.append(samples, start, end - start, frames);
            maxBuffered = Math.max(maxBuffered, chunked.bufferedSampleCount());
            start = end;
        }
        assertEquals(wholeFrames.size(), frames.size());
        for (int i = 0; i < frames.size(); i++) {
            assertEquals(wholeFrames.get(i).time, frames.get(i).time, 1e-9);
            assertEquals(wholeFrames.get(i).bassDB, frames.get(i).bassDB, 1e-3);
            assertEquals(wholeFrames.get(i).levelDB, frames.get(i).levelDB, 1e-3);
            assertEquals(wholeFrames.get(i).flux, frames.get(i).flux, 1e-3);
        }
        assertEquals(100.0 * 512.0 / RATE, frames.get(100).time, 1e-9);
        assertTrue(maxBuffered < 2048 + 7000 + 2048);
    }

    @Test
    public void duration_coversOnlyTheAnalysedSpan() {
        final ProfileMusicAnalysis analysis = ProfileMusicAnalysis.of(clickTrack(30.0, 120.0), RATE);
        assertNotNull(analysis);
        assertEquals(30.0, analysis.duration(), 0.1);
        assertTrue(analysis.covers(0.0));
        assertTrue(analysis.covers(29.5));
        assertTrue(!analysis.covers(analysis.duration() + 0.5));
        assertTrue(analysis.covers(-0.3));
        assertTrue(!analysis.covers(-1.5));
    }

    @Test
    public void live_steadyClick_gridHolds() {
        final ArrayList<ProfileAudioFeatureExtractor.Frame> frames = liveFrames(clickTrack(40.0, 120.0), 0.0);
        final ProfileMusicLiveAnalysis live = live();
        final ArrayList<Double> beatTimes = new ArrayList<>();
        feed(live, frames, newest -> {
            final double position = newest - 2.0;
            if (newest <= 6.0) {
                return;
            }
            final ProfileMusicPulse pulse = live.sample(position);
            if (pulse != null) {
                beatTimes.add(position - pulse.since);
            }
        });
        assertTrue(beatTimes.size() > 50);
        assertEquals(120.0, live.tempo(), 2.0);
        final double first = beatTimes.get(0);
        for (double beat : beatTimes) {
            final double k = Math.round((beat - first) / 0.5);
            assertEquals("beat at " + beat, k * 0.5, beat - first, 0.015);
        }
    }

    @Test
    public void live_startsAfterEnoughMusic() {
        final ArrayList<ProfileAudioFeatureExtractor.Frame> frames = liveFrames(clickTrack(10.0, 120.0), 0.0);
        final ProfileMusicLiveAnalysis live = live();
        live.append(frames.subList(0, 100));
        assertNull(live.sample(0.5));
        live.append(frames.subList(100, frames.size()));
        assertNotNull(live.sample(5.0));
        assertNull(live.sample(20.0));
    }

    @Test
    public void live_seekStartsOver() {
        final ProfileMusicLiveAnalysis live = live();
        live.append(liveFrames(clickTrack(15.0, 120.0), 0.0));
        assertNotNull(live.sample(10.0));
        live.append(liveFrames(clickTrack(1.0, 100.0), 60.0));
        assertNull(live.sample(10.0));
        assertNull(live.sample(60.5));
        live.append(liveFrames(clickTrack(9.0, 100.0), 61.0));
        assertNotNull(live.sample(66.0));
        assertEquals(100.0, live.tempo(), 3.0);
    }

    @Test
    public void live_tempoChange() {
        final ArrayList<ProfileAudioFeatureExtractor.Frame> frames = liveFrames(concat(clickTrack(20.0, 120.0), clickTrack(20.0, 100.0)), 0.0);
        final ProfileMusicLiveAnalysis live = live();
        final double[] tempoAt18 = { 0.0 };
        feed(live, frames, newest -> {
            if (Math.abs(newest - 18.0) < 0.3) {
                tempoAt18[0] = live.tempo();
            }
        });
        assertEquals(120.0, tempoAt18[0], 2.0);
        assertEquals(100.0, live.tempo(), 2.0);
    }

    @Test
    public void live_bassHasNoSteps() {
        final ArrayList<ProfileAudioFeatureExtractor.Frame> frames = liveFrames(clickTrack(30.0, 120.0), 0.0);
        final ProfileMusicLiveAnalysis live = live();
        final ArrayList<Double> values = new ArrayList<>();
        final double[] nextClick = { 8.0 };
        feed(live, frames, newest -> {
            while (nextClick[0] + 0.06 <= newest - 1.0) {
                final ProfileMusicPulse pulse = live.sample(nextClick[0] + 0.06);
                if (pulse != null) {
                    values.add(pulse.bass);
                }
                nextClick[0] += 0.5;
            }
        });
        assertTrue(values.size() > 30);
        for (int i = 1; i < values.size(); i++) {
            assertEquals("click " + i, values.get(i - 1), values.get(i), 0.08);
        }
    }

    /** Android's player decodes about half a second ahead: the grid still holds with the live default lead. */
    @Test
    public void live_shortLead_gridHolds() {
        final ArrayList<ProfileAudioFeatureExtractor.Frame> frames = liveFrames(clickTrack(30.0, 120.0), 0.0);
        final ProfileMusicLiveAnalysis live = new ProfileMusicLiveAnalysis(RATE / 512.0);
        final ArrayList<Double> beatTimes = new ArrayList<>();
        feed(live, frames, newest -> {
            final double position = newest - live.lead;
            if (newest <= 6.0) {
                return;
            }
            final ProfileMusicPulse pulse = live.sample(position);
            if (pulse != null) {
                beatTimes.add(position - pulse.since);
            }
        });
        assertTrue(beatTimes.size() > 30);
        final double first = beatTimes.get(0);
        for (double beat : beatTimes) {
            final double k = Math.round((beat - first) / 0.5);
            assertEquals("beat at " + beat, k * 0.5, beat - first, 0.015);
        }
    }

    @Test
    public void club_grooveAndNight() {
        assertEquals(1.0, ProfileMusicClub.groove(1.0, 1.0, 0.0, 0.0), 1e-9);
        assertEquals(0.0, ProfileMusicClub.groove(1.0, 1.0, 0.6, 0.0), 1e-9);
        assertEquals(0.0, ProfileMusicClub.groove(1.0, 1.0, 0.0, ProfileGiftPlacement.GONE_SUCTION), 1e-9);
        assertEquals(0.5, ProfileMusicClub.groove(1.0, 0.5, 0.0, 0.0), 1e-9);
        assertEquals(0.0, ProfileMusicClub.night(0.8, false), 1e-9);
        assertEquals(0.8, ProfileMusicClub.night(0.8, true), 1e-9);
        assertEquals(1.0, ProfileMusicClub.avatarPulseScale(0.5, 1.0, true), 1e-9);
        assertEquals(1.025, ProfileMusicClub.avatarPulseScale(0.5, 1.0, false), 1e-9);
    }
}
