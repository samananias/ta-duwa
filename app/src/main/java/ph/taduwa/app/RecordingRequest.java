package ph.taduwa.app;

import android.content.Context;
import android.content.Intent;

import ph.taduwa.app.SmartRecordingProfileSelector.AudioMode;

/** Preserve the requested preset through consent. Resolve hardware on the capture worker. */
final class RecordingRequest {
    static final String MODE = "recording_mode";
    static final String LANDSCAPE = "landscape";
    static final String GAME = "recording_game";
    static final String DEADLINE = "startup_deadline";
    static final String RECEIVER = "startup_result";

    private RecordingRequest() {}

    static Intent create(Context context, int resultCode, Intent data, GamePreset preset,
            AudioMode audio, boolean showPopIcon) {
        return new Intent(context, ScreenRecordingService.class)
                .setAction(ScreenRecordingService.ACTION_START)
                .putExtra(ScreenRecordingService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(ScreenRecordingService.EXTRA_RESULT_DATA, data)
                .putExtra(MODE, preset.recordingMode.name())
                .putExtra(LANDSCAPE, preset.preferLandscape)
                .putExtra(ScreenRecordingService.EXTRA_AUDIO_MODE, audio.name())
                .putExtra(ScreenRecordingService.EXTRA_SHOW_POP_ICON, showPopIcon)
                .putExtra(GAME, preset.packageName);
    }
}
