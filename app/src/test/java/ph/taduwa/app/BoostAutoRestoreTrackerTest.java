package ph.taduwa.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BoostAutoRestoreTrackerTest {

    @Test
    public void evaluate_staysBoostedBeforeInitialTimeoutWhenGameNeverForegrounded() {
        BoostAutoRestoreTracker tracker = new BoostAutoRestoreTracker(10_000L);

        assertEquals(
                BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 50_000L));
        assertFalse(tracker.hasSeenTargetForeground());
        assertEquals(
                BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 189_999L));
        assertEquals(
                BoostAutoRestoreTracker.Decision.TRIGGER_RESTORE,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 190_000L));
    }

    @Test
    public void evaluate_resetsGraceTimerWhenReturningToForeground() {
        BoostAutoRestoreTracker tracker = new BoostAutoRestoreTracker(1_000L);

        assertEquals(
                BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.FOREGROUND, 2_000L));
        assertTrue(tracker.hasSeenTargetForeground());
        assertEquals(-1L, tracker.getTargetAbsentSinceMs());

        // User briefly switches apps for 40 seconds (< 60s grace)
        assertEquals(
                BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 10_000L));
        assertEquals(10_000L, tracker.getTargetAbsentSinceMs());
        assertEquals(
                BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 50_000L));

        // Returns to game -> clears absence timestamp
        assertEquals(
                BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.FOREGROUND, 55_000L));
        assertEquals(-1L, tracker.getTargetAbsentSinceMs());

        // Leaves again -> full 60s grace window restarts
        assertEquals(
                BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 60_000L));
        assertEquals(
                BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 119_999L));
        assertEquals(
                BoostAutoRestoreTracker.Decision.TRIGGER_RESTORE,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 120_000L));
    }

    @Test
    public void evaluate_ignoresUnknownPresenceWithoutSpuriousRestore() {
        BoostAutoRestoreTracker tracker = new BoostAutoRestoreTracker(1_000L);

        assertEquals(
                BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.UNKNOWN, 500_000L));
        assertFalse(tracker.hasSeenTargetForeground());

        tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.FOREGROUND, 501_000L);
        tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 510_000L);
        assertEquals(
                BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.UNKNOWN, 600_000L));
        assertEquals(-1L, tracker.getTargetAbsentSinceMs());
        assertEquals(BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 601_000L));
    }

    @Test
    public void persistenceConstructor_handlesClockBackwardJumpSafely() {
        BoostAutoRestoreTracker restored = new BoostAutoRestoreTracker(
                10_000L, true, 50_000L, 60_000L, 180_000L);

        assertEquals(
                BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                restored.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 40_000L));
        assertEquals(40_000L, restored.getTargetAbsentSinceMs());
        assertEquals(
                BoostAutoRestoreTracker.Decision.KEEP_BOOSTED,
                restored.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 99_999L));
        assertEquals(
                BoostAutoRestoreTracker.Decision.TRIGGER_RESTORE,
                restored.evaluate(BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND, 100_000L));
    }
}
