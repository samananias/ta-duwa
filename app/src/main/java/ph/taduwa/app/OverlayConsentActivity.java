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
            SmartRecordingProfileSelector.Mode mode = ScreenRecordingService.loadModePref(this);
            boolean preferLandscape = ScreenRecordingService.loadPreferLandscapePref(this);
            SmartRecordingProfileSelector.AudioMode audioMode = ScreenRecordingService.loadAudioModePref(this);
            if (audioMode != SmartRecordingProfileSelector.AudioMode.MUTE
                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                audioMode = SmartRecordingProfileSelector.AudioMode.MUTE;
            }

            DeviceReadinessDiagnostics.ReadinessReport report =
                    DeviceReadinessDiagnostics.collect(this, preferLandscape);
            SmartRecordingProfileSelector.RecordingProfile profile =
                    SmartRecordingProfileSelector.selectProfile(
                            mode,
                            report.snapshot,
                            new SmartRecordingProfileSelector.AndroidAvcEncoderChecker());

            Intent startIntent = new Intent(this, ScreenRecordingService.class);
            startIntent.setAction(ScreenRecordingService.ACTION_START);
            startIntent.putExtra(ScreenRecordingService.EXTRA_RESULT_CODE, resultCode);
            startIntent.putExtra(ScreenRecordingService.EXTRA_RESULT_DATA, data);
            startIntent.putExtra(ScreenRecordingService.EXTRA_WIDTH, profile.width);
            startIntent.putExtra(ScreenRecordingService.EXTRA_HEIGHT, profile.height);
            startIntent.putExtra(ScreenRecordingService.EXTRA_FPS, profile.fps);
            startIntent.putExtra(ScreenRecordingService.EXTRA_BITRATE, profile.bitrateBps);
            startIntent.putExtra(ScreenRecordingService.EXTRA_BASELINE, profile.preferBaselineProfile);
            startIntent.putExtra(ScreenRecordingService.EXTRA_AUDIO_MODE, audioMode.name());
            startIntent.putExtra(ScreenRecordingService.EXTRA_CODEC_NAME, profile.inspectedCodecName);
            startIntent.putExtra(ScreenRecordingService.EXTRA_SHOW_POP_ICON, true);
            startForegroundService(startIntent);
        }
        finishSilently();
    }

    private void finishSilently() {
        finish();
    }
}
