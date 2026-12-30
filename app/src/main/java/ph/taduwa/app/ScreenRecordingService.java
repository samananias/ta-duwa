package ph.taduwa.app;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaCodecInfo;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.Surface;
import android.widget.Toast;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.List;

import ph.taduwa.app.RecordingSessionState.MicStatus;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Foreground service active only while recording gameplay via MediaProjection.
 * Delegates the persistent Option B overlay lifecycle to FloatingOverlayService
 * so stopping a capture cleanly ends the recording service and leaves the floater idle.
 */
public class ScreenRecordingService extends Service {

    public static final String ACTION_START = "ph.taduwa.app.action.START_RECORDING";
    public static final String ACTION_TOGGLE_PAUSE = "ph.taduwa.app.action.TOGGLE_PAUSE";
    public static final String ACTION_SCREENSHOT = "ph.taduwa.app.action.TAKE_SCREENSHOT";
    public static final String ACTION_STOP = "ph.taduwa.app.action.STOP_RECORDING";

    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String EXTRA_AUDIO_MODE = "audio_mode";
    public static final String EXTRA_SHOW_POP_ICON = "show_pop_icon";
    public static final String EXTRA_STOPPED_FROM_POP = "stopped_from_pop";
    public static final String EXTRA_DISMISS_OVERLAY = "dismiss_overlay";

    private static final String PREFS_NAME = "taduwa_prefs";
    private static final String KEY_MODE = "mode";
    private static final String KEY_LANDSCAPE = "prefer_landscape";
    private static final String SAVED_AUDIO_WARNING = "saved_audio_warning";
    private static final String KEY_AUDIO_MODE = "audio_mode";
    private static final String KEY_SHOW_POP_ICON = "show_pop_icon";

    private static final String CHANNEL_ID = "taduwa_recording_channel";
    private static final int NOTIFICATION_ID = 3001;
    private static final long SCREENSHOT_OVERLAY_HIDE_DELAY_MS = 80L;
    private static final long SCREENSHOT_TIMEOUT_MS = 900L;

    public interface RecordingStateListener {
        void onRecordingStarted(int width, int height, int fps);

        void onRecordingControlsChanged();

        void onRecordingPausedChanged(boolean paused);

        void onRecordingStopped(String savedDisplayName, boolean stoppedExternally);

        void onRecordingFailed(String message);
    }

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static volatile WeakReference<RecordingStateListener> listenerRef = new WeakReference<>(null);
    private static volatile boolean recordingActive = false;
    private static volatile boolean recordingPaused = false;
    private static volatile int activeWidth = 0;
    private static volatile int activeHeight = 0;
    private static volatile int activeFps = 0;

    private static final RecordingSessionState SESSION = new RecordingSessionState();
    private final HandlerThread captureThread = new HandlerThread("TaDuwa-Capture");
    private Handler capture;
    private long sessionId;
    private static volatile CaptureControls controls;
    static final String ACTION_SHOW_ICON = "ph.taduwa.app.SHOW_ICON";
    static final String ACTION_HIDE_ICON = "ph.taduwa.app.HIDE_ICON";
    private static final String PAUSE = "ph.taduwa.app.PAUSE";
    private static final String RESUME = "ph.taduwa.app.RESUME";

    static long elapsedMs() {
        CaptureControls c = controls;
        return c == null ? 0 : c.elapsedMs(SystemClock.elapsedRealtime());
    }

    static boolean wantsIcon() {
        CaptureControls c = controls;
        return recordingActive && c != null && c.visible();
    }

    static boolean canNotify(Context context, String channelId) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null || !nm.areNotificationsEnabled()) return false;
        NotificationChannel channel = nm.getNotificationChannel(channelId);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private void setIcon(boolean show) {
        CaptureControls c = controls;
        if (c == null || !SESSION.isActive(sessionId)) return;
        if (!show && !canNotify(this, CHANNEL_ID)) {
            Toast.makeText(this, R.string.icon_needs_notifications, Toast.LENGTH_SHORT).show();
            return;
        }
        if (show && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.pop_icon_needs_permission, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!c.setIconVisible(sessionId, show, true)) return;
        if (show) showRecordingIcon(c);
        else FloatingOverlayService.hideRecordingIcon();
        refreshControls();
    }

    private static WeakReference<ScreenRecordingService> running = new WeakReference<>(null);

    static void iconShowFailed() {
        CaptureControls c = controls;
        ScreenRecordingService service = running.get();
        if (c != null && service != null && SESSION.isActive(service.sessionId)) {
            c.showFailed();
            service.refreshControls();
        }
    }

    private void showRecordingIcon(CaptureControls c) {
        if (!FloatingOverlayService.sendOverlayCommand(this, FloatingOverlayService.ACTION_SHOW_RECORDING)) {
            c.setIconVisible(sessionId, false, true);
        }
    }

    private void refreshControls() {
        updateRecordingNotification(activeWidth, activeHeight, activeFps, recordingPaused);
        RecordingStateListener listener = listenerRef.get();
        if (listener != null) listener.onRecordingControlsChanged();
    }
    private PowerManager.OnThermalStatusChangedListener thermalListener;
    private RecordingThermalPolicy thermalPolicy;
    private String recordingGame;
    private Runnable cancelScreenshot;

    static boolean isCaptureBusy() {
        return SESSION.isBusy() || LiveService.busy();
    }

    static void rememberFailure(Context context) {
        context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putBoolean("capture_failed", true).apply();
    }

    static String consumeSavedAudioWarning(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String text = prefs.getString(SAVED_AUDIO_WARNING, null);
        if (text != null) prefs.edit().remove(SAVED_AUDIO_WARNING).apply();
        return text;
    }

    static boolean consumeFailure(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (!prefs.getBoolean("capture_failed", false)) return false;
        prefs.edit().remove("capture_failed").apply();
        return true;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = new WeakReference<>(this);
        captureThread.start();
        capture = new Handler(captureThread.getLooper());
    }
    private MediaProjection mediaProjection;
    private MediaProjection.Callback projectionCallback;
    private VirtualDisplay virtualDisplay;
    private Surface activeCaptureSurface;
    private MediaRecorder mediaRecorder;
    private AudioManager.AudioRecordingCallback micCallback;
    private InternalGameAudioRecorder internalAudioRecorder;
    private ParcelFileDescriptor outputPfd;
    private Uri outputUri;
    private String outputDisplayName;
    private WifiManager.WifiLock lowLatencyWifiLock;
    private volatile boolean capturingScreenshot = false;

    public static void saveShowPopIconPref(Context context, boolean showPopIcon) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putBoolean(KEY_SHOW_POP_ICON, showPopIcon)
                .apply();
    }

    public static SmartRecordingProfileSelector.Mode loadModePref(Context context) {
        String raw = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_MODE, SmartRecordingProfileSelector.Mode.BALANCED_30.name());
        try {
            return SmartRecordingProfileSelector.Mode.valueOf(raw);
        } catch (IllegalArgumentException ex) {
            return SmartRecordingProfileSelector.Mode.BALANCED_30;
        }
    }

    public static boolean loadPreferLandscapePref(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_LANDSCAPE, true);
    }

    public static SmartRecordingProfileSelector.AudioMode loadAudioModePref(Context context) {
        String raw = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_AUDIO_MODE, SmartRecordingProfileSelector.AudioMode.GAME_AUDIO.name());
        return parseAudioMode(raw);
    }

    public static boolean loadShowPopIconPref(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SHOW_POP_ICON, true);
    }

    public static void setListener(RecordingStateListener listener) {
        listenerRef = new WeakReference<>(listener);
    }

    public static boolean isRecordingActive() {
        return recordingActive;
    }

    public static boolean isRecordingPaused() {
        return recordingPaused;
    }

    public static int getActiveWidth() {
        return activeWidth;
    }

    public static int getActiveHeight() {
        return activeHeight;
    }

    public static int getActiveFps() {
        return activeFps;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (!ACTION_START.equals(action) && !SESSION.isBusy()) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        CaptureControls current = controls;
        if (intent.getData() != null && (current == null
                || !current.accepts(intent.getData().getLastPathSegment()))) return START_NOT_STICKY;
        if (ACTION_SHOW_ICON.equals(action) || ACTION_HIDE_ICON.equals(action)) {
            setIcon(ACTION_SHOW_ICON.equals(action));
            return START_NOT_STICKY;
        }
        if (PAUSE.equals(action) || RESUME.equals(action)) {
            capture.post(() -> {
                if (current != null && current == controls && SESSION.isActive(sessionId)
                        && recordingPaused != PAUSE.equals(action)) togglePauseInternal();
            });
            return START_NOT_STICKY;
        }
        if (ACTION_STOP.equals(action)) {
            boolean fromPop = intent.getBooleanExtra(EXTRA_STOPPED_FROM_POP, false);
            boolean dismissOverlay = intent.getBooleanExtra(EXTRA_DISMISS_OVERLAY, false);
            requestStop(sessionId, false, fromPop, dismissOverlay);
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE_PAUSE.equals(action)) {
            capture.post(this::togglePauseInternal);
            return START_NOT_STICKY;
        }
        if (ACTION_SCREENSHOT.equals(action)) {
            capture.post(this::takeScreenshotInternal);
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action)) {
            handleStart(intent);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        requestStop(sessionId, true, false, false);
        captureThread.quitSafely();
        if (running.get() == this) running.clear();
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private void handleStart(Intent intent) {
        ResultReceiver receiver = intent.getParcelableExtra(RecordingRequest.RECEIVER);
        if (LiveService.busy()) {
            if (receiver != null) receiver.send(Activity.RESULT_CANCELED, null);
            stopSelf();
            return;
        }
        long id = SESSION.begin();
        if (id == 0) {
            if (receiver != null) receiver.send(Activity.RESULT_CANCELED, null);
            return;
        }
        sessionId = id;
        long deadline = intent.getLongExtra(RecordingRequest.DEADLINE, Long.MAX_VALUE);
        String game = intent.getStringExtra(RecordingRequest.GAME);
        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
        Intent resultData = extractResultData(intent);
        String mode = intent.getStringExtra(RecordingRequest.MODE);
        boolean landscape = intent.getBooleanExtra(RecordingRequest.LANDSCAPE, true);
        boolean showPopIcon = intent.getBooleanExtra(EXTRA_SHOW_POP_ICON, true);

        SmartRecordingProfileSelector.AudioMode requestedAudio = parseAudioMode(intent.getStringExtra(EXTRA_AUDIO_MODE));
        boolean hasAudioPerm = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        SmartRecordingProfileSelector.AudioMode effectiveAudio =
                (requestedAudio != SmartRecordingProfileSelector.AudioMode.MUTE && !hasAudioPerm)
                        ? SmartRecordingProfileSelector.AudioMode.MUTE
                        : requestedAudio;

        int fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && effectiveAudio != SmartRecordingProfileSelector.AudioMode.MUTE) {
            fgsType |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }

        try {
            createNotificationChannel();
            startForeground(NOTIFICATION_ID, buildRecordingNotification(0, 0, 0, false), fgsType);
        } catch (RuntimeException ex) {
            SESSION.beginStop(id);
            SESSION.finish(id);
            if (receiver != null) receiver.send(Activity.RESULT_CANCELED, null);
            failAndStop(getString(R.string.recording_start_failed));
            return;
        }
        capture.post(() -> {
            boolean started = false;
            try {
                if (resultCode != Activity.RESULT_OK || resultData == null
                        || SystemClock.elapsedRealtime() >= deadline) {
                    throw new IOException("Capture consent unavailable or launch deadline reached");
                }
                requireStarting(id, deadline);
                SmartRecordingProfileSelector.RecordingProfile profile = SmartRecordingProfileSelector.selectForAudio(
                        SmartRecordingProfileSelector.Mode.valueOf(mode), RecordingDeviceState.collect(this, landscape),
                        new SmartRecordingProfileSelector.AndroidAvcEncoderChecker(), effectiveAudio);
                requireStarting(id, deadline);
                startCaptureSession(id, resultCode, resultData, profile.inspectedCodecName,
                        profile.width, profile.height, profile.fps, profile.bitrateBps,
                        profile.preferBaselineProfile, effectiveAudio, deadline);
                if (SystemClock.elapsedRealtime() >= deadline ||
                        !SESSION.markStarted(id, requestedAudio, hasAudioPerm)) {
                    throw new IOException("Recording startup cancelled");
                }
                recordingPaused = false;
                controls = new CaptureControls(id, SystemClock.elapsedRealtime(),
                        showPopIcon && Settings.canDrawOverlays(this));
                recordingActive = true;
                started = true;
                if (effectiveAudio == SmartRecordingProfileSelector.AudioMode.MIC) {
                    checkMicAtStart(id, mediaRecorder);
                }
                acquireLowLatencyWifiLockOnWorker();
                startThermalWatch(game);
                MAIN_HANDLER.post(() -> {
                    if (!SESSION.isActive(id)) return;
                    if (wantsIcon()) showRecordingIcon(controls);
                    else FloatingOverlayService.hideRecordingIcon();
                    updateRecordingNotification(activeWidth, activeHeight, activeFps, false);
                    warnIfMuted(id);
                    notifyStarted(activeWidth, activeHeight, activeFps);
                });
            } catch (Exception ex) {
                if (SESSION.beginStop(id)) {
                    stopThermalWatch();
                    releaseResourcesOnWorker();
                    cleanupPendingMediaRow();
                    MAIN_HANDLER.post(() -> {
                        SESSION.finish(id);
                        failAndStop(getString(R.string.recording_start_failed));
                    });
                }
            } finally {
                if (receiver != null) receiver.send(started ? Activity.RESULT_OK : Activity.RESULT_CANCELED, null);
            }
        });
    }

    private void startThermalWatch(String game) {
        PowerManager power = getSystemService(PowerManager.class);
        if (power == null || !GameBoostCommands.isValidPackageName(game)) return;
        RecordingThermalPolicy policy = new RecordingThermalPolicy();
        thermalPolicy = policy;
        recordingGame = game;
        thermalListener = status -> policy.onStatus(status, SystemClock.elapsedRealtime());
        try {
            power.addThermalStatusListener(capture::post, thermalListener);
            thermalListener.onThermalStatusChanged(power.getCurrentThermalStatus());
        } catch (RuntimeException unavailable) {
            stopThermalWatch();
        }
    }

    private void stopThermalWatch() {
        if (thermalListener == null) return;
        try {
            getSystemService(PowerManager.class).removeThermalStatusListener(thermalListener);
        } catch (RuntimeException ignored) {
            // Some OEMs report no thermal support.
        }
        thermalListener = null;
        if (thermalPolicy.recommendLightweight(SystemClock.elapsedRealtime())) {
            GameHubStore.getInstance(this).recommendLightweight(recordingGame);
        }
        thermalPolicy = null;
    }

    private static void requireStarting(long id, long deadline) throws IOException {
        if (!SESSION.mayPrepare(id, SystemClock.elapsedRealtime(), deadline)) {
            throw new IOException("Recording cancelled or deadline reached");
        }
    }

    private void startCaptureSession(
            long id,
            int resultCode,
            Intent resultData,
            String preferredCodecName,
            int width,
            int height,
            int fps,
            int bitrate,
            boolean preferBaseline,
            SmartRecordingProfileSelector.AudioMode audioMode, long deadline) throws IOException {
        MediaProjectionManager projectionManager =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (projectionManager == null) {
            throw new IllegalStateException("MediaProjectionManager unavailable");
        }

        mediaProjection = projectionManager.getMediaProjection(resultCode, resultData);
        if (mediaProjection == null) {
            throw new IllegalStateException("MediaProjection session rejected");
        }

        projectionCallback = new MediaProjection.Callback() {
            @Override
            public void onStop() {
                requestStop(id, true, false, false);
            }

            @Override
            public void onCapturedContentResize(int newWidth, int newHeight) {
            }

            @Override
            public void onCapturedContentVisibilityChanged(boolean isVisible) {
            }
        };
        mediaProjection.registerCallback(projectionCallback, MAIN_HANDLER);

        requireStarting(id, deadline);
        prepareMediaStoreOutput();
        outputPfd = getContentResolver().openFileDescriptor(outputUri, "rw");
        if (outputPfd == null) {
            throw new IOException("Unable to open Movies/TaDuwa file descriptor");
        }

        requireStarting(id, deadline);
        Surface captureSurface = null;
        if (audioMode == SmartRecordingProfileSelector.AudioMode.GAME_AUDIO) {
            // Retry a lower video configuration before abandoning audio. Never reuse the grant.
            while (captureSurface == null) {
                requireStarting(id, deadline);
                internalAudioRecorder = new InternalGameAudioRecorder();
                try {
                    internalAudioRecorder.prepare(this, mediaProjection, outputPfd.getFileDescriptor(),
                            preferredCodecName, width, height, fps, bitrate, preferBaseline,
                            selectAvcLevel(width, height, fps));
                    captureSurface = internalAudioRecorder.getInputSurface();
                } catch (InternalGameAudioRecorder.VideoSetupException videoFailure) {
                    internalAudioRecorder.releaseQuietly();
                    internalAudioRecorder = null;
                    if (SystemClock.elapsedRealtime() >= deadline) throw videoFailure;
                    SmartRecordingProfileSelector.RecordingProfile lower =
                            lowerVideoProfile(width, height, fps);
                    if (lower == null) throw videoFailure;
                    width = lower.width;
                    height = lower.height;
                    fps = lower.fps;
                    bitrate = lower.bitrateBps;
                    preferBaseline = lower.preferBaselineProfile;
                    preferredCodecName = lower.inspectedCodecName;
                } catch (IOException | RuntimeException audioFailure) {
                    internalAudioRecorder.releaseQuietly();
                    internalAudioRecorder = null;
                    showToastOnMainThread(getString(R.string.toast_audio_fallback_mute));
                    audioMode = SmartRecordingProfileSelector.AudioMode.MUTE;
                    if (fps > 60) {
                        SmartRecordingProfileSelector.RecordingProfile lower = lowerVideoProfile(width, height, fps);
                        if (lower == null) throw audioFailure;
                        width = lower.width;
                        height = lower.height;
                        fps = lower.fps;
                        bitrate = lower.bitrateBps;
                        preferBaseline = lower.preferBaselineProfile;
                    }
                    break;
                }
            }
        }
        // MediaRecorder selects its own AVC implementation. Only retry smaller targets
        // before creating the single virtual display authorized by this grant.
        while (captureSurface == null) {
            requireStarting(id, deadline);
            try {
                prepareRecorderWithBaselineFallback(width, height, fps, bitrate, preferBaseline, audioMode);
                captureSurface = mediaRecorder.getSurface();
            } catch (RuntimeException | IOException failure) {
                if (mediaRecorder != null) {
                    try { mediaRecorder.release(); } catch (RuntimeException ignored) {}
                    mediaRecorder = null;
                }
                requireStarting(id, deadline);
                SmartRecordingProfileSelector.RecordingProfile lower = lowerVideoProfile(width, height, fps);
                if (lower == null) throw failure;
                width = lower.width;
                height = lower.height;
                fps = lower.fps;
                bitrate = lower.bitrateBps;
                preferBaseline = lower.preferBaselineProfile;
            }
        }
        requireStarting(id, deadline);
        activeWidth = width;
        activeHeight = height;
        activeFps = fps;
        activeCaptureSurface = captureSurface;
        int densityDpi = getResources().getDisplayMetrics().densityDpi;
        virtualDisplay = mediaProjection.createVirtualDisplay(
                "TaDuwaCapture",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                captureSurface,
                null,
                MAIN_HANDLER);

        if (virtualDisplay == null) throw new IOException("Display unavailable");
        requireStarting(id, deadline);
        if (internalAudioRecorder != null) {
            internalAudioRecorder.start(() -> requestStop(id, true, false, false));
        } else {
            if (audioMode == SmartRecordingProfileSelector.AudioMode.MIC) {
                watchMic(id, mediaRecorder);
            }
            mediaRecorder.start();
        }
    }

    // Register before start and query this recorder only. A quiet room is not a muted mic.
    private void watchMic(long id, MediaRecorder recorder) {
        micCallback = new AudioManager.AudioRecordingCallback() {
            @Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
                if (micCallback != this || !SESSION.isActive(id) || recordingPaused) return;
                if (readMic(id, recorder)) postMicChange(id);
            }
        };
        try {
            recorder.registerAudioRecordingCallback(capture::post, micCallback);
        } catch (RuntimeException unsupported) {
            // An unavailable monitor must not prevent video capture.
            micCallback = null;
        }
    }

    private void postMicChange(long id) {
        MAIN_HANDLER.post(() -> {
            if (!SESSION.isActive(id) || recordingPaused) return;
            updateRecordingNotification(activeWidth, activeHeight, activeFps, false);
            FloatingOverlayService.updateMicStatus();
            warnIfMuted(id);
            RecordingStateListener listener = listenerRef.get();
            if (listener != null) listener.onRecordingControlsChanged();
        });
    }

    private boolean readMic(long id, MediaRecorder recorder) {
        try {
            AudioRecordingConfiguration config = recorder.getActiveRecordingConfiguration();
            return config != null && SESSION.updateMic(id, config.isClientSilenced());
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private void checkMicAtStart(long id, MediaRecorder recorder) {
        readMic(id, recorder);
        if (SESSION.micStatus() == MicStatus.UNKNOWN) {
            // Some devices publish the first configuration after start() returns.
            capture.postDelayed(() -> {
                if (mediaRecorder != recorder || !SESSION.isActive(id) || recordingPaused
                        || SESSION.micStatus() != MicStatus.UNKNOWN) return;
                if (readMic(id, recorder)) postMicChange(id);
            }, 500L);
        }
    }

    private void stopMicWatch() {
        if (micCallback == null) return;
        try {
            mediaRecorder.unregisterAudioRecordingCallback(micCallback);
        } catch (RuntimeException ignored) {
            // The system may already have torn down the recorder.
        }
        micCallback = null;
    }

    static int micStatusText() {
        switch (SESSION.micStatus()) {
            case SILENCED: return R.string.mic_silenced;
            case DENIED: return R.string.recording_audio_denied_fallback;
            case UNKNOWN: return R.string.mic_unknown;
            case AVAILABLE: return R.string.mic_available;
            default: return 0;
        }
    }

    static int audioWarningBadge() {
        switch (SESSION.micStatus()) {
            case SILENCED: return R.string.mic_off_badge;
            case DENIED: return R.string.audio_off_badge;
            default: return 0;
        }
    }

    private void warnIfMuted(long id) {
        int text = micStatusText();
        if (text != 0 && SESSION.takeMicWarning(id)) {
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
        }
    }

    private SmartRecordingProfileSelector.RecordingProfile lowerVideoProfile(int width, int height, int fps) {
        SmartRecordingProfileSelector.DeviceSnapshot snapshot = RecordingDeviceState.collect(this, width >= height);
        SmartRecordingProfileSelector.AndroidAvcEncoderChecker checker =
                new SmartRecordingProfileSelector.AndroidAvcEncoderChecker();
        for (SmartRecordingProfileSelector.Mode mode : new SmartRecordingProfileSelector.Mode[] {
                SmartRecordingProfileSelector.Mode.AUTO, SmartRecordingProfileSelector.Mode.BALANCED_30,
                SmartRecordingProfileSelector.Mode.LIGHTWEIGHT }) {
            SmartRecordingProfileSelector.RecordingProfile candidate =
                    SmartRecordingProfileSelector.selectProfile(mode, snapshot, checker);
            if (candidate.hardwareVerified && candidate.width <= width && candidate.height <= height
                    && candidate.fps <= fps && (candidate.fps < fps || candidate.width < width
                    || candidate.height < height)) return candidate;
        }
        return null;
    }

    private void togglePauseInternal() {
        boolean nextPaused;
        int width;
        int height;
        int fps;
        if (!recordingActive) {
            return;
        }
        nextPaused = !recordingPaused;
        try {
            if (internalAudioRecorder != null) {
                if (nextPaused) {
                    internalAudioRecorder.pause();
                } else {
                    internalAudioRecorder.resume();
                }
            } else if (mediaRecorder != null) {
                if (nextPaused) {
                    mediaRecorder.pause();
                } else {
                    mediaRecorder.resume();
                }
            } else {
                return;
            }
        } catch (RuntimeException ex) {
            showToastOnMainThread(getString(R.string.recording_pause_unsupported));
            return;
        }
        if (!SESSION.setPaused(sessionId, nextPaused)) return;
        controls.pause(nextPaused, SystemClock.elapsedRealtime());
        recordingPaused = nextPaused;
        long id = sessionId;
        if (!nextPaused && SESSION.micStatus() == MicStatus.UNKNOWN) {
            checkMicAtStart(id, mediaRecorder);
        }
        width = activeWidth;
        height = activeHeight;
        fps = activeFps;

        MAIN_HANDLER.post(() -> {
            if (!SESSION.isActive(id)) return;
            FloatingOverlayService.updatePaused(nextPaused);
            if (!nextPaused) warnIfMuted(id);
            updateRecordingNotification(width, height, fps, nextPaused);
            notifyPausedChanged(nextPaused);
        });
    }

    private void takeScreenshotInternal() {
        long id = sessionId;
        if (!SESSION.isActive(id) || capturingScreenshot || virtualDisplay == null) return;
        capturingScreenshot = true;
        FloatingOverlayService.setTemporarilyHiddenDirect(true);
        capture.postDelayed(() -> captureSingleFrame(id), SCREENSHOT_OVERLAY_HIDE_DELAY_MS);
    }

    private void captureSingleFrame(long id) {
        if (!SESSION.isActive(id)) return;
        int width = activeWidth;
        int height = activeHeight;
        ImageReader reader;
        try {
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
        } catch (RuntimeException failure) {
            capturingScreenshot = false;
            FloatingOverlayService.setTemporarilyHiddenDirect(false);
            showToastOnMainThread(getString(R.string.toast_screenshot_failed));
            return;
        }
        // All completions share this worker, including stop and timeout.
        Runnable cleanup = () -> {
            if (cancelScreenshot == null) return;
            capture.removeCallbacks(cancelScreenshot);
            cancelScreenshot = null;
            if (SESSION.isActive(id)) {
                try {
                    virtualDisplay.setSurface(activeCaptureSurface);
                } catch (RuntimeException ex) {
                    rememberFailure(this);
                    requestStop(id, true, false, false);
                }
            }
            closeReaderQuietly(reader);
            capturingScreenshot = false;
            FloatingOverlayService.setTemporarilyHiddenDirect(false);
        };
        cancelScreenshot = () -> {
            cleanup.run();
            if (SESSION.isActive(id)) showToastOnMainThread(getString(R.string.toast_screenshot_failed));
        };
        Runnable timeout = cancelScreenshot;
        try {
            reader.setOnImageAvailableListener(source -> {
                if (cancelScreenshot != timeout) return;
                Bitmap bitmap = null;
                try (Image image = source.acquireLatestImage()) {
                    if (image != null) bitmap = extractBitmapFromImage(image, width, height);
                } catch (RuntimeException ignored) {
                    // Restore the recording surface before reporting the failed shot.
                } finally {
                    cleanup.run();
                }
                if (bitmap == null) {
                    showToastOnMainThread(getString(R.string.toast_screenshot_failed));
                } else {
                    Bitmap shot = bitmap;
                    new Thread(() -> persistScreenshotPng(shot), "TaDuwa-ShotSave").start();
                }
            }, capture);
            virtualDisplay.setSurface(reader.getSurface());
            capture.postDelayed(timeout, SCREENSHOT_TIMEOUT_MS);
        } catch (RuntimeException ex) {
            timeout.run();
        }
    }

    private static Bitmap extractBitmapFromImage(Image image, int targetW, int targetH) {
        Image.Plane[] planes = image.getPlanes();
        if (planes == null || planes.length == 0) {
            return null;
        }
        Image.Plane plane = planes[0];
        ByteBuffer buffer = plane.getBuffer();
        int pixelStride = Math.max(1, plane.getPixelStride());
        int rowStride = plane.getRowStride();
        int rowPadding = Math.max(0, rowStride - pixelStride * targetW);
        int paddedW = targetW + (rowPadding / pixelStride);

        Bitmap rawBitmap = Bitmap.createBitmap(paddedW, targetH, Bitmap.Config.ARGB_8888);
        buffer.rewind();
        rawBitmap.copyPixelsFromBuffer(buffer);
        if (rawBitmap.getWidth() == targetW && rawBitmap.getHeight() == targetH) {
            return rawBitmap;
        }
        Bitmap cropped = Bitmap.createBitmap(rawBitmap, 0, 0, targetW, targetH);
        rawBitmap.recycle();
        return cropped;
    }

    private void persistScreenshotPng(Bitmap bitmap) {
        ContentResolver resolver = getContentResolver();
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        String displayName = "TaDuwa_Shot_" + timestamp + ".png";

        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, displayName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/TaDuwa");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);

        Uri collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        Uri shotUri = null;
        try {
            shotUri = resolver.insert(collection, values);
            if (shotUri == null) {
                throw new IOException("MediaStore screenshot insert failed");
            }
            try (OutputStream out = resolver.openOutputStream(shotUri)) {
                if (out == null || !bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw new IOException("PNG compression failed");
                }
            }
            ContentValues finalized = new ContentValues();
            finalized.put(MediaStore.Images.Media.IS_PENDING, 0);
            resolver.update(shotUri, finalized, null, null);
            showToastOnMainThread(getString(R.string.toast_screenshot_saved, displayName));
        } catch (IOException | RuntimeException ex) {
            if (shotUri != null) {
                try {
                    resolver.delete(shotUri, null, null);
                } catch (RuntimeException ignored) {
                }
            }
            showToastOnMainThread(getString(R.string.toast_screenshot_failed));
        } finally {
            bitmap.recycle();
        }
    }

    private static void closeReaderQuietly(ImageReader reader) {
        if (reader != null) {
            try {
                reader.close();
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void showToastOnMainThread(String msg) {
        MAIN_HANDLER.post(() -> Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
    }

    private void prepareRecorderWithBaselineFallback(
            int width,
            int height,
            int fps,
            int bitrate,
            boolean preferBaseline,
            SmartRecordingProfileSelector.AudioMode audioMode) throws IOException {
        try {
            configureAndPrepareRecorder(width, height, fps, bitrate, preferBaseline, audioMode);
        } catch (RuntimeException | IOException primaryError) {
            if (!preferBaseline) {
                throw primaryError;
            }
            if (mediaRecorder != null) {
                try {
                    mediaRecorder.reset();
                    mediaRecorder.release();
                } catch (RuntimeException ignored) {
                }
                mediaRecorder = null;
            }
            configureAndPrepareRecorder(width, height, fps, bitrate, false, audioMode);
        }
    }

    private void configureAndPrepareRecorder(
            int width,
            int height,
            int fps,
            int bitrate,
            boolean applyBaselineProfile,
            SmartRecordingProfileSelector.AudioMode audioMode) throws IOException {
        mediaRecorder = createMediaRecorder();
        boolean withMic = audioMode == SmartRecordingProfileSelector.AudioMode.MIC;
        if (withMic) {
            mediaRecorder.setAudioSource(MediaRecorder.AudioSource.MIC);
        }
        mediaRecorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        mediaRecorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        mediaRecorder.setVideoSize(width, height);
        mediaRecorder.setVideoFrameRate(fps);
        mediaRecorder.setVideoEncodingBitRate(bitrate);
        if (applyBaselineProfile) {
            mediaRecorder.setVideoEncodingProfileLevel(
                    MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
                    selectAvcLevel(width, height, fps));
        }
        if (withMic) {
            mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            mediaRecorder.setAudioEncodingBitRate(128_000);
            mediaRecorder.setAudioSamplingRate(InternalGameAudioRecorder.resolveNativeSampleRate(this));
            mediaRecorder.setAudioChannels(2);
        }
        mediaRecorder.setOutputFile(outputPfd.getFileDescriptor());
        mediaRecorder.prepare();
    }

    private MediaRecorder createMediaRecorder() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new MediaRecorder(this);
        }
        @SuppressWarnings("deprecation")
        MediaRecorder legacyRecorder = new MediaRecorder();
        return legacyRecorder;
    }

    private static int selectAvcLevel(int width, int height, int fps) {
        long pixelsPerSecond = (long) width * (long) height * (long) fps;
        if (pixelsPerSecond <= 13_000_000L) {
            return MediaCodecInfo.CodecProfileLevel.AVCLevel3;
        }
        if (pixelsPerSecond <= 30_000_000L) {
            return MediaCodecInfo.CodecProfileLevel.AVCLevel31;
        }
        if (pixelsPerSecond <= 62_000_000L) {
            return MediaCodecInfo.CodecProfileLevel.AVCLevel32;
        }
        return MediaCodecInfo.CodecProfileLevel.AVCLevel42;
    }

    private void prepareMediaStoreOutput() throws IOException {
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        outputDisplayName = "TaDuwa_" + timestamp + ".mp4";

        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, outputDisplayName);
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/TaDuwa");
        values.put(MediaStore.Video.Media.IS_PENDING, 1);

        ContentResolver resolver = getContentResolver();
        Uri collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        outputUri = resolver.insert(collection, values);
        if (outputUri == null) {
            throw new IOException("Failed to create MediaStore video entry");
        }
    }

    private void requestStop(long id, boolean external, boolean fromPop, boolean dismiss) {
        if (!SESSION.beginStop(id)) return;
        capture.post(() -> finishCapture(id, external, fromPop, dismiss));
    }

    private void finishCapture(long id, boolean external, boolean fromPop, boolean dismiss) {
        stopMicWatch();
        boolean wasActive = recordingActive;
        CaptureControls previous = controls;
        boolean keepIcon = previous != null && previous.visible();
        if (previous != null) previous.finish();
        controls = null;
        recordingActive = false;
        recordingPaused = false;
        activeWidth = activeHeight = activeFps = 0;
        if (cancelScreenshot != null) cancelScreenshot.run();
        if (capturingScreenshot) FloatingOverlayService.setTemporarilyHiddenDirect(false);
        capturingScreenshot = false;
        stopThermalWatch();
        boolean valid = false;
        try {
            if (internalAudioRecorder != null && wasActive) {
                valid = internalAudioRecorder.stopAndRelease();
                internalAudioRecorder = null;
            } else if (mediaRecorder != null && wasActive) {
                mediaRecorder.stop();
                valid = true;
            }
        } catch (RuntimeException ignored) {
            // A short or interrupted capture may have no valid samples.
        } finally {
            releaseResourcesOnWorker();
        }
        String saved = null;
        if (valid && outputUri != null) {
            ContentValues finalized = new ContentValues();
            finalized.put(MediaStore.Video.Media.IS_PENDING, 0);
            try {
                if (getContentResolver().update(outputUri, finalized, null, null) > 0) {
                    saved = outputDisplayName;
                    outputUri = null;
                }
            } catch (RuntimeException ignored) {
                // Never advertise an unpublished row as a saved recording.
            }
        }
        cleanupPendingMediaRow();
        outputDisplayName = null;
        String name = saved;
        if (name != null) {
            MicStatus issue = SESSION.savedAudioIssue(id);
            int warning = issue == MicStatus.DENIED ? R.string.audio_saved_denied
                    : issue == MicStatus.SILENCED ? R.string.mic_saved_gap : 0;
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putString(SAVED_AUDIO_WARNING, warning == 0 ? null
                            : getString(R.string.recording_stopped_saved, name) + "\n" + getString(warning))
                    .apply();
        }
        MAIN_HANDLER.post(() -> {
            SESSION.finish(id);
            if (dismiss || !keepIcon) {
                FloatingOverlayService.sendOverlayCommand(this, FloatingOverlayService.ACTION_DISMISS);
            } else if (FloatingOverlayService.isOverlayVisible()) {
                FloatingOverlayService.sendOverlayCommand(this, FloatingOverlayService.ACTION_SET_IDLE);
            }
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            if (fromPop && name != null) {
                showToastOnMainThread(getString(R.string.toast_saved_from_pop, name));
            }
            if (name == null) rememberFailure(this);
            notifyStopped(name, external);
        });
    }

    private void releaseResourcesOnWorker() {
        stopMicWatch();
        releaseLowLatencyWifiLockOnWorker();
        activeCaptureSurface = null;
        if (virtualDisplay != null) {
            try { virtualDisplay.release(); } catch (RuntimeException ignored) {}
            virtualDisplay = null;
        }
        if (internalAudioRecorder != null) {
            internalAudioRecorder.releaseQuietly();
            internalAudioRecorder = null;
        }
        if (mediaRecorder != null) {
            try {
                mediaRecorder.reset();
            } catch (RuntimeException ignored) {
            }
            try {
                mediaRecorder.release();
            } catch (RuntimeException ignored) {
            }
            mediaRecorder = null;
        }
        if (mediaProjection != null) {
            if (projectionCallback != null) {
                try {
                    mediaProjection.unregisterCallback(projectionCallback);
                } catch (RuntimeException ignored) {
                }
                projectionCallback = null;
            }
            try {
                mediaProjection.stop();
            } catch (RuntimeException ignored) {
            }
            mediaProjection = null;
        }
        if (outputPfd != null) {
            try {
                outputPfd.close();
            } catch (IOException ignored) {
            }
            outputPfd = null;
        }
    }

    private void acquireLowLatencyWifiLockOnWorker() {
        if (lowLatencyWifiLock != null && lowLatencyWifiLock.isHeld()) {
            return;
        }
        try {
            WifiManager wifiManager = (WifiManager) getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wifiManager == null) {
                return;
            }
            lowLatencyWifiLock = wifiManager.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                    "TaDuwa:LowLatencyWifi");
            lowLatencyWifiLock.setReferenceCounted(false);
            lowLatencyWifiLock.acquire();
        } catch (RuntimeException ignored) {
            lowLatencyWifiLock = null;
        }
    }

    private void releaseLowLatencyWifiLockOnWorker() {
        if (lowLatencyWifiLock != null) {
            try {
                if (lowLatencyWifiLock.isHeld()) {
                    lowLatencyWifiLock.release();
                }
            } catch (RuntimeException ignored) {
            }
            lowLatencyWifiLock = null;
        }
    }

    private void cleanupPendingMediaRow() {
        if (outputUri != null) {
            try {
                getContentResolver().delete(outputUri, null, null);
            } catch (RuntimeException ignored) {
            }
            outputUri = null;
        }
    }

    private void failAndStop(String message) {
        rememberFailure(this);
        recordingActive = false;
        recordingPaused = false;
        capturingScreenshot = false;
        activeWidth = 0;
        activeHeight = 0;
        activeFps = 0;
        if (FloatingOverlayService.isOverlayVisible()) {
            FloatingOverlayService.sendOverlayCommand(this, FloatingOverlayService.ACTION_SET_IDLE);
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        RecordingStateListener listener = listenerRef.get();
        if (listener != null) {
            MAIN_HANDLER.post(() -> listener.onRecordingFailed(message));
        }
    }

    private void notifyStarted(int width, int height, int fps) {
        RecordingStateListener listener = listenerRef.get();
        if (listener != null) {
            MAIN_HANDLER.post(() -> listener.onRecordingStarted(width, height, fps));
        }
    }

    private void notifyPausedChanged(boolean paused) {
        RecordingStateListener listener = listenerRef.get();
        if (listener != null) {
            MAIN_HANDLER.post(() -> listener.onRecordingPausedChanged(paused));
        }
    }

    private void notifyStopped(String savedDisplayName, boolean stoppedExternally) {
        RecordingStateListener listener = listenerRef.get();
        if (listener != null) {
            MAIN_HANDLER.post(() -> listener.onRecordingStopped(savedDisplayName, stoppedExternally));
        }
    }

    private void createNotificationChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null || nm.getNotificationChannel(CHANNEL_ID) != null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    private void updateRecordingNotification(int width, int height, int fps, boolean paused) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && recordingActive) {
            nm.notify(NOTIFICATION_ID, buildRecordingNotification(width, height, fps, paused));
        }
    }

    private Notification buildRecordingNotification(int width, int height, int fps, boolean paused) {
        PendingIntent contentPending = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        int status = fps == 0 || paused ? 0 : micStatusText();
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setOnlyAlertOnce(true)
                .setSmallIcon(R.drawable.ic_stat_taduwa)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(fps == 0 ? getString(R.string.recording_preparing) : paused
                        ? getString(R.string.notification_text_paused)
                        : status != 0 ? getString(status) : getString(R.string.notification_text, width, height, fps))
                .setOngoing(true)
                .setContentIntent(contentPending);
        CaptureControls c = controls;
        if (fps > 0 && c != null) {
            long elapsed = elapsedMs();
            builder.setWhen(System.currentTimeMillis() - elapsed).setUsesChronometer(!paused)
                    .setShowWhen(!paused);
            if (paused) builder.setSubText(android.text.format.DateUtils.formatElapsedTime(elapsed / 1000));
            builder.addAction(controlAction(c, paused ? RESUME : PAUSE,
                    paused ? R.string.notification_action_resume : R.string.notification_action_pause));
            if (Settings.canDrawOverlays(this)) {
                builder.addAction(controlAction(c, c.visible() ? ACTION_HIDE_ICON : ACTION_SHOW_ICON,
                        c.visible() ? R.string.hide_icon : R.string.show_icon));
            }
            builder.addAction(controlAction(c, ACTION_STOP, R.string.notification_action_stop));
        }
        return builder.build();
    }

    private Notification.Action controlAction(CaptureControls c, String action, int label) {
        Intent command = new Intent(this, ScreenRecordingService.class).setAction(action)
                .setData(Uri.parse("taduwa://recording/" + c.token));
        PendingIntent pending = PendingIntent.getService(this, 0, command,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(null, getString(label), pending).build();
    }

    private static SmartRecordingProfileSelector.AudioMode parseAudioMode(String raw) {
        if (raw == null) {
            return SmartRecordingProfileSelector.AudioMode.MUTE;
        }
        try {
            return SmartRecordingProfileSelector.AudioMode.valueOf(raw);
        } catch (IllegalArgumentException ex) {
            return SmartRecordingProfileSelector.AudioMode.MUTE;
        }
    }

    private static Intent extractResultData(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent.class);
        }
        @SuppressWarnings("deprecation")
        Intent legacy = intent.getParcelableExtra(EXTRA_RESULT_DATA);
        return legacy;
    }
}
