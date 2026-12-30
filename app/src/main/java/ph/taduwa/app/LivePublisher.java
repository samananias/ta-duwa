package ph.taduwa.app;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.SystemClock;

import com.pedro.common.ConnectChecker;
import com.pedro.rtmp.rtmp.RtmpClient;

import java.nio.ByteBuffer;

/** Confined to the capture worker. RootEncoder owns the socket and bounded sender queue. */
final class LivePublisher {
    interface Events {
        void status(String message);
        void fail(String message);
        void syncFrame();
    }

    private final Handler worker;
    private final LiveSession gate;
    private final StreamProfile profile;
    private final Events events;
    private final String url;
    private final boolean audio;
    private ByteBuffer sps, pps;
    private Connection current;
    private int attempts;
    private long deadline, baseUs = -1;
    private boolean connected, waitingForSync;
    private final MediaCodec.BufferInfo stamp = new MediaCodec.BufferInfo();

    LivePublisher(Handler worker, LiveSession gate, StreamProfile profile, Events events,
                  String url, boolean audio) {
        this.worker = worker;
        this.gate = gate;
        this.profile = profile;
        this.events = events;
        this.url = url;
        this.audio = audio;
    }

    void format(MediaFormat format) {
        sps = copy(format.getByteBuffer("csd-0"));
        pps = copy(format.getByteBuffer("csd-1"));
        if (current == null) connect();
        else current.client.setVideoInfo(sps.duplicate(), pps.duplicate(), null);
    }

    private static ByteBuffer copy(ByteBuffer buffer) {
        ByteBuffer result = ByteBuffer.allocate(buffer.remaining()).put(buffer.duplicate());
        result.flip();
        return result;
    }

    private void connect() {
        if (!gate.canSend() || current != null) return;
        try {
            current = new Connection();
            RtmpClient client = current.client;
            client.setTlsHostVerification(true);
            client.setLogs(false);
            client.setShouldFailOnRead(true);
            client.resizeCache(profile.fps + 44);
            client.setOnlyVideo(!audio);
            if (audio) client.setAudioInfo(LiveAudio.RATE, true);
            client.setVideoResolution(profile.width, profile.height);
            client.setFps(profile.fps);
            client.setVideoInfo(sps.duplicate(), pps.duplicate(), null);
            events.status("Connecting");
            deadline = SystemClock.elapsedRealtime() + 16000;
            client.connect(url);
        } catch (RuntimeException error) {
            events.fail("Could not start the secure connection.");
        }
    }

    private final class Connection implements ConnectChecker {
        final RtmpClient client = new RtmpClient(this);
        public void onConnectionStarted(String ignored) {}
        public void onAuthSuccess() {}
        public void onNewBitrate(long bitrate) {}
        public void onConnectionSuccess() {
            worker.post(() -> {
                if (current != this || !gate.canSend()) return;
                connected = true;
                events.syncFrame();
            });
        }
        public void onDisconnect() { worker.post(() -> failed(this, true)); }
        public void onAuthError() { worker.post(() -> failed(this, false)); }
        public void onConnectionFailed(String reason) {
            boolean temporary = LiveQualityPolicy.transientFailure(reason);
            worker.post(() -> failed(this, temporary));
        }
    }

    private void failed(Connection source, boolean retry) {
        if (current != source || !gate.canSend()) return;
        close();
        int delay = LiveQualityPolicy.retrySeconds(attempts++, retry);
        if (delay < 0) {
            events.fail("Connection ended. Check your network, secure server and key.");
            return;
        }
        events.status("Reconnecting in " + delay + "s");
        worker.postDelayed(this::connect, delay * 1000L);
    }

    boolean congested() {
        if (current == null) return false;
        if (SystemClock.elapsedRealtime() > deadline) {
            failed(current, true);
            return true;
        }
        return connected && current.client.hasCongestion(35f);
    }

    void offer(boolean video, ByteBuffer data, MediaCodec.BufferInfo info) {
        if (!gate.canSend() || !connected || info.size == 0
                || (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) return;
        RtmpClient client = current.client;
        if (client.hasCongestion(85f)) {
            client.clearCache();
            waitingForSync = true;
            events.syncFrame();
        }
        if (baseUs < 0 || waitingForSync) {
            if (!video || (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) == 0) return;
            waitingForSync = false;
            if (baseUs < 0) baseUs = info.presentationTimeUs;
            events.status("Sending - check your dashboard");
        }
        if (info.presentationTimeUs < baseUs) return;
        if (video) deadline = SystemClock.elapsedRealtime() + 10000;
        data.position(info.offset).limit(info.offset + info.size);
        stamp.set(0, info.size, info.presentationTimeUs - baseUs, info.flags);
        if (video) client.sendVideo(data.slice(), stamp);
        else client.sendAudio(data.slice(), stamp);
    }

    void close() {
        Connection old = current;
        current = null;
        connected = false;
        baseUs = -1;
        if (old != null) {
            old.client.clearCache();
            old.client.disconnect();
        }
    }
}
