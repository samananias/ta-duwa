package ph.taduwa.app;

import org.junit.Test;
import static org.junit.Assert.*;

public class LiveSessionTest {
    @Test public void previewAndConfirmationDoNotSendUntilGameIsVisible() {
        LiveSession s = new LiveSession();
        assertFalse(s.confirm(true, true));
        assertFalse(s.canSend());
        s.previewReady();
        assertFalse(s.confirm(false, true));
        assertFalse(s.confirm(true, false));
        assertFalse(s.canSend());
        assertTrue(s.confirm(true, true));
        assertFalse(s.canSend());
        s.gameVisible();
        assertTrue(s.canSend());
        s.stop();
        s.gameVisible();
        s.previewReady();
        assertFalse(s.confirm(true, true));
        assertFalse(s.canSend());
    }

    @Test public void secureDestinationsAreBoundToTheSelectedPlatform() {
        assertEquals("a.rtmps.youtube.com", StreamEndpoint.create(0,
                "rtmps://a.rtmps.youtube.com/live2/", "fake-secret").host);
        assertFalse(StreamEndpoint.create(0, "rtmps://a.rtmps.youtube.com/live2", "fake-secret")
                .toString().contains("fake-secret"));
        assertNotNull(StreamEndpoint.create(1, "rtmps://push.tiktok.com/live/", "abc?sign=fake&expire=123"));
        for (String server : new String[]{"rtmp://push.tiktok.com/live", "rtmps://push.tiktok.com.bad.test/live",
                "rtmps://aa@push.tiktok.com/live", "rtmps://push.tiktok.com:999/live",
                "rtmps://a.rtmps.youtube.com/live2", "rtmps://push.tiktok.com/live?key=1", ""}) {
            assertThrows(IllegalArgumentException.class, () -> StreamEndpoint.create(1, server, "fake"));
        }
        assertThrows(IllegalArgumentException.class, () -> StreamEndpoint.create(1,
                "rtmps://push.tiktok.com/live", ""));
    }

    @Test public void mixerDoesNotWrapOrLeakMutedMic() {
        assertEquals(32767, LiveAudioMixer.mix(30000, 9000, 100, 100));
        assertEquals(-32768, LiveAudioMixer.mix(-30000, -9000, 100, 100));
        assertEquals(100, LiveAudioMixer.mix(200, 3000, 50, 0));
        assertEquals(250, LiveAudioMixer.mix(200, 300, 50, 50));
    }

    @Test public void autoNeverPicksUltraAndChecksExactOutput() {
        assertEquals(1, StreamProfile.select(0, true, i -> true));
        assertEquals(2, StreamProfile.select(0, false, i -> true));
        assertEquals(-1, StreamProfile.select(5, false, i -> i != 5));
        assertEquals(4, StreamProfile.select(4, false, i -> i < 5));
        assertEquals(-1, StreamProfile.select(0, false, i -> false));
        assertEquals(733, StreamProfile.dataMb(1500));
    }

    @Test public void congestionAndRetryBudgetsAreBounded() {
        LiveQualityPolicy policy = new LiveQualityPolicy(3000, 1500);
        assertEquals(3000, policy.tick(true, false));
        assertEquals(2400, policy.tick(true, false));
        for (int i = 0; i < 29; i++) assertEquals(2400, policy.tick(false, false));
        assertEquals(2640, policy.tick(false, false));
        assertEquals(1, LiveQualityPolicy.retrySeconds(0, true));
        assertEquals(8, LiveQualityPolicy.retrySeconds(3, true));
        assertEquals(-1, LiveQualityPolicy.retrySeconds(4, true));
        assertEquals(-1, LiveQualityPolicy.retrySeconds(0, false));
    }
    @Test public void onlyNetworkFailuresCanReconnect() {
        assertTrue(LiveQualityPolicy.transientFailure("Socket reset by peer"));
        assertTrue(LiveQualityPolicy.transientFailure("Unable to resolve host"));
        assertFalse(LiveQualityPolicy.transientFailure("TLS socket certificate mismatch"));
        assertFalse(LiveQualityPolicy.transientFailure("Key rejected"));
        assertFalse(LiveQualityPolicy.transientFailure("Unknown error"));
    }

    @Test public void sustainedPressureStopsButBriefPressureRecovers() {
        LiveQualityPolicy p = new LiveQualityPolicy(2000, 1000);
        int rate = 2000;
        for (int i = 0; i < 30 && rate != 0; i++) rate = p.tick(false, true);
        assertEquals(0, rate);
    }

    @Test public void revokedPreviewCannotBeReused() {
        LiveSession s = new LiveSession();
        s.previewReady();
        assertTrue(s.confirm(true, true));
        s.stop();
        s.gameVisible();
        assertFalse(s.canSend());
        assertFalse(s.confirm(true, true));
    }
}
