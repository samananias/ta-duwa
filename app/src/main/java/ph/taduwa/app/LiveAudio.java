package ph.taduwa.app;

import android.annotation.SuppressLint;
import android.media.*;
import android.media.projection.MediaProjection;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Match only eligible playback from the chosen UID. Both sources share one AAC clock. */
final class LiveAudio {
    static final int RATE = 44100;
    private static final int FRAMES = 1024;
    private final short[] playback = new short[FRAMES * 2], voice = new short[FRAMES];
    private AudioRecord game, mic;
    private MediaCodec encoder;
    private long originUs, frames;
    private boolean micFailed;
    private final int gameLevel, micLevel;

    LiveAudio(int gameLevel, int micLevel) {
        this.gameLevel = gameLevel;
        this.micLevel = micLevel;
    }

    @SuppressLint("MissingPermission")
    void start(MediaProjection projection, int uid) throws IOException {
        if (gameLevel > 0) {
            AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUid(uid).addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build();
            game = builder(AudioFormat.CHANNEL_IN_STEREO).setAudioPlaybackCaptureConfig(config).build();
            game.startRecording();
            if (game.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IOException();
        }
        if (micLevel > 0) {
            try {
                mic = builder(AudioFormat.CHANNEL_IN_MONO).setAudioSource(MediaRecorder.AudioSource.MIC).build();
                mic.startRecording();
                micFailed = mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING;
            } catch (RuntimeException unavailable) {
                micFailed = true;
            }
        }
        MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_BIT_RATE, 128000);
        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        encoder.start();
        originUs = System.nanoTime() / 1000;
    }

    private static AudioRecord.Builder builder(int channels) {
        int min = AudioRecord.getMinBufferSize(RATE, channels, AudioFormat.ENCODING_PCM_16BIT);
        return new AudioRecord.Builder().setBufferSizeInBytes(Math.max(min, 16384))
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setChannelMask(channels)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build());
    }

    boolean micUnavailable() {
        if (micFailed || mic == null) return micFailed;
        AudioRecordingConfiguration config = mic.getActiveRecordingConfiguration();
        return config != null && config.isClientSilenced();
    }

    private static boolean read(AudioRecord source, short[] pcm) {
        int count = source == null ? 0 : source.read(pcm, 0, pcm.length, AudioRecord.READ_NON_BLOCKING);
        Arrays.fill(pcm, Math.max(0, count), pcm.length, (short) 0);
        return count >= 0;
    }

    MediaCodec feed(boolean muted) {
        long now = System.nanoTime() / 1000;
        for (int i = 0; i < 4 && originUs + (frames + FRAMES) * 1000000 / RATE <= now; i++) {
            int index = encoder.dequeueInputBuffer(0);
            if (index < 0) break;
            if (!read(game, playback)) throw new IllegalStateException();
            try {
                if (!read(micFailed ? null : mic, voice)) micFailed = true;
            } catch (IllegalStateException unavailable) {
                micFailed = true;
                Arrays.fill(voice, (short) 0);
            }
            ByteBuffer input = encoder.getInputBuffer(index).order(ByteOrder.nativeOrder());
            input.clear();
            for (int j = 0; j < playback.length; j++) {
                input.putShort((short) LiveAudioMixer.mix(playback[j], voice[j / 2],
                        gameLevel, muted ? 0 : micLevel));
            }
            encoder.queueInputBuffer(index, 0, input.position(), originUs + frames * 1000000 / RATE, 0);
            frames += FRAMES;
        }
        return encoder;
    }

    void close() {
        if (game != null) game.release();
        if (mic != null) mic.release();
        if (encoder != null) encoder.release();
    }
}
