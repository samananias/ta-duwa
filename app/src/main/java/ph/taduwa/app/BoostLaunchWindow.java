package ph.taduwa.app;

import java.util.function.LongSupplier;

/** One deadline covers queue time, optional commands, and recording readiness. */
final class BoostLaunchWindow {
    private final BoostLaunchGate gate;

    BoostLaunchWindow(LongSupplier elapsedMs, long budgetMs) {
        gate = new BoostLaunchGate(elapsedMs, budgetMs);
    }

    long remainingMs() { return gate.remainingMs(); }
    boolean canStart() { return gate.canApply(); }
    boolean beginMutation() { return gate.beginMutation(); }
    boolean reserveCommit() { return gate.reserveCommit(); }
    boolean timedOutBeforeCommit() { return gate.timedOutBeforeCommit(); }

    // The Shizuku worker clamps shorter timeouts to two seconds.
    int timeoutSeconds(int normalSeconds) {
        if (gate.isFinished()) return 0;
        return (int) Math.min(normalSeconds, remainingMs() / 1000L);
    }

    // The activity delivers both readiness signals on its main looper.
    private boolean waitingForRecorder;
    private boolean boostDone;

    void waitForRecorder() { waitingForRecorder = true; }
    void recorderFinished() { waitingForRecorder = false; }
    void boostFinished() { boostDone = true; }
    boolean readyToLaunch() { return boostDone && !waitingForRecorder && !gate.isFinished(); }

    boolean claimWhenAttached(boolean attached) {
        return attached && (readyToLaunch() || remainingMs() == 0) && claimLaunch();
    }

    boolean claimLaunch() {
        return boostDone ? gate.finish() : gate.finishOnTimeout();
    }
}
