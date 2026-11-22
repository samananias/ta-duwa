package ph.taduwa.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.projection.MediaProjection;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.view.Surface;

import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Dual-track hardware MediaCodec + AudioPlaybackCapture + MediaMuxer recorder
 * tuned to minimize gameplay FPS impact: native HAL sample rate (zero AudioFlinger
 * resampling), non-realtime KEY_PRIORITY=1 codecs, background thread priority, and
 * monotonic pause/resume PTS splicing.
 */
public final class InternalGameAudioRecorder {

    private static final int DEFAULT_SAMPLE_RATE_HZ = 48000;
    private static final int AUDIO_CHANNELS = 2;
    private static final int AUDIO_BITRATE_BPS = 128_000;
    private static final int DRAIN_TIMEOUT_US = 50_000;
    private static final long RESUME_KEYFRAME_WAIT_MS = 2_500L;
    private static final String KEY_MAX_FPS_TO_ENCODER = "max-fps-to-encoder";

    /**
     * Collapses wall-clock gaps across pause/resume cycles so muxed MP4
     * presentation timestamps stay monotonic and continuous without playback freeze.
     */
    static final class PausePtsAdjuster {
        private final long resumeStepUs;
        private long lastWrittenPtsUs = -1L;
        private long ptsOffsetUs = 0L;
        private boolean resyncPending = false;

        PausePtsAdjuster(long resumeStepUs) {
            this.resumeStepUs = Math.max(1L, resumeStepUs);
        }

        void markResumePending() {
            resyncPending = true;
        }

        long adjust(long rawPtsUs) {
            if (resyncPending) {
                if (lastWrittenPtsUs >= 0L) {
                    ptsOffsetUs = rawPtsUs - (lastWrittenPtsUs + resumeStepUs);
                }
                resyncPending = false;
            }
            long adjusted = rawPtsUs - ptsOffsetUs;
            if (adjusted <= lastWrittenPtsUs) {
                adjusted = lastWrittenPtsUs + 1L;
            }
            lastWrittenPtsUs = adjusted;
            return adjusted;
        }
    }

    private final Object muxerLock = new Object();
    private MediaCodec videoEncoder;
    private MediaCodec audioEncoder;
    private AudioRecord audioRecord;
    private MediaMuxer mediaMuxer;
    private Surface inputSurface;

    private MediaFormat pendingVideoFormat;
    private MediaFormat pendingAudioFormat;
    private int videoTrackIndex = -1;
    private int audioTrackIndex = -1;
    private boolean muxerStarted = false;
    private boolean audioTrackDisabled = false;
    private PausePtsAdjuster videoPtsAdjuster;
    private PausePtsAdjuster audioPtsAdjuster;
    private volatile long videoFramesWritten = 0L;
    private volatile boolean running = false;
    private volatile boolean paused = false;
    private volatile boolean awaitingResumeKeyframe = false;
    private volatile long resumeRequestedAtMs = 0L;

    private Thread videoDrainThread;
    private Thread audioPumpThread;

    public static int resolveNativeSampleRate(Context context) {
        if (context != null) {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                String raw = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE);
                if (raw != null) {
                    try {
                        int parsed = Integer.parseInt(raw.trim());
                        if (parsed == 44100 || parsed == 48000) {
                            return parsed;
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return DEFAULT_SAMPLE_RATE_HZ;
    }

    @SuppressLint("MissingPermission")
    public void prepare(
            Context context,
            MediaProjection projection,
            FileDescriptor outputFd,
            String preferredCodecName,
            int width,
            int height,
            int fps,
            int bitrateBps,
            boolean preferBaseline,
            int avcLevel) throws IOException {
        videoEncoder = configureVideoEncoder(
                preferredCodecName, width, height, fps, bitrateBps, preferBaseline, avcLevel);
        inputSurface = videoEncoder.createInputSurface();

        int sampleRateHz = resolveNativeSampleRate(context);
        long videoStepUs = Math.max(16_666L, 1_000_000L / Math.max(1, fps));
        long audioStepUs = Math.round((1_000_000.0 * 1024.0) / sampleRateHz);
        videoPtsAdjuster = new PausePtsAdjuster(videoStepUs);
        audioPtsAdjuster = new PausePtsAdjuster(audioStepUs);

        AudioPlaybackCaptureConfiguration captureConfig =
                new AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build();

        AudioFormat pcmFormat = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRateHz)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build();

        int minBuffer = AudioRecord.getMinBufferSize(
                sampleRateHz,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        int bufferSize = Math.max(minBuffer * 4, 32768);

        audioRecord = new AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(captureConfig)
                .setAudioFormat(pcmFormat)
                .setBufferSizeInBytes(bufferSize)
                .build();
        if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
            throw new IOException("AudioPlaybackCapture initialization failed");
        }

        audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        MediaFormat audioFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRateHz,
                AUDIO_CHANNELS);
        audioFormat.setInteger(
                MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        audioFormat.setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE_BPS);
        audioFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufferSize);
        audioFormat.setInteger(MediaFormat.KEY_PRIORITY, 1);
        audioEncoder.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);

        mediaMuxer = new MediaMuxer(outputFd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
    }

    public Surface getInputSurface() {
        return inputSurface;
    }

    public void start() {
        paused = false;
        awaitingResumeKeyframe = false;
        running = true;
        audioEncoder.start();
        audioRecord.startRecording();
        audioPumpThread = new Thread(this::pumpAudioLoop, "TaDuwa-AudioPump");
        audioPumpThread.start();

        videoEncoder.start();
        videoDrainThread = new Thread(this::drainVideoLoop, "TaDuwa-VideoDrain");
        videoDrainThread.start();
    }

    public void pause() {
        if (!running || paused) {
            return;
        }
        paused = true;
    }

    public void resume() {
        if (!running || !paused) {
            return;
        }
        resumeRequestedAtMs = SystemClock.elapsedRealtime();
        awaitingResumeKeyframe = true;
        synchronized (muxerLock) {
            if (videoPtsAdjuster != null) {
                videoPtsAdjuster.markResumePending();
            }
            if (audioPtsAdjuster != null) {
                audioPtsAdjuster.markResumePending();
            }
        }
        paused = false;
        if (videoEncoder != null) {
            try {
                Bundle params = new Bundle();
                params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                videoEncoder.setParameters(params);
            } catch (RuntimeException ignored) {
            }
        }
    }

    public boolean stopAndRelease() {
        paused = false;
        awaitingResumeKeyframe = false;
        running = false;
        if (videoEncoder != null) {
            try {
                videoEncoder.signalEndOfInputStream();
            } catch (RuntimeException ignored) {
            }
        }
        if (audioRecord != null) {
            try {
                audioRecord.stop();
            } catch (RuntimeException ignored) {
            }
        }
        synchronized (muxerLock) {
            audioTrackDisabled = true;
            tryStartMuxerLocked();
            muxerLock.notifyAll();
        }
        joinQuietly(videoDrainThread, 2000L);
        joinQuietly(audioPumpThread, 1500L);

        boolean validOutput;
        synchronized (muxerLock) {
            validOutput = muxerStarted && videoFramesWritten > 0L;
            if (mediaMuxer != null) {
                if (muxerStarted) {
                    try {
                        mediaMuxer.stop();
                    } catch (RuntimeException ignored) {
                        validOutput = false;
                    }
                }
                try {
                    mediaMuxer.release();
                } catch (RuntimeException ignored) {
                }
                mediaMuxer = null;
            }
            muxerStarted = false;
        }

        releaseQuietly();
        return validOutput;
    }

    public void releaseQuietly() {
        if (audioRecord != null) {
            try {
                audioRecord.release();
            } catch (RuntimeException ignored) {
            }
            audioRecord = null;
        }
        if (audioEncoder != null) {
            try {
                audioEncoder.stop();
            } catch (RuntimeException ignored) {
            }
            try {
                audioEncoder.release();
            } catch (RuntimeException ignored) {
            }
            audioEncoder = null;
        }
        if (videoEncoder != null) {
            try {
                videoEncoder.stop();
            } catch (RuntimeException ignored) {
            }
            try {
                videoEncoder.release();
            } catch (RuntimeException ignored) {
            }
            videoEncoder = null;
        }
        if (inputSurface != null) {
            try {
                inputSurface.release();
            } catch (RuntimeException ignored) {
            }
            inputSurface = null;
        }
        synchronized (muxerLock) {
            if (mediaMuxer != null) {
                try {
                    mediaMuxer.release();
                } catch (RuntimeException ignored) {
                }
                mediaMuxer = null;
            }
        }
    }

    private static MediaCodec configureVideoEncoder(
            String preferredCodecName,
            int width,
            int height,
            int fps,
            int bitrateBps,
            boolean preferBaseline,
            int avcLevel) throws IOException {
        MediaCodec codec = createVideoCodec(preferredCodecName);
        if (tryConfigureVideo(codec, width, height, fps, bitrateBps, preferBaseline, avcLevel, true)) {
            return codec;
        }
        codec.reset();
        if (preferBaseline && tryConfigureVideo(codec, width, height, fps, bitrateBps, false, avcLevel, true)) {
            return codec;
        }
        codec.reset();
        if (tryConfigureVideo(codec, width, height, fps, bitrateBps, false, avcLevel, false)) {
            return codec;
        }
        codec.release();
        throw new IOException("Unable to configure hardware H.264 encoder");
    }

    private static MediaCodec createVideoCodec(String preferredCodecName) throws IOException {
        if (preferredCodecName != null
                && !preferredCodecName.isEmpty()
                && !"system-default".equals(preferredCodecName)
                && !"default-avc".equals(preferredCodecName)) {
            try {
                return MediaCodec.createByCodecName(preferredCodecName);
            } catch (IOException | IllegalArgumentException ignored) {
            }
        }
        return MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
    }

    private static boolean tryConfigureVideo(
            MediaCodec codec,
            int width,
            int height,
            int fps,
            int bitrateBps,
            boolean applyBaseline,
            int avcLevel,
            boolean applyTuningHints) {
        try {
            MediaFormat fmt = createVideoFormat(
                    width, height, fps, bitrateBps, applyBaseline, avcLevel, applyTuningHints);
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static MediaFormat createVideoFormat(
            int width,
            int height,
            int fps,
            int bitrateBps,
            boolean applyBaseline,
            int avcLevel,
            boolean applyTuningHints) {
        MediaFormat fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps);
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        if (applyTuningHints) {
            fmt.setInteger(MediaFormat.KEY_PRIORITY, 1);
            fmt.setFloat(KEY_MAX_FPS_TO_ENCODER, (float) fps);
        }
        if (applyBaseline) {
            fmt.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
            fmt.setInteger(MediaFormat.KEY_LEVEL, avcLevel);
        }
        return fmt;
    }

    private void drainVideoLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long formatReceivedAtMs = 0L;
        while (true) {
            int outIndex;
            try {
                outIndex = videoEncoder.dequeueOutputBuffer(info, DRAIN_TIMEOUT_US);
            } catch (RuntimeException ex) {
                break;
            }

            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (formatReceivedAtMs > 0L
                        && !muxerStarted
                        && (System.currentTimeMillis() - formatReceivedAtMs) > 800L) {
                    synchronized (muxerLock) {
                        audioTrackDisabled = true;
                        tryStartMuxerLocked();
                    }
                }
                if (!running && formatReceivedAtMs == 0L) {
                    break;
                }
                continue;
            }

            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized (muxerLock) {
                    pendingVideoFormat = videoEncoder.getOutputFormat();
                    formatReceivedAtMs = System.currentTimeMillis();
                    tryStartMuxerLocked();
                }
                continue;
            }

            if (outIndex >= 0) {
                ByteBuffer buf = videoEncoder.getOutputBuffer(outIndex);
                if (buf != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                    boolean dropFrame = paused;
                    if (!dropFrame && awaitingResumeKeyframe) {
                        boolean isKeyFrame = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                        boolean timedOut = (SystemClock.elapsedRealtime() - resumeRequestedAtMs)
                                > RESUME_KEYFRAME_WAIT_MS;
                        if (isKeyFrame || timedOut) {
                            awaitingResumeKeyframe = false;
                        } else {
                            dropFrame = true;
                        }
                    }
                    if (!dropFrame) {
                        synchronized (muxerLock) {
                            waitForMuxerReadyLocked(formatReceivedAtMs);
                            if (muxerStarted && videoTrackIndex >= 0) {
                                info.presentationTimeUs = videoPtsAdjuster.adjust(info.presentationTimeUs);
                                buf.position(info.offset);
                                buf.limit(info.offset + info.size);
                                mediaMuxer.writeSampleData(videoTrackIndex, buf, info);
                                videoFramesWritten++;
                            }
                        }
                    }
                }
                videoEncoder.releaseOutputBuffer(outIndex, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    break;
                }
            }
        }
    }

    private void waitForMuxerReadyLocked(long formatReceivedAtMs) {
        if (muxerStarted || pendingVideoFormat == null) {
            return;
        }
        long deadline = (formatReceivedAtMs > 0L ? formatReceivedAtMs : System.currentTimeMillis()) + 800L;
        while (!muxerStarted && running && System.currentTimeMillis() < deadline) {
            try {
                muxerLock.wait(100L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                break;
            }
            tryStartMuxerLocked();
        }
        if (!muxerStarted) {
            audioTrackDisabled = true;
            tryStartMuxerLocked();
        }
    }

    private void pumpAudioLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        byte[] pcmScratch = new byte[8192];
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean eosQueued = false;

        while (!eosQueued) {
            if (running) {
                int read = audioRecord.read(pcmScratch, 0, pcmScratch.length);
                if (read > 0 && !paused && !awaitingResumeKeyframe) {
                    queueAudioInput(pcmScratch, read, false);
                }
            } else {
                queueAudioInput(pcmScratch, 0, true);
                eosQueued = true;
            }
            drainAudioAvailable(info);
        }

        long drainDeadline = System.currentTimeMillis() + 800L;
        while (System.currentTimeMillis() < drainDeadline) {
            if (!drainAudioAvailable(info)) {
                break;
            }
        }
    }

    private void queueAudioInput(byte[] data, int length, boolean eos) {
        try {
            int inIndex = audioEncoder.dequeueInputBuffer(DRAIN_TIMEOUT_US);
            if (inIndex < 0) {
                return;
            }
            ByteBuffer inBuf = audioEncoder.getInputBuffer(inIndex);
            if (inBuf != null) {
                inBuf.clear();
                if (length > 0) {
                    inBuf.put(data, 0, Math.min(length, inBuf.remaining()));
                }
            }
            long ptsUs = System.nanoTime() / 1000L;
            int flags = eos ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0;
            audioEncoder.queueInputBuffer(inIndex, 0, eos ? 0 : length, ptsUs, flags);
        } catch (RuntimeException ignored) {
        }
    }

    private boolean drainAudioAvailable(MediaCodec.BufferInfo info) {
        while (true) {
            int outIndex;
            try {
                outIndex = audioEncoder.dequeueOutputBuffer(info, 0L);
            } catch (RuntimeException ex) {
                return false;
            }
            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                return true;
            }
            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized (muxerLock) {
                    pendingAudioFormat = audioEncoder.getOutputFormat();
                    tryStartMuxerLocked();
                }
                continue;
            }
            if (outIndex >= 0) {
                ByteBuffer buf = audioEncoder.getOutputBuffer(outIndex);
                if (buf != null
                        && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                        && info.size > 0
                        && !paused
                        && !awaitingResumeKeyframe) {
                    synchronized (muxerLock) {
                        if (muxerStarted && audioTrackIndex >= 0) {
                            info.presentationTimeUs = audioPtsAdjuster.adjust(info.presentationTimeUs);
                            buf.position(info.offset);
                            buf.limit(info.offset + info.size);
                            mediaMuxer.writeSampleData(audioTrackIndex, buf, info);
                        }
                    }
                }
                audioEncoder.releaseOutputBuffer(outIndex, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    return false;
                }
            }
        }
    }

    private void tryStartMuxerLocked() {
        if (muxerStarted || mediaMuxer == null || pendingVideoFormat == null) {
            return;
        }
        if (pendingAudioFormat == null && !audioTrackDisabled) {
            return;
        }
        videoTrackIndex = mediaMuxer.addTrack(pendingVideoFormat);
        if (pendingAudioFormat != null && !audioTrackDisabled) {
            audioTrackIndex = mediaMuxer.addTrack(pendingAudioFormat);
        }
        mediaMuxer.start();
        muxerStarted = true;
        muxerLock.notifyAll();
    }

    private static void joinQuietly(Thread thread, long timeoutMs) {
        if (thread == null) {
            return;
        }
        try {
            thread.join(timeoutMs);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
