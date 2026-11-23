package ph.taduwa.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

/**
 * Singleton coordinator for Shizuku permission, AIDL UserService lifecycle,
 * persisted boost preferences, and non-blocking privileged shell operations.
 */
public final class ShizukuBoostManager {

    private static final int REQUEST_SHIZUKU_PERMISSION = 4101;
    private static final String PREFS_NAME = "taduwa_game_boost_prefs";
    private static final String KEY_PROFILE = "boost_profile";
    private static final String KEY_QUIET_BG = "quiet_bg_apps";
    private static final String KEY_AUTO_DND = "auto_dnd";
    private static final String KEY_NETWORK_BOOST = "network_boost";
    private static final String KEY_DNS_PRESET = "dns_preset";
    private static final String KEY_AUTO_APPLY_LAUNCH = "auto_apply_on_launch";
    private static final String SHIZUKU_RELEASES_URL = "https://github.com/RikkaApps/Shizuku/releases";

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

    public interface ResultCallback {
        void onComplete(boolean ok, String summary);
    }

    private static volatile ShizukuBoostManager instance;

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Set<StateListener> listeners = new CopyOnWriteArraySet<>();
    private final Shizuku.UserServiceArgs serviceArgs;

    private volatile IShizukuBoostService userService;
    private volatile boolean bindingInProgress = false;
    private volatile boolean listenersRegistered = false;
    private volatile ShizukuState currentState = ShizukuState.NOT_INSTALLED;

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
            if (binder != null && binder.isBinderAlive()) {
                userService = IShizukuBoostService.Stub.asInterface(binder);
            } else {
                userService = null;
            }
            notifyStateChanged();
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

    public GameBoostCommands.BoostProfile getSavedProfile() {
        SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return GameBoostCommands.BoostProfile.fromPrefString(
                prefs.getString(KEY_PROFILE, GameBoostCommands.BoostProfile.OFF.name()));
    }

    public boolean isQuietBgEnabled() {
        return appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_QUIET_BG, true);
    }

    public boolean isAutoDndEnabled() {
        return appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO_DND, true);
    }

    public boolean isNetworkBoostEnabled() {
        return appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_NETWORK_BOOST, true);
    }

    public GameBoostCommands.DnsPreset getSavedDnsPreset() {
        return GameBoostCommands.DnsPreset.fromPrefString(
                appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .getString(KEY_DNS_PRESET, GameBoostCommands.DnsPreset.DEFAULT.name()));
    }

    public boolean isAutoApplyOnLaunchEnabled() {
        return appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO_APPLY_LAUNCH, true);
    }

    public void savePreferences(
            GameBoostCommands.BoostProfile profile,
            boolean quietBg,
            boolean autoDnd,
            boolean networkBoost,
            GameBoostCommands.DnsPreset dnsPreset,
            boolean autoApplyOnLaunch) {
        GameBoostCommands.DnsPreset resolvedDns =
                dnsPreset != null ? dnsPreset : GameBoostCommands.DnsPreset.DEFAULT;
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PROFILE, profile.name())
                .putBoolean(KEY_QUIET_BG, quietBg)
                .putBoolean(KEY_AUTO_DND, autoDnd)
                .putBoolean(KEY_NETWORK_BOOST, networkBoost)
                .putString(KEY_DNS_PRESET, resolvedDns.name())
                .putBoolean(KEY_AUTO_APPLY_LAUNCH, autoApplyOnLaunch)
                .apply();
    }

    public void probeCapabilities(ResultCallback callback) {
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

                GameBoostCommands.CommandResult modesRes = exec(
                        svc, new String[] { "cmd", "game", "list-modes", GameBoostCommands.MLBB_PACKAGE }, 8);
                report.append("cmd game list-modes: ")
                        .append(modesRes.isSuccess() ? modesRes.output : "EXIT=" + modesRes.exitCode + " " + firstLine(modesRes.output))
                        .append('\n');

                GameBoostCommands.CommandResult cfgRes = exec(
                        svc, new String[] { "cmd", "game", "list-configs", GameBoostCommands.MLBB_PACKAGE }, 8);
                report.append("cmd game list-configs: ")
                        .append(cfgRes.isSuccess() ? collapseLines(cfgRes.output) : "EXIT=" + cfgRes.exitCode + " " + firstLine(cfgRes.output))
                        .append('\n');

                report.append(collectNetworkSummaryText(svc)).append('\n');

                GameBoostCommands.CommandResult battRes = exec(svc, new String[] { "dumpsys", "battery" }, 8);
                report.append("Battery temp: ")
                        .append(battRes.isSuccess()
                                ? GameBoostCommands.parseBatteryTempSummary(battRes.output)
                                : "EXIT=" + battRes.exitCode)
                        .append('\n');

                GameBoostCommands.CommandResult gfxRes = exec(
                        svc, new String[] { "dumpsys", "gfxinfo", GameBoostCommands.MLBB_PACKAGE }, 8);
                report.append("MLBB gfxinfo: ").append(
                        gfxRes.isSuccess() ? GameBoostCommands.parseGfxInfoSummary(gfxRes.output) : "EXIT=" + gfxRes.exitCode);

                postResult(callback, true, report.toString());
            } catch (RemoteException e) {
                postResult(callback, false, "Binder error: " + e.getMessage());
            }
        });
    }

    public void readNetworkDiagnostics(ResultCallback callback) {
        executor.execute(() -> {
            IShizukuBoostService svc = requireService();
            if (svc == null) {
                postResult(callback, false, "Shizuku service is not ready yet.");
                return;
            }
            try {
                postResult(callback, true, collectNetworkSummaryText(svc));
            } catch (RemoteException e) {
                postResult(callback, false, "Binder error: " + e.getMessage());
            }
        });
    }

    public void applyMatchBoost(ResultCallback callback) {
        final GameBoostCommands.BoostProfile profile = getSavedProfile();
        final boolean quietBg = isQuietBgEnabled();
        final boolean autoDnd = isAutoDndEnabled();
        final boolean netBoost = isNetworkBoostEnabled();
        final GameBoostCommands.DnsPreset dnsPreset = getSavedDnsPreset();
        executor.execute(() -> {
            IShizukuBoostService svc = requireService();
            if (svc == null) {
                postResult(callback, false, "Shizuku service is not ready yet.");
                return;
            }
            try {
                StringBuilder log = new StringBuilder();
                List<String[]> cmds = GameBoostCommands.buildApplyProfileCommands(
                        profile, GameBoostCommands.MLBB_PACKAGE);
                for (String[] cmd : cmds) {
                    GameBoostCommands.CommandResult res = exec(svc, cmd, 10);
                    log.append(joinCmd(cmd)).append(" -> ")
                            .append(res.isSuccess() ? "OK" : "EXIT=" + res.exitCode + " " + firstLine(res.output))
                            .append('\n');
                }

                if (autoDnd) {
                    String[] dndCmd = GameBoostCommands.buildDndCommand(true);
                    GameBoostCommands.CommandResult dndRes = exec(svc, dndCmd, 8);
                    log.append("Do Not Disturb (priority) -> ")
                            .append(dndRes.isSuccess() ? "ON" : "EXIT=" + dndRes.exitCode)
                            .append('\n');
                }

                if (netBoost) {
                    String mlbbUid = resolveMlbbUid(svc);
                    for (String[] netCmd : GameBoostCommands.buildNetworkBoostCommands(true, mlbbUid)) {
                        GameBoostCommands.CommandResult netRes = exec(svc, netCmd, 8);
                        log.append(joinCmd(netCmd)).append(" -> ")
                                .append(netRes.isSuccess() ? "OK" : "EXIT=" + netRes.exitCode + " " + firstLine(netRes.output))
                                .append('\n');
                    }
                }

                if (dnsPreset != GameBoostCommands.DnsPreset.DEFAULT) {
                    for (String[] dnsCmd : GameBoostCommands.buildDnsCommands(dnsPreset)) {
                        GameBoostCommands.CommandResult dnsRes = exec(svc, dnsCmd, 8);
                        log.append(joinCmd(dnsCmd)).append(" -> ")
                                .append(dnsRes.isSuccess() ? "OK" : "EXIT=" + dnsRes.exitCode + " " + firstLine(dnsRes.output))
                                .append('\n');
                    }
                }

                if (quietBg) {
                    int stoppedCount = stopCuratedBackgroundApps(svc);
                    log.append("Background apps quieted: ").append(stoppedCount);
                }

                postResult(callback, true, log.toString().trim());
            } catch (RemoteException e) {
                postResult(callback, false, "Binder error: " + e.getMessage());
            }
        });
    }

    public void applyPreLaunchBoostIfEnabled() {
        if (!isAutoApplyOnLaunchEnabled()) {
            return;
        }
        GameBoostCommands.BoostProfile profile = getSavedProfile();
        boolean quietBg = isQuietBgEnabled();
        boolean autoDnd = isAutoDndEnabled();
        boolean netBoost = isNetworkBoostEnabled();
        GameBoostCommands.DnsPreset dnsPreset = getSavedDnsPreset();
        if (profile == GameBoostCommands.BoostProfile.OFF
                && !quietBg
                && !autoDnd
                && !netBoost
                && dnsPreset == GameBoostCommands.DnsPreset.DEFAULT) {
            return;
        }
        executor.execute(() -> {
            IShizukuBoostService svc = requireService();
            if (svc == null) {
                return;
            }
            try {
                for (String[] cmd : GameBoostCommands.buildApplyProfileCommands(
                        profile, GameBoostCommands.MLBB_PACKAGE)) {
                    exec(svc, cmd, 6);
                }
                if (autoDnd) {
                    exec(svc, GameBoostCommands.buildDndCommand(true), 5);
                }
                if (netBoost) {
                    String mlbbUid = resolveMlbbUid(svc);
                    for (String[] netCmd : GameBoostCommands.buildNetworkBoostCommands(true, mlbbUid)) {
                        exec(svc, netCmd, 5);
                    }
                }
                if (dnsPreset != GameBoostCommands.DnsPreset.DEFAULT) {
                    for (String[] dnsCmd : GameBoostCommands.buildDnsCommands(dnsPreset)) {
                        exec(svc, dnsCmd, 5);
                    }
                }
                if (quietBg) {
                    stopCuratedBackgroundApps(svc);
                }
            } catch (RemoteException ignored) {
            }
        });
    }

    public void compileMlbbForSpeed(ResultCallback callback) {
        executor.execute(() -> {
            IShizukuBoostService svc = requireService();
            if (svc == null) {
                postResult(callback, false, "Shizuku service is not ready yet.");
                return;
            }
            try {
                String[] cmd = GameBoostCommands.buildCompileSpeedCommand(GameBoostCommands.MLBB_PACKAGE);
                GameBoostCommands.CommandResult res = exec(svc, cmd, 90);
                postResult(callback, res.isSuccess(),
                        (res.isSuccess() ? "MLBB compiled with ART speed filter:\n" : "EXIT=" + res.exitCode + "\n")
                                + res.output);
            } catch (RemoteException e) {
                postResult(callback, false, "Binder error: " + e.getMessage());
            }
        });
    }

    public void readLiveTelemetry(ResultCallback callback) {
        executor.execute(() -> {
            IShizukuBoostService svc = requireService();
            if (svc == null) {
                postResult(callback, false, "Shizuku service is not ready yet.");
                return;
            }
            try {
                GameBoostCommands.CommandResult batt = exec(svc, new String[] { "dumpsys", "battery" }, 8);
                GameBoostCommands.CommandResult gfx = exec(
                        svc, new String[] { "dumpsys", "gfxinfo", GameBoostCommands.MLBB_PACKAGE }, 8);
                GameBoostCommands.CommandResult modes = exec(
                        svc, new String[] { "cmd", "game", "list-modes", GameBoostCommands.MLBB_PACKAGE }, 8);
                GameBoostCommands.CommandResult configs = exec(
                        svc, new String[] { "cmd", "game", "list-configs", GameBoostCommands.MLBB_PACKAGE }, 8);

                String summary = "Battery temp: " + GameBoostCommands.parseBatteryTempSummary(batt.output)
                        + "\ncmd game list-modes: " + (modes.isSuccess() ? modes.output : "EXIT=" + modes.exitCode)
                        + "\ncmd game list-configs: " + (configs.isSuccess() ? collapseLines(configs.output) : "EXIT=" + configs.exitCode)
                        + "\n" + collectNetworkSummaryText(svc)
                        + "\n" + GameBoostCommands.parseGfxInfoSummary(gfx.output);
                postResult(callback, true, summary);
            } catch (RemoteException e) {
                postResult(callback, false, "Binder error: " + e.getMessage());
            }
        });
    }

    public void resetAllTweaks(ResultCallback callback) {
        savePreferences(
                GameBoostCommands.BoostProfile.OFF,
                isQuietBgEnabled(),
                isAutoDndEnabled(),
                isNetworkBoostEnabled(),
                GameBoostCommands.DnsPreset.DEFAULT,
                isAutoApplyOnLaunchEnabled());
        executor.execute(() -> {
            IShizukuBoostService svc = requireService();
            if (svc == null) {
                postResult(callback, false, "Profile reset to Off locally, but Shizuku is not ready to clear device overrides.");
                return;
            }
            try {
                StringBuilder log = new StringBuilder();
                for (String[] cmd : GameBoostCommands.buildResetAllCommands(GameBoostCommands.MLBB_PACKAGE)) {
                    GameBoostCommands.CommandResult res = exec(svc, cmd, 8);
                    log.append(joinCmd(cmd)).append(" -> ")
                            .append(res.isSuccess() ? "OK" : "EXIT=" + res.exitCode)
                            .append('\n');
                }
                postResult(callback, true, "All tweaks reset to Android defaults:\n" + log.toString().trim());
            } catch (RemoteException e) {
                postResult(callback, false, "Binder error: " + e.getMessage());
            }
        });
    }

    private String collectNetworkSummaryText(IShizukuBoostService svc) throws RemoteException {
        GameBoostCommands.CommandResult wifiRes = exec(svc, new String[] { "cmd", "wifi", "status" }, 8);
        GameBoostCommands.CommandResult netRes = exec(
                svc, new String[] { "cmd", "netpolicy", "get", "restrict-background" }, 8);
        GameBoostCommands.CommandResult wifiScanRes = exec(
                svc, new String[] { "settings", "get", "global", "wifi_scan_always_enabled" }, 6);
        GameBoostCommands.CommandResult dnsModeRes = exec(
                svc, new String[] { "settings", "get", "global", "private_dns_mode" }, 6);
        GameBoostCommands.CommandResult dnsSpecRes = exec(
                svc, new String[] { "settings", "get", "global", "private_dns_specifier" }, 6);

        StringBuilder sb = new StringBuilder();
        sb.append(wifiRes.isSuccess()
                        ? GameBoostCommands.parseWifiRadioSummary(wifiRes.output)
                        : "Wi-Fi status: EXIT=" + wifiRes.exitCode)
                .append('\n');
        sb.append("Background data saver: ")
                .append(netRes.isSuccess() ? collapseLines(netRes.output) : "EXIT=" + netRes.exitCode)
                .append('\n');
        sb.append("Always-on Wi-Fi scan: ")
                .append("0".equals(firstLine(wifiScanRes.output)) ? "OFF (locked for steady ping)" : firstLine(wifiScanRes.output))
                .append('\n');
        String dnsMode = firstLine(dnsModeRes.output);
        String dnsSpec = firstLine(dnsSpecRes.output);
        sb.append("Private DNS: ").append(dnsMode.isEmpty() ? "default" : dnsMode);
        if (!dnsSpec.isEmpty() && !"null".equalsIgnoreCase(dnsSpec)) {
            sb.append(" (").append(dnsSpec).append(')');
        }
        return sb.toString();
    }

    private String resolveMlbbUid(IShizukuBoostService svc) throws RemoteException {
        GameBoostCommands.CommandResult uidRes = exec(
                svc, new String[] { "pm", "list", "packages", "-U", GameBoostCommands.MLBB_PACKAGE }, 8);
        if (!uidRes.isSuccess()) {
            return null;
        }
        return GameBoostCommands.parseUidFromPackageList(uidRes.output, GameBoostCommands.MLBB_PACKAGE);
    }

    private int stopCuratedBackgroundApps(IShizukuBoostService svc) throws RemoteException {
        GameBoostCommands.CommandResult listRes = exec(svc, new String[] { "pm", "list", "packages", "-3" }, 10);
        if (!listRes.isSuccess()) {
            return 0;
        }
        Set<String> installedThirdParty = new HashSet<>();
        String[] lines = listRes.output.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("package:")) {
                installedThirdParty.add(trimmed.substring("package:".length()).trim());
            }
        }
        String selfPkg = appContext.getPackageName();
        List<String> targets = new ArrayList<>();
        for (String candidate : GameBoostCommands.CURATED_BG_PACKAGES) {
            if (installedThirdParty.contains(candidate)
                    && GameBoostCommands.isSafeToQuietPackage(candidate, selfPkg)) {
                targets.add(candidate);
            }
        }
        int stopped = 0;
        for (String target : targets) {
            GameBoostCommands.CommandResult stopRes = exec(
                    svc, GameBoostCommands.buildForceStopCommand(target), 6);
            if (stopRes.isSuccess()) {
                stopped++;
            }
        }
        return stopped;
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
