package ph.taduwa.app;

import org.junit.Test;
import static org.junit.Assert.*;
import static ph.taduwa.app.SmartRecordingProfileSelector.AudioMode.*;
import static ph.taduwa.app.RecordingSessionState.MicStatus.*;

public class RecordingMicTest {
    private final RecordingSessionState session = new RecordingSessionState();
    private final long id = session.begin();

    @Test public void alreadySilencedAtStartWarnsOnlyOnceAndKeepsVideoRunning() {
        assertTrue(session.markStarted(id, MIC, true));
        assertEquals(UNKNOWN, session.micStatus());
        assertTrue(session.updateMic(id, true));
        assertEquals(SILENCED, session.micStatus());
        assertTrue(session.takeMicWarning(id));
        assertFalse(session.updateMic(id, true));
        assertFalse(session.takeMicWarning(id));
        assertTrue(session.isActive(id));
    }

    @Test public void voiceChatCanReleaseAndRetakeMicWithoutRepeatedAlerts() {
        session.markStarted(id, MIC, true);
        session.updateMic(id, false);
        assertEquals(AVAILABLE, session.micStatus());
        assertFalse(session.takeMicWarning(id));
        session.updateMic(id, true);
        assertTrue(session.takeMicWarning(id));
        assertTrue(session.updateMic(id, false));
        assertEquals(AVAILABLE, session.micStatus());
        session.updateMic(id, true);
        assertFalse(session.takeMicWarning(id));
        session.updateMic(id, false);
        session.beginStop(id);
        assertEquals(SILENCED, session.savedAudioIssue(id));
        assertFalse(session.updateMic(id, true));
    }

    @Test public void pauseIgnoresSilencingAndResumeNeedsFreshEvidence() {
        session.markStarted(id, MIC, true);
        session.updateMic(id, false);
        session.setPaused(id, true);
        assertFalse(session.updateMic(id, true));
        session.setPaused(id, false);
        assertEquals(UNKNOWN, session.micStatus());
        assertFalse(session.takeMicWarning(id));
        assertEquals(OFF, session.savedAudioIssue(id));
    }

    @Test public void deniedPermissionIsDifferentFromAnotherAppTakingTheMic() {
        session.markStarted(id, MIC, false);
        assertEquals(DENIED, session.micStatus());
        assertTrue(session.takeMicWarning(id));
        assertFalse(session.updateMic(id, false));
        assertEquals(DENIED, session.savedAudioIssue(id));
    }

    @Test public void staleCallbackCannotChangeNewRecording() {
        session.markStarted(id, MIC, true);
        session.updateMic(id, true);
        session.beginStop(id);
        session.finish(id);
        long next = session.begin();
        session.markStarted(next, MIC, true);
        assertFalse(session.updateMic(id, true));
        assertFalse(session.takeMicWarning(id));
        assertEquals(UNKNOWN, session.micStatus());
        assertEquals(OFF, session.savedAudioIssue(next));
        assertTrue(session.updateMic(next, true));
        assertTrue(session.takeMicWarning(next));
    }

    @Test public void gameAudioAndIntentionalMuteNeverReportMicCompetition() {
        session.markStarted(id, GAME_AUDIO, true);
        assertFalse(session.updateMic(id, true));
        assertEquals(OFF, session.micStatus());
        session.beginStop(id);
        session.finish(id);
        long next = session.begin();
        session.markStarted(next, MUTE, false);
        assertEquals(OFF, session.micStatus());
        assertFalse(session.takeMicWarning(next));
        assertEquals(OFF, session.savedAudioIssue(next));
    }
}
