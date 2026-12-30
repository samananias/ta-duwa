package ph.taduwa.app;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import java.lang.ref.WeakReference;
import java.util.UUID;

/** Manual sharing only. A single local still is shown before any publisher exists. */
public final class LiveService extends Service {
    static final String CHANNEL = "manual_live";
    private static final int ID = 708;
    private static LiveConfig pending;
    static LiveService active;
    static WeakReference<LiveSetupActivity> screen = new WeakReference<>(null);
    static String lastError;
    static boolean busy() { return pending != null || active != null; }

    static boolean begin(Activity activity, LiveConfig request, Intent grant) {
        if (ScreenRecordingService.isCaptureBusy()) return false;
        pending = request;
        lastError = null;
        try {
            activity.startForegroundService(new Intent(activity, LiveService.class)
                    .setAction("preview").putExtra("grant", grant));
            return true;
        } catch (RuntimeException error) {
            pending = null;
            return false;
        }
    }

    final LiveSession gate = new LiveSession();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String token = UUID.randomUUID().toString();
    LiveConfig config;
    Bitmap preview;
    private MediaProjection projection;
    private ImageReader reader;
    private VirtualDisplay display;
    private LiveCapture capture;
    private int uid, density;
    private boolean ended, micBlocked;
    private Boolean visible;
    String phase = "Preparing local preview";
    private final MediaProjection.Callback callback = new MediaProjection.Callback() {
        @Override public void onStop() { end("Android ended screen sharing."); }
        @Override public void onCapturedContentVisibilityChanged(boolean value) {
            visible = value;
            if (!value && gate.canSend()) end("Shared content hidden. Sharing stopped.");
        }
    };

    private final BroadcastReceiver lock = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { end("Screen off. Sharing stopped."); }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Live controls", NotificationManager.IMPORTANCE_DEFAULT));
        registerReceiver(lock, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "preview".equals(intent.getAction()) && pending != null) {
            config = pending;
            pending = null;
            active = this;
            try {
                int types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
                if (config.micVolume() > 0 && Build.VERSION.SDK_INT >= 30)
                    types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                startForeground(ID, notification(), types);
                if (!ScreenRecordingService.canNotify(this, CHANNEL)) throw new IllegalStateException();
                if (config.gameVolume() > 0) {
                    uid = getPackageManager().getApplicationInfo(config.game().packageName, 0).uid;
                    String[] packages = getPackageManager().getPackagesForUid(uid);
                    if (packages == null || packages.length != 1 || !config.game().packageName.equals(packages[0])) {
                        end("Game sound cannot be isolated. Set game volume to zero to continue.");
                        return START_NOT_STICKY;
                    }
                }
                projection = getSystemService(MediaProjectionManager.class)
                        .getMediaProjection(Activity.RESULT_OK, intent.getParcelableExtra("grant"));
                projection.registerCallback(callback, main);
                density = getResources().getDisplayMetrics().densityDpi;
                FloatingOverlayService.sendOverlayCommand(this, FloatingOverlayService.ACTION_DISMISS);
                LiveSetupActivity activity = screen.get();
                if (activity == null || !launch(activity)) return cancelLaunch();
                main.postDelayed(this::snapshot, 4000);
                main.postDelayed(() -> {
                    if (preview == null && !gate.canSend()) end("Preview timed out. Try again.");
                }, 18000);
                main.postDelayed(() -> {
                    if (!gate.canSend()) end("Preview expired. Start again.");
                }, 120000);
                main.post(this::checkControls);
                refresh();
            } catch (Exception error) {
                end("Could not start screen sharing. Check permissions and the chosen game.");
            }
        } else if (active != this) {
            stopSelf(startId);
        } else if (intent != null && token.equals(intent.getStringExtra("session"))) {
            if ("stop".equals(intent.getAction())) end(null);
            if ("mute".equals(intent.getAction())) mute(true);
            if ("unmute".equals(intent.getAction())) mute(false);
        }
        return START_NOT_STICKY;
    }

    private void checkControls() {
        if (ended) return;
        if (!ScreenRecordingService.canNotify(this, CHANNEL)
                || getSystemService(KeyguardManager.class).isDeviceLocked()) {
            end("Screen locked or notifications unavailable.");
            return;
        }
        main.postDelayed(this::checkControls, 1500);
    }

    private boolean launch(Activity activity) {
        return GameHubStore.getInstance(this).launchGame(activity, config.game().packageName);
    }

    private int cancelLaunch() {
        end("Could not open the selected game.");
        return START_NOT_STICKY;
    }

    private void snapshot() {
        if (ended) return;
        int width = config.portrait() ? 270 : 480, height = config.portrait() ? 480 : 270;
        try {
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
            reader.setOnImageAvailableListener(source -> {
                if (ended || source != reader || preview != null) return;
                try (Image frame = source.acquireLatestImage()) {
                    if (frame == null) return;
                    Image.Plane plane = frame.getPlanes()[0];
                    int stride = plane.getRowStride() / plane.getPixelStride();
                    Bitmap padded = Bitmap.createBitmap(stride, height, Bitmap.Config.ARGB_8888);
                    padded.copyPixelsFromBuffer(plane.getBuffer());
                    preview = Bitmap.createBitmap(padded, 0, 0, width, height);
                    display.setSurface(null);
                } catch (RuntimeException error) {
                    end("Could not read the preview. Try again.");
                    return;
                }
                reader.close();
                reader = null;
                gate.previewReady();
                phase = "Local preview ready - tap to review";
                refresh();
            }, main);
            display = projection.createVirtualDisplay("TaDuwa manual share", width, height, density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, main);
            if (display == null) throw new IllegalStateException();
        } catch (RuntimeException error) {
            end("No preview available. Start sharing again.");
        }
    }

    void confirm(Activity activity, boolean accepted) {
        if (!gate.confirm(accepted, preview != null && config.destination() != null)) return;
        if (!launch(activity)) { cancelLaunch(); return; }
        phase = "Returning to game";
        refresh();
        main.postDelayed(() -> {
            if (ended) return;
            if (Boolean.FALSE.equals(visible) || screen.get() != null) {
                end("Could not return to the game. Sharing stopped.");
                return;
            }
            gate.gameVisible();
            preview = null;
            capture = new LiveCapture(getApplicationContext(), gate, config, new LiveCapture.Listener() {
                public void status(String status, boolean unavailable) {
                    main.post(() -> {
                        if (ended) return;
                        phase = status;
                        micBlocked = unavailable;
                        refresh();
                    });
                }
                public void failed(String reason) { main.post(() -> end(reason)); }
            });
            phase = "Starting encoder";
            refresh();
            capture.start(projection, display, density, uid);
        }, 2400);
    }

    boolean muted() { return capture != null && capture.muted; }
    boolean withMic() { return capture != null && config.micVolume() > 0; }
    void mute(boolean value) {
        if (!withMic()) return;
        capture.muted = value;
        refresh();
    }

    String summary() {
        return phase + (withMic() ? muted() ? " / Mic muted" : micBlocked ? " / Mic unavailable" : " / Mic on" : "");
    }

    private PendingIntent action(String name) {
        return PendingIntent.getService(this, 0, new Intent(this, LiveService.class)
                .setIdentifier(token).setAction(name).putExtra("session", token), PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, LiveSetupActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_taduwa).setOngoing(true).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open)
                .setContentTitle("TaDuwa / " + StreamEndpoint.NAMES[config.platform()])
                .setContentText(summary()).setStyle(new Notification.BigTextStyle().bigText(summary()))
                .addAction(new Notification.Action.Builder(null, "Stop", action("stop")).build());
        if (Build.VERSION.SDK_INT >= 31)
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if (withMic()) builder.addAction(new Notification.Action.Builder(null,
                muted() ? "Unmute" : "Mute", action(muted() ? "unmute" : "mute")).build());
        return builder.build();
    }

    private void refresh() {
        if (ended) return;
        getSystemService(NotificationManager.class).notify(ID, notification());
        render();
    }

    private static void render() {
        LiveSetupActivity ui = screen.get();
        if (ui != null) ui.render();
    }

    void end(String reason) {
        if (ended) return;
        ended = true;
        gate.stop();
        main.removeCallbacksAndMessages(null);
        if (capture != null) capture.close();
        if (display != null) display.release();
        if (reader != null) reader.close();
        if (projection != null) {
            projection.unregisterCallback(callback);
            projection.stop();
        }
        preview = null;
        config = null;
        lastError = reason;
        if (active == this) active = null;
        capture = null;
        display = null;
        projection = null;
        reader = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        render();
        if (reason != null) android.widget.Toast.makeText(this, reason, android.widget.Toast.LENGTH_LONG).show();
    }

    @Override public void onTaskRemoved(Intent rootIntent) { end(null); }
    @Override public void onDestroy() {
        if (active == this) end(null);
        unregisterReceiver(lock);
        super.onDestroy();
    }
}
