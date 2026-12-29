package ph.taduwa.app;

/** One recommendation per capture, including a sustained moderate interval without callbacks. */
final class RecordingThermalPolicy {
    static final long SUSTAINED_MS = 30_000L;
    private long moderateSince = -1L;
    private boolean recommend;

    void onStatus(int status, long elapsedMs) {
        recommendLightweight(elapsedMs);
        if (status >= 3) recommend = true;
        if (status < 2) moderateSince = -1L;
        else if (moderateSince < 0) moderateSince = elapsedMs;
    }

    boolean recommendLightweight(long elapsedMs) {
        if (moderateSince >= 0 && elapsedMs - moderateSince >= SUSTAINED_MS) recommend = true;
        return recommend;
    }
}
