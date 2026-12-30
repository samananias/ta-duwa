package ph.taduwa.app;

final class LiveQualityPolicy {
    private final int ceiling, floor;
    private int rate, pressure, stable, atFloor;
    LiveQualityPolicy(int max, int min) {
        ceiling = rate = max;
        floor = min;
    }

    // One call per second. Keep game FPS independent from output pacing.
    int tick(boolean congested, boolean hot) {
        if (congested || hot) {
            stable = 0;
            if (rate == floor && ++atFloor >= 10) return 0;
            if (++pressure >= 2) {
                rate = Math.max(floor, rate * 8 / 10);
                pressure = 0;
            }
        } else {
            pressure = atFloor = 0;
            if (++stable >= 30) {
                rate = Math.min(ceiling, rate * 11 / 10);
                stable = 0;
            }
        }
        return rate;
    }

    static boolean transientFailure(String reason) {
        String message = reason.toLowerCase(java.util.Locale.ROOT);
        return message.matches("(?s).*(timeout|timed out|socket|reset|broken pipe|no response|unreachable|unable to resolve|refused|network is down|eof).*")
                && !message.matches("(?s).*(ssl|tls|certificat|auth|denied|reject|badname|key|forbidden|unauthorized).*");
    }

    static int retrySeconds(int attempt, boolean transientError) {
        return transientError && attempt >= 0 && attempt < 4 ? 1 << attempt : -1;
    }
}
