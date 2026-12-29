package ph.taduwa.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;

/**
 * Transparent, zero-animation consent trampoline invoked only when the user taps
 * Record on the idle floating Pop Icon over MLBB so Android's required single-use
 * MediaProjection dialog appears cleanly without switching to MainActivity.
 */
public class OverlayConsentActivity extends Activity {

    private static final int REQUEST_MEDIA_PROJECTION = 2001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (ScreenRecordingService.isRecordingActive()) {
            finishSilently();
            return;
        }
        MediaProjectionManager projectionManager =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (projectionManager == null) {
            finishSilently();
            return;
        }
        @SuppressWarnings("deprecation")
        Intent captureIntent = projectionManager.createScreenCaptureIntent();
        try {
            startActivityForResult(captureIntent, REQUEST_MEDIA_PROJECTION);
        } catch (RuntimeException ex) {
            finishSilently();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_MEDIA_PROJECTION && resultCode == RESULT_OK && data != null) {
            GamePreset preset = GameHubStore.getInstance(this).getSelectedGame();
            SmartRecordingProfileSelector.AudioMode audioMode = preset.audioMode;
            if (audioMode != SmartRecordingProfileSelector.AudioMode.MUTE
                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                audioMode = SmartRecordingProfileSelector.AudioMode.MUTE;
            }

            try {
                startForegroundService(RecordingRequest.create(this, resultCode, data, preset, audioMode, true));
            } catch (RuntimeException ex) {
                android.widget.Toast.makeText(this, R.string.recording_start_failed,
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        }
        finishSilently();
    }

    private void finishSilently() {
        finish();
    }
}
