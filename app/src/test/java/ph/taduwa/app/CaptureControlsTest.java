package ph.taduwa.app;

import org.junit.Test;
import static org.junit.Assert.*;

public class CaptureControlsTest {
    private final CaptureControls c = new CaptureControls(7, 100, true);

    @Test public void hiddenAndPausedIntervalsAreIndependent() {
        assertTrue(c.setIconVisible(7, false, true));
        assertFalse(c.visible());
        c.pause(true, 10100);
        c.pause(true, 15100);
        assertEquals(10000, c.elapsedMs(17100));
        c.pause(false, 20100);
        assertTrue(c.setIconVisible(7, true, true));
        assertEquals(15000, c.elapsedMs(25100));
    }

    @Test public void blockedNotificationsLeaveExistingControls() {
        assertFalse(c.setIconVisible(7, false, false));
        assertTrue(c.visible());
        assertTrue(c.setIconVisible(7, false, true));
        assertTrue(c.setIconVisible(7, true, false));
    }

    @Test public void olderControlsAndPostStopShowsAreIgnored() {
        assertFalse(c.setIconVisible(6, false, true));
        assertFalse(c.accepts("old"));
        assertTrue(c.accepts(c.token));
        c.finish();
        assertFalse(c.accepts(c.token));
        assertFalse(c.setIconVisible(7, true, true));
        assertFalse(c.visible());
    }

    @Test public void repeatedHideCannotRestoreAnIcon() {
        assertTrue(c.setIconVisible(7, false, true));
        assertFalse(c.setIconVisible(7, false, true));
        assertFalse(c.visible());
    }
}
