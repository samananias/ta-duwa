package ph.taduwa.app;

import android.app.ActivityManager;
import android.content.Context;
import android.hardware.display.VirtualDisplay;
import android.media.*;
import android.media.projection.MediaProjection;
import android.os.*;
import android.view.Surface;
import java.io.IOException;

/** Codec work stays off the UI thread. Only one projection and display per grant. */
final class LiveCapture implements LivePublisher.Events {
    interface Listener {
        void status(String text, boolean micUnavailable);
        void failed(String reason);
    }

    private final HandlerThread thread = new HandlerThread("TaDuwa-Live");
    private final Handler worker;
    private final LiveSession gate;
    private final LiveConfig config;
    private final Context context;
    private final Listener listener;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private MediaCodec video;
    private Surface input;
    private LiveAudio audio;
    private LivePublisher publisher;
    private LiveQualityPolicy policy;
    private int rate;
    private long nextCheck, start;
    private String message = "Starting encoder";
    private StreamProfile output;
    private boolean unavailable;
    volatile boolean muted;

    LiveCapture(Context context, LiveSession gate, LiveConfig config, Listener listener) {
        this.context = context;
        this.gate = gate;
        this.config = config;
        this.listener = listener;
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    public void status(String text) {
        message = text;
        listener.status(text + " / " + output.width + "x" + output.height + " / " + rate + " kbps", unavailable);
    }

    public void fail(String reason) {
        gate.stop();
        listener.failed(reason);
    }

    public void syncFrame() {
        try {
            Bundle params = new Bundle();
            params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            video.setParameters(params);
        } catch (RuntimeException error) {
            fail("Video encoder stopped responding.");
        }
    }

    private StreamProfile profile(int i) {
        return new StreamProfile(i, config.portrait(), config.platform());
    }

    void start(MediaProjection projection, VirtualDisplay display, int density, int uid) {
        worker.post(() -> {
            if (!gate.canSend()) return;
            try {
                var codecs = new SmartRecordingProfileSelector.AndroidAvcEncoderChecker();
                boolean low = context.getSystemService(ActivityManager.class).isLowRamDevice()
                        || context.getSystemService(PowerManager.class).isPowerSaveMode();
                int choice = StreamProfile.select(config.quality(), low, i -> {
                    StreamProfile p = profile(i);
                    return codecs.findHardwareAvc(p.width, p.height, p.fps) != null;
                });
                if (choice < 0) {
                    fail("No supported hardware encoder for this quality. Try Tipid.");
                    return;
                }
                output = profile(choice);
                int w = output.width, h = output.height, fps = output.fps;
                rate = output.rate;
                policy = new LiveQualityPolicy(rate, rate / 2);
                MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
                format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                format.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
                format.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps);
                format.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 250000);
                format.setInteger(MediaFormat.KEY_BIT_RATE, rate * 1000);
                format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
                video = MediaCodec.createByCodecName(codecs.findHardwareAvc(w, h, fps).codecName);
                video.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                input = video.createInputSurface();
                video.start();
                if (!gate.canSend()) return;
                display.resize(w, h, density);
                display.setSurface(input);
                if (config.audio()) {
                    audio = new LiveAudio(config.gameVolume(), config.micVolume());
                    audio.start(projection, uid);
                }
                publisher = new LivePublisher(worker, gate, output, this, config.destination().url, audio != null);
                start = SystemClock.elapsedRealtime();
                pump();
            } catch (IOException | RuntimeException error) {
                fail("Cannot start capture. Check audio permissions or try a lower quality.");
            }
        });
    }

    private boolean formatted;
    private void drain(MediaCodec codec, boolean picture) {
        for (int n = 0; n < 8 && gate.canSend(); n++) {
            int index = codec.dequeueOutputBuffer(info, 0);
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && picture) {
                publisher.format(codec.getOutputFormat());
                formatted = true;
            }
            if (index < 0) break;
            try {
                publisher.offer(picture, codec.getOutputBuffer(index), info);
            } finally {
                codec.releaseOutputBuffer(index, false);
            }
        }
    }

    private void pump() {
        if (!gate.canSend()) return;
        try {
            drain(video, true);
            if (audio != null) drain(audio.feed(muted), false);
            long now = SystemClock.elapsedRealtime();
            if (now >= nextCheck) {
                nextCheck = now + 1000;
                if (!formatted && now - start > 10000) {
                    fail("No video from the game. Check screen sharing.");
                    return;
                }
                PowerManager power = context.getSystemService(PowerManager.class);
                int heat = power.getCurrentThermalStatus();
                int next = policy.tick(publisher.congested(), heat >= PowerManager.THERMAL_STATUS_SEVERE);
                if (heat >= PowerManager.THERMAL_STATUS_CRITICAL || next == 0) {
                    fail("Stream stopped due to heat or a slow upload.");
                    return;
                }
                boolean blocked = audio != null && audio.micUnavailable();
                if (next != rate) {
                    Bundle params = new Bundle();
                    params.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, next * 1000);
                    video.setParameters(params);
                }
                if (blocked != unavailable || next != rate) {
                    unavailable = blocked;
                    rate = next;
                    status(message);
                }
            }
            worker.postDelayed(this::pump, 8);
        } catch (RuntimeException error) {
            fail("Capture interrupted. Check the game and audio permissions.");
        }
    }

    void close() {
        gate.stop();
        worker.removeCallbacksAndMessages(null);
        worker.post(() -> {
            try {
                if (publisher != null) publisher.close();
            } finally {
                try {
                    if (audio != null) audio.close();
                } finally {
                    if (video != null) video.release();
                    if (input != null) input.release();
                    thread.quit();
                }
            }
        });
    }
}
