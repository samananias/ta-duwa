package ph.taduwa.app;

/**
 * Pure JVM-testable state machine tracking whether a boosted target game is in the
 * foreground and deciding when to trigger post-match Auto-Restore after a grace window.
 */
public final class BoostAutoRestoreTracker {

    public static final long DEFAULT_GRACE_PERIOD_MS = 60_000L;
    public static final long DEFAULT_INITIAL_LAUNCH_TIMEOUT_MS = 180_000L;
    public static final long POLL_INTERVAL_MS = 10_000L;

    public enum TargetPresence {
        FOREGROUND,
        NOT_FOREGROUND,
        UNKNOWN
    }

    public enum Decision {
        KEEP_BOOSTED,
        TRIGGER_RESTORE
    }

    private final long gracePeriodMs;
    private final long initialLaunchTimeoutMs;
    private long boostAppliedAtMs;
    private boolean sawTargetForeground;
    private long targetAbsentSinceMs;

    public BoostAutoRestoreTracker(long boostAppliedAtMs) {
        this(
                boostAppliedAtMs,
                false,
                -1L,
                DEFAULT_GRACE_PERIOD_MS,
                DEFAULT_INITIAL_LAUNCH_TIMEOUT_MS);
    }

    public BoostAutoRestoreTracker(
            long boostAppliedAtMs,
            boolean sawTargetForeground,
            long targetAbsentSinceMs,
            long gracePeriodMs,
            long initialLaunchTimeoutMs) {
        this.boostAppliedAtMs = Math.max(0L, boostAppliedAtMs);
        this.sawTargetForeground = sawTargetForeground;
        this.targetAbsentSinceMs = targetAbsentSinceMs;
        this.gracePeriodMs = Math.max(0L, gracePeriodMs);
        this.initialLaunchTimeoutMs = Math.max(0L, initialLaunchTimeoutMs);
    }

    public Decision evaluate(TargetPresence presence, long nowMs) {
        TargetPresence resolved = presence != null ? presence : TargetPresence.UNKNOWN;
        if (resolved == TargetPresence.FOREGROUND) {
            sawTargetForeground = true;
            targetAbsentSinceMs = -1L;
            return Decision.KEEP_BOOSTED;
        }
        if (resolved == TargetPresence.UNKNOWN) {
            targetAbsentSinceMs = -1L;
            if (!sawTargetForeground) boostAppliedAtMs = nowMs;
            return Decision.KEEP_BOOSTED;
        }
        if (sawTargetForeground) {
            if (targetAbsentSinceMs < 0L || nowMs < targetAbsentSinceMs) {
                targetAbsentSinceMs = nowMs;
                return Decision.KEEP_BOOSTED;
            }
            return (nowMs - targetAbsentSinceMs >= gracePeriodMs)
                    ? Decision.TRIGGER_RESTORE
                    : Decision.KEEP_BOOSTED;
        }
        if (nowMs < boostAppliedAtMs) {
            boostAppliedAtMs = nowMs;
            return Decision.KEEP_BOOSTED;
        }
        return (nowMs - boostAppliedAtMs >= initialLaunchTimeoutMs)
                ? Decision.TRIGGER_RESTORE
                : Decision.KEEP_BOOSTED;
    }

    public long getBoostAppliedAtMs() {
        return boostAppliedAtMs;
    }

    public boolean hasSeenTargetForeground() {
        return sawTargetForeground;
    }

    public long getTargetAbsentSinceMs() {
        return targetAbsentSinceMs;
    }

    public long getGracePeriodMs() {
        return gracePeriodMs;
    }

    public long getInitialLaunchTimeoutMs() {
        return initialLaunchTimeoutMs;
    }
}
