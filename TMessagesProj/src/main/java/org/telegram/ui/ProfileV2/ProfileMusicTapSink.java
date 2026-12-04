package org.telegram.ui.ProfileV2;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.ForwardingAudioSink;

import java.nio.ByteBuffer;

/**
 * The music player's audio sink with the profile's tap ({@link ProfileMusicTap}): it hands the decoded PCM, with its
 * presentation time, to the tap while someone listens, and reports the playout's position on the same clock.
 */
@UnstableApi
public final class ProfileMusicTapSink extends ForwardingAudioSink {

    private boolean isPcm;
    private boolean isFloat;
    private int channels;
    private int sampleRate;
    private ByteBuffer lastBuffer;
    private long lastPresentationTimeUs = Long.MIN_VALUE;

    public ProfileMusicTapSink(AudioSink sink) {
        super(sink);
    }

    @Override
    public void configure(AudioSink.AudioSinkConfig audioSinkConfig) throws ConfigurationException {
        final Format format = audioSinkConfig.format;
        isPcm = MimeTypes.AUDIO_RAW.equals(format.sampleMimeType) && (format.pcmEncoding == C.ENCODING_PCM_16BIT || format.pcmEncoding == C.ENCODING_PCM_FLOAT);
        isFloat = format.pcmEncoding == C.ENCODING_PCM_FLOAT;
        channels = format.channelCount;
        sampleRate = format.sampleRate;
        super.configure(audioSinkConfig);
    }

    @Override
    public boolean handleBuffer(ByteBuffer buffer, long presentationTimeUs, int encodedAccessUnitCount) throws InitializationException, WriteException {
        // A buffer the sink took only in part comes again: it is tapped once.
        if (isPcm && (buffer != lastBuffer || presentationTimeUs != lastPresentationTimeUs) && ProfileMusicTap.isActive()) {
            ProfileMusicTap.feed(buffer, presentationTimeUs, isFloat, channels, sampleRate);
        }
        lastBuffer = buffer;
        lastPresentationTimeUs = presentationTimeUs;
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount);
    }

    @Override
    public long getCurrentPositionUs(boolean sourceEnded) {
        final long position = super.getCurrentPositionUs(sourceEnded);
        if (position != CURRENT_POSITION_NOT_SET) {
            ProfileMusicTap.reportPosition(position);
        }
        return position;
    }

    @Override
    public void play() {
        super.play();
        ProfileMusicTap.reportPlaying(true);
    }

    @Override
    public void pause() {
        super.pause();
        ProfileMusicTap.reportPlaying(false);
    }

    @Override
    public void setPlaybackParameters(PlaybackParameters playbackParameters) {
        super.setPlaybackParameters(playbackParameters);
        ProfileMusicTap.reportSpeed(playbackParameters.speed);
    }

    @Override
    public void flush() {
        lastBuffer = null;
        lastPresentationTimeUs = Long.MIN_VALUE;
        ProfileMusicTap.flush();
        super.flush();
    }

    @Override
    public void reset() {
        lastBuffer = null;
        lastPresentationTimeUs = Long.MIN_VALUE;
        ProfileMusicTap.reportPlaying(false);
        ProfileMusicTap.flush();
        super.reset();
    }
}
