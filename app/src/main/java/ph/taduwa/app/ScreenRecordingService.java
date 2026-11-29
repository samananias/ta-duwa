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
import android.os.IBinder;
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
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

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
    public static final String EXTRA_WIDTH = "width";
    public static final String EXTRA_HEIGHT = "height";
    public static final String EXTRA_FPS = "fps";
    public static final String EXTRA_BITRATE = "bitrate";
    public static final String EXTRA_BASELINE = "prefer_baseline";
    public static final String EXTRA_AUDIO_MODE = "audio_mode";
    public static final String EXTRA_CODEC_NAME = "codec_name";
    public static final String EXTRA_SHOW_POP_ICON = "show_pop_icon";
    public static final String EXTRA_STOPPED_FROM_POP = "stopped_from_pop";
    public static final String EXTRA_DISMISS_OVERLAY = "dismiss_overlay";

    private static final String PREFS_NAME = "taduwa_prefs";
    private static final String KEY_MODE = "mode";
    private static final String KEY_LANDSCAPE = "prefer_landscape";
    private static final String KEY_AUDIO_MODE = "audio_mode";
    private static final String KEY_SHOW_POP_ICON = "show_pop_icon";

    private static final String CHANNEL_ID = "taduwa_recording_channel";
    private static final int NOTIFICATION_ID = 3001;
    private static final long SCREENSHOT_OVERLAY_HIDE_DELAY_MS = 80L;
    private static final long SCREENSHOT_TIMEOUT_MS = 900L;

    public interface RecordingStateListener {
        void onRecordingStarted(int width, int height, int fps);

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

    private final Object lock = new Object();
    private MediaProjection mediaProjection;
    private MediaProjection.Callback projectionCallback;
    private VirtualDisplay virtualDisplay;
    private Surface activeCaptureSurface;
    private MediaRecorder mediaRecorder;
    private InternalGameAudioRecorder internalAudioRecorder;
    private ParcelFileDescriptor outputPfd;
    private Uri outputUri;
    private String outputDisplayName;
    private WifiManager.WifiLock lowLatencyWifiLock;
    private int activeFgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
    private boolean cleaningUp = false;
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
        if (ACTION_STOP.equals(action)) {
            boolean fromPop = intent.getBooleanExtra(EXTRA_STOPPED_FROM_POP, false);
            boolean dismissOverlay = intent.getBooleanExtra(EXTRA_DISMISS_OVERLAY, false);
            stopRecordingInternal(false, fromPop, dismissOverlay);
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE_PAUSE.equals(action)) {
            togglePauseInternal();
            return START_NOT_STICKY;
        }
        if (ACTION_SCREENSHOT.equals(action)) {
            takeScreenshotInternal();
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action)) {
            handleStart(intent);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        stopRecordingInternal(false, false, false);
        super.onDestroy();
    }

    private void handleStart(Intent intent) {
        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
        Intent resultData = extractResultData(intent);
        int width = intent.getIntExtra(EXTRA_WIDTH, 1600);
        int height = intent.getIntExtra(EXTRA_HEIGHT, 720);
        int fps = intent.getIntExtra(EXTRA_FPS, 30);
        int bitrate = intent.getIntExtra(EXTRA_BITRATE, 2_500_000);
        boolean preferBaseline = intent.getBooleanExtra(EXTRA_BASELINE, true);
        String preferredCodecName = intent.getStringExtra(EXTRA_CODEC_NAME);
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

        createNotificationChannel();
        synchronized (lock) {
            if (recordingActive) {
                startForeground(
                        NOTIFICATION_ID,
                        buildRecordingNotification(activeWidth, activeHeight, activeFps, recordingPaused),
                        activeFgsType);
                return;
            }
            activeFgsType = fgsType;
            startForeground(NOTIFICATION_ID, buildRecordingNotification(width, height, fps, false), fgsType);

            if (resultCode != Activity.RESULT_OK || resultData == null) {
                failAndStop("Missing user consent token.");
                return;
            }
            try {
                startCaptureSession(
                        resultCode,
                        resultData,
                        preferredCodecName,
                        width,
                        height,
                        fps,
                        bitrate,
                        preferBaseline,
                        effectiveAudio);
                recordingActive = true;
                recordingPaused = false;
                capturingScreenshot = false;
                activeWidth = width;
                activeHeight = height;
                activeFps = fps;
                acquireLowLatencyWifiLockLocked();
                if (showPopIcon && Settings.canDrawOverlays(this)) {
                    FloatingOverlayService.sendOverlayCommand(
                            this, FloatingOverlayService.ACTION_SHOW_RECORDING);
                }
                notifyStarted(width, height, fps);
            } catch (Exception ex) {
                cleanupPendingMediaRow();
                releaseResourcesLocked();
                failAndStop(ex.getMessage() != null ? ex.getMessage() : "Encoder start failed");
            }
        }
    }

    private void startCaptureSession(
            int resultCode,
            Intent resultData,
            String preferredCodecName,
            int width,
            int height,
            int fps,
            int bitrate,
            boolean preferBaseline,
            SmartRecordingProfileSelector.AudioMode audioMode) throws IOException {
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
                stopRecordingInternal(true, false, false);
            }

            @Override
            public void onCapturedContentResize(int newWidth, int newHeight) {
            }

            @Override
            public void onCapturedContentVisibilityChanged(boolean isVisible) {
            }
        };
        mediaProjection.registerCallback(projectionCallback, MAIN_HANDLER);

        prepareMediaStoreOutput();
        outputPfd = getContentResolver().openFileDescriptor(outputUri, "rw");
        if (outputPfd == null) {
            throw new IOException("Unable to open Movies/TaDuwa file descriptor");
        }

        Surface captureSurface;
        boolean startedInternal = false;
        if (audioMode == SmartRecordingProfileSelector.AudioMode.GAME_AUDIO) {
            try {
                internalAudioRecorder = new InternalGameAudioRecorder();
                internalAudioRecorder.prepare(
                        this,
                        mediaProjection,
                        outputPfd.getFileDescriptor(),
                        preferredCodecName,
                        width,
                        height,
                        fps,
                        bitrate,
                        preferBaseline,
                        selectAvcLevel(width, height, fps));
                captureSurface = internalAudioRecorder.getInputSurface();
                startedInternal = true;
            } catch (IOException | RuntimeException ex) {
                if (internalAudioRecorder != null) {
                    internalAudioRecorder.releaseQuietly();
                    internalAudioRecorder = null;
                }
                showToastOnMainThread(getString(R.string.toast_audio_fallback_mute));
                prepareRecorderWithBaselineFallback(
                        width, height, fps, bitrate, preferBaseline, SmartRecordingProfileSelector.AudioMode.MUTE);
                captureSurface = mediaRecorder.getSurface();
            }
        } else {
            prepareRecorderWithBaselineFallback(width, height, fps, bitrate, preferBaseline, audioMode);
            captureSurface = mediaRecorder.getSurface();
        }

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

        if (startedInternal) {
            internalAudioRecorder.start();
        } else {
            mediaRecorder.start();
        }
    }

    private void togglePauseInternal() {
        boolean nextPaused;
        int width;
        int height;
        int fps;
        synchronized (lock) {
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
            recordingPaused = nextPaused;
            width = activeWidth;
            height = activeHeight;
            fps = activeFps;
        }

        if (FloatingOverlayService.isOverlayVisible()) {
            Intent pauseOverlay = new Intent(this, FloatingOverlayService.class);
            pauseOverlay.setAction(FloatingOverlayService.ACTION_UPDATE_PAUSED);
            pauseOverlay.putExtra(FloatingOverlayService.EXTRA_PAUSED, nextPaused);
            startService(pauseOverlay);
        }
        updateRecordingNotification(width, height, fps, nextPaused);
        notifyPausedChanged(nextPaused);
    }

    private void takeScreenshotInternal() {
        final int shotW;
        final int shotH;
        synchronized (lock) {
            if (!recordingActive
                    || virtualDisplay == null
                    || activeCaptureSurface == null
                    || capturingScreenshot) {
                return;
            }
            capturingScreenshot = true;
            shotW = Math.max(16, activeWidth);
            shotH = Math.max(16, activeHeight);
        }

        FloatingOverlayService.setTemporarilyHiddenDirect(true);
        MAIN_HANDLER.postDelayed(() -> captureSingleFrameOnMainThread(shotW, shotH), SCREENSHOT_OVERLAY_HIDE_DELAY_MS);
    }

    private void captureSingleFrameOnMainThread(int shotW, int shotH) {
        ImageReader reader;
        try {
            reader = ImageReader.newInstance(shotW, shotH, PixelFormat.RGBA_8888, 2);
        } catch (RuntimeException ex) {
            restoreCaptureSurfaceAndOverlay();
            showToastOnMainThread(getString(R.string.toast_screenshot_failed));
            return;
        }

        final AtomicBoolean handled = new AtomicBoolean(false);
        final Runnable timeoutTask = () -> {
            if (handled.compareAndSet(false, true)) {
                restoreCaptureSurfaceAndOverlay();
                closeReaderQuietly(reader);
                showToastOnMainThread(getString(R.string.toast_screenshot_failed));
            }
        };

        reader.setOnImageAvailableListener(imgReader -> {
            if (!handled.compareAndSet(false, true)) {
                return;
            }
            MAIN_HANDLER.removeCallbacks(timeoutTask);

            Bitmap extractedBitmap = null;
            try (Image image = imgReader.acquireLatestImage()) {
                if (image != null) {
                    extractedBitmap = extractBitmapFromImage(image, shotW, shotH);
                }
            } catch (RuntimeException ignored) {
                extractedBitmap = null;
            } finally {
                restoreCaptureSurfaceAndOverlay();
                closeReaderQuietly(imgReader);
            }

            if (extractedBitmap == null) {
                showToastOnMainThread(getString(R.string.toast_screenshot_failed));
                return;
            }
            final Bitmap finalShot = extractedBitmap;
            new Thread(() -> persistScreenshotPng(finalShot), "TaDuwa-ShotSave").start();
        }, MAIN_HANDLER);

        synchronized (lock) {
            if (!recordingActive || virtualDisplay == null || activeCaptureSurface == null) {
                if (handled.compareAndSet(false, true)) {
                    closeReaderQuietly(reader);
                    restoreCaptureSurfaceAndOverlay();
                }
                return;
            }
            try {
                virtualDisplay.setSurface(reader.getSurface());
            } catch (RuntimeException ex) {
                if (handled.compareAndSet(false, true)) {
                    closeReaderQuietly(reader);
                    restoreCaptureSurfaceAndOverlay();
                    showToastOnMainThread(getString(R.string.toast_screenshot_failed));
                }
                return;
            }
        }
        MAIN_HANDLER.postDelayed(timeoutTask, SCREENSHOT_TIMEOUT_MS);
    }

    private void restoreCaptureSurfaceAndOverlay() {
        synchronized (lock) {
            if (recordingActive && virtualDisplay != null && activeCaptureSurface != null) {
                try {
                    virtualDisplay.setSurface(activeCaptureSurface);
                } catch (RuntimeException ignored) {
                }
            }
            capturingScreenshot = false;
        }
        FloatingOverlayService.setTemporarilyHiddenDirect(false);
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

    private void stopRecordingInternal(
            boolean stoppedExternally,
            boolean stoppedFromPop,
            boolean dismissOverlay) {
        String savedName = null;
        boolean wasActive;
        boolean validOutput = false;

        synchronized (lock) {
            if (cleaningUp) {
                return;
            }
            cleaningUp = true;
            wasActive = recordingActive;
            recordingActive = false;
            recordingPaused = false;
            capturingScreenshot = false;
            activeWidth = 0;
            activeHeight = 0;
            activeFps = 0;

            if (internalAudioRecorder != null && wasActive) {
                validOutput = internalAudioRecorder.stopAndRelease();
                internalAudioRecorder = null;
            } else if (mediaRecorder != null && wasActive) {
                try {
                    mediaRecorder.stop();
                    validOutput = true;
                } catch (RuntimeException ignored) {
                    validOutput = false;
                }
            }
            releaseResourcesLocked();

            if (outputUri != null) {
                if (validOutput) {
                    ContentValues finalized = new ContentValues();
                    finalized.put(MediaStore.Video.Media.IS_PENDING, 0);
                    getContentResolver().update(outputUri, finalized, null, null);
                    savedName = outputDisplayName;
                } else {
                    cleanupPendingMediaRow();
                }
                outputUri = null;
            }
            outputDisplayName = null;
            cleaningUp = false;
        }

        if (dismissOverlay) {
            FloatingOverlayService.sendOverlayCommand(this, FloatingOverlayService.ACTION_DISMISS);
        } else if (FloatingOverlayService.isOverlayVisible()) {
            FloatingOverlayService.sendOverlayCommand(this, FloatingOverlayService.ACTION_SET_IDLE);
        }

        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();

        if (wasActive) {
            String display = savedName != null ? savedName : "recording cancelled";
            if (stoppedFromPop && savedName != null) {
                showToastOnMainThread(getString(R.string.toast_saved_from_pop, savedName));
            }
            notifyStopped(display, stoppedExternally);
        }
    }

    private void releaseResourcesLocked() {
        releaseLowLatencyWifiLockLocked();
        activeCaptureSurface = null;
        if (virtualDisplay != null) {
            virtualDisplay.release();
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

    private void acquireLowLatencyWifiLockLocked() {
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

    private void releaseLowLatencyWifiLockLocked() {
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

        Intent pauseIntent = new Intent(this, ScreenRecordingService.class);
        pauseIntent.setAction(ACTION_TOGGLE_PAUSE);
        PendingIntent pausePending = PendingIntent.getService(
                this, 2, pauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, ScreenRecordingService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 1, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_taduwa)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(paused
                        ? getString(R.string.notification_text_paused)
                        : getString(R.string.notification_text, width, height, fps))
                .setOngoing(true)
                .setContentIntent(contentPending)
                .addAction(new Notification.Action.Builder(
                        null,
                        getString(paused
                                ? R.string.notification_action_resume
                                : R.string.notification_action_pause),
                        pausePending).build())
                .addAction(new Notification.Action.Builder(
                        null, getString(R.string.notification_action_stop), stopPending).build())
                .build();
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
