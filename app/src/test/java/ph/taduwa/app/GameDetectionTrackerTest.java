package ph.taduwa.app;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GameDetectionTrackerTest {
    private static final String GAME = "com.example.game";
    private final GameDetectionTracker tracker = new GameDetectionTracker(GAME);

    @Test
    public void onlySelectedGameCanTriggerDetection() {
        tracker.activityChanged("com.example.other", "Main", true);
        assertFalse(tracker.isDetected(true));
        tracker.activityChanged(GAME, "Main", true);
        assertTrue(tracker.isDetected(true));
        tracker.activityChanged("com.example.other", "Main", false);
        assertTrue(tracker.isDetected(true));
        tracker.activityChanged(GAME, "Main", false);
        assertFalse(tracker.isDetected(true));
    }

    @Test
    public void oldActivityStopDoesNotClearNewResumedActivity() {
        tracker.activityChanged(GAME, "Splash", true);
        tracker.activityChanged(GAME, "Match", true);
        tracker.activityChanged(GAME, "Splash", false);
        assertTrue(tracker.isDetected(true));
        tracker.activityChanged(GAME, "Match", false);
        assertFalse(tracker.isDetected(true));
    }

    @Test
    public void screenUnavailableHidesDetectionAndResetClearsStaleState() {
        tracker.activityChanged(GAME, "Match", true);
        assertFalse(tracker.isDetected(false));
        assertTrue(tracker.isDetected(true));
        tracker.reset();
        assertFalse(tracker.isDetected(true));
    }
}