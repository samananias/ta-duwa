package ph.taduwa.app;

import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs an optional 3-connection TCP handshake probe against a public endpoint.
 * Results represent basic TCP setup latency only — NOT Mobile Legends ping.
 */
public final class NetworkLatencyChecker {

    public static final String DEFAULT_HOST = "1.1.1.1";
    public static final int DEFAULT_PORT = 443;
    public static final int ATTEMPT_COUNT = 3;
    public static final int TIMEOUT_MS = 3000;

    public interface Callback {
        void onComplete(ProbeResult result);
    }

    public static final class ProbeResult {
        public final long[] samplesMs;
        public final int succeeded;
        public final int total;
        public final long minMs;
        public final long avgMs;
        public final long maxMs;

        public ProbeResult(long[] samplesMs, int succeeded, int total, long minMs, long avgMs, long maxMs) {
            this.samplesMs = samplesMs;
            this.succeeded = succeeded;
            this.total = total;
            this.minMs = minMs;
            this.avgMs = avgMs;
            this.maxMs = maxMs;
        }

        public String formatDisplayText() {
            if (succeeded == 0) {
                return "TCP check failed (0/" + total + " connected to " + DEFAULT_HOST + ":" + DEFAULT_PORT + ").";
            }
            return String.format(
                    Locale.US,
                    "TCP handshake (%d/%d ok): avg %d ms (min %d, max %d ms) — not MLBB ping.",
                    succeeded,
                    total,
                    avgMs,
                    minMs,
                    maxMs);
        }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "TaDuwa-TcpProbe");
        thread.setDaemon(true);
        return thread;
    });
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public void runProbe(Callback callback) {
        executor.execute(() -> {
            long[] samples = new long[ATTEMPT_COUNT];
            for (int i = 0; i < ATTEMPT_COUNT; i++) {
                samples[i] = measureSingleTcpHandshake(DEFAULT_HOST, DEFAULT_PORT, TIMEOUT_MS);
            }
            ProbeResult result = summarizeLatencies(samples);
            mainHandler.post(() -> callback.onComplete(result));
        });
    }

    public void shutdown() {
        executor.shutdownNow();
    }

    /**
     * Pure summarization helper; negative sample values represent failed attempts.
     */
    public static ProbeResult summarizeLatencies(long[] samplesMs) {
        if (samplesMs == null || samplesMs.length == 0) {
            return new ProbeResult(new long[0], 0, 0, -1, -1, -1);
        }
        int ok = 0;
        long sum = 0;
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        for (long sample : samplesMs) {
            if (sample >= 0) {
                ok++;
                sum += sample;
                if (sample < min) min = sample;
                if (sample > max) max = sample;
            }
        }
        if (ok == 0) {
            return new ProbeResult(samplesMs.clone(), 0, samplesMs.length, -1, -1, -1);
        }
        return new ProbeResult(
                samplesMs.clone(),
                ok,
                samplesMs.length,
                min,
                Math.round((double) sum / ok),
                max);
    }

    private static long measureSingleTcpHandshake(String host, int port, int timeoutMs) {
        long startNs = System.nanoTime();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            return Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
        } catch (IOException ex) {
            return -1L;
        }
    }
}
