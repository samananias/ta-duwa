package ph.taduwa.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure command builder, safety allowlist/denylist, and output parser for Shizuku Game Boost.
 * Contains no Android framework calls so all policies can be unit tested directly on the JVM.
 */
public final class GameBoostCommands {

    public static final String MLBB_PACKAGE = "com.mobile.legends";
    public static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";

    public static final List<String> CURATED_BG_PACKAGES = Collections.unmodifiableList(Arrays.asList(
            "com.facebook.katana",
            "com.facebook.orca",
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.instagram.android",
            "com.google.android.youtube",
            "com.android.chrome",
            "com.shopee.ph",
            "com.lazada.android",
            "com.twitter.android",
            "com.discord",
            "org.telegram.messenger",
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

    private static final Pattern UID_PATTERN = Pattern.compile("uid:(\\d+)");
    private static final Pattern RSSI_PATTERN = Pattern.compile("RSSI:\\s*(-?\\d+)");
    private static final Pattern LINK_SPEED_PATTERN = Pattern.compile("Link speed:\\s*(\\d+\\s*Mbps)");
    private static final Pattern TX_LINK_PATTERN = Pattern.compile("Tx Link speed:\\s*(\\d+\\s*Mbps)");
    private static final Pattern FREQ_PATTERN = Pattern.compile("Frequency:\\s*(\\d+)\\s*MHz");
    private static final Pattern TX_OK_PATTERN = Pattern.compile("successfulTxPackets:\\s*(\\d+)");
    private static final Pattern TX_RETRY_PATTERN = Pattern.compile("retriedTxPackets:\\s*(\\d+)");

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

    public enum DnsPreset {
        DEFAULT,
        CLOUDFLARE,
        GOOGLE;

        public static DnsPreset fromPrefString(String value) {
            if (value == null) {
                return DEFAULT;
            }
            for (DnsPreset preset : values()) {
                if (preset.name().equals(value)) {
                    return preset;
                }
            }
            return DEFAULT;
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

    public static List<String[]> buildApplyProfileCommands(BoostProfile profile, String targetPkg) {
        String pkg = sanitizePackage(targetPkg);
        BoostProfile resolved = profile != null ? profile : BoostProfile.OFF;
        List<String[]> cmds = new ArrayList<>();
        switch (resolved) {
            case OFF:
                cmds.add(new String[] { "cmd", "game", "set", "--downscale", "disable", "--fps", "0", pkg });
                cmds.add(new String[] { "cmd", "game", "mode", "standard", pkg });
                cmds.add(new String[] { "device_config", "delete", "game_overlay", pkg });
                break;
            case PERFORMANCE:
                cmds.add(new String[] { "device_config", "put", "game_overlay", pkg, "mode=2,downscaleFactor=1.0" });
                cmds.add(new String[] { "cmd", "game", "mode", "performance", pkg });
                break;
            case SMOOTH_GPU_85:
                cmds.add(new String[] { "cmd", "game", "set", "--downscale", "0.85", pkg });
                cmds.add(new String[] { "cmd", "game", "mode", "custom", pkg });
                break;
            case MAX_COOLING_75:
                cmds.add(new String[] { "cmd", "game", "set", "--downscale", "0.75", pkg });
                cmds.add(new String[] { "cmd", "game", "mode", "custom", pkg });
                break;
        }
        return cmds;
    }

    public static List<String[]> buildResetAllCommands(String targetPkg) {
        String pkg = sanitizePackage(targetPkg);
        List<String[]> cmds = new ArrayList<>();
        cmds.add(new String[] { "cmd", "game", "set", "--downscale", "disable", "--fps", "0", pkg });
        cmds.add(new String[] { "cmd", "game", "mode", "standard", pkg });
        cmds.add(new String[] { "device_config", "delete", "game_overlay", pkg });
        cmds.add(new String[] { "cmd", "notification", "set_dnd", "off" });
        cmds.addAll(buildNetworkBoostCommands(false, null));
        cmds.addAll(buildDnsCommands(DnsPreset.DEFAULT));
        return cmds;
    }

    public static List<String[]> buildNetworkBoostCommands(boolean enable) {
        return buildNetworkBoostCommands(enable, null);
    }

    public static List<String[]> buildNetworkBoostCommands(boolean enable, String mlbbUid) {
        List<String[]> cmds = new ArrayList<>();
        if (enable) {
            cmds.add(new String[] { "settings", "put", "global", "wifi_scan_always_enabled", "0" });
            cmds.add(new String[] { "settings", "put", "global", "ble_scan_always_enabled", "0" });
            if (mlbbUid != null && !mlbbUid.trim().isEmpty()) {
                cmds.add(new String[] { "cmd", "netpolicy", "add", "restrict-background-whitelist", mlbbUid.trim() });
            }
            cmds.add(new String[] { "cmd", "netpolicy", "set", "restrict-background", "true" });
        } else {
            cmds.add(new String[] { "settings", "put", "global", "wifi_scan_always_enabled", "1" });
            cmds.add(new String[] { "settings", "put", "global", "ble_scan_always_enabled", "1" });
            cmds.add(new String[] { "cmd", "netpolicy", "set", "restrict-background", "false" });
        }
        return cmds;
    }

    public static List<String[]> buildDnsCommands(DnsPreset preset) {
        DnsPreset resolved = preset != null ? preset : DnsPreset.DEFAULT;
        List<String[]> cmds = new ArrayList<>();
        switch (resolved) {
            case CLOUDFLARE:
                cmds.add(new String[] { "settings", "put", "global", "private_dns_specifier", "one.one.one.one" });
                cmds.add(new String[] { "settings", "put", "global", "private_dns_mode", "hostname" });
                break;
            case GOOGLE:
                cmds.add(new String[] { "settings", "put", "global", "private_dns_specifier", "dns.google" });
                cmds.add(new String[] { "settings", "put", "global", "private_dns_mode", "hostname" });
                break;
            case DEFAULT:
            default:
                cmds.add(new String[] { "settings", "put", "global", "private_dns_mode", "opportunistic" });
                cmds.add(new String[] { "settings", "delete", "global", "private_dns_specifier" });
                break;
        }
        return cmds;
    }

    public static String[] buildDndCommand(boolean enablePriority) {
        return new String[] { "cmd", "notification", "set_dnd", enablePriority ? "priority" : "off" };
    }

    public static String[] buildCompileSpeedCommand(String targetPkg) {
        return new String[] { "cmd", "package", "compile", "-m", "speed", sanitizePackage(targetPkg) };
    }

    public static String[] buildForceStopCommand(String pkg) {
        return new String[] { "am", "force-stop", pkg };
    }

    public static boolean isSafeToQuietPackage(String pkg, String selfPkg) {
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

    public static String parseUidFromPackageList(String pmListOutput, String targetPkg) {
        if (pmListOutput == null || targetPkg == null || targetPkg.trim().isEmpty()) {
            return null;
        }
        String expectedPrefix = "package:" + targetPkg.trim();
        String[] lines = pmListOutput.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith(expectedPrefix)) {
                Matcher matcher = UID_PATTERN.matcher(trimmed);
                if (matcher.find()) {
                    return matcher.group(1);
                }
            }
        }
        return null;
    }

    public static String parseWifiRadioSummary(String cmdWifiStatusOutput) {
        if (cmdWifiStatusOutput == null || cmdWifiStatusOutput.trim().isEmpty()) {
            return "Wi-Fi radio details unavailable.";
        }
        if (cmdWifiStatusOutput.contains("Wifi is not connected")
                || cmdWifiStatusOutput.contains("not connected to any network")) {
            return "Wi-Fi disconnected (using mobile data or offline).";
        }
        Matcher freqMatcher = FREQ_PATTERN.matcher(cmdWifiStatusOutput);
        Matcher rssiMatcher = RSSI_PATTERN.matcher(cmdWifiStatusOutput);
        Matcher linkMatcher = LINK_SPEED_PATTERN.matcher(cmdWifiStatusOutput);
        Matcher txLinkMatcher = TX_LINK_PATTERN.matcher(cmdWifiStatusOutput);
        Matcher txOkMatcher = TX_OK_PATTERN.matcher(cmdWifiStatusOutput);
        Matcher txRetryMatcher = TX_RETRY_PATTERN.matcher(cmdWifiStatusOutput);

        Integer freqMhz = freqMatcher.find() ? safeParseInt(freqMatcher.group(1)) : null;
        Integer rssi = rssiMatcher.find() ? safeParseInt(rssiMatcher.group(1)) : null;
        String linkSpeed = linkMatcher.find() ? linkMatcher.group(1) : null;
        String txLinkSpeed = txLinkMatcher.find() ? txLinkMatcher.group(1) : null;
        Long txOk = txOkMatcher.find() ? safeParseLong(txOkMatcher.group(1)) : null;
        Long txRetried = txRetryMatcher.find() ? safeParseLong(txRetryMatcher.group(1)) : null;

        if (freqMhz == null && rssi == null && linkSpeed == null && txLinkSpeed == null) {
            return "Wi-Fi details unavailable.";
        }

        StringBuilder sb = new StringBuilder("Wi-Fi: ");
        boolean first = true;
        if (freqMhz != null) {
            String band = freqMhz >= 5925 ? "6 GHz" : (freqMhz >= 4900 ? "5 GHz" : "2.4 GHz");
            sb.append(band).append(" (").append(freqMhz).append(" MHz)");
            first = false;
        }
        if (txLinkSpeed != null) {
            if (!first) sb.append(", ");
            sb.append("Tx ").append(txLinkSpeed);
            first = false;
        } else if (linkSpeed != null) {
            if (!first) sb.append(", ");
            sb.append(linkSpeed);
            first = false;
        }
        if (rssi != null) {
            if (!first) sb.append(", ");
            sb.append("RSSI ").append(rssi).append(" dBm");
            first = false;
        }

        long retryPct = -1;
        if (txOk != null && txRetried != null && (txOk + txRetried) > 0) {
            retryPct = Math.round((txRetried * 100.0) / (txOk + txRetried));
            if (!first) sb.append(", ");
            sb.append("TX retries ").append(retryPct).append('%');
        }

        if (retryPct >= 25) {
            sb.append(" — High wireless interference/retries; switch to 5 GHz Wi-Fi or reduce router distance/obstacles.");
        } else if (freqMhz != null && freqMhz < 4900) {
            sb.append(" — 2.4 GHz is prone to channel interference; use 5 GHz Wi-Fi if your router supports it.");
        } else if (rssi != null && rssi <= -72) {
            sb.append(" — Weak signal; move closer to your router for steady ping.");
        }
        return sb.toString();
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

    public static String parseBatteryTempSummary(String dumpsysBatteryOutput) {
        if (dumpsysBatteryOutput == null || dumpsysBatteryOutput.isEmpty()) {
            return "Unavailable";
        }
        String[] lines = dumpsysBatteryOutput.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("temperature:")) {
                String value = trimmed.substring("temperature:".length()).trim();
                try {
                    int tenths = Integer.parseInt(value);
                    return String.format(Locale.US, "%.1f °C", tenths / 10.0);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return "Unavailable";
    }

    public static String parseGfxInfoSummary(String dumpsysGfxOutput) {
        if (dumpsysGfxOutput == null || dumpsysGfxOutput.trim().isEmpty()) {
            return "No frame data yet (open MLBB briefly first).";
        }
        StringBuilder sb = new StringBuilder();
        String[] lines = dumpsysGfxOutput.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("Total frames rendered:")
                    || trimmed.startsWith("Janky frames:")
                    || trimmed.startsWith("90th percentile:")
                    || trimmed.startsWith("95th percentile:")
                    || trimmed.startsWith("99th percentile:")) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(trimmed);
            }
        }
        if (sb.length() == 0) {
            return "No frame data yet (open MLBB briefly first).";
        }
        return sb.toString();
    }

    private static Integer safeParseInt(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long safeParseLong(String digits) {
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String sanitizePackage(String targetPkg) {
        if (targetPkg == null || targetPkg.trim().isEmpty()) {
            return MLBB_PACKAGE;
        }
        return targetPkg.trim();
    }
}
