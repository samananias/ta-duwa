package ph.taduwa.app;

import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs optional TCP handshake probes and multi-sample jitter/stability checks.
 * Results represent public TCP responsiveness only — NOT Mobile Legends ping.
 */
public final class NetworkLatencyChecker {

    public static final String DEFAULT_HOST = "1.1.1.1";
    public static final int DEFAULT_PORT = 443;
    public static final int ATTEMPT_COUNT = 3;
    public static final int TIMEOUT_MS = 3000;
    public static final int STABILITY_ATTEMPT_COUNT = 12;
    public static final long STABILITY_INTERVAL_MS = 180L;

    public interface Callback {
        void onComplete(ProbeResult result);
    }

    public interface StabilityCallback {
        void onComplete(StabilityResult result);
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

    public static final class StabilityResult {
        public final int succeeded;
        public final int total;
        public final long minMs;
        public final long avgMs;
        public final long maxMs;
        public final long jitterMs;
        public final int spikeCount;
        public final String rating;

        public StabilityResult(
                int succeeded,
                int total,
                long minMs,
                long avgMs,
                long maxMs,
                long jitterMs,
                int spikeCount,
                String rating) {
            this.succeeded = succeeded;
            this.total = total;
            this.minMs = minMs;
            this.avgMs = avgMs;
            this.maxMs = maxMs;
            this.jitterMs = jitterMs;
            this.spikeCount = spikeCount;
            this.rating = rating;
        }

        public String formatDisplayText() {
            if (succeeded == 0) {
                return "Stability: " + rating + " (0/" + total + " connected to "
                        + DEFAULT_HOST + ":" + DEFAULT_PORT + ").";
            }
            return String.format(
                    Locale.US,
                    "Stability: %s\nAvg %d ms (min %d, max %d ms) | Jitter %d ms | Spikes: %d | %d/%d ok\n"
                            + "Public TCP stability test (1.1.1.1:443) — measures jitter & drops, not MLBB server ping.",
                    rating,
                    avgMs,
                    minMs,
                    maxMs,
                    jitterMs,
                    spikeCount,
                    succeeded,
                    total);
        }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "TaDuwa-TcpProbe");
        thread.setDaemon(true);
        return thread;
    });
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean shutdownRequested = false;

    public void runProbe(Callback callback) {
        executor.execute(() -> {
            long[] samples = new long[ATTEMPT_COUNT];
            Arrays.fill(samples, -1L);
            for (int i = 0; i < ATTEMPT_COUNT; i++) {
                if (shutdownRequested || Thread.currentThread().isInterrupted()) {
                    break;
                }
                samples[i] = measureSingleTcpHandshake(DEFAULT_HOST, DEFAULT_PORT, TIMEOUT_MS);
            }
            if (shutdownRequested) {
                return;
            }
            ProbeResult result = summarizeLatencies(samples);
            mainHandler.post(() -> callback.onComplete(result));
        });
    }

    public void runStabilityTest(StabilityCallback callback) {
        executor.execute(() -> {
            long[] samples = new long[STABILITY_ATTEMPT_COUNT];
            Arrays.fill(samples, -1L);
            for (int i = 0; i < STABILITY_ATTEMPT_COUNT; i++) {
                if (shutdownRequested || Thread.currentThread().isInterrupted()) {
                    break;
                }
                samples[i] = measureSingleTcpHandshake(DEFAULT_HOST, DEFAULT_PORT, TIMEOUT_MS);
                if (i + 1 < STABILITY_ATTEMPT_COUNT) {
                    try {
                        Thread.sleep(STABILITY_INTERVAL_MS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            if (shutdownRequested) {
                return;
            }
            StabilityResult result = summarizeStability(samples);
            mainHandler.post(() -> callback.onComplete(result));
        });
    }

    public void shutdown() {
        shutdownRequested = true;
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

    /**
     * Pure jitter and uniformity analyzer over multi-sample TCP RTTs.
     */
    public static StabilityResult summarizeStability(long[] samplesMs) {
        if (samplesMs == null || samplesMs.length == 0) {
            return new StabilityResult(0, 0, -1, -1, -1, -1, 0, "OFFLINE / FAILED");
        }
        ProbeResult basic = summarizeLatencies(samplesMs);
        if (basic.succeeded == 0) {
            return new StabilityResult(0, samplesMs.length, -1, -1, -1, -1, 0, "OFFLINE / FAILED");
        }

        long deltaSum = 0;
        int deltaCount = 0;
        long prevValid = -1;
        int spikes = 0;
        long spikeThreshold = basic.minMs + 35L;

        for (long sample : samplesMs) {
            if (sample < 0) {
                continue;
            }
            if (sample >= spikeThreshold) {
                spikes++;
            }
            if (prevValid >= 0) {
                deltaSum += Math.abs(sample - prevValid);
                deltaCount++;
            }
            prevValid = sample;
        }

        long jitterMs = deltaCount > 0 ? Math.round((double) deltaSum / deltaCount) : 0L;
        String rating;
        if (basic.succeeded < samplesMs.length || jitterMs > 25L || spikes >= 2) {
            rating = "SPIKY / UNSTABLE";
        } else if (jitterMs > 8L || spikes == 1) {
            rating = "MODERATE JITTER";
        } else {
            rating = "UNIFORM / STABLE";
        }

        return new StabilityResult(
                basic.succeeded,
                samplesMs.length,
                basic.minMs,
                basic.avgMs,
                basic.maxMs,
                jitterMs,
                spikes,
                rating);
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
