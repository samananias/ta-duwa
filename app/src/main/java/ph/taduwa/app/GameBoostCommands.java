package ph.taduwa.app;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure command builder, safety allowlist/denylist, and output parser for Shizuku Game Boost.
 * Contains no Android framework calls so all policies can be unit tested directly on the JVM.
 */
public final class GameBoostCommands {

    public static final String MLBB_PACKAGE = "com.mobile.legends";
    public static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";

    public static final Set<String> ALLOWED_EXECUTABLES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "cmd",
            "dumpsys",
            "settings",
            "device_config",
            "pm",
            "am"
    )));

    public static final class KeepAliveApp {
        public final String packageName;
        public final String label;

        public KeepAliveApp(String packageName, String label) {
            this.packageName = packageName;
            this.label = label;
        }
    }

    public static final List<KeepAliveApp> KEEP_ALIVE_CANDIDATES = Collections.unmodifiableList(Arrays.asList(
            new KeepAliveApp("com.discord", "Discord"),
            new KeepAliveApp("com.facebook.orca", "Messenger"),
            new KeepAliveApp("com.whatsapp", "WhatsApp"),
            new KeepAliveApp("com.viber.voip", "Viber"),
            new KeepAliveApp("org.telegram.messenger", "Telegram"),
            new KeepAliveApp("com.spotify.music", "Spotify"),
            new KeepAliveApp("com.google.android.youtube", "YouTube"),
            new KeepAliveApp("com.android.chrome", "Chrome"),
            new KeepAliveApp("com.facebook.katana", "Facebook"),
            new KeepAliveApp("com.instagram.android", "Instagram"),
            new KeepAliveApp("com.zhiliaoapp.musically", "TikTok (Global)"),
            new KeepAliveApp("com.ss.android.ugc.trill", "TikTok (SEA)"),
            new KeepAliveApp("com.twitter.android", "X / Twitter"),
            new KeepAliveApp("com.shopee.ph", "Shopee PH"),
            new KeepAliveApp("com.lazada.android", "Lazada")
    ));

    public static final List<String> CURATED_BG_PACKAGES = Collections.unmodifiableList(Arrays.asList(
            "com.facebook.katana",
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.instagram.android",
            "com.google.android.youtube",
            "com.android.chrome",
            "com.shopee.ph",
            "com.lazada.android",
            "com.twitter.android",
            "com.spotify.music"
    ));

    private static final String[] PROTECTED_PREFIXES = {
            "com.android.",
            "com.vivo.",
            "com.bbk.",
            "com.iqoo.",
            "com.qualcomm.",
            "com.mediatek.",
            "com.google.android.inputmethod."
    };

    private static final List<String> PROTECTED_EXACT = Arrays.asList(
            "android",
            MLBB_PACKAGE,
            SHIZUKU_PACKAGE,
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.android.systemui"
    );

    private static final Pattern PACKAGE_NAME_PATTERN =
            Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$");
    private static final Pattern NUMERIC_UID_PATTERN = Pattern.compile("^\\d+$");
    private static final Pattern WHITELIST_OUTPUT_PATTERN = Pattern.compile(
            "^(?:Restrict background (?:whitelisted|blacklisted) UIDs:\\s*)?(none|(?:\\d+(?:\\s+\\d+)*)?)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CURRENT_GAME_MODE_PATTERN = Pattern.compile(
            "current mode:\\s*(standard|performance|battery|custom)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern PERFORMANCE_SCALING_PATTERN = Pattern.compile(
            "Game Mode:\\s*2,\\s*Scaling:\\s*([0-9.]+)");
    private static final Pattern TOP_STATE_PATTERN =
            Pattern.compile("(^|[\\s(])(TOP|BTOP)([\\s)]|$)");
    private static final Pattern LEADING_PROC_STATE_PATTERN = Pattern.compile("^(\\d+)\\b");
    private static final Pattern NON_TOP_STATE_PATTERN = Pattern.compile(
            "\\b(CACHED|NONEXISTENT|SERVICE|RECEIVER|BACKGROUND|LAST_ACTIVITY|HOME|PREVIOUS|"
                    + "FGS|BFGS|PERCEPTIBLE|IMPORTANT|PERSISTENT|TRANSIENT|HEAVY_WEIGHT|BACKUP|"
                    + "CACHED_ACTIVITY|CACHED_ACTIVITY_CLIENT|CACHED_RECENT|CACHED_EMPTY)\\b");

    private static final Pattern UID_PATTERN = Pattern.compile("(?:^|\\s)uid:(\\d+)(?=\\s|$)");
    private GameBoostCommands() {
    }

    public enum BoostProfile {
        OFF,
        PERFORMANCE,
        SMOOTH_GPU_85,
        MAX_COOLING_75;

        public static BoostProfile fromPrefString(String value) {
            if (value == null) {
                return OFF;
            }
            for (BoostProfile profile : values()) {
                if (profile.name().equals(value)) {
                    return profile;
                }
            }
            return OFF;
        }
    }

    public static final class CommandResult {
        public final int exitCode;
        public final String output;

        public CommandResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output != null ? output : "";
        }

        public boolean isSuccess() {
            return exitCode == 0;
        }
    }

    interface CommandExecutor<E extends Exception> {
        CommandResult run(String[] command) throws E;
    }

    public static final class BaselineSnapshot {
        public final String wifiScanAlways;
        public final String bleScanAlways;
        public final String restrictBackground;
        public final String zenMode;
        public final String privateDnsMode;
        public final String privateDnsSpecifier;
        public final Set<String> addedWhitelistUids;
        public final boolean touchedDnd;
        public final boolean touchedNetwork;
        public final boolean touchedDns;

        public BaselineSnapshot(String zenMode, boolean touchedDnd) {
            this("", "", "", zenMode, "", "", Collections.emptySet(), touchedDnd, false, false);
        }

        // Only persisted sessions from older builds can own a Private DNS change.
        public BaselineSnapshot(
                String wifiScanAlways,
                String bleScanAlways,
                String restrictBackground,
                String zenMode,
                String privateDnsMode,
                String privateDnsSpecifier,
                Collection<String> addedWhitelistUids,
                boolean touchedDnd,
                boolean touchedNetwork,
                boolean touchedDns) {
            this.wifiScanAlways = wifiScanAlways != null ? wifiScanAlways : "";
            this.bleScanAlways = bleScanAlways != null ? bleScanAlways : "";
            this.restrictBackground = restrictBackground != null ? restrictBackground : "";
            this.zenMode = zenMode != null ? zenMode : "";
            this.privateDnsMode = privateDnsMode != null ? privateDnsMode : "";
            this.privateDnsSpecifier = privateDnsSpecifier != null ? privateDnsSpecifier.trim() : "";
            Set<String> cleanUids = new LinkedHashSet<>();
            if (addedWhitelistUids != null) {
                for (String uid : addedWhitelistUids) {
                    if (isValidNumericUid(uid)) {
                        cleanUids.add(uid.trim());
                    }
                }
            }
            this.addedWhitelistUids = Collections.unmodifiableSet(cleanUids);
            this.touchedDnd = touchedDnd;
            this.touchedNetwork = touchedNetwork;
            this.touchedDns = touchedDns;
        }
    }

    public static boolean isAllowedExecutable(String executable) {
        if (executable == null) {
            return false;
        }
        return ALLOWED_EXECUTABLES.contains(executable);
    }

    public static boolean isValidPackageName(String pkg) {
        if (pkg == null) {
            return false;
        }
        String trimmed = pkg.trim();
        return !trimmed.isEmpty() && PACKAGE_NAME_PATTERN.matcher(trimmed).matches();
    }

    public static List<String[]> buildApplyProfileCommandsForSdk(
            BoostProfile profile, String targetPkg, int sdkInt) {
        if (sdkInt < 31 || !isValidPackageName(targetPkg)) {
            return Collections.emptyList();
        }
        String pkg = targetPkg.trim();
        BoostProfile resolved = profile != null ? profile : BoostProfile.OFF;
        String scale = requestedRenderScale(resolved);
        if (scale.isEmpty()) return Collections.emptyList();
        return Arrays.asList(
                new String[] { "device_config", "put", "game_overlay", pkg, "mode=2,downscaleFactor=" + scale },
                new String[] { "cmd", "game", "mode", "performance", pkg });
    }

    public static List<String[]> buildFallbackProfileCommands(
            BoostProfile profile, String targetPkg, int sdkInt) {
        if (sdkInt < 31 || profile != BoostProfile.PERFORMANCE || !isValidPackageName(targetPkg)) {
            return Collections.emptyList();
        }
        return Collections.singletonList(new String[] { "cmd", "game", "mode", "performance", targetPkg.trim() });
    }

    static String parseCurrentGameMode(String output) {
        Matcher matcher = CURRENT_GAME_MODE_PATTERN.matcher(output == null ? "" : output);
        return matcher.find() ? matcher.group(1).toLowerCase(Locale.US) : "";
    }

    static List<String[]> buildGameModeRestoreCommands(String pkg, String mode, String overlay) {
        if (!isValidPackageName(pkg) || mode.isEmpty()) {
            return Collections.emptyList();
        }
        return Arrays.asList(
                restoreGameOverlayCommand(pkg, overlay),
                new String[] { "cmd", "game", "mode", mode, pkg });
    }

    static String[] restoreGameOverlayCommand(String pkg, String overlay) {
        return "null".equals(overlay)
                ? new String[] { "device_config", "delete", "game_overlay", pkg }
                : new String[] { "device_config", "put", "game_overlay", pkg, overlay };
    }

    public static List<String[]> buildClearGameModeOnlyCommands(String targetPkg) {
        String pkg = sanitizePackage(targetPkg);
        List<String[]> cmds = new ArrayList<>();
        cmds.add(new String[] { "cmd", "game", "set", "--downscale", "disable", "--fps", "0", pkg });
        cmds.add(new String[] { "cmd", "game", "mode", "standard", pkg });
        cmds.add(new String[] { "device_config", "delete", "game_overlay", pkg });
        return cmds;
    }

    static List<String[]> buildLegacyGameModeRestoreCommands(String targetPkg, int sdkInt) {
        if (sdkInt < 31) {
            return Collections.emptyList();
        }
        List<String[]> commands = buildClearGameModeOnlyCommands(targetPkg);
        if (sdkInt < 34) {
            commands.remove(0); // Older cmd game versions do not support the custom override.
        }
        return commands;
    }

    static List<String[]> buildRestoreCommands(
            BaselineSnapshot snapshot, List<String[]> gameRestoreCommands) {
        List<String[]> cmds = new ArrayList<>(gameRestoreCommands);

        if (snapshot.touchedDnd) {
            cmds.add(new String[] { "cmd", "notification", "set_dnd", mapZenModeToDndArg(snapshot.zenMode) });
        }
        if (snapshot.touchedNetwork) {
            String wifiVal = snapshot.wifiScanAlways.isEmpty() ? "1" : snapshot.wifiScanAlways;
            String bleVal = snapshot.bleScanAlways.isEmpty() ? "1" : snapshot.bleScanAlways;
            String restrictVal = "true".equals(snapshot.restrictBackground) ? "true" : "false";
            cmds.add(restoreGlobalSetting("wifi_scan_always_enabled", wifiVal));
            cmds.add(restoreGlobalSetting("ble_scan_always_enabled", bleVal));
            cmds.add(new String[] { "cmd", "netpolicy", "set", "restrict-background", restrictVal });
            for (String uid : snapshot.addedWhitelistUids) {
                if (isValidNumericUid(uid)) {
                    cmds.add(new String[] { "cmd", "netpolicy", "remove", "restrict-background-whitelist", uid });
                }
            }
        }
        if (snapshot.touchedDns) {
            cmds.add(restoreGlobalSetting("private_dns_specifier", snapshot.privateDnsSpecifier));
            String mode = snapshot.privateDnsMode.isEmpty() ? "opportunistic" : snapshot.privateDnsMode;
            cmds.add(restoreGlobalSetting("private_dns_mode", mode));
        }
        return cmds;
    }

    private static String[] restoreGlobalSetting(String key, String value) {
        return value.isEmpty() || "null".equals(value)
                ? new String[] { "settings", "delete", "global", key }
                : new String[] { "settings", "put", "global", key, value };
    }

    static <E extends Exception> CommandResult runRestoreCommands(
            List<String[]> commands, CommandExecutor<E> executor) throws E {
        StringBuilder log = new StringBuilder();
        boolean ok = true;
        for (String[] command : commands) {
            boolean overlay = "device_config".equals(command[0]);
            boolean mode = "game".equals(command[1]) && "mode".equals(command[2]);
            boolean dnd = "notification".equals(command[1]) && "set_dnd".equals(command[2]);
            if (overlay || mode || dnd) {
                String[] read = overlay ? new String[]{"device_config", "get", command[2], command[3]}
                        : mode ? new String[]{"cmd","game","list-modes",command[4]}
                        : new String[]{"settings","get","global","zen_mode"};
                String expected = overlay ? ("delete".equals(command[1]) ? "null" : command[4]) : command[3];
                String before = readRestoreValue(executor.run(read), mode, dnd);
                if (dnd && before.isEmpty()) {
                    ok = false;
                    log.append("DND could not be read.\n");
                    continue;
                }
                if (dnd && !before.equals(expected) && !"priority".equals(before)) {
                    log.append("Preserved newer DND choice.\n");
                    continue;
                }
                if (!before.equals(expected)) {
                    executor.run(command);
                    before = readRestoreValue(executor.run(read), mode, dnd);
                }
                boolean matched = before.equals(expected);
                ok &= matched;
                log.append(read[read.length - 1]).append(matched ? " restored\n" : " unconfirmed\n");
                continue;
            }
            CommandResult result = executor.run(command);
            boolean restored = result.isSuccess();
            if (!restored && "netpolicy".equals(command[1]) && "remove".equals(command[2])) {
                CommandResult read = executor.run(
                        new String[] { "cmd", "netpolicy", "list", "restrict-background-whitelist" });
                Set<String> remaining = read.isSuccess() ? readWhitelistedUids(read.output) : null;
                restored = remaining != null && !remaining.contains(command[4]);
            }
            ok &= restored;
            log.append(String.join(" ", command)).append(" -> ")
                    .append(restored ? "OK" : "EXIT=" + result.exitCode).append('\n');
        }
        return new CommandResult(ok ? 0 : 1, log.toString().trim());
    }

    static <E extends Exception> CommandResult finishRestore(List<String[]> commands,
            CommandExecutor<E> executor, BooleanSupplier clearSession) throws E {
        CommandResult result = runRestoreCommands(commands, executor);
        if (!result.isSuccess()) {
            return new CommandResult(1, "Restore incomplete. TaDuwa will retry.\n" + result.output);
        }
        if (!clearSession.getAsBoolean()) {
            return new CommandResult(1, "Could not clear the saved Boost session. TaDuwa will retry.\n"
                    + result.output);
        }
        return new CommandResult(0, "Restored pre-boost device settings.\n" + result.output);
    }

    private static String readRestoreValue(CommandResult result, boolean mode, boolean dnd) {
        if (!result.isSuccess()) return "";
        String raw = result.output.trim();
        if (mode) return parseCurrentGameMode(raw);
        if (dnd) return raw.matches("[0-3]") ? mapZenModeToDndArg(raw) : "";
        return raw;
    }

    public static String[] buildDndCommand(boolean enablePriority) {
        return new String[] { "cmd", "notification", "set_dnd", enablePriority ? "priority" : "off" };
    }

    public static String[] buildCompileSpeedCommand(String targetPkg) {
        return new String[] { "cmd", "package", "compile", "-m", "speed", sanitizePackage(targetPkg) };
    }

    public static String[] buildForceStopCommand(String pkg) {
        if (!isClosingCandidate(pkg, null)) throw new IllegalArgumentException("Protected package");
        return new String[] { "am", "force-stop", "--user", "current", pkg };
    }

    public static boolean isSafeToQuietPackage(String pkg, String selfPkg) {
        return isSafeToQuietPackage(pkg, selfPkg, null);
    }

    public static boolean isSafeToQuietPackage(String pkg, String selfPkg, String targetGamePkg) {
        if (pkg == null) {
            return false;
        }
        String trimmed = pkg.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        if (selfPkg != null && trimmed.equals(selfPkg.trim())) {
            return false;
        }
        if (targetGamePkg != null && trimmed.equals(targetGamePkg.trim())) {
            return false;
        }
        for (String exact : PROTECTED_EXACT) {
            if (trimmed.equals(exact)) {
                return false;
            }
        }
        for (String prefix : PROTECTED_PREFIXES) {
            if (trimmed.startsWith(prefix)) {
                return false;
            }
        }
        return true;
    }

    static boolean isClosingCandidate(String pkg, String targetGamePkg) {
        return CURATED_BG_PACKAGES.contains(pkg) && isSafeToQuietPackage(pkg, "ph.taduwa.app", targetGamePkg);
    }

    static List<String> filterQuietTargets(Collection<String> installedThirdParty, String selfPkg,
            Set<String> keepAlivePackages, String targetGamePkg, Set<String> approved) {
        List<String> targets = new ArrayList<>();
        if (installedThirdParty == null || installedThirdParty.isEmpty()) {
            return targets;
        }
        for (String candidate : CURATED_BG_PACKAGES) {
            if (approved.contains(candidate) && installedThirdParty.contains(candidate)
                    && (keepAlivePackages == null || !keepAlivePackages.contains(candidate))
                    && isSafeToQuietPackage(candidate, selfPkg, targetGamePkg)) {
                targets.add(candidate);
            }
        }
        return targets;
    }

    public static final class BoostVerificationReport {
        public final boolean verifiedOk;
        public final int passedCount;
        public final int warningCount;
        public final int failedCount;
        public final String formattedReport;

        public BoostVerificationReport(
                boolean verifiedOk,
                int passedCount,
                int warningCount,
                int failedCount,
                String formattedReport) {
            this.verifiedOk = verifiedOk;
            this.passedCount = passedCount;
            this.warningCount = warningCount;
            this.failedCount = failedCount;
            this.formattedReport = formattedReport;
        }
    }

    public static BoostVerificationReport buildBoostVerificationReport(
            BoostProfile profile,
            int sdkInt,
            boolean gameModeAppliedOk,
            String modesOutput,
            String configsOutput,
            boolean targetProcessRunning,
            boolean autoDnd,
            String zenModeAfter,
            boolean quietBg,
            QuietResult quietResult,
            int keepAliveCount) {
        BoostProfile resolvedProfile = profile != null ? profile : BoostProfile.OFF;
        int passed = 0;
        int warnings = 0;
        int failed = 0;
        StringBuilder lines = new StringBuilder();

        if (resolvedProfile == BoostProfile.OFF) {
            passed++;
            lines.append("[OK] Game Mode: No profile requested\n");
        } else if (sdkInt < 31) {
            warnings++;
            lines.append("[WARN] Game Mode: Android 12+ required (other tweaks still apply)\n");
        } else if (!gameModeAppliedOk) {
            failed++;
            lines.append("[FAIL] Game Mode: profile was skipped or did not apply\n");
        } else {
            Matcher scaling = PERFORMANCE_SCALING_PATTERN.matcher(configsOutput == null ? "" : configsOutput);
            String expectedScale = requestedRenderScale(resolvedProfile);
            String mode = parseCurrentGameMode(modesOutput);
            String reportedScale = scaling.find() ? scaling.group(1) : "";
            boolean known = !mode.isEmpty() && reportedScale.matches("[0-9]+(?:\\.[0-9]+)?");
            boolean confirmed = known && "performance".equals(mode)
                    && new BigDecimal(expectedScale).compareTo(new BigDecimal(reportedScale)) == 0;
            if (confirmed) {
                passed++;
                lines.append("[OK] Game Mode: ").append(resolvedProfile.name());
            } else {
                warnings++;
                lines.append("[WARN] Game Mode: current ").append(resolvedProfile.name())
                        .append(known ? " configuration mismatch" : " settings could not be confirmed (missing or unrecognized readback)");
            }
            lines.append("; requested: performance / ").append(expectedScale)
                    .append("; reported: ").append(mode.isEmpty() ? "unknown" : mode)
                    .append(" / ").append(reportedScale.isEmpty() ? "unknown" : reportedScale);
            if (resolvedProfile == BoostProfile.SMOOTH_GPU_85 || resolvedProfile == BoostProfile.MAX_COOLING_75) {
                lines.append(targetProcessRunning ? " — game is in the foreground; restart for render scale"
                        : " — if the game was already running, restart it for render scale");
            }
            lines.append('\n');
        }

        if (autoDnd) {
            if ("2".equals(zenModeAfter) || "3".equals(zenModeAfter)) {
                passed++;
                lines.append("[OK] Preserved stricter Do Not Disturb\n");
            } else if ("1".equals(zenModeAfter)) {
                passed++;
                lines.append("[OK] Do Not Disturb: Priority (zen_mode=1)\n");
            } else {
                warnings++;
                lines.append("[WARN] Do Not Disturb: expected zen_mode=1, got ")
                        .append(zenModeAfter == null || zenModeAfter.isEmpty() ? "unknown" : zenModeAfter)
                        .append('\n');
            }
        }

        if (quietBg && quietResult != null) {
            if (quietResult.status == QuietResult.Status.APPLIED) passed++;
            else if (quietResult.status == QuietResult.Status.FAILED) failed++;
            else warnings++;
            lines.append(quietResult.summary()).append('\n');
        }

        boolean ok = failed == 0 && warnings == 0;
        String header = String.format(
                Locale.US,
                "Boost verification: %s (%d OK, %d warn, %d fail)",
                ok ? "VERIFIED" : failed > 0 ? "ISSUES FOUND" : "PARTIALLY VERIFIED",
                passed,
                warnings,
                failed);
        return new BoostVerificationReport(
                ok,
                passed,
                warnings,
                failed,
                header + "\n" + lines.toString().trim());
    }

    static String requestedRenderScale(BoostProfile profile) {
        switch (profile) {
            case PERFORMANCE: return "1.0";
            case SMOOTH_GPU_85: return "0.85";
            case MAX_COOLING_75: return "0.75";
            default: return "";
        }
    }

    public static Map<String, String> parsePackageUids(
            String pmListOutput, Collection<String> targetPackages) {
        Map<String, String> result = new HashMap<>();
        if (pmListOutput == null || targetPackages == null || targetPackages.isEmpty()) {
            return result;
        }
        Set<String> wanted = new HashSet<>();
        for (String pkg : targetPackages) {
            if (pkg != null && !pkg.trim().isEmpty()) {
                wanted.add(pkg.trim());
            }
        }
        if (wanted.isEmpty()) {
            return result;
        }
        String[] lines = pmListOutput.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("package:")) {
                continue;
            }
            String afterPrefix = trimmed.substring("package:".length()).trim();
            int spaceIdx = afterPrefix.indexOf(' ');
            String pkgName = spaceIdx > 0 ? afterPrefix.substring(0, spaceIdx).trim() : afterPrefix;
            if (!wanted.contains(pkgName)) {
                continue;
            }
            Matcher matcher = UID_PATTERN.matcher(trimmed);
            if (matcher.find()) {
                result.put(pkgName, matcher.group(1));
            }
        }
        return result;
    }

    public static Set<String> parseWhitelistedUids(String netpolicyListOutput) {
        Set<String> uids = readWhitelistedUids(netpolicyListOutput);
        return uids != null ? uids : Collections.emptySet();
    }

    static Set<String> readWhitelistedUids(String netpolicyListOutput) {
        if (netpolicyListOutput == null || netpolicyListOutput.trim().isEmpty()) {
            return null;
        }
        Matcher matcher = WHITELIST_OUTPUT_PATTERN.matcher(netpolicyListOutput.trim());
        if (!matcher.matches()) {
            return null;
        }
        Set<String> uids = new LinkedHashSet<>();
        for (String uid : matcher.group(1).split("\\s+")) {
            if (isValidNumericUid(uid)) {
                uids.add(uid);
            }
        }
        return uids;
    }

    public static String normalizeSettingValue(String rawSettingOutput) {
        if (rawSettingOutput == null) {
            return "";
        }
        String[] lines = rawSettingOutput.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                return "null".equalsIgnoreCase(trimmed) ? "" : trimmed;
            }
        }
        return "";
    }

    public static String mapZenModeToDndArg(String zenMode) {
        if (zenMode == null) {
            return "off";
        }
        switch (zenMode.trim()) {
            case "1":
                return "priority";
            case "2":
                return "none";
            case "3":
                return "alarms";
            default:
                return "off";
        }
    }

    public static BoostAutoRestoreTracker.TargetPresence parseUidForegroundState(CommandResult result) {
        if (result == null || !result.isSuccess() || result.output.trim().isEmpty()) {
            return BoostAutoRestoreTracker.TargetPresence.UNKNOWN;
        }
        String firstNonEmpty = "";
        String[] lines = result.output.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                firstNonEmpty = trimmed.toUpperCase(Locale.US);
                break;
            }
        }
        if (firstNonEmpty.isEmpty()) {
            return BoostAutoRestoreTracker.TargetPresence.UNKNOWN;
        }
        if (TOP_STATE_PATTERN.matcher(firstNonEmpty).find()) {
            return BoostAutoRestoreTracker.TargetPresence.FOREGROUND;
        }
        if (NON_TOP_STATE_PATTERN.matcher(firstNonEmpty).find()) {
            return BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND;
        }
        Matcher stateCodeMatcher = LEADING_PROC_STATE_PATTERN.matcher(firstNonEmpty);
        if (stateCodeMatcher.find()) {
            try {
                int code = Integer.parseInt(stateCodeMatcher.group(1));
                if (code >= 4) {
                    return BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return BoostAutoRestoreTracker.TargetPresence.UNKNOWN;
    }

    public static String parseUidFromPackageList(String pmListOutput, String targetPkg) {
        if (pmListOutput == null || targetPkg == null || targetPkg.trim().isEmpty()) {
            return null;
        }
        String pkg = targetPkg.trim();
        return parsePackageUids(pmListOutput, Collections.singleton(pkg)).get(pkg);
    }

    static boolean shouldEnablePriority(String zenMode) {
        return "0".equals(zenMode);
    }

    public static CommandResult parseRawResult(String raw) {
        if (raw == null || raw.isEmpty()) {
            return new CommandResult(-1, "");
        }
        int newlineIdx = raw.indexOf('\n');
        String firstLine = newlineIdx >= 0 ? raw.substring(0, newlineIdx).trim() : raw.trim();
        String body = newlineIdx >= 0 ? raw.substring(newlineIdx + 1).trim() : "";
        if (firstLine.startsWith("EXIT=")) {
            try {
                int code = Integer.parseInt(firstLine.substring(5).trim());
                return new CommandResult(code, body);
            } catch (NumberFormatException ignored) {
            }
        }
        return new CommandResult(-1, raw.trim());
    }

    private static boolean isValidNumericUid(String uid) {
        return uid != null && NUMERIC_UID_PATTERN.matcher(uid.trim()).matches();
    }

    private static String sanitizePackage(String targetPkg) {
        if (targetPkg == null) {
            return MLBB_PACKAGE;
        }
        String trimmed = targetPkg.trim();
        if (!isValidPackageName(trimmed)) {
            return MLBB_PACKAGE;
        }
        return trimmed;
    }
}
