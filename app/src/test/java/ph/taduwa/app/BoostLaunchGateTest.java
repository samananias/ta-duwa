package ph.taduwa.app;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;

public class BoostLaunchGateTest {
    private final AtomicLong clock = new AtomicLong();
    private final BoostLaunchGate gate = new BoostLaunchGate(clock::get, 4000);

    @Test
    public void timeoutBeforeMutationReleasesLaunchAndRejectsQueuedWrites() {
        clock.set(4000);
        assertTrue(gate.finishOnTimeout());
        assertFalse(gate.beginMutation());
        assertFalse(gate.finish());
    }

    @Test
    public void expiredBudgetRejectsWritesEvenBeforeTimerCallbackRuns() {
        clock.set(4000);
        assertFalse(gate.beginMutation());
        assertTrue(gate.finish());
        assertFalse(gate.finishOnTimeout());
    }

    @Test
    public void timeoutDuringMutationLeavesLaunchToWorkerAfterCleanup() {
        assertTrue(gate.beginMutation());
        clock.set(4000);
        assertFalse(gate.finishOnTimeout());
        assertFalse(gate.canApply());
        assertFalse(gate.reserveCommit());
        assertTrue(gate.timedOutBeforeCommit());
        assertTrue(gate.finish());
        assertFalse(gate.finish());
    }

    @Test
    public void deadlineAfterCommitReservationDoesNotMarkApplyTimedOut() {
        assertTrue(gate.beginMutation());
        assertTrue(gate.reserveCommit());
        clock.set(4000);
        assertFalse(gate.timedOutBeforeCommit());
        assertFalse(gate.beginMutation());
        assertFalse(gate.finishOnTimeout());
        assertTrue(gate.finish());
    }
}