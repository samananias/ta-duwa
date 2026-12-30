package ph.taduwa.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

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
    public static final String ACTION_UPDATE_BOOST_ACTIVE = "ph.taduwa.app.overlay.UPDATE_BOOST_ACTIVE";

    public static final String EXTRA_PAUSED = "paused";
    public static final String EXTRA_BOOST_ACTIVE = "boost_active";

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static volatile FloatingOverlayService activeInstance;

    private FloatingControlOverlay overlay;
    private ShizukuBoostManager boostManager;
    private final ShizukuBoostManager.SessionListener boostSessionListener =
            (boostActive, autoRestoreEnabled) -> {
                if (overlay != null && overlay.isShowing()) {
                    overlay.setBoostActive(boostActive);
                }
            };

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

    static void updateMicStatus() {
        FloatingOverlayService live = activeInstance;
        if (live != null && live.overlay != null && live.overlay.isShowing()) {
            live.overlay.updateMicStatus();
        }
    }

    static void updatePaused(boolean paused) {
        FloatingOverlayService live = activeInstance;
        if (live != null) live.handleOverlayAction(ACTION_UPDATE_PAUSED, paused, false);
    }

    public static void updateBoostActive(Context context, boolean boostActive) {
        MAIN_HANDLER.post(() -> {
            FloatingOverlayService instance = activeInstance;
            if (instance != null && instance.overlay != null && instance.overlay.isShowing()) {
                instance.overlay.setBoostActive(boostActive);
            }
        });
    }

    static void hideRecordingIcon() {
        FloatingOverlayService live = activeInstance;
        if (live != null && live.overlay != null) live.overlay.hide();
    }

    public static boolean sendOverlayCommand(Context context, String action) {
        FloatingOverlayService instance = activeInstance;
        if (instance != null) {
            instance.handleOverlayAction(action, false, false);
            return !ACTION_SHOW_RECORDING.equals(action) || isOverlayVisible();
        }
        Intent intent = new Intent(context.getApplicationContext(), FloatingOverlayService.class);
        intent.setAction(action);
        try {
            return context.getApplicationContext().startService(intent) != null;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        boostManager = ShizukuBoostManager.getInstance(this);
        boostManager.addSessionListener(boostSessionListener);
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
        boolean paused = intent.getBooleanExtra(EXTRA_PAUSED, false);
        boolean boostActive = intent.getBooleanExtra(EXTRA_BOOST_ACTIVE,
                boostManager != null && boostManager.isBoostActive());
        handleOverlayAction(action, paused, boostActive);
        return START_NOT_STICKY;
    }

    private void handleOverlayAction(String action, boolean paused, boolean boostActiveFromIntent) {
        if (LiveService.busy() || ACTION_DISMISS.equals(action)) {
            dismissAndStop();
            return;
        }
        if (ACTION_SET_IDLE.equals(action)) {
            if (overlay != null && overlay.isShowing()) {
                overlay.setOverlayState(FloatingControlOverlay.OverlayState.IDLE);
                overlay.setBoostActive(boostManager != null && boostManager.isBoostActive());
            } else {
                stopSelf();
            }
            return;
        }
        if (ACTION_UPDATE_BOOST_ACTIVE.equals(action)) {
            if (overlay != null && overlay.isShowing()) {
                overlay.setBoostActive(boostActiveFromIntent);
            }
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            if (ACTION_SHOW_RECORDING.equals(action)) ScreenRecordingService.iconShowFailed();
            dismissAndStop();
            return;
        }
        ensureOverlay();
        if (ACTION_SHOW_RECORDING.equals(action)) {
            overlay.setBoostActive(boostManager != null && boostManager.isBoostActive());
            if (!ScreenRecordingService.wantsIcon()) {
                dismissAndStop();
                return;
            }
            try {
                overlay.show(ScreenRecordingService.isRecordingPaused()
                        ? FloatingControlOverlay.OverlayState.PAUSED : FloatingControlOverlay.OverlayState.RECORDING);
            } catch (RuntimeException denied) {
                dismissAndStop();
                ScreenRecordingService.iconShowFailed();
            }
        } else if (ACTION_UPDATE_PAUSED.equals(action)) {
            if (overlay.isShowing()) {
                overlay.setOverlayState(paused
                        ? FloatingControlOverlay.OverlayState.PAUSED
                        : FloatingControlOverlay.OverlayState.RECORDING);
            }
        }
    }

    @Override
    public void onDestroy() {
        if (boostManager != null) {
            boostManager.removeSessionListener(boostSessionListener);
        }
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
            public void onHideRequested() {
                sendRecorderAction(ScreenRecordingService.ACTION_HIDE_ICON, false, false);
            }

            @Override
            public void onStopRequested() {
                sendRecorderAction(ScreenRecordingService.ACTION_STOP, true, false);
            }

            @Override
            public void onRestoreBoostRequested() {
                ShizukuBoostManager mgr = boostManager != null
                        ? boostManager
                        : ShizukuBoostManager.getInstance(FloatingOverlayService.this);
                mgr.ensureInitialized();
                mgr.restoreSessionTweaks((ok, summary) -> Toast.makeText(
                        getApplicationContext(),
                        ok ? R.string.toast_boost_restored_from_pop : R.string.toast_boost_restore_failed,
                        Toast.LENGTH_SHORT).show());
            }

            @Override
            public void onDismissRequested() {
                if (ScreenRecordingService.isRecordingActive()) {
                    sendRecorderAction(ScreenRecordingService.ACTION_STOP, true, true);
                }
                dismissAndStop();
            }
        });
        overlay.setBoostActive(boostManager != null && boostManager.isBoostActive());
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
