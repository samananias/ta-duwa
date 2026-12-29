package ph.taduwa.app;

import java.util.function.LongSupplier;

/** Arbitrates between the UI deadline and the single Boost worker. */
final class BoostLaunchGate {
    private final LongSupplier clock;
    private final long deadline;
    private boolean mutationStarted;
    private boolean committed;
    private boolean finished;

    BoostLaunchGate(LongSupplier clock, long budgetMs) {
        this.clock = clock;
        this.deadline = clock.getAsLong() + budgetMs;
    }

    long remainingMs() {
        return Math.max(0L, deadline - clock.getAsLong());
    }

    synchronized boolean isFinished() {
        return finished;
    }

    synchronized boolean canApply() {
        return !finished && clock.getAsLong() < deadline;
    }

    synchronized boolean beginMutation() {
        if (!canApply()) return false;
        mutationStarted = true;
        return true;
    }

    synchronized boolean reserveCommit() {
        if (!canApply()) return false;
        committed = true;
        return true;
    }

    synchronized boolean timedOutBeforeCommit() {
        return !committed && clock.getAsLong() >= deadline;
    }

    synchronized boolean finishOnTimeout() {
        // Once a write may be in flight, only the worker can release the launch,
        // after it commits or makes a rollback attempt.
        return !mutationStarted && finish();
    }

    synchronized boolean finish() {
        if (finished) return false;
        finished = true;
        return true;
    }
}