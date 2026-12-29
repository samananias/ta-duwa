package ph.taduwa.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import rikka.shizuku.Shizuku;

/**
 * Singleton coordinator for Shizuku permission, AIDL UserService lifecycle,
 * per-game boost application & verification, pre-boost baseline snapshot/restore,
 * Keep-Alive allowlist, and post-match Auto-Restore monitoring.
 */
public final class ShizukuBoostManager {

    static final String ACTION_QUICK_RESTORE = "ph.taduwa.app.action.QUICK_RESTORE_BOOST";
    private static final int REQUEST_SHIZUKU_PERMISSION = 4101;
    private static final String PREFS_NAME = "taduwa_game_boost_prefs";

    private static final String KEY_AUTO_RESTORE = "auto_restore_after_match";
    private static final String KEY_KEEP_ALIVE_PACKAGES = "keep_alive_packages";
    private static final String KEY_BOOST_ACTIVE = "boost_active";
    private static final String KEY_BOOSTED_PACKAGE = "boosted_package";
    private static final String KEY_BOOSTED_LABEL = "boosted_label";
    private static final String KEY_BOOST_APPLIED_AT_MS = "boost_applied_at_ms";
    private static final String KEY_BOOST_SESSION_ID = "boost_session_id";
    private static final String KEY_SAW_TARGET_FG = "saw_target_fg";
    private static final String KEY_TARGET_ABSENT_SINCE_MS = "target_absent_since_ms";
    private static final String KEY_APPLIED_PRESET = "applied_preset";
    private static final String KEY_EXPECTED_UIDS = "expected_uids";
    private static final String KEY_RESTORE_PENDING = "restore_pending";
    private static final String KEY_BASE_GAME_MODE = "base_game_mode";
    private static final String KEY_BASE_GAME_OVERLAY = "base_game_overlay";

    private static final String KEY_BASE_VALID = "base_valid";
    private static final String KEY_BASE_WIFI_SCAN = "base_wifi_scan";
    private static final String KEY_BASE_BLE_SCAN = "base_ble_scan";
    private static final String KEY_BASE_RESTRICT_BG = "base_restrict_bg";
    private static final String KEY_BASE_ZEN_MODE = "base_zen_mode";
    private static final String KEY_BASE_DNS_MODE = "base_dns_mode";
    private static final String KEY_BASE_DNS_SPEC = "base_dns_spec";
    private static final String KEY_BASE_ADDED_UIDS = "base_added_uids";
    private static final String KEY_BASE_TOUCHED_DND = "base_touched_dnd";
    private static final String KEY_BASE_TOUCHED_NET = "base_touched_net";
    private static final String KEY_BASE_TOUCHED_DNS = "base_touched_dns";

    private static final String BOOST_CHANNEL_ID = "taduwa_boost_channel";
    private static final int BOOST_NOTIFICATION_ID = 3002;
    static final long PRE_LAUNCH_TIMEOUT_MS = 4000L;
    private static final String SHIZUKU_RELEASES_URL = "https://github.com/RikkaApps/Shizuku/releases";

    private final Map<String, String> lastLaunchReports = new ConcurrentHashMap<>();

    public enum ShizukuState {
        NOT_INSTALLED,
        NOT_RUNNING,
        PERMISSION_NEEDED,
        CONNECTING,
        READY
    }

    public interface StateListener {
        void onShizukuStateChanged(ShizukuState state);
    }

    public interface SessionListener {
        void onBoostSessionChanged(boolean boostActive, boolean autoRestoreEnabled);
    }

    public interface ResultCallback {
        void onComplete(boolean ok, String summary);
    }

    private static volatile ShizukuBoostManager instance;

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TaDuwa-BoostExec");
        t.setDaemon(true);
        return t;
    });
    private final Object monitorLock = new Object();
    private ScheduledExecutorService monitorScheduler;
    private ScheduledFuture<?> monitorFuture;
    private final AtomicBoolean pollInFlight = new AtomicBoolean(false);

    private final Set<StateListener> listeners = new CopyOnWriteArraySet<>();
    private final Set<SessionListener> sessionListeners = new CopyOnWriteArraySet<>();
    private final Shizuku.UserServiceArgs serviceArgs;

    private volatile IShizukuBoostService userService;
    private volatile boolean bindingInProgress = false;
    private volatile boolean listenersRegistered = false;
    private volatile ShizukuState currentState = ShizukuState.NOT_INSTALLED;
    private volatile String cachedTargetUid;
    private volatile boolean monitorUnavailable;
    private long lastObservationMs;
    private final AtomicBoolean compiling = new AtomicBoolean();
    private final AtomicBoolean launching = new AtomicBoolean();
    private static final String LAST_OUTCOME = "last_launch_outcome";

    boolean isMonitorUnavailable() {
        return isBoostActive() && isAutoRestoreEnabled() && !isRestorePending()
                && (monitorUnavailable || requireService() == null);
    }

    String consumeOutcome() {
        String message = prefs().getString(LAST_OUTCOME, "");
        if (!message.isEmpty()) prefs().edit().remove(LAST_OUTCOME).apply();
        return message;
    }

    private void saveOutcome(String message) {
        prefs().edit().putString(LAST_OUTCOME, message).apply();
    }

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = () -> {
        bindUserServiceIfPermitted();
        notifyStateChanged();
    };

    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> {
        userService = null;
        bindingInProgress = false;
        notifyStateChanged();
    };

    private final Shizuku.OnRequestPermissionResultListener permissionResultListener =
            (requestCode, grantResult) -> {
                if (requestCode == REQUEST_SHIZUKU_PERMISSION
                        && grantResult == PackageManager.PERMISSION_GRANTED) {
                    bindUserServiceIfPermitted();
                }
                notifyStateChanged();
            };

    private final ServiceConnection userServiceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            bindingInProgress = false;
            cachedTargetUid = null;
            if (binder != null && binder.isBinderAlive()) {
                userService = IShizukuBoostService.Stub.asInterface(binder);
            } else {
                userService = null;
            }
            notifyStateChanged();
            startMonitorIfNeeded();
            evaluateAutoRestoreNow();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            userService = null;
            bindingInProgress = false;
            notifyStateChanged();
        }
    };

    private ShizukuBoostManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.serviceArgs = new Shizuku.UserServiceArgs(
                new ComponentName(appContext.getPackageName(), ShizukuBoostUserService.class.getName()))
                .daemon(false)
                .processNameSuffix("boost_service")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE);
    }

    public static ShizukuBoostManager getInstance(Context context) {
        if (instance == null) {
            synchronized (ShizukuBoostManager.class) {
                if (instance == null) {
                    instance = new ShizukuBoostManager(context);
                }
            }
        }
        return instance;
    }

    public synchronized void ensureInitialized() {
        if (!listenersRegistered) {
            try {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
                Shizuku.addBinderDeadListener(binderDeadListener);
                Shizuku.addRequestPermissionResultListener(permissionResultListener);
                listenersRegistered = true;
            } catch (Throwable ignored) {
            }
        }
        bindUserServiceIfPermitted();
        refreshState();
        refreshBoostNotification();
        if (isBoostActive()) {
            startMonitorIfNeeded();
        }
    }

    public void addStateListener(StateListener listener) {
        if (listener != null) {
            listeners.add(listener);
            mainHandler.post(() -> listener.onShizukuStateChanged(refreshState()));
        }
    }

    public void removeStateListener(StateListener listener) {
        listeners.remove(listener);
    }

    public void addSessionListener(SessionListener listener) {
        if (listener != null) {
            sessionListeners.add(listener);
            mainHandler.post(() -> listener.onBoostSessionChanged(isBoostActive(), isAutoRestoreEnabled()));
        }
    }

    public void removeSessionListener(SessionListener listener) {
        sessionListeners.remove(listener);
    }

    public ShizukuState refreshState() {
        ShizukuState next = computeState();
        currentState = next;
        return next;
    }

    private ShizukuState computeState() {
        if (!isShizukuInstalled()) {
            return ShizukuState.NOT_INSTALLED;
        }
        boolean alive;
        try {
            alive = Shizuku.pingBinder();
        } catch (Throwable t) {
            alive = false;
        }
        if (!alive) {
            userService = null;
            bindingInProgress = false;
            return ShizukuState.NOT_RUNNING;
        }
        try {
            if (Shizuku.isPreV11()) {
                return ShizukuState.NOT_RUNNING;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                return ShizukuState.PERMISSION_NEEDED;
            }
        } catch (Throwable t) {
            return ShizukuState.NOT_RUNNING;
        }

        IShizukuBoostService svc = userService;
        if (svc != null && svc.asBinder().isBinderAlive()) {
            return ShizukuState.READY;
        }
        bindUserServiceIfPermitted();
        return ShizukuState.CONNECTING;
    }

    private void bindUserServiceIfPermitted() {
        try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) {
                return;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            IShizukuBoostService existing = userService;
            if ((existing != null && existing.asBinder().isBinderAlive()) || bindingInProgress) {
                return;
            }
            bindingInProgress = true;
            Shizuku.bindUserService(serviceArgs, userServiceConnection);
        } catch (Throwable t) {
            bindingInProgress = false;
        }
    }

    public void requestPermission() {
        try {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
                Shizuku.requestPermission(REQUEST_SHIZUKU_PERMISSION);
            }
        } catch (Throwable ignored) {
        }
    }

    public boolean isShizukuInstalled() {
        try {
            appContext.getPackageManager().getPackageInfo(GameBoostCommands.SHIZUKU_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    public static void openShizukuApp(Context context) {
        PackageManager pm = context.getPackageManager();
        Intent launch = pm.getLaunchIntentForPackage(GameBoostCommands.SHIZUKU_PACKAGE);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(launch);
            return;
        }
        try {
            Intent releases = new Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_RELEASES_URL));
            releases.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(releases);
        } catch (Exception ignored) {
        }
    }


    public boolean isAutoRestoreEnabled() {
        return prefs().getBoolean(KEY_AUTO_RESTORE, true);
    }

    public void setAutoRestoreEnabled(boolean enabled) {
        prefs().edit().putBoolean(KEY_AUTO_RESTORE, enabled).apply();
        if (isBoostActive()) {
            startMonitorIfNeeded();
        }
        notifySessionChanged();
    }

    public boolean isBoostActive() {
        return prefs().getBoolean(KEY_BOOST_ACTIVE, false);
    }

    public boolean isRestorePending() {
        return isBoostActive() && prefs().getBoolean(KEY_RESTORE_PENDING, false);
    }

    public String getBoostedPackage() {
        String stored = prefs().getString(KEY_BOOSTED_PACKAGE, "");
        if (GameBoostCommands.isValidPackageName(stored)) {
            return stored.trim();
        }
        return GameHubStore.getInstance(appContext).getSelectedGame().packageName;
    }

    public String getBoostedLabel() {
        String stored = prefs().getString(KEY_BOOSTED_LABEL, "");
        if (stored != null && !stored.trim().isEmpty()) {
            return stored.trim();
        }
        return GameHubStore.getInstance(appContext).getSelectedGame().displayName;
    }

    public Set<String> getKeepAlivePackages() {
        Set<String> stored = prefs().getStringSet(KEY_KEEP_ALIVE_PACKAGES, Collections.emptySet());
        Set<String> copy = new HashSet<>();
        if (stored != null) {
            for (String pkg : stored) {
                if (GameBoostCommands.isValidPackageName(pkg)) {
                    copy.add(pkg.trim());
                }
            }
        }
        return copy;
    }

    public void setKeepAlivePackages(Set<String> packages) {
        Set<String> copy = new HashSet<>();
        if (packages != null) {
            for (String pkg : packages) {
                if (GameBoostCommands.isValidPackageName(pkg)) {
                    copy.add(pkg.trim());
                }
            }
        }
        prefs().edit().putStringSet(KEY_KEEP_ALIVE_PACKAGES, copy).apply();
    }


    public void probeCapabilities(String targetPkg, ResultCallback callback) {
        final GamePreset preset = resolveTargetPreset(targetPkg);
        executor.execute(() -> {
            IShizukuBoostService svc = requireService();
            if (svc == null) {
                postResult(callback, false, "Shizuku service is not ready yet.");
                return;
            }
            try {
                StringBuilder report = new StringBuilder();
                int uid = svc.getUid();
                report.append("Shizuku worker UID: ").append(uid)
                        .append(uid == 0 ? " (root)" : (uid == 2000 ? " (ADB shell)" : ""))
                        .append('\n');
                report.append("Target game: ").append(preset.displayName)
                        .append(" (").append(preset.packageName).append(")\n");

                GameBoostCommands.CommandResult modesRes = exec(
                        svc, new String[] { "cmd", "game", "list-modes", preset.packageName }, 8);
                report.append("cmd game list-modes: ")
                        .append(modesRes.isSuccess() ? modesRes.output : "EXIT=" + modesRes.exitCode + " " + firstLine(modesRes.output))
                        .append('\n');

                GameBoostCommands.CommandResult cfgRes = exec(
                        svc, new String[] { "cmd", "game", "list-configs", preset.packageName }, 8);
                report.append("cmd game list-configs: ")
                        .append(cfgRes.isSuccess() ? collapseLines(cfgRes.output) : "EXIT=" + cfgRes.exitCode + " " + firstLine(cfgRes.output))
                        .append('\n');

                postResult(callback, true, report.toString());
            } catch (RemoteException e) {
                postResult(callback, false, "Binder error: " + e.getMessage());
            }
        });
    }

    public void applyMatchBoost(String targetPkg, ResultCallback callback) {
        final Set<String> keepAlive = getKeepAlivePackages();

        executor.execute(() -> {
            GamePreset preset = resolveTargetPreset(targetPkg);
            IShizukuBoostService svc = requireService();
            if (svc == null) {
                postResult(callback, false, "Shizuku service is not ready yet.");
                return;
            }
            try {
                ApplyExecutionResult res = applyBoostCore(svc, preset, null);
                GameBoostCommands.BoostVerificationReport verification = verifyBoostState(
                        svc,
                        preset,
                        res.gameModeOk,
                        res.quietResult,
                        keepAlive.size());
                String fullOutput = res.log + "\n\n" + verification.formattedReport;
                postResult(callback, verification.verifiedOk, fullOutput);
            } catch (RemoteException | IllegalStateException e) {
                postResult(callback, false, "Boost could not finish: " + e.getMessage());
            }
        });
    }

    public void verifyCurrentBoost(String targetPkg, ResultCallback callback) {
        executor.execute(() -> {
            String sessionId = verifiableSessionId(targetPkg);
            GamePreset preset = GamePreset.deserialize(prefs().getString(KEY_APPLIED_PRESET, null));
            if (sessionId == null || preset == null
                    || !preset.packageName.equals(targetPkg)) {
                postResult(callback, false, "No applied Boost session is available to verify.");
                return;
            }
            IShizukuBoostService svc = requireService();
            if (svc == null) {
                postResult(callback, false, "Shizuku service is not ready yet.");
                return;
            }
            try {
                GameBoostCommands.BoostVerificationReport report = verifyBoostState(
                        svc,
                        preset,
                        !"".equals(prefs().getString(KEY_BASE_GAME_MODE, null)),
                        null,
                        0);
                postVerificationResult(targetPkg, sessionId, callback, report.verifiedOk,
                        preset.displayName + "\n" + report.formattedReport);
            } catch (RemoteException e) {
                postVerificationResult(targetPkg, sessionId, callback, false, "Binder error: " + e.getMessage());
            }
        });
    }

    private String verifiableSessionId(String targetPkg) {
        Map<String, ?> state = prefs().getAll();
        if (!Boolean.TRUE.equals(state.get(KEY_BOOST_ACTIVE))
                || Boolean.TRUE.equals(state.get(KEY_RESTORE_PENDING))
                || !targetPkg.equals(state.get(KEY_BOOSTED_PACKAGE))) {
            return null;
        }
        Object id = state.get(KEY_BOOST_SESSION_ID);
        // A session already active when upgrading has no ID yet.
        Object startedAt = state.get(KEY_BOOST_APPLIED_AT_MS);
        return id instanceof String ? (String) id : "legacy:" + startedAt;
    }

    private void postVerificationResult(String targetPkg, String sessionId, ResultCallback callback,
            boolean verified, String summary) {
        if (callback == null) return;
        mainHandler.post(() -> BoostVerificationDelivery.deliver(sessionId, verifiableSessionId(targetPkg),
                verified, summary, appContext.getString(R.string.boost_verify_session_changed), callback::onComplete));
    }


    String getLastLaunchReport(String targetPkg) {
        return lastLaunchReports.get(targetPkg);
    }

    void applyPreLaunchBoostIfEnabled(String targetPkg, String source, BoostLaunchWindow window, Runnable ready) {
        final GamePreset requested = resolveTargetPreset(targetPkg);
        boolean switching = isBoostActive() && !requested.packageName.equals(getBoostedPackage());
        if (!switching && !requested.shouldAutoApplyBoostOnLaunch()) {
            saveLaunchReport(requested, source, launchSkipReason(requested));
            ready.run();
            return;
        }
        if (compiling.get() || !launching.compareAndSet(false, true)) {
            saveLaunchReport(requested, source, "Boost skipped. Shizuku is busy.");
            ready.run();
            return;
        }
        executor.execute(() -> {
            GamePreset preset = requested;
            String detail;
            int issue = 0;
            try {
                if (!window.canStart()) throw new IllegalStateException("Deadline expired before apply.");
                preset = resolveTargetPreset(requested.packageName);
                IShizukuBoostService svc = requireService();
                if (svc == null) {
                    if (isBoostActive() && !preset.packageName.equals(getBoostedPackage())
                            && window.beginMutation()) {
                        markRestorePending();
                        refreshBoostNotification();
                    }
                    detail = launchSkipReason(preset);
                    issue = R.string.boost_launch_shizuku_unavailable;
                } else if (preset.shouldAutoApplyBoostOnLaunch()) {
                    ApplyExecutionResult applied = applyBoostCore(svc, preset, window);
                    detail = applied.log + (applied.quietResult == null ? "" : "\n" + applied.quietResult.summary());
                    if (!applied.gameModeOk) issue = R.string.boost_launch_game_mode_skipped;
                } else {
                    if (isBoostActive() && !preset.packageName.equals(getBoostedPackage())) {
                        if (!window.beginMutation()) throw new IllegalStateException("Deadline expired before restore.");
                        GameBoostCommands.CommandResult result = restoreSessionInternal(svc, false);
                        if (!result.isSuccess()) throw new IllegalStateException(result.output);
                    }
                    detail = launchSkipReason(preset);
                }
            } catch (RemoteException | IllegalStateException e) {
                detail = (window.timedOutBeforeCommit()
                        ? appContext.getString(R.string.boost_launch_timeout) + "\n" : "")
                        + appContext.getString(R.string.boost_launch_failed, e.getMessage());
                issue = R.string.boost_prelaunch_incomplete;
            } finally {
                launching.set(false);
                mainHandler.post(ready);
            }
            boolean pending = isRestorePending();
            saveLaunchReport(preset, source, pending
                    ? appContext.getString(R.string.boost_restore_pending) + "\n" + detail : detail);
            if (pending || issue != 0) saveOutcome(appContext.getString(
                    pending ? R.string.boost_restore_pending : issue));
        });
    }

    private String launchSkipReason(GamePreset preset) {
        return appContext.getString(preset.boostProfile == GameBoostCommands.BoostProfile.OFF
                ? R.string.boost_launch_profile_off : !preset.autoApplyOnLaunch
                ? R.string.boost_launch_opt_out : R.string.boost_launch_shizuku_unavailable);
    }

    private void saveLaunchReport(GamePreset preset, String source, String detail) {
        String scale = GameBoostCommands.requestedRenderScale(preset.boostProfile);
        if (preset.shouldAutoApplyBoostOnLaunch() && !scale.isEmpty()) {
            detail = appContext.getString(R.string.boost_launch_requested_scale, scale) + "\n" + detail;
        }
        lastLaunchReports.put(preset.packageName, appContext.getString(R.string.boost_launch_report,
                preset.displayName, source, preset.boostProfile.name(), detail));
    }

    public void restoreSessionTweaks(ResultCallback callback) {
        String targetPkg = isBoostActive() ? getBoostedPackage() : null;
        requestManualRestore(targetPkg, callback);
    }

    public void turnOffBoostForGame(String targetPkg, ResultCallback callback) {
        requestManualRestore(targetPkg, callback);
    }

    private void requestManualRestore(String targetPkg, ResultCallback callback) {
        executor.execute(() -> {
            if (targetPkg == null) {
                refreshBoostNotification();
                postResult(callback, true, "No active Boost settings to restore.");
                return;
            }
            GameHubStore.getInstance(appContext).turnOffBoostProfile(targetPkg);
            if (!isBoostActive() || !targetPkg.equals(getBoostedPackage())) {
                publishSessionState();
                postResult(callback, true, appContext.getString(R.string.boost_profile_now_off));
                return;
            }
            markRestorePending();
            // markRestorePending only publishes on a state change; the profile may have changed
            // even when a previous restore attempt was already pending.
            notifySessionChanged();
            IShizukuBoostService svc = requireService();
            if (svc == null) {
                mainHandler.post(this::ensureInitialized);
                long deadline = System.currentTimeMillis() + 2500L;
                while (System.currentTimeMillis() < deadline) {
                    try {
                        Thread.sleep(250L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    svc = requireService();
                    if (svc != null) {
                        break;
                    }
                }
            }
            if (svc == null) {
                refreshBoostNotification();
                postResult(callback, false, appContext.getString(R.string.boost_restore_shizuku_unavailable));
                return;
            }
            try {
                GameBoostCommands.CommandResult result = restoreSessionInternal(svc, false);
                postResult(callback, result.isSuccess(), result.output);
            } catch (RemoteException e) {
                postResult(callback, false, "Binder error: " + e.getMessage());
            }
        });
    }

    public void evaluateAutoRestoreNow() {
        if (isBoostActive() && (isAutoRestoreEnabled() || isRestorePending())) {
            triggerMonitorTick();
        }
    }


    public void compileGameForSpeed(String targetPkg, ResultCallback callback) {
        if (isBoostActive() || launching.get() || ScreenRecordingService.isCaptureBusy()
                || !compiling.compareAndSet(false, true)) {
            postResult(callback, false, "Finish your current session first.");
            return;
        }
        final GamePreset preset = resolveTargetPreset(targetPkg);
        executor.execute(() -> {
            try {
                IShizukuBoostService svc = requireService();
                if (svc == null || isBoostActive() || launching.get() || ScreenRecordingService.isCaptureBusy()) {
                    postResult(callback, false, "Maintenance unavailable during a session or without Shizuku.");
                    return;
                }
                GameBoostCommands.CommandResult res = exec(svc,
                        GameBoostCommands.buildCompileSpeedCommand(preset.packageName), 90);
                postResult(callback, res.isSuccess(), res.output);
            } catch (RemoteException e) {
                postResult(callback, false, "Binder error: " + e.getMessage());
            } finally {
                compiling.set(false);
            }
        });
    }


    private GamePreset resolveTargetPreset(String targetPkg) {
        GameHubStore store = GameHubStore.getInstance(appContext);
        if (GameBoostCommands.isValidPackageName(targetPkg)) {
            return store.getPreset(targetPkg);
        }
        return store.getSelectedGame();
    }

    private static final class ApplyExecutionResult {
        final String log;
        final boolean gameModeOk;
        final QuietResult quietResult;

        ApplyExecutionResult(
                String log,
                boolean gameModeOk,
                QuietResult quietResult) {
            this.log = log;
            this.gameModeOk = gameModeOk;
            this.quietResult = quietResult;
        }
    }

    private ApplyExecutionResult applyBoostCore(
            IShizukuBoostService svc,
            GamePreset preset,
            BoostLaunchWindow window) throws RemoteException {
        StringBuilder log = new StringBuilder("Target: ")
                .append(preset.displayName).append(" (").append(preset.packageName).append(")\n");
        if (!GameHubStore.getInstance(appContext).isPackageInstalled(preset.packageName)) {
            throw new IllegalStateException("The selected game is unavailable.");
        }
        if (window != null && !window.canStart()) throw new IllegalStateException("Launch timed out");
        if (isBoostActive()) {
            if (window != null && !window.beginMutation()) {
                throw new IllegalStateException("Deadline expired before restore.");
            }
            GameBoostCommands.CommandResult restore = restoreSessionInternal(svc, false);
            if (!restore.isSuccess()) {
                throw new IllegalStateException(restore.output);
            }
        }

        List<String[]> gameCommands = GameBoostCommands.buildApplyProfileCommandsForSdk(
                preset.boostProfile, preset.packageName, Build.VERSION.SDK_INT);
        if (preset.boostProfile != GameBoostCommands.BoostProfile.OFF && gameCommands.isEmpty()) {
            log.append("Game Mode skipped: unsupported Android version or game package.\n");
        }
        String gameMode = "";
        String gameOverlay = "";
        if (!gameCommands.isEmpty()) {
            GameBoostCommands.CommandResult modeResult = optionalCommand(svc, window, new String[] { "cmd", "game", "list-modes", preset.packageName }, 6);
            gameMode = modeResult.isSuccess() ? GameBoostCommands.parseCurrentGameMode(modeResult.output) : "";
            if (!gameMode.isEmpty()) {
                GameBoostCommands.CommandResult overlayResult = optionalCommand(svc, window, new String[] { "device_config", "get", "game_overlay", preset.packageName }, 6);
                gameOverlay = overlayResult.isSuccess() ? singleLine(overlayResult.output) : "";
            }
            if (gameMode.isEmpty() || gameOverlay.isEmpty()) {
                gameCommands = Collections.emptyList();
                gameMode = "";
                gameOverlay = "";
                log.append("Game Mode skipped because its current state could not be read.\n");
            }
        }

        GameBoostCommands.BaselineSnapshot baseline = captureBaseline(svc, preset, window);
        boolean hasPersistentChanges = !gameCommands.isEmpty() || baseline.touchedDnd;
        if (preset.autoDnd && !baseline.touchedDnd) log.append("Existing DND preserved.\n");
        boolean gameModeOk = preset.boostProfile == GameBoostCommands.BoostProfile.OFF
                || !gameCommands.isEmpty();
        if (hasPersistentChanges) {
            if (window != null && (window.timeoutSeconds(8) < 2 || !window.beginMutation())) {
                throw new IllegalStateException("Pre-launch Boost timed out before any changes were made.");
            }
            persistBoostSession(preset, baseline, gameMode, gameOverlay);
            try {
                if (!gameCommands.isEmpty() && !runCommands(svc, gameCommands, log, window)) {
                    List<String[]> fallback = GameBoostCommands.buildFallbackProfileCommands(
                            preset.boostProfile, preset.packageName, Build.VERSION.SDK_INT);
                    gameModeOk = !fallback.isEmpty()
                            && runCommands(svc, fallback, log, window);
                }
                boolean globalsOk = (!baseline.touchedDnd || runCommands(svc, Collections.singletonList(
                        GameBoostCommands.buildDndCommand(true)), log, window));
                if (!globalsOk || (!gameCommands.isEmpty() && !gameModeOk)
                        || (window != null && !window.reserveCommit())) {
                    throw new IllegalStateException("Apply did not complete.\n" + log);
                }
                if (!prefs().edit().putBoolean(KEY_RESTORE_PENDING, false).commit()) {
                    markRestorePending();
                    throw new IllegalStateException("Could not save the applied Boost session.");
                }
            } catch (RemoteException | IllegalStateException e) {
                GameBoostCommands.CommandResult rollback;
                try {
                    rollback = restoreSessionInternal(svc, false);
                } catch (RemoteException restoreError) {
                    markRestorePending();
                    e.addSuppressed(restoreError);
                    throw e;
                }
                throw new IllegalStateException(e.getMessage() + "\n" + rollback.output, e);
            } finally {
                publishSessionState();
            }
        }

        QuietResult quiet = null;
        if (preset.quietBg) {
            quiet = QuietResult.run(preset.closePackages, appContext.getPackageName(), preset.packageName,
                    this::getKeepAlivePackages, () -> window == null || window.timeoutSeconds(6) >= 2,
                    cmd -> {
                        if (window != null && "am".equals(cmd[0]) && !window.beginMutation()) {
                            return new GameBoostCommands.CommandResult(QuietResult.DEADLINE_SKIPPED, "");
                        }
                        return optionalCommand(svc, window, cmd, 6);
                    });
        }
        return new ApplyExecutionResult(log.toString().trim(), gameModeOk, quiet);
    }

    private static GameBoostCommands.CommandResult optionalCommand(IShizukuBoostService svc,
            BoostLaunchWindow window, String[] command, int seconds) throws RemoteException {
        int timeout = window == null ? seconds : window.timeoutSeconds(seconds);
        if (timeout < 2) return new GameBoostCommands.CommandResult(QuietResult.DEADLINE_SKIPPED, "Launch deadline reached");
        return exec(svc, command, timeout);
    }

    private boolean runCommands(IShizukuBoostService svc, List<String[]> commands, StringBuilder log,
            BoostLaunchWindow window) throws RemoteException {
        for (String[] command : commands) {
            if (window != null && !window.canStart()) {
                log.append("Pre-launch Boost timed out.\n");
                return false;
            }
            GameBoostCommands.CommandResult result = optionalCommand(svc, window, command, 8);
            log.append(joinCmd(command)).append(" -> ")
                    .append(result.isSuccess() ? "OK" : "EXIT=" + result.exitCode + " " + firstLine(result.output))
                    .append('\n');
            if (!result.isSuccess()) {
                return false;
            }
        }
        return true;
    }


    private GameBoostCommands.BoostVerificationReport verifyBoostState(
            IShizukuBoostService svc,
            GamePreset preset,
            boolean gameModeAppliedOk,
            QuietResult quietResult,
            int keepAliveCount) throws RemoteException {
        GameBoostCommands.CommandResult modesRes = Build.VERSION.SDK_INT >= 31
                ? exec(svc, new String[] { "cmd", "game", "list-modes", preset.packageName }, 6)
                : new GameBoostCommands.CommandResult(0, "");
        GameBoostCommands.CommandResult configsRes = Build.VERSION.SDK_INT >= 31
                ? exec(svc, new String[] { "cmd", "game", "list-configs", preset.packageName }, 6)
                : new GameBoostCommands.CommandResult(0, "");

        String targetUid = resolvePackageUid(svc, preset.packageName);
        boolean targetRunning = false;
        if (targetUid != null && !targetUid.isEmpty()) {
            GameBoostCommands.CommandResult uidStateRes = exec(
                    svc, new String[] { "cmd", "activity", "get-uid-state", targetUid }, 5);
            BoostAutoRestoreTracker.TargetPresence presence =
                    GameBoostCommands.parseUidForegroundState(uidStateRes);
            targetRunning = presence != BoostAutoRestoreTracker.TargetPresence.UNKNOWN
                    && !uidStateRes.output.contains("NONEXISTENT");
        }

        GameBoostCommands.CommandResult zenRes = exec(
                svc, new String[] { "settings", "get", "global", "zen_mode" }, 5);

        return GameBoostCommands.buildBoostVerificationReport(
                preset.boostProfile,
                Build.VERSION.SDK_INT,
                gameModeAppliedOk,
                modesRes.isSuccess() ? modesRes.output : "",
                configsRes.isSuccess() ? configsRes.output : "",
                targetRunning,
                preset.autoDnd,
                verifiedSetting(zenRes),
                preset.quietBg,
                quietResult,
                keepAliveCount);
    }

    private static String verifiedSetting(GameBoostCommands.CommandResult result) {
        return result.isSuccess() ? GameBoostCommands.normalizeSettingValue(result.output) : "";
    }

    private GameBoostCommands.CommandResult restoreSessionInternal(
            IShizukuBoostService svc, boolean autoTriggered) throws RemoteException {
        if (!isBoostActive()) {
            return new GameBoostCommands.CommandResult(0, "No active Boost settings to restore.");
        }
        markRestorePending();
        String pkg = getBoostedPackage();
        GameBoostCommands.BaselineSnapshot snapshot = loadBaselineSnapshot();
        if (snapshot == null) {
            refreshBoostNotification();
            return new GameBoostCommands.CommandResult(1, "The saved Boost baseline is unavailable.");
        }

        String savedMode = prefs().getString(KEY_BASE_GAME_MODE, null);
        List<String[]> gameCommands = savedMode == null
                ? GameBoostCommands.buildLegacyGameModeRestoreCommands(pkg, Build.VERSION.SDK_INT)
                : GameBoostCommands.buildGameModeRestoreCommands(
                        pkg, savedMode, prefs().getString(KEY_BASE_GAME_OVERLAY, "null"));
        List<String[]> commands = GameBoostCommands.buildRestoreCommands(snapshot, gameCommands);
        GameBoostCommands.CommandResult result;
        try {
            result = GameBoostCommands.finishRestore(commands, command -> exec(svc, command, 8),
                    this::clearBoostSessionState);
        } finally {
            publishSessionState();
        }
        if (result.output.contains("Preserved newer DND")) {
            saveOutcome("Boost ended. Your newer Do Not Disturb choice was kept.");
        } else if (result.isSuccess() && autoTriggered) {
            saveOutcome(appContext.getString(R.string.boost_auto_restored_toast));
        }
        return result;
    }

    private GameBoostCommands.BaselineSnapshot captureBaseline(
            IShizukuBoostService svc, GamePreset preset, BoostLaunchWindow window) throws RemoteException {
        if (!preset.autoDnd) return new GameBoostCommands.BaselineSnapshot("", false);
        GameBoostCommands.CommandResult result = optionalCommand(svc, window,
                new String[] { "settings", "get", "global", "zen_mode" }, 6);
        String zen = result.isSuccess() ? singleLine(result.output) : "";
        if (!zen.matches("[0-3]")) throw new IllegalStateException("Could not read DND");
        return new GameBoostCommands.BaselineSnapshot(zen, GameBoostCommands.shouldEnablePriority(zen));
    }

    private static String singleLine(String output) {
        String value = output.trim();
        return value.indexOf('\n') < 0 && value.indexOf('\r') < 0 ? value : "";
    }

    private void markRestorePending() {
        if (!isRestorePending()) {
            if (!prefs().edit().putBoolean(KEY_RESTORE_PENDING, true).commit()) {
                Log.w("TaDuwaBoost", "Could not persist the pending restore flag.");
            }
            // Keep recovery armed without notifying during a routine restore attempt.
            startMonitorIfNeeded();
            notifySessionChanged();
        }
    }

    private void publishSessionState() {
        refreshBoostNotification();
        if (isBoostActive()) {
            startMonitorIfNeeded();
        } else {
            stopMonitor();
        }
        notifySessionChanged();
    }


    private GameBoostCommands.BaselineSnapshot loadBaselineSnapshot() {
        SharedPreferences p = prefs();
        if (!p.getBoolean(KEY_BASE_VALID, false)) {
            return null;
        }
        Set<String> storedUids = p.getStringSet(KEY_BASE_ADDED_UIDS, Collections.emptySet());
        Set<String> uidsCopy = storedUids != null ? new HashSet<>(storedUids) : Collections.emptySet();
        return new GameBoostCommands.BaselineSnapshot(
                p.getString(KEY_BASE_WIFI_SCAN, ""),
                p.getString(KEY_BASE_BLE_SCAN, ""),
                p.getString(KEY_BASE_RESTRICT_BG, ""),
                p.getString(KEY_BASE_ZEN_MODE, ""),
                p.getString(KEY_BASE_DNS_MODE, ""),
                p.getString(KEY_BASE_DNS_SPEC, ""),
                uidsCopy,
                p.getBoolean(KEY_BASE_TOUCHED_DND, false),
                p.getBoolean(KEY_BASE_TOUCHED_NET, false),
                p.getBoolean(KEY_BASE_TOUCHED_DNS, false));
    }

    private void persistBoostSession(
            GamePreset preset, GameBoostCommands.BaselineSnapshot baseline, String gameMode,
            String gameOverlay) {
        // A process death during apply leaves a durable record of the settings to restore.
        cachedTargetUid = null;
        lastObservationMs = SystemClock.elapsedRealtime();
        monitorUnavailable = false;
        if (!prefs().edit()
                .putBoolean(KEY_BASE_VALID, true)
                .putString(KEY_BASE_WIFI_SCAN, baseline.wifiScanAlways)
                .putString(KEY_BASE_BLE_SCAN, baseline.bleScanAlways)
                .putString(KEY_BASE_RESTRICT_BG, baseline.restrictBackground)
                .putString(KEY_BASE_ZEN_MODE, baseline.zenMode)
                .putStringSet(KEY_BASE_ADDED_UIDS, baseline.addedWhitelistUids)
                .putBoolean(KEY_BASE_TOUCHED_DND, baseline.touchedDnd)
                .putBoolean(KEY_BASE_TOUCHED_NET, baseline.touchedNetwork)
                .putString(KEY_BASE_GAME_MODE, gameMode)
                .putString(KEY_BASE_GAME_OVERLAY, gameOverlay)
                .putBoolean(KEY_BOOST_ACTIVE, true)
                .putBoolean(KEY_RESTORE_PENDING, true)
                .putString(KEY_BOOSTED_PACKAGE, preset.packageName)
                .putString(KEY_BOOST_SESSION_ID, UUID.randomUUID().toString())
                .putString(KEY_BOOSTED_LABEL, preset.displayName)
                .putString(KEY_APPLIED_PRESET, preset.serialize())
                .putLong(KEY_BOOST_APPLIED_AT_MS, System.currentTimeMillis())
                .putBoolean(KEY_SAW_TARGET_FG, false)
                .putLong(KEY_TARGET_ABSENT_SINCE_MS, -1L)
                .commit()) {
            throw new IllegalStateException("Could not save the rollback baseline.");
        }
    }


    private BoostAutoRestoreTracker loadTracker() {
        SharedPreferences p = prefs();
        long appliedAt = p.getLong(KEY_BOOST_APPLIED_AT_MS, System.currentTimeMillis());
        boolean sawFg = p.getBoolean(KEY_SAW_TARGET_FG, false);
        long absentSince = p.getLong(KEY_TARGET_ABSENT_SINCE_MS, -1L);
        return new BoostAutoRestoreTracker(
                appliedAt,
                sawFg,
                absentSince,
                BoostAutoRestoreTracker.DEFAULT_GRACE_PERIOD_MS,
                BoostAutoRestoreTracker.DEFAULT_INITIAL_LAUNCH_TIMEOUT_MS);
    }

    private void saveTracker(BoostAutoRestoreTracker tracker) {
        prefs().edit()
                .putLong(KEY_BOOST_APPLIED_AT_MS, tracker.getBoostAppliedAtMs())
                .putBoolean(KEY_SAW_TARGET_FG, tracker.hasSeenTargetForeground())
                .putLong(KEY_TARGET_ABSENT_SINCE_MS, tracker.getTargetAbsentSinceMs())
                .apply();
    }

    private boolean clearBoostSessionState() {
        cachedTargetUid = null;
        if (!prefs().edit().putBoolean(KEY_BOOST_ACTIVE, false).commit()) {
            prefs().edit().putBoolean(KEY_BOOST_ACTIVE, true).apply();
            return false;
        }
        prefs().edit()
                .putBoolean(KEY_BASE_VALID, false)
                .remove(KEY_RESTORE_PENDING)
                .remove(KEY_APPLIED_PRESET)
                .remove(KEY_EXPECTED_UIDS)
                .remove(KEY_BASE_GAME_MODE)
                .remove(KEY_BASE_GAME_OVERLAY)
                .remove(KEY_BOOSTED_PACKAGE)
                .remove(KEY_BOOSTED_LABEL)
                .remove(KEY_BASE_WIFI_SCAN)
                .remove(KEY_BASE_BLE_SCAN)
                .remove(KEY_BASE_RESTRICT_BG)
                .remove(KEY_BASE_ZEN_MODE)
                .remove(KEY_BASE_DNS_MODE)
                .remove(KEY_BASE_DNS_SPEC)
                .remove(KEY_BASE_ADDED_UIDS)
                .remove(KEY_BASE_TOUCHED_DND)
                .remove(KEY_BASE_TOUCHED_NET)
                .remove(KEY_BASE_TOUCHED_DNS)
                .remove(KEY_BOOST_APPLIED_AT_MS)
                .remove(KEY_BOOST_SESSION_ID)
                .remove(KEY_SAW_TARGET_FG)
                .remove(KEY_TARGET_ABSENT_SINCE_MS)
                .apply();
        return true;
    }

    private void startMonitorIfNeeded() {
        synchronized (monitorLock) {
            if (!isBoostActive() || (!isAutoRestoreEnabled() && !isRestorePending())) {
                stopMonitorLocked();
                return;
            }
            if (monitorFuture != null && !monitorFuture.isCancelled() && !monitorFuture.isDone()) {
                return;
            }
            if (monitorScheduler == null || monitorScheduler.isShutdown()) {
                monitorScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "TaDuwa-BoostMonitor");
                    t.setDaemon(true);
                    return t;
                });
            }
            monitorFuture = monitorScheduler.scheduleWithFixedDelay(
                    this::triggerMonitorTick,
                    BoostAutoRestoreTracker.POLL_INTERVAL_MS,
                    BoostAutoRestoreTracker.POLL_INTERVAL_MS,
                    TimeUnit.MILLISECONDS);
        }
    }

    private void stopMonitor() {
        synchronized (monitorLock) {
            stopMonitorLocked();
        }
    }

    private void stopMonitorLocked() {
        if (monitorFuture != null) {
            monitorFuture.cancel(false);
            monitorFuture = null;
        }
    }

    private void triggerMonitorTick() {
        if (!pollInFlight.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                if (!isBoostActive() || (!isAutoRestoreEnabled() && !isRestorePending())) {
                    stopMonitor();
                    return;
                }
                IShizukuBoostService svc = requireService();
                if (svc == null) {
                    recordUnknownPresence();
                    return;
                }
                if (isRestorePending()) {
                    restoreSessionInternal(svc, false);
                    return;
                }
                String boostedPkg = getBoostedPackage();
                String uid = cachedTargetUid;
                if (uid == null || uid.isEmpty()) {
                    uid = resolvePackageUid(svc, boostedPkg);
                    cachedTargetUid = uid;
                }
                BoostAutoRestoreTracker.TargetPresence presence;
                if (uid == null || uid.isEmpty()) {
                    presence = BoostAutoRestoreTracker.TargetPresence.UNKNOWN;
                } else {
                    GameBoostCommands.CommandResult stateRes = exec(
                            svc, new String[] { "cmd", "activity", "get-uid-state", uid }, 5);
                    presence = GameBoostCommands.parseUidForegroundState(stateRes);
                }

                if (presence == BoostAutoRestoreTracker.TargetPresence.UNKNOWN) {
                    recordUnknownPresence();
                    return;
                }
                long elapsed = SystemClock.elapsedRealtime();
                BoostAutoRestoreTracker tracker = loadTracker();
                if (lastObservationMs == 0 || elapsed - lastObservationMs > 2 * BoostAutoRestoreTracker.POLL_INTERVAL_MS) {
                    tracker.evaluate(BoostAutoRestoreTracker.TargetPresence.UNKNOWN, System.currentTimeMillis());
                }
                lastObservationMs = elapsed;
                if (monitorUnavailable) {
                    monitorUnavailable = false;
                    publishSessionState();
                }
                BoostAutoRestoreTracker.Decision decision =
                        tracker.evaluate(presence, System.currentTimeMillis());
                saveTracker(tracker);

                if (decision == BoostAutoRestoreTracker.Decision.TRIGGER_RESTORE) {
                    if (!uid.equals(resolvePackageUid(svc, boostedPkg))) {
                        recordUnknownPresence();
                        return;
                    }
                    restoreSessionInternal(svc, true);
                }
            } catch (RemoteException ignored) {
                recordUnknownPresence();
            } finally {
                pollInFlight.set(false);
            }
        });
    }

    private void refreshBoostNotification() {
        // Only the main thread posts/cancels notifications. Read the current state when the
        // update runs so a concurrent restore can't leave an older notification posted.
        mainHandler.post(() -> {
            if (isBoostActive()) {
                postOrUpdateBoostNotification();
            } else {
                cancelBoostNotification();
            }
        });
    }

    private void recordUnknownPresence() {
        cachedTargetUid = null;
        lastObservationMs = 0;
        if (!monitorUnavailable) {
            monitorUnavailable = true;
            publishSessionState();
        }
    }

    boolean hasRestoreNotification() {
        NotificationManager nm = appContext.getSystemService(NotificationManager.class);
        if (nm == null || !nm.areNotificationsEnabled()) return false;
        NotificationChannel channel = nm.getNotificationChannel(BOOST_CHANNEL_ID);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private void postOrUpdateBoostNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationManager nm = appContext.getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        if (nm.getNotificationChannel(BOOST_CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                    BOOST_CHANNEL_ID,
                    appContext.getString(R.string.boost_notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);
        }

        String boostedPkg = getBoostedPackage();
        String boostedLabel = getBoostedLabel();
        Intent openIntent = new Intent(appContext, GameBoostActivity.class);
        openIntent.putExtra(GameBoostActivity.EXTRA_GAME_PACKAGE, boostedPkg);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPending = PendingIntent.getActivity(
                appContext, 3002, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent restoreIntent = new Intent(appContext, BoostActionReceiver.class);
        restoreIntent.setAction(ACTION_QUICK_RESTORE);
        PendingIntent restorePending = PendingIntent.getBroadcast(
                appContext, 3003, restoreIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String body = isRestorePending()
                ? appContext.getString(R.string.boost_restore_pending)
                : isMonitorUnavailable() ? appContext.getString(R.string.boost_monitor_unavailable)
                : isAutoRestoreEnabled()
                        ? appContext.getString(R.string.boost_notification_text_auto_game, boostedLabel)
                        : appContext.getString(R.string.boost_notification_text_manual);

        Notification notification = new Notification.Builder(appContext, BOOST_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_taduwa)
                .setContentTitle(appContext.getString(R.string.boost_notification_title_game, boostedLabel))
                .setContentText(body)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setContentIntent(contentPending)
                .addAction(new Notification.Action.Builder(
                        null,
                        appContext.getString(R.string.boost_notification_action_restore),
                        restorePending).build())
                .build();
        nm.notify(BOOST_NOTIFICATION_ID, notification);
    }

    private void cancelBoostNotification() {
        NotificationManager nm = appContext.getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.cancel(BOOST_NOTIFICATION_ID);
        }
    }

    private String resolvePackageUid(IShizukuBoostService svc, String packageName) throws RemoteException {
        GameBoostCommands.CommandResult uidRes = exec(
                svc, new String[] { "pm", "list", "packages", "-U", "--user", "current", packageName }, 8);
        if (!uidRes.isSuccess()) {
            return null;
        }
        return GameBoostCommands.parseUidFromPackageList(uidRes.output, packageName);
    }

    private SharedPreferences prefs() {
        return appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private IShizukuBoostService requireService() {
        IShizukuBoostService svc = userService;
        if (svc != null && svc.asBinder().isBinderAlive()) {
            return svc;
        }
        return null;
    }

    private static GameBoostCommands.CommandResult exec(
            IShizukuBoostService svc, String[] argv, int timeoutSeconds) throws RemoteException {
        return GameBoostCommands.parseRawResult(svc.runCommand(argv, timeoutSeconds));
    }

    private void notifyStateChanged() {
        ShizukuState state = refreshState();
        mainHandler.post(() -> {
            for (StateListener listener : listeners) {
                listener.onShizukuStateChanged(state);
            }
        });
    }

    private void notifySessionChanged() {
        final boolean active = isBoostActive();
        final boolean autoRestore = isAutoRestoreEnabled();
        FloatingOverlayService.updateBoostActive(appContext, active);
        mainHandler.post(() -> {
            for (SessionListener listener : sessionListeners) {
                listener.onBoostSessionChanged(active, autoRestore);
            }
        });
    }

    private void postResult(ResultCallback callback, boolean ok, String summary) {
        if (callback != null) {
            mainHandler.post(() -> callback.onComplete(ok, summary));
        }
    }

    private static String firstLine(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        int idx = text.indexOf('\n');
        return idx >= 0 ? text.substring(0, idx).trim() : text.trim();
    }

    private static String collapseLines(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return text.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
    }

    private static String joinCmd(String[] argv) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < argv.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(argv[i]);
        }
        return sb.toString();
    }
}
