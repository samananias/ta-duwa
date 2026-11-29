package ph.taduwa.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GamePresetTest {

    @Test
    public void presetRoundTripKeepsPackageAndBothSetsOfPreferences() {
        GamePreset preset = GamePreset.createDefault("com.example.Game", "Title = part\\two\nFinale")
                .withBoostSettings(GameBoostCommands.BoostProfile.MAX_COOLING_75, false, false, true,
                        GameBoostCommands.DnsPreset.GOOGLE, true)
                .withRecordingSettings(SmartRecordingProfileSelector.Mode.LIGHTWEIGHT, false,
                        SmartRecordingProfileSelector.AudioMode.MUTE);
        GamePreset restored = GamePreset.deserialize(preset.serialize());
        assertEquals(preset.serialize(), restored.serialize());
        assertEquals("com.example.Game", restored.packageName);
        assertTrue(restored.autoApplyOnLaunch);
        assertFalse(restored.preferLandscape);
    }

    @Test
    public void turningProfileOffPreservesOtherGamePreferences() {
        GamePreset preset = GamePreset.createDefault("com.example.game", "Game")
                .withBoostSettings(GameBoostCommands.BoostProfile.SMOOTH_GPU_85, false, true, false,
                        GameBoostCommands.DnsPreset.GOOGLE, true)
                .withRecordingSettings(SmartRecordingProfileSelector.Mode.LIGHTWEIGHT, false,
                        SmartRecordingProfileSelector.AudioMode.MUTE);

        GamePreset restored = GamePreset.deserialize(
                preset.withBoostProfile(GameBoostCommands.BoostProfile.OFF).serialize());
        assertEquals(GameBoostCommands.BoostProfile.OFF, restored.boostProfile);
        assertEquals(preset.serialize(), restored.withBoostProfile(preset.boostProfile).serialize());
    }

    @Test
    public void playAutoBoostRequiresBothOptInAndAnEnabledProfile() {
        GamePreset preset = GamePreset.createDefault("com.example.game", "Game");
        assertFalse(preset.withBoostProfile(GameBoostCommands.BoostProfile.PERFORMANCE)
                .shouldAutoApplyBoostOnLaunch());

        GamePreset optedIn = preset.withBoostSettings(GameBoostCommands.BoostProfile.PERFORMANCE,
                true, true, true, GameBoostCommands.DnsPreset.GOOGLE, true);
        assertTrue(optedIn.shouldAutoApplyBoostOnLaunch());
        assertFalse(optedIn.withBoostProfile(GameBoostCommands.BoostProfile.OFF)
                .shouldAutoApplyBoostOnLaunch());
    }

    @Test
    public void newAndIncompletePresetsRequireAutoBoostOptIn() {
        assertFalse(GamePreset.createDefault("com.example.game", "Game").autoApplyOnLaunch);
        GamePreset old = GamePreset.deserialize("pkg=com.example.game\nrecMode=UNKNOWN\naudio=UNKNOWN");
        assertFalse(old.autoApplyOnLaunch);
        assertEquals(SmartRecordingProfileSelector.Mode.BALANCED_30, old.recordingMode);
        assertEquals(SmartRecordingProfileSelector.AudioMode.GAME_AUDIO, old.audioMode);
        assertNull(GamePreset.deserialize("pkg=bad package"));
    }
}
