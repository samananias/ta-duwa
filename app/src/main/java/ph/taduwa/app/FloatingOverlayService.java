package ph.taduwa.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;

/**
 * Decoupled overlay service keeping the Option B floating Pop Icon alive across
 * recording sessions (Active -> Idle ready for New Record) until dragged to the
 * lower-center dismiss zone. Runs no foreground notification of its own when idle.
 */
public class FloatingOverlayService extends Service {

    public static final String ACTION_SHOW_RECORDING = "ph.taduwa.app.overlay.SHOW_RECORDING";
    public static final String ACTION_UPDATE_PAUSED = "ph.taduwa.app.overlay.UPDATE_PAUSED";
    public static final String ACTION_SET_IDLE = "ph.taduwa.app.overlay.SET_IDLE";
    public static final String ACTION_DISMISS = "ph.taduwa.app.overlay.DISMISS";

    public static final String EXTRA_PAUSED = "paused";

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static volatile FloatingOverlayService activeInstance;

    private FloatingControlOverlay overlay;

    public static boolean isOverlayVisible() {
        FloatingOverlayService instance = activeInstance;
        return instance != null && instance.overlay != null && instance.overlay.isShowing();
    }

    public static void setTemporarilyHiddenDirect(boolean hidden) {
        MAIN_HANDLER.post(() -> {
            FloatingOverlayService instance = activeInstance;
            if (instance != null && instance.overlay != null) {
                instance.overlay.setTemporarilyHidden(hidden);
            }
        });
    }

    public static void sendOverlayCommand(Context context, String action) {
        Intent intent = new Intent(context.getApplicationContext(), FloatingOverlayService.class);
        intent.setAction(action);
        context.getApplicationContext().startService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_DISMISS.equals(action)) {
            dismissAndStop();
            return START_NOT_STICKY;
        }
        if (ACTION_SET_IDLE.equals(action)) {
            if (overlay != null && overlay.isShowing()) {
                overlay.setOverlayState(FloatingControlOverlay.OverlayState.IDLE);
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (!Settings.canDrawOverlays(this)) {
            dismissAndStop();
            return START_NOT_STICKY;
        }
        ensureOverlay();
        if (ACTION_SHOW_RECORDING.equals(action)) {
            overlay.show(FloatingControlOverlay.OverlayState.RECORDING);
        } else if (ACTION_UPDATE_PAUSED.equals(action)) {
            boolean paused = intent.getBooleanExtra(EXTRA_PAUSED, false);
            if (overlay.isShowing()) {
                overlay.setOverlayState(paused
                        ? FloatingControlOverlay.OverlayState.PAUSED
                        : FloatingControlOverlay.OverlayState.RECORDING);
            }
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (overlay != null) {
            overlay.hide();
            overlay = null;
        }
        if (activeInstance == this) {
            activeInstance = null;
        }
        super.onDestroy();
    }

    private void ensureOverlay() {
        if (overlay != null) {
            return;
        }
        overlay = new FloatingControlOverlay(this, new FloatingControlOverlay.OnOverlayActionListener() {
            @Override
            public void onStartNewRecordingRequested() {
                if (ScreenRecordingService.isRecordingActive()) {
                    return;
                }
                Intent consentIntent = new Intent(FloatingOverlayService.this, OverlayConsentActivity.class);
                consentIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION
                        | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
                try {
                    startActivity(consentIntent);
                } catch (RuntimeException ex) {
                    Intent fallback = new Intent(FloatingOverlayService.this, MainActivity.class);
                    fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(fallback);
                }
            }

            @Override
            public void onTogglePauseRequested() {
                sendRecorderAction(ScreenRecordingService.ACTION_TOGGLE_PAUSE, false, false);
            }

            @Override
            public void onScreenshotRequested() {
                sendRecorderAction(ScreenRecordingService.ACTION_SCREENSHOT, false, false);
            }

            @Override
            public void onStopRequested() {
                sendRecorderAction(ScreenRecordingService.ACTION_STOP, true, false);
            }

            @Override
            public void onDismissRequested() {
                if (ScreenRecordingService.isRecordingActive()) {
                    sendRecorderAction(ScreenRecordingService.ACTION_STOP, true, true);
                }
                dismissAndStop();
            }
        });
    }

    private void sendRecorderAction(
            String action,
            boolean stoppedFromPop,
            boolean dismissOverlayAfterStop) {
        Intent recorderIntent = new Intent(this, ScreenRecordingService.class);
        recorderIntent.setAction(action);
        if (stoppedFromPop) {
            recorderIntent.putExtra(ScreenRecordingService.EXTRA_STOPPED_FROM_POP, true);
        }
        if (dismissOverlayAfterStop) {
            recorderIntent.putExtra(ScreenRecordingService.EXTRA_DISMISS_OVERLAY, true);
        }
        try {
            startService(recorderIntent);
        } catch (RuntimeException ignored) {
        }
    }

    private void dismissAndStop() {
        if (overlay != null) {
            overlay.hide();
            overlay = null;
        }
        stopSelf();
    }
}
