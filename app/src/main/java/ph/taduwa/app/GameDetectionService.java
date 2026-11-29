package ph.taduwa.app;

import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageEventsQuery;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.widget.Toast;

/** Explicitly started, read-only launcher detection prototype. */
public class GameDetectionService extends Service {
    static final String EXTRA_PACKAGE = "ph.taduwa.app.extra.DETECTION_PACKAGE";
    private static final String ACTION_STOP = "ph.taduwa.app.action.STOP_DETECTION";
    private static final String CHANNEL = "taduwa_game_detection";
    private static final int NOTIFICATION_ID = 3004;
    private static final long POLL_MS = 3000L;
    private static final long EVENT_DELAY_MS = 500L;
    private static final long MAX_WINDOW_MS = 30000L;
    private static final int[] ACTIVITY_EVENTS = { UsageEvents.Event.ACTIVITY_RESUMED,
            UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED };
    private static boolean monitoring; // Only accessed on the main thread.

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread worker;
    private Handler polling;
    private String gameLabel;
    private boolean detected;

    static boolean isMonitoring() {
        return monitoring;
    }

    static boolean hasUsageAccess(Context context) {
        AppOpsManager ops = context.getSystemService(AppOpsManager.class);
        if (ops == null) {
            return false;
        }
        int mode = Build.VERSION.SDK_INT >= 36
                ? ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName())
                : ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    static boolean canShowNotification(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) {
            return false;
        }
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            stopMonitoring();
            return START_NOT_STICKY;
        }
        if (monitoring) {
            return START_NOT_STICKY;
        }
        String target = intent.getStringExtra(EXTRA_PACKAGE);
        GameHubStore hub = GameHubStore.getInstance(this);
        if (!GameBoostCommands.isValidPackageName(target) || !hub.isPackageInstalled(target)
                || !hasUsageAccess(this) || !canShowNotification(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        gameLabel = hub.getPreset(target).displayName;
        NotificationChannel channel = new NotificationChannel(CHANNEL, getString(R.string.game_detection_entry),
                NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        try {
            startForeground(NOTIFICATION_ID, notification(), Build.VERSION.SDK_INT >= 34
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0);
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.game_detection_failed, Toast.LENGTH_SHORT).show();
            stopSelf();
            return START_NOT_STICKY;
        }
        monitoring = true;
        worker = new HandlerThread("TaDuwa-GameDetection");
        worker.start();
        polling = new Handler(worker.getLooper());
        polling.post(new Poll(target, polling));
        return START_NOT_STICKY;
    }

    private final class Poll implements Runnable {
        private final GameDetectionTracker tracker;
        private final Handler handler;
        private final String targetPackage;
        private long cursor = System.currentTimeMillis();

        Poll(String targetPackage, Handler handler) {
            this.targetPackage = targetPackage;
            tracker = new GameDetectionTracker(targetPackage);
            this.handler = handler;
        }

        @Override
        public void run() {
            try {
                if (!hasUsageAccess(GameDetectionService.this)
                        || !canShowNotification(GameDetectionService.this)) {
                    main.post(() -> { if (polling == handler) stopMonitoring(); });
                    return;
                }
                long end = System.currentTimeMillis() - EVENT_DELAY_MS;
                if (end + EVENT_DELAY_MS < cursor || end - cursor > MAX_WINDOW_MS) {
                    tracker.reset();
                    cursor = end - POLL_MS;
                }
                if (end > cursor) {
                    UsageStatsManager usage = getSystemService(UsageStatsManager.class);
                    UsageEvents events = Build.VERSION.SDK_INT >= 35
                            ? usage.queryEvents(new UsageEventsQuery.Builder(cursor, end)
                                    .setPackageNames(targetPackage).setEventTypes(ACTIVITY_EVENTS).build())
                            : usage.queryEvents(cursor, end);
                    if (events != null) {
                        UsageEvents.Event event = new UsageEvents.Event();
                        while (events.getNextEvent(event)) {
                            int type = event.getEventType();
                            if (type == UsageEvents.Event.ACTIVITY_RESUMED || type == UsageEvents.Event.ACTIVITY_PAUSED
                                    || type == UsageEvents.Event.ACTIVITY_STOPPED) {
                                tracker.activityChanged(event.getPackageName(), event.getClassName(),
                                        type == UsageEvents.Event.ACTIVITY_RESUMED);
                            }
                        }
                    } else {
                        tracker.reset();
                    }
                    cursor = end;
                }
                boolean visible = getSystemService(PowerManager.class).isInteractive()
                        && !getSystemService(KeyguardManager.class).isKeyguardLocked();
                boolean next = tracker.isDetected(visible);
                main.post(() -> {
                    if (polling == handler && detected != next) {
                        detected = next;
                        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification());
                    }
                });
                handler.postDelayed(this, POLL_MS);
            } catch (SecurityException e) {
                main.post(() -> { if (polling == handler) stopMonitoring(); });
            }
        }
    }

    private Notification notification() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, NOTIFICATION_ID,
                new Intent(this, MainActivity.class), flags);
        PendingIntent stop = PendingIntent.getService(this, NOTIFICATION_ID,
                new Intent(this, GameDetectionService.class).setAction(ACTION_STOP), flags);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_taduwa)
                .setContentTitle(getString(R.string.game_detection_monitoring, gameLabel))
                .setContentText(getString(detected ? R.string.game_detection_detected : R.string.game_detection_waiting))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, getString(R.string.game_detection_stop), stop).build())
                .build();
    }

    private void stopMonitoring() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (polling != null) {
            polling.removeCallbacksAndMessages(null);
            polling = null;
            worker.quitSafely();
        }
        monitoring = false;
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}