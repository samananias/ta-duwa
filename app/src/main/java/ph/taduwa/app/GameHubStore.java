package ph.taduwa.app;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Persists the user's Play Hub game list, active selected game, and per-game presets,
 * plus discovers installed launchable games/apps via standard PackageManager launcher queries.
 */
public final class GameHubStore {

    public static final String DEFAULT_MLBB_LABEL = "Mobile Legends: Bang Bang";

    private static final String HUB_PREFS_NAME = "taduwa_game_hub_prefs";
    private static final String LEGACY_BOOST_PREFS = "taduwa_game_boost_prefs";

    private static final String KEY_HUB_PACKAGES = "hub_packages";
    private static final String KEY_SELECTED_PACKAGE = "selected_package";
    private static final String KEY_PRESET_PREFIX = "preset_";
    private static final String KEY_MIGRATED_V6 = "migrated_v6";

    public static final class DiscoveredApp {
        public final String packageName;
        public final String label;
        public final boolean isGame;

        public DiscoveredApp(String packageName, String label, boolean isGame) {
            this.packageName = packageName;
            this.label = label;
            this.isGame = isGame;
        }
    }

    private static volatile GameHubStore instance;
    private final Context appContext;

    private GameHubStore(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public static GameHubStore getInstance(Context context) {
        if (instance == null) {
            synchronized (GameHubStore.class) {
                if (instance == null) {
                    instance = new GameHubStore(context);
                }
            }
        }
        return instance;
    }

    public synchronized void ensureInitialized() {
        SharedPreferences prefs = hubPrefs();
        if (prefs.getBoolean(KEY_MIGRATED_V6, false)
                && !prefs.getString(KEY_HUB_PACKAGES, "").trim().isEmpty()) {
            return;
        }
        List<String> existing = readHubPackageListLocked();
        if (existing.isEmpty()) {
            GamePreset mlbbPreset = buildMigratedMlbbPreset();
            SharedPreferences.Editor editor = prefs.edit();
            editor.putString(KEY_HUB_PACKAGES, mlbbPreset.packageName);
            editor.putString(KEY_SELECTED_PACKAGE, mlbbPreset.packageName);
            editor.putString(KEY_PRESET_PREFIX + mlbbPreset.packageName, mlbbPreset.serialize());
            editor.putBoolean(KEY_MIGRATED_V6, true);
            editor.apply();
        } else {
            prefs.edit().putBoolean(KEY_MIGRATED_V6, true).apply();
        }
    }

    public synchronized List<GamePreset> getHubGames() {
        ensureInitialized();
        List<String> pkgs = readHubPackageListLocked();
        if (pkgs.isEmpty()) {
            GamePreset fallback = buildMigratedMlbbPreset();
            savePresetLocked(fallback, true);
            return Collections.singletonList(fallback);
        }
        List<GamePreset> result = new ArrayList<>(pkgs.size());
        for (String pkg : pkgs) {
            result.add(loadOrCreatePresetLocked(pkg));
        }
        return result;
    }

    public synchronized GamePreset getSelectedGame() {
        ensureInitialized();
        List<String> pkgs = readHubPackageListLocked();
        String selected = hubPrefs().getString(KEY_SELECTED_PACKAGE, GameBoostCommands.MLBB_PACKAGE);
        if (selected == null || !pkgs.contains(selected)) {
            selected = pkgs.isEmpty() ? GameBoostCommands.MLBB_PACKAGE : pkgs.get(0);
            hubPrefs().edit().putString(KEY_SELECTED_PACKAGE, selected).apply();
        }
        return loadOrCreatePresetLocked(selected);
    }

    public synchronized void setSelectedPackage(String packageName) {
        ensureInitialized();
        if (!GameBoostCommands.isValidPackageName(packageName)) {
            return;
        }
        String cleanPkg = packageName.trim();
        List<String> pkgs = readHubPackageListLocked();
        if (!pkgs.contains(cleanPkg)) {
            pkgs.add(cleanPkg);
            writeHubPackageListLocked(pkgs);
        }
        hubPrefs().edit().putString(KEY_SELECTED_PACKAGE, cleanPkg).apply();
    }

    public synchronized GamePreset getPreset(String packageName) {
        ensureInitialized();
        if (!GameBoostCommands.isValidPackageName(packageName)) {
            return getSelectedGame();
        }
        return loadOrCreatePresetLocked(packageName.trim());
    }

    public synchronized void savePreset(GamePreset preset) {
        if (preset == null || !GameBoostCommands.isValidPackageName(preset.packageName)) {
            return;
        }
        ensureInitialized();
        savePresetLocked(preset, false);
    }

    synchronized void turnOffBoostProfile(String packageName) {
        GamePreset preset = getPreset(packageName);
        if (preset.boostProfile != GameBoostCommands.BoostProfile.OFF) {
            // Update only this preset; don't add a previously removed game back to Play Hub.
            hubPrefs().edit().putString(KEY_PRESET_PREFIX + preset.packageName,
                    preset.withBoostProfile(GameBoostCommands.BoostProfile.OFF).serialize()).apply();
        }
    }

    public synchronized void setHubGames(List<DiscoveredApp> selectedApps) {
        ensureInitialized();
        if (selectedApps == null || selectedApps.isEmpty()) {
            GamePreset mlbb = loadOrCreatePresetLocked(GameBoostCommands.MLBB_PACKAGE);
            savePresetLocked(mlbb, true);
            hubPrefs().edit()
                    .putString(KEY_HUB_PACKAGES, mlbb.packageName)
                    .putString(KEY_SELECTED_PACKAGE, mlbb.packageName)
                    .apply();
            return;
        }

        SharedPreferences.Editor editor = hubPrefs().edit();
        List<String> orderedPackages = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (DiscoveredApp app : selectedApps) {
            if (app == null || !GameBoostCommands.isValidPackageName(app.packageName)) {
                continue;
            }
            String cleanPkg = app.packageName.trim();
            if (!seen.add(cleanPkg)) {
                continue;
            }
            orderedPackages.add(cleanPkg);
            String rawExisting = hubPrefs().getString(KEY_PRESET_PREFIX + cleanPkg, null);
            GamePreset existing = GamePreset.deserialize(rawExisting);
            GamePreset updated = existing != null
                    ? existing.withDisplayName(app.label)
                    : GamePreset.createDefault(cleanPkg, app.label);
            editor.putString(KEY_PRESET_PREFIX + cleanPkg, updated.serialize());
        }
        if (orderedPackages.isEmpty()) {
            return;
        }
        editor.putString(KEY_HUB_PACKAGES, joinPackages(orderedPackages));
        String currentSelected = hubPrefs().getString(KEY_SELECTED_PACKAGE, orderedPackages.get(0));
        if (!orderedPackages.contains(currentSelected)) {
            editor.putString(KEY_SELECTED_PACKAGE, orderedPackages.get(0));
        }
        editor.apply();
    }

    public boolean isPackageInstalled(String packageName) {
        if (!GameBoostCommands.isValidPackageName(packageName)) {
            return false;
        }
        return appContext.getPackageManager().getLaunchIntentForPackage(packageName.trim()) != null;
    }

    public boolean launchGame(Context context, String packageName) {
        if (!GameBoostCommands.isValidPackageName(packageName)) {
            return false;
        }
        Intent launchIntent = context.getPackageManager().getLaunchIntentForPackage(packageName.trim());
        if (launchIntent == null) {
            return false;
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(launchIntent);
            return true;
        } catch (ActivityNotFoundException | SecurityException ex) {
            return false;
        }
    }

    public List<DiscoveredApp> discoverLaunchableApps(boolean gamesOnly) {
        PackageManager pm = appContext.getPackageManager();
        Intent launcherIntent = new Intent(Intent.ACTION_MAIN);
        launcherIntent.addCategory(Intent.CATEGORY_LAUNCHER);

        List<ResolveInfo> resolved = queryLauncherActivities(pm, launcherIntent);
        Set<String> currentHub = new HashSet<>(readHubPackageListLocked());
        String selfPkg = appContext.getPackageName();

        Map<String, DiscoveredApp> unique = new LinkedHashMap<>();
        for (ResolveInfo info : resolved) {
            if (info.activityInfo == null || info.activityInfo.packageName == null) {
                continue;
            }
            String pkg = info.activityInfo.packageName.trim();
            if (!GameBoostCommands.isValidPackageName(pkg)
                    || pkg.equals(selfPkg)
                    || pkg.equals(GameBoostCommands.SHIZUKU_PACKAGE)
                    || unique.containsKey(pkg)) {
                continue;
            }
            CharSequence cs = info.loadLabel(pm);
            String label = cs != null && cs.length() > 0 ? cs.toString().trim() : pkg;
            ApplicationInfo appInfo = info.activityInfo.applicationInfo;
            boolean isGame = isApplicationGame(appInfo, pkg);
            if (!gamesOnly || isGame || currentHub.contains(pkg)) {
                unique.put(pkg, new DiscoveredApp(pkg, label, isGame));
            }
        }

        List<DiscoveredApp> result = new ArrayList<>(unique.values());
        result.sort((a, b) -> {
            if (a.isGame != b.isGame) {
                return a.isGame ? -1 : 1;
            }
            return String.CASE_INSENSITIVE_ORDER.compare(a.label, b.label);
        });
        return result;
    }

    private static boolean isApplicationGame(ApplicationInfo appInfo, String pkg) {
        if (GamePreset.isKnownGamePackage(pkg)) {
            return true;
        }
        return appInfo != null && appInfo.category == ApplicationInfo.CATEGORY_GAME;
    }

    private static List<ResolveInfo> queryLauncherActivities(PackageManager pm, Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L));
        }
        return queryLauncherActivitiesLegacy(pm, intent);
    }

    @SuppressWarnings("deprecation")
    private static List<ResolveInfo> queryLauncherActivitiesLegacy(PackageManager pm, Intent intent) {
        return pm.queryIntentActivities(intent, 0);
    }

    private GamePreset loadOrCreatePresetLocked(String pkg) {
        String raw = hubPrefs().getString(KEY_PRESET_PREFIX + pkg, null);
        GamePreset parsed = GamePreset.deserialize(raw);
        String fallbackLabel = GameBoostCommands.MLBB_PACKAGE.equals(pkg) ? DEFAULT_MLBB_LABEL : pkg;
        if (parsed == null) {
            String resolvedLabel = resolveAppLabel(pkg, fallbackLabel);
            GamePreset created = GameBoostCommands.MLBB_PACKAGE.equals(pkg)
                    ? buildMigratedMlbbPreset()
                    : GamePreset.createDefault(pkg, resolvedLabel);
            hubPrefs().edit().putString(KEY_PRESET_PREFIX + pkg, created.serialize()).apply();
            return created;
        }
        String refreshedLabel = resolveAppLabel(pkg, parsed.displayName);
        if (!refreshedLabel.equals(parsed.displayName)) {
            GamePreset updated = parsed.withDisplayName(refreshedLabel);
            hubPrefs().edit().putString(KEY_PRESET_PREFIX + pkg, updated.serialize()).apply();
            return updated;
        }
        return parsed;
    }

    private void savePresetLocked(GamePreset preset, boolean selectAlso) {
        List<String> pkgs = readHubPackageListLocked();
        SharedPreferences.Editor editor = hubPrefs().edit();
        if (!pkgs.contains(preset.packageName)) {
            pkgs.add(preset.packageName);
            editor.putString(KEY_HUB_PACKAGES, joinPackages(pkgs));
        }
        editor.putString(KEY_PRESET_PREFIX + preset.packageName, preset.serialize());
        if (selectAlso) {
            editor.putString(KEY_SELECTED_PACKAGE, preset.packageName);
        }
        editor.apply();
    }

    void recommendLightweight(String pkg) {
        if (GameBoostCommands.isValidPackageName(pkg)) {
            hubPrefs().edit().putBoolean("hot_session." + pkg, true).apply();
        }
    }

    boolean consumeThermalAdvice(String pkg) {
        String key = "hot_session." + pkg;
        if (!hubPrefs().getBoolean(key, false)) return false;
        hubPrefs().edit().remove(key).apply();
        return true;
    }

    private GamePreset buildMigratedMlbbPreset() {
        SharedPreferences boostPrefs = appContext.getSharedPreferences(LEGACY_BOOST_PREFS, Context.MODE_PRIVATE);

        GameBoostCommands.BoostProfile profile = GameBoostCommands.BoostProfile.fromPrefString(
                boostPrefs.getString("boost_profile", GameBoostCommands.BoostProfile.OFF.name()));
        // Old presets never identified specific apps to close.
        boolean autoDnd = boostPrefs.getBoolean("auto_dnd", true);
        boolean autoLaunch = boostPrefs.getBoolean("auto_apply_on_launch", false);

        String label = resolveAppLabel(GameBoostCommands.MLBB_PACKAGE, DEFAULT_MLBB_LABEL);
        return new GamePreset(
                GameBoostCommands.MLBB_PACKAGE,
                label,
                profile,
                false,
                autoDnd,
                autoLaunch,
                ScreenRecordingService.loadModePref(appContext),
                ScreenRecordingService.loadPreferLandscapePref(appContext),
                ScreenRecordingService.loadAudioModePref(appContext));
    }

    private String resolveAppLabel(String pkg, String fallback) {
        PackageManager pm = appContext.getPackageManager();
        try {
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            if (label != null && label.length() > 0) {
                return label.toString().trim();
            }
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return fallback;
    }

    private List<String> readHubPackageListLocked() {
        String raw = hubPrefs().getString(KEY_HUB_PACKAGES, "");
        List<String> list = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (raw == null || raw.trim().isEmpty()) {
            return list;
        }
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (GameBoostCommands.isValidPackageName(trimmed) && seen.add(trimmed)) {
                list.add(trimmed);
            }
        }
        return list;
    }

    private static String joinPackages(List<String> pkgs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pkgs.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(pkgs.get(i));
        }
        return sb.toString();
    }

    private void writeHubPackageListLocked(List<String> pkgs) {
        hubPrefs().edit().putString(KEY_HUB_PACKAGES, joinPackages(pkgs)).apply();
    }

    private SharedPreferences hubPrefs() {
        return appContext.getSharedPreferences(HUB_PREFS_NAME, Context.MODE_PRIVATE);
    }
}
