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
import android.util.Log;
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

    private static final String TAG = "TaDuwaRecorder";
    private static final int DEFAULT_SAMPLE_RATE_HZ = 48000;
    private static final int AUDIO_CHANNELS = 2;
    private static final int PCM_FRAME_BYTES = AUDIO_CHANNELS * 2;
    private static final int AUDIO_BITRATE_BPS = 128_000;
    private static final int DRAIN_TIMEOUT_US = 50_000;
    private static final int AUDIO_CODEC_WAIT_US = 10_000;
    private static final int MAX_AUDIO_READ_MISSES = 5;
    private static final long AUDIO_INPUT_STALL_MS = 250L;
    private static final long AUDIO_EOS_WAIT_MS = 800L;
    private static final long VIDEO_STOP_WAIT_MS = 1500L;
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

    /** One reusable read buffer: do not read again until its samples have been queued. */
    static final class PendingPcm {
        final byte[] bytes = new byte[8192];
        private final int sampleRateHz;
        private int length;
        private int offset;
        private long firstFrameUs;
        private long nextFrameUs;

        PendingPcm(int sampleRateHz) {
            this.sampleRateHz = sampleRateHz;
        }

        void begin(int byteCount, long readEndUs) {
            length = byteCount - byteCount % PCM_FRAME_BYTES;
            offset = 0;
            firstFrameUs = Math.max(nextFrameUs, readEndUs - durationUs(length));
        }

        boolean hasData() {
            return offset < length;
        }

        long presentationTimeUs() {
            return firstFrameUs + durationUs(offset);
        }

        int copyChunk(ByteBuffer target) {
            target.clear();
            int count = Math.min(length - offset, target.remaining());
            count -= count % PCM_FRAME_BYTES;
            if (count == 0) {
                throw new IllegalStateException("AAC encoder input cannot hold a PCM frame");
            }
            target.put(bytes, offset, count);
            return count;
        }

        void consume(int count) {
            offset += count;
            nextFrameUs = presentationTimeUs();
        }

        void discard() {
            offset = length;
        }

        long endOfStreamTimeUs() {
            return nextFrameUs;
        }

        private long durationUs(int byteCount) {
            return (byteCount / PCM_FRAME_BYTES) * 1_000_000L / sampleRateHz;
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
    private volatile boolean muxerStarted = false;
    private boolean audioTrackDisabled = false;
    private PausePtsAdjuster videoPtsAdjuster;
    private PausePtsAdjuster audioPtsAdjuster;
    private int sampleRateHz;
    private volatile long videoFramesWritten = 0L;
    private volatile boolean running = false;
    private volatile boolean abort;
    private volatile boolean pipelineFailed;

    static long videoStepUs(int fps) {
        return 1_000_000L / Math.max(1, fps);
    }

    static final class VideoSetupException extends IOException {
        VideoSetupException(Exception cause) {
            super("Could not prepare video encoder", cause);
        }
    }
    private volatile boolean paused = false;
    private volatile boolean awaitingResumeKeyframe = false;
    private volatile long resumeRequestedAtMs = 0L;
    private volatile long videoStopDeadlineMs = Long.MAX_VALUE;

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
        try {
            videoEncoder = configureVideoEncoder(
                    preferredCodecName, width, height, fps, bitrateBps, preferBaseline, avcLevel);
            Log.i(TAG, "Game-audio capture video encoder: " + videoEncoder.getName());
            inputSurface = videoEncoder.createInputSurface();
        } catch (IOException | RuntimeException ex) {
            throw new VideoSetupException(ex);
        }

        sampleRateHz = resolveNativeSampleRate(context);
        long videoStepUs = videoStepUs(fps);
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

    public void start(Runnable onFailure) {
        // Start every platform component before allowing either pump to touch it.
        videoEncoder.start();
        audioEncoder.start();
        audioRecord.startRecording();
        running = true;
        audioPumpThread = new Thread(() -> pump(this::pumpAudioLoop, onFailure), "TaDuwa-AudioPump");
        videoDrainThread = new Thread(() -> pump(this::drainVideoLoop, onFailure), "TaDuwa-VideoDrain");
        audioPumpThread.start();
        videoDrainThread.start();
    }

    private void pump(Runnable loop, Runnable onFailure) {
        try {
            loop.run();
        } catch (RuntimeException ex) {
            pipelineFailed = true;
        } finally {
            if (running) {
                pipelineFailed = true;
                onFailure.run();
            }
        }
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
        videoStopDeadlineMs = SystemClock.elapsedRealtime() + VIDEO_STOP_WAIT_MS;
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
        joinQuietly(videoDrainThread, 2000L);
        joinQuietly(audioPumpThread, 1500L);
        if (videoDrainThread.isAlive() || audioPumpThread.isAlive()) {
            pipelineFailed = true;
            abort = true;
            awaitExit(videoDrainThread);
            awaitExit(audioPumpThread);
        }

        boolean validOutput;
        synchronized (muxerLock) {
            validOutput = !pipelineFailed && muxerStarted && videoFramesWritten > 0L;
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
        running = false;
        abort = true;
        if (audioRecord != null) {
            try { audioRecord.stop(); } catch (RuntimeException ignored) {}
        }
        awaitExit(videoDrainThread);
        awaitExit(audioPumpThread);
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
        try {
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
            throw new IOException("Unable to configure hardware H.264 encoder");
        } catch (IOException | RuntimeException ex) {
            codec.release();
            throw ex;
        }
    }

    private static MediaCodec createVideoCodec(String preferredCodecName) throws IOException {
        if (preferredCodecName != null
                && !preferredCodecName.isEmpty()
                && !"system-default".equals(preferredCodecName)
                && !"default-avc".equals(preferredCodecName)) {
            return MediaCodec.createByCodecName(preferredCodecName);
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
        while (!abort && SystemClock.elapsedRealtime() < videoStopDeadlineMs) {
            int outIndex;
            try {
                outIndex = videoEncoder.dequeueOutputBuffer(info, DRAIN_TIMEOUT_US);
            } catch (RuntimeException ex) {
                break;
            }

            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (formatReceivedAtMs > 0L
                        && !muxerStarted
                        && (SystemClock.elapsedRealtime() - formatReceivedAtMs) > 800L) {
                    synchronized (muxerLock) {
                        audioTrackDisabled = true;
                        tryStartMuxerLocked();
                    }
                }
                continue;
            }

            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized (muxerLock) {
                    pendingVideoFormat = videoEncoder.getOutputFormat();
                    formatReceivedAtMs = SystemClock.elapsedRealtime();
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
        long deadline = (formatReceivedAtMs > 0L ? formatReceivedAtMs : SystemClock.elapsedRealtime()) + 800L;
        while (!muxerStarted && !audioTrackDisabled && SystemClock.elapsedRealtime() < deadline) {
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
        PendingPcm pcm = new PendingPcm(sampleRateHz);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int readMisses = 0;
        long lastInputProgressMs = 0L;
        try {
            while (running) {
                if (!pcm.hasData()) {
                    boolean discardRead = paused || awaitingResumeKeyframe;
                    int read = audioRecord.read(pcm.bytes, 0, pcm.bytes.length);
                    long readEndUs = System.nanoTime() / 1000L;
                    if (read <= 0) {
                        if (!running) {
                            break;
                        }
                        if (++readMisses >= MAX_AUDIO_READ_MISSES) {
                            throw new IllegalStateException("AudioRecord repeatedly returned " + read);
                        }
                        SystemClock.sleep(10L);
                    } else {
                        readMisses = 0;
                        if (!discardRead && !paused && !awaitingResumeKeyframe) {
                            pcm.begin(read, readEndUs);
                            lastInputProgressMs = SystemClock.elapsedRealtime();
                        }
                    }
                }
                if (paused || awaitingResumeKeyframe) {
                    pcm.discard();
                } else if (pcm.hasData()) {
                    if (queuePcm(pcm)) {
                        lastInputProgressMs = SystemClock.elapsedRealtime();
                    } else if (running && SystemClock.elapsedRealtime() - lastInputProgressMs
                            >= AUDIO_INPUT_STALL_MS) {
                        throw new IllegalStateException("AAC encoder input stalled");
                    }
                }
                drainAudioAvailable(info, 0L, Long.MAX_VALUE);
            }
            finishAudio(pcm, info);
        } catch (RuntimeException ex) {
            Log.w(TAG, "Game-audio capture stopped; video can continue", ex);
            if (running) {
                try {
                    audioRecord.stop();
                } catch (RuntimeException ignored) {
                    // Stop may already be in progress.
                }
            }
            synchronized (muxerLock) {
                if (!muxerStarted) {
                    audioTrackDisabled = true;
                    muxerLock.notifyAll();
                }
            }
        }
    }

    private void finishAudio(PendingPcm pcm, MediaCodec.BufferInfo info) {
        long deadline = SystemClock.elapsedRealtime() + AUDIO_EOS_WAIT_MS;
        boolean eosQueued = false;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (!eosQueued) {
                if (!paused && !awaitingResumeKeyframe && pcm.hasData()) {
                    queuePcm(pcm);
                } else {
                    int inIndex = audioEncoder.dequeueInputBuffer(AUDIO_CODEC_WAIT_US);
                    if (inIndex >= 0) {
                        audioEncoder.queueInputBuffer(inIndex, 0, 0, pcm.endOfStreamTimeUs(),
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        eosQueued = true;
                    }
                }
            }
            if (drainAudioAvailable(info, eosQueued ? AUDIO_CODEC_WAIT_US : 0L, deadline)) {
                return;
            }
        }
        Log.w(TAG, "Timed out finalizing AAC stream (EOS queued=" + eosQueued + ")");
    }

    private boolean queuePcm(PendingPcm pcm) {
        int inIndex = audioEncoder.dequeueInputBuffer(AUDIO_CODEC_WAIT_US);
        if (inIndex < 0) {
            return false;
        }
        ByteBuffer target = audioEncoder.getInputBuffer(inIndex);
        if (target == null) {
            throw new IllegalStateException("AAC encoder returned no input buffer");
        }
        int count = pcm.copyChunk(target);
        audioEncoder.queueInputBuffer(inIndex, 0, count, pcm.presentationTimeUs(), 0);
        pcm.consume(count);
        return true;
    }

    /** @return true only when the encoder has produced end-of-stream. */
    private boolean drainAudioAvailable(MediaCodec.BufferInfo info, long timeoutUs, long deadlineMs) {
        while (SystemClock.elapsedRealtime() < deadlineMs) {
            int outIndex = audioEncoder.dequeueOutputBuffer(info, timeoutUs);
            timeoutUs = 0L;
            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                return false;
            }
            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized (muxerLock) {
                    pendingAudioFormat = audioEncoder.getOutputFormat();
                    tryStartMuxerLocked();
                }
                continue;
            }
            if (outIndex >= 0) {
                try {
                    writeAudioOutput(outIndex, info);
                } finally {
                    audioEncoder.releaseOutputBuffer(outIndex, false);
                }
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private void writeAudioOutput(int outIndex, MediaCodec.BufferInfo info) {
        ByteBuffer buf = audioEncoder.getOutputBuffer(outIndex);
        if (buf == null || (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0 || info.size <= 0) {
            return;
        }
        synchronized (muxerLock) {
            if (muxerStarted && audioTrackIndex >= 0 && !paused && !awaitingResumeKeyframe) {
                info.presentationTimeUs = audioPtsAdjuster.adjust(info.presentationTimeUs);
                buf.position(info.offset);
                buf.limit(info.offset + info.size);
                mediaMuxer.writeSampleData(audioTrackIndex, buf, info);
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

    // Runs on the capture worker only. Never release a codec underneath a pump.
    private static void awaitExit(Thread thread) {
        boolean interrupted = false;
        while (thread != null && thread.isAlive()) {
            try { thread.join(); } catch (InterruptedException ex) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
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
