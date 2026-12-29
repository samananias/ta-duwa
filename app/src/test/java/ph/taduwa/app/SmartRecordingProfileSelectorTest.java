package ph.taduwa.app;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SmartRecordingProfileSelectorTest {

    private static final long GIB = SmartRecordingProfileSelector.GIB;

    private static SmartRecordingProfileSelector.EncoderSupportChecker alwaysSupported() {
        return (width, height, fps) -> new SmartRecordingProfileSelector.EncoderMatch("c2.test.avc.encoder", true);
    }

    private static SmartRecordingProfileSelector.EncoderSupportChecker maxFpsSupported(int maxFps) {
        return (width, height, fps) -> fps <= maxFps
                ? new SmartRecordingProfileSelector.EncoderMatch("c2.test.capped", true) : null;
    }

    @Test
    public void alignDownTo16_clampsAndAlignsMacroblocks() {
        assertEquals(16, SmartRecordingProfileSelector.alignDownTo16(12));
        assertEquals(720, SmartRecordingProfileSelector.alignDownTo16(720));
        assertEquals(1584, SmartRecordingProfileSelector.alignDownTo16(1599));
        assertEquals(480, SmartRecordingProfileSelector.alignDownTo16(480));
    }

    @Test
    public void computeCaptureSize_preservesOrientationAndNeverUpscales() {
        assertArrayEquals(
                new int[] { 720, 1600 },
                SmartRecordingProfileSelector.computeCaptureSize(1080, 2400, 720));
        assertArrayEquals(
                new int[] { 1600, 720 },
                SmartRecordingProfileSelector.computeCaptureSize(2400, 1080, 720));
        assertArrayEquals(
                new int[] { 480, 1056 },
                SmartRecordingProfileSelector.computeCaptureSize(1080, 2400, 480));
        assertArrayEquals(
                new int[] { 480, 848 },
                SmartRecordingProfileSelector.computeCaptureSize(480, 854, 720));
    }

    @Test
    public void autoMode_prefers720p60OnHealthy6GibPhone_neverExceeds60() {
        SmartRecordingProfileSelector.DeviceSnapshot snap = new SmartRecordingProfileSelector.DeviceSnapshot(
                1080, 2400, 120f, 12L * GIB, 4L * GIB, false, false, 0, 0.25f);

        SmartRecordingProfileSelector.RecordingProfile profile =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.AUTO,
                        snap,
                        alwaysSupported());

        assertEquals(SmartRecordingProfileSelector.Mode.AUTO, profile.appliedMode);
        assertEquals(1600, profile.width);
        assertEquals(720, profile.height);
        assertEquals(60, profile.fps);
        assertEquals(4_000_000, profile.bitrateBps);
        assertFalse(profile.safetyOverrideTriggered);
    }

    @Test
    public void autoMode_uses720p30On4GibPhone_and480p30On3GibPhone() {
        SmartRecordingProfileSelector.DeviceSnapshot snap4g = new SmartRecordingProfileSelector.DeviceSnapshot(
                1080, 2400, 90f, 4L * GIB, 2L * GIB, false, false, 0, 0.30f);
        SmartRecordingProfileSelector.RecordingProfile p4g =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.AUTO, snap4g, alwaysSupported());
        assertEquals(1600, p4g.width);
        assertEquals(720, p4g.height);
        assertEquals(30, p4g.fps);
        assertEquals(2_500_000, p4g.bitrateBps);

        SmartRecordingProfileSelector.DeviceSnapshot snap3g = new SmartRecordingProfileSelector.DeviceSnapshot(
                720, 1600, 60f, 3L * GIB, 1L * GIB, false, false, 0, 0.30f);
        SmartRecordingProfileSelector.RecordingProfile p3g =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.AUTO, snap3g, alwaysSupported());
        assertEquals(1056, p3g.width);
        assertEquals(480, p3g.height);
        assertEquals(30, p3g.fps);
        assertEquals(1_500_000, p3g.bitrateBps);
    }

    @Test
    public void highFpsMode_requiresEligibilityAndCascadesWhenEncoderCapsFps() {
        SmartRecordingProfileSelector.DeviceSnapshot snap8g120 = new SmartRecordingProfileSelector.DeviceSnapshot(
                1080, 2400, 120f, 8L * GIB, 2L * GIB, false, false, 1, 0.50f);

        SmartRecordingProfileSelector.RecordingProfile p120 =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.HIGH_FPS, snap8g120, alwaysSupported());
        assertEquals(120, p120.fps);
        assertEquals(8_000_000, p120.bitrateBps);

        SmartRecordingProfileSelector.RecordingProfile p90 =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.HIGH_FPS, snap8g120, maxFpsSupported(90));
        assertEquals(90, p90.fps);
        assertEquals(6_000_000, p90.bitrateBps);

        SmartRecordingProfileSelector.RecordingProfile p60 =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.HIGH_FPS, snap8g120, maxFpsSupported(60));
        assertEquals(60, p60.fps);
        assertEquals(SmartRecordingProfileSelector.Mode.AUTO, p60.appliedMode);
    }

    @Test
    public void safetyOverrides_forceLightweightAcrossBatteryLowMemThermalAndAdpfHeadroom() {
        SmartRecordingProfileSelector.DeviceSnapshot batterySaverSnap =
                new SmartRecordingProfileSelector.DeviceSnapshot(
                        1080, 2400, 120f, 8L * GIB, 4L * GIB, false, true, 0, 0.2f);
        SmartRecordingProfileSelector.RecordingProfile batteryRes =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.HIGH_FPS, batterySaverSnap, alwaysSupported());
        assertTrue(batteryRes.safetyOverrideTriggered);
        assertEquals(SmartRecordingProfileSelector.Mode.LIGHTWEIGHT, batteryRes.appliedMode);
        assertEquals(1056, batteryRes.width);
        assertEquals(480, batteryRes.height);
        assertEquals(24, batteryRes.fps);
        assertEquals(1_200_000, batteryRes.bitrateBps);

        SmartRecordingProfileSelector.DeviceSnapshot adpfHotSnap =
                new SmartRecordingProfileSelector.DeviceSnapshot(
                        1080, 2400, 120f, 8L * GIB, 4L * GIB, false, false, 1, 0.86f);
        SmartRecordingProfileSelector.RecordingProfile adpfRes =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.HIGH_FPS, adpfHotSnap, alwaysSupported());
        assertTrue(adpfRes.safetyOverrideTriggered);
        assertEquals(SmartRecordingProfileSelector.Mode.LIGHTWEIGHT, adpfRes.appliedMode);
        assertEquals(24, adpfRes.fps);

        SmartRecordingProfileSelector.DeviceSnapshot nanHeadroomSnap =
                new SmartRecordingProfileSelector.DeviceSnapshot(
                        1080, 2400, 120f, 8L * GIB, 4L * GIB, false, false, 1, Float.NaN);
        SmartRecordingProfileSelector.RecordingProfile nanRes =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.AUTO, nanHeadroomSnap, alwaysSupported());
        assertFalse(nanRes.safetyOverrideTriggered);
        assertEquals(60, nanRes.fps);
    }

    @Test
    public void landscapeTarget_mapsPortraitPhoneToLandscapeGameplayResolution() {
        SmartRecordingProfileSelector.DeviceSnapshot landscapeSnap =
                new SmartRecordingProfileSelector.DeviceSnapshot(
                        1080, 2400, 120f, 8L * GIB, 4L * GIB, false, false, 0, 0.2f, true);
        SmartRecordingProfileSelector.RecordingProfile landscape =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.AUTO, landscapeSnap, alwaysSupported());
        assertEquals(1600, landscape.width);
        assertEquals(720, landscape.height);

        SmartRecordingProfileSelector.DeviceSnapshot portraitSnap =
                new SmartRecordingProfileSelector.DeviceSnapshot(
                        1080, 2400, 120f, 8L * GIB, 4L * GIB, false, false, 0, 0.2f, false);
        SmartRecordingProfileSelector.RecordingProfile portrait =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.AUTO, portraitSnap, alwaysSupported());
        assertEquals(720, portrait.width);
        assertEquals(1600, portrait.height);
    }

    @Test
    public void asymmetricHardwareEncoder_acceptsLandscape720p60EvenWhenPortraitRejected() {
        SmartRecordingProfileSelector.EncoderSupportChecker landscapeOnlyChecker =
                (width, height, fps) -> width <= 1920 && height <= 1088 && fps <= 60
                        ? new SmartRecordingProfileSelector.EncoderMatch("c2.test.landscape1080p", true) : null;

        SmartRecordingProfileSelector.DeviceSnapshot snap =
                new SmartRecordingProfileSelector.DeviceSnapshot(
                        1080, 2400, 60f, 6L * GIB, 2L * GIB, false, false, 0, 0.2f, true);
        SmartRecordingProfileSelector.RecordingProfile profile =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.AUTO, snap, landscapeOnlyChecker);

        assertEquals(1600, profile.width);
        assertEquals(720, profile.height);
        assertEquals(60, profile.fps);
    }

    @Test
    public void audioModeAndProfileSummary_formatExpectedLabels() {
        assertEquals("Game Audio", SmartRecordingProfileSelector.formatAudioLabel(
                SmartRecordingProfileSelector.AudioMode.GAME_AUDIO));
        assertEquals("Mic", SmartRecordingProfileSelector.formatAudioLabel(
                SmartRecordingProfileSelector.AudioMode.MIC));
        assertEquals("Mute", SmartRecordingProfileSelector.formatAudioLabel(
                SmartRecordingProfileSelector.AudioMode.MUTE));
        assertEquals("Mute", SmartRecordingProfileSelector.formatAudioLabel(null));

        SmartRecordingProfileSelector.RecordingProfile p = new SmartRecordingProfileSelector.RecordingProfile(
                SmartRecordingProfileSelector.Mode.AUTO,
                SmartRecordingProfileSelector.Mode.AUTO,
                1600,
                720,
                60,
                4_000_000,
                true,
                false,
                "c2.qti.avc.encoder",
                "test");
        assertEquals("720p @ 60 FPS (1600x720, 4.0 Mbps)", p.formatSummary());
    }

    @Test
    public void balanced30Mode_capsAt720p30OnHighSpecPhoneAndObeysSafetyOverride() {
        SmartRecordingProfileSelector.DeviceSnapshot healthy12g =
                new SmartRecordingProfileSelector.DeviceSnapshot(
                        1080, 2400, 120f, 12L * GIB, 5L * GIB, false, false, 0, 0.25f);

        SmartRecordingProfileSelector.RecordingProfile balanced =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.BALANCED_30, healthy12g, alwaysSupported());
        assertEquals(SmartRecordingProfileSelector.Mode.BALANCED_30, balanced.appliedMode);
        assertEquals(1600, balanced.width);
        assertEquals(720, balanced.height);
        assertEquals(30, balanced.fps);
        assertEquals(2_500_000, balanced.bitrateBps);
        assertFalse(balanced.safetyOverrideTriggered);

        SmartRecordingProfileSelector.DeviceSnapshot hotPhone =
                new SmartRecordingProfileSelector.DeviceSnapshot(
                        1080, 2400, 120f, 12L * GIB, 5L * GIB, false, false,
                        SmartRecordingProfileSelector.THERMAL_STATUS_MODERATE, 0.90f);
        SmartRecordingProfileSelector.RecordingProfile overridden =
                SmartRecordingProfileSelector.selectProfile(
                        SmartRecordingProfileSelector.Mode.BALANCED_30, hotPhone, alwaysSupported());
        assertTrue(overridden.safetyOverrideTriggered);
        assertEquals(SmartRecordingProfileSelector.Mode.LIGHTWEIGHT, overridden.appliedMode);
        assertEquals(480, overridden.height);
        assertEquals(24, overridden.fps);
    }

    @Test public void secondEncoderWins() {
        SmartRecordingProfileSelector.DeviceSnapshot phone = new SmartRecordingProfileSelector.DeviceSnapshot(
                2400,1080,120f,9*GIB,3*GIB,false,false,0,0.2f);
        SmartRecordingProfileSelector.RecordingProfile profile = SmartRecordingProfileSelector.selectProfile(
                SmartRecordingProfileSelector.Mode.HIGH_FPS, phone, (w,h,fps) ->
                w == 1600 && h == 720 && fps == 120
                        ? new SmartRecordingProfileSelector.EncoderMatch("second-avc", false) : null);
        assertEquals("second-avc", profile.inspectedCodecName);
        assertEquals(120, profile.fps);
        assertTrue(profile.hardwareVerified);
        assertFalse(profile.preferBaselineProfile);
        SmartRecordingProfileSelector.RecordingProfile fallback = SmartRecordingProfileSelector.selectProfile(
                SmartRecordingProfileSelector.Mode.HIGH_FPS, phone, (w,h,fps) -> null);
        assertFalse(fallback.hardwareVerified);
        assertEquals(24, fallback.fps);
    }

    @Test public void genericRecorderAvoidsExperimentalFps() {
        SmartRecordingProfileSelector.DeviceSnapshot phone = new SmartRecordingProfileSelector.DeviceSnapshot(
                2400,1080,120f,9*GIB,3*GIB,false,false,0,0.2f);
        for (SmartRecordingProfileSelector.AudioMode audio : SmartRecordingProfileSelector.AudioMode.values()) {
            SmartRecordingProfileSelector.RecordingProfile profile =
                    SmartRecordingProfileSelector.selectForAudio(SmartRecordingProfileSelector.Mode.HIGH_FPS,
                            phone, alwaysSupported(), audio);
            boolean direct = audio == SmartRecordingProfileSelector.AudioMode.GAME_AUDIO;
            assertEquals(direct ? 120 : 60, profile.fps);
            assertEquals(direct, profile.hardwareVerified);
        }
    }
}
