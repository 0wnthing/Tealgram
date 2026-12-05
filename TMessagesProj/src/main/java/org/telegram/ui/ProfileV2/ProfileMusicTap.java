package org.telegram.ui.ProfileV2;

import android.os.Process;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DispatchQueue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The music player's audio as analysis frames, on demand (Telegram-iOS {@code MediaPlayerAudioFeatureTap}: no second
 * decode of the file, the player hands over what it decodes). While nobody listens the player's sink only reads a
 * counter. While someone does, each decoded buffer the sink takes is mixed to mono on the playback thread and copied to
 * this tap's queue, where the frames are made, stamped with the stream's time (the buffer's presentation time); a jump
 * in the stream (a seek, a new track, the start of a listener) starts the extraction over. The frames come ahead of what
 * is heard: the sink takes them as it fills its buffer.
 * <p>
 * The sink also reports where the playout is ({@link #heardTime()}), on the same clock as the frames: the renderer's.
 */
public final class ProfileMusicTap {

    public interface Listener {
        /** On the main thread: frames in the stream's order, {@code framesPerSecond} of them a second. */
        void onFrames(ArrayList<ProfileAudioFeatureExtractor.Frame> frames, double framesPerSecond);
    }

    private ProfileMusicTap() {
    }

    private static final AtomicInteger listenerCount = new AtomicInteger();
    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private static DispatchQueue queue;

    // On the queue.
    private static ProfileAudioFeatureExtractor extractor;
    private static long nextSampleIndex = Long.MIN_VALUE;

    // The playout, from the playback thread.
    private static final Object positionLock = new Object();
    private static long positionUs = Long.MIN_VALUE;
    private static long positionStampNs;
    private static boolean playing;
    private static float speed = 1f;

    /** Someone listens: the sink copies its buffers. Read on the playback thread for every buffer. */
    public static boolean isActive() {
        return listenerCount.get() > 0;
    }

    /** On the main thread. */
    public static void addListener(Listener listener) {
        if (listeners.addIfAbsent(listener)) {
            if (listenerCount.getAndIncrement() == 0) {
                if (queue == null) {
                    queue = new DispatchQueue("ProfileMusicTap", true, Process.THREAD_PRIORITY_BACKGROUND);
                }
                // A new start of listening begins a new stream.
                queue.postRunnable(() -> nextSampleIndex = Long.MIN_VALUE);
            }
        }
    }

    /** On the main thread. */
    public static void removeListener(Listener listener) {
        if (listeners.remove(listener)) {
            listenerCount.decrementAndGet();
        }
    }

    /**
     * From the playback thread: a decoded buffer (PCM, {@code channels} interleaved) at {@code presentationTimeUs}. The
     * buffer is read from its position without being consumed.
     */
    static void feed(ByteBuffer buffer, long presentationTimeUs, boolean isFloat, int channels, int sampleRate) {
        final DispatchQueue queue = ProfileMusicTap.queue;
        if (queue == null || channels <= 0 || sampleRate <= 0) {
            return;
        }
        final ByteBuffer data = buffer.duplicate().order(ByteOrder.nativeOrder());
        final int bytesPerSample = isFloat ? 4 : 2;
        final int count = data.remaining() / (bytesPerSample * channels);
        if (count <= 0) {
            return;
        }
        final float[] mono = new float[count];
        final float scale = isFloat ? 1f / channels : 1f / (32768f * channels);
        int p = data.position();
        for (int i = 0; i < count; i++) {
            float sum = 0f;
            for (int c = 0; c < channels; c++) {
                if (isFloat) {
                    sum += data.getFloat(p);
                } else {
                    sum += data.getShort(p);
                }
                p += bytesPerSample;
            }
            mono[i] = sum * scale;
        }
        final long sampleIndex = Math.round(presentationTimeUs * (double) sampleRate / 1e6);
        queue.postRunnable(() -> process(mono, sampleIndex, sampleRate));
    }

    /** From the playback thread: a seek or a new stream; the next buffer starts the extraction over. */
    static void flush() {
        final DispatchQueue queue = ProfileMusicTap.queue;
        if (queue != null) {
            queue.postRunnable(() -> nextSampleIndex = Long.MIN_VALUE);
        }
        synchronized (positionLock) {
            positionUs = Long.MIN_VALUE;
        }
    }

    private static void process(float[] mono, long sampleIndex, int sampleRate) {
        if (!isActive()) {
            return;
        }
        if (extractor == null || extractor.sampleRate != sampleRate) {
            extractor = new ProfileAudioFeatureExtractor(sampleRate);
            nextSampleIndex = Long.MIN_VALUE;
        }
        // The stream goes on by the samples fed; only a jump over 20 ms (a seek) starts it over: a buffer's time is
        // rounded by the container's timebase.
        final long start;
        if (nextSampleIndex != Long.MIN_VALUE && Math.abs(nextSampleIndex - sampleIndex) <= sampleRate / 50) {
            start = nextSampleIndex;
        } else {
            start = sampleIndex;
            extractor.reset(sampleIndex / (double) sampleRate);
        }
        nextSampleIndex = start + mono.length;
        final ArrayList<ProfileAudioFeatureExtractor.Frame> frames = new ArrayList<>();
        extractor.append(mono, 0, mono.length, frames);
        if (!frames.isEmpty()) {
            final double framesPerSecond = extractor.framesPerSecond();
            AndroidUtilities.runOnUIThread(() -> {
                for (Listener listener : listeners) {
                    listener.onFrames(frames, framesPerSecond);
                }
            });
        }
    }

    /** From the playback thread: the playout's position as the renderer reads it. */
    static void reportPosition(long us) {
        if (us == Long.MIN_VALUE) {
            return;
        }
        synchronized (positionLock) {
            positionUs = us;
            positionStampNs = System.nanoTime();
        }
    }

    static void reportPlaying(boolean isPlaying) {
        synchronized (positionLock) {
            if (playing && !isPlaying && positionUs != Long.MIN_VALUE) {
                positionUs += (long) ((System.nanoTime() - positionStampNs) / 1000L * speed);
                positionStampNs = System.nanoTime();
            }
            playing = isPlaying;
            if (isPlaying) {
                positionStampNs = System.nanoTime();
            }
        }
    }

    static void reportSpeed(float playbackSpeed) {
        synchronized (positionLock) {
            speed = playbackSpeed > 0f ? playbackSpeed : 1f;
        }
    }

    /** What the listener hears now (seconds, on the frames' clock), or NaN before the sink has said. */
    public static double heardTime() {
        synchronized (positionLock) {
            if (positionUs == Long.MIN_VALUE) {
                return Double.NaN;
            }
            double us = positionUs;
            if (playing) {
                // The renderer reads the position about every 10 ms: between, it runs on.
                us += Math.min(System.nanoTime() - positionStampNs, 200_000_000L) / 1000.0 * speed;
            }
            return us / 1e6;
        }
    }
}
