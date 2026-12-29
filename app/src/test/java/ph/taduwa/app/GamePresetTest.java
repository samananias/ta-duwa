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
                .withBoostSettings(GameBoostCommands.BoostProfile.MAX_COOLING_75, false, false,
                        true)
                .withRecordingSettings(SmartRecordingProfileSelector.Mode.LIGHTWEIGHT, false,
                        SmartRecordingProfileSelector.AudioMode.MUTE);
        GamePreset restored = GamePreset.deserialize(preset.serialize() + "\ndns=GOOGLE\nnet=true");
        assertEquals(preset.serialize(), restored.serialize());
        assertFalse(restored.serialize().contains("dns="));
        assertFalse(restored.serialize().contains("net="));
        assertEquals("com.example.Game", restored.packageName);
        assertTrue(restored.autoApplyOnLaunch);
        assertFalse(restored.preferLandscape);
    }

    @Test
    public void turningProfileOffPreservesOtherGamePreferences() {
        GamePreset preset = GamePreset.createDefault("com.example.game", "Game")
                .withBoostSettings(GameBoostCommands.BoostProfile.SMOOTH_GPU_85, false, true, true)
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
                true, true, true);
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

    @Test public void closingRequiresExplicitSelection() {
        GamePreset first = GamePreset.createDefault("com.example.game", "One");
        assertFalse(first.quietBg);
        assertTrue(GamePreset.deserialize("pkg=com.example.game\nquiet=true").closePackages.isEmpty());
        GamePreset saved = first.withClosePackages(java.util.Collections.singleton("com.shopee.ph"))
                .withBoostSettings(first.boostProfile, true, true, true).withDisplayName("Updated");
        assertEquals(saved.closePackages, GamePreset.deserialize(saved.serialize()).closePackages);
        assertTrue(first.closePackages.isEmpty());
    }
}
