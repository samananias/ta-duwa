package ph.taduwa.app;

import org.junit.Test;
import static org.junit.Assert.*;

public class RecordingSessionStateTest {
    @Test public void projectionRevokedDuringStart() {
        RecordingSessionState state = new RecordingSessionState();
        long id = state.begin();
        assertTrue(state.beginStop(id));
        assertFalse(state.markStarted(id, SmartRecordingProfileSelector.AudioMode.MUTE, false));
        assertFalse(state.beginStop(id));
        state.finish(id);
        assertFalse(state.isBusy());
    }

    @Test public void oldScreenshotCannotReattachToNewSession() {
        RecordingSessionState state = new RecordingSessionState();
        long id = state.begin();
        assertTrue(state.markStarted(id, SmartRecordingProfileSelector.AudioMode.MUTE, false));
        assertTrue(state.setPaused(id, true));
        assertTrue(state.beginStop(id));
        assertFalse(state.beginStop(id));
        state.finish(id);
        long next = state.begin();
        assertFalse(state.markStarted(id, SmartRecordingProfileSelector.AudioMode.MUTE, false));
        assertTrue(state.markStarted(next, SmartRecordingProfileSelector.AudioMode.MUTE, false));
        assertFalse(state.isActive(id));
        assertFalse(state.beginStop(id));
        state.finish(id);
        assertTrue(state.isActive(next));
    }

    @Test public void slowPreparationCannotStartAfterRevocationOrDeadline() {
        RecordingSessionState state = new RecordingSessionState();
        long id = state.begin();
        assertTrue(state.mayPrepare(id, 3999, 4000));
        assertFalse(state.mayPrepare(id, 4000, 4000));
        state.beginStop(id);
        assertFalse(state.mayPrepare(id, 3999, 4000));
    }
}
