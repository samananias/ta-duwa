package ph.taduwa.app;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Pure JVM-testable per-game preset model combining Play Hub recording settings and
 * Shizuku Game Boost settings for any installed game added to TaDuwa.
 */
public final class GamePreset {

    public static final Set<String> KNOWN_GAME_PACKAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "com.mobile.legends",
            "com.levelinfinite.sgameGlobal",
            "com.garena.game.codm",
            "com.activision.callofduty.shooter",
            "com.tencent.ig",
            "com.pubg.imobile",
            "com.dts.freefireth",
            "com.dts.freefiremax",
            "com.miHoYo.GenshinImpact",
            "com.HoYoverse.hkrpgoversea",
            "com.riotgames.league.wildrift",
            "com.supercell.brawlstars",
            "com.supercell.clashofclans",
            "com.supercell.clashroyale",
            "com.roblox.client",
            "com.mojang.minecraftpe",
            "com.proximabeta.mf.uamo",
            "com.farlightgames.farlight84.gp",
            "com.netease.newspike",
            "com.ea.gp.fifamobile"
    )));

    public final String packageName;
    public final String displayName;
    public final GameBoostCommands.BoostProfile boostProfile;
    public final boolean quietBg;
    public final Set<String> closePackages;
    public final boolean autoDnd;
    public final boolean autoApplyOnLaunch;
    public final SmartRecordingProfileSelector.Mode recordingMode;
    public final boolean preferLandscape;
    public final SmartRecordingProfileSelector.AudioMode audioMode;

    public GamePreset(
            String packageName,
            String displayName,
            GameBoostCommands.BoostProfile boostProfile,
            boolean quietBg,
            boolean autoDnd,
            boolean autoApplyOnLaunch,
            SmartRecordingProfileSelector.Mode recordingMode,
            boolean preferLandscape,
            SmartRecordingProfileSelector.AudioMode audioMode) {
        this(packageName, displayName, boostProfile, quietBg, autoDnd, autoApplyOnLaunch,
                recordingMode, preferLandscape, audioMode, Collections.emptySet());
    }

    private GamePreset(String packageName, String displayName, GameBoostCommands.BoostProfile boostProfile,
            boolean quietBg, boolean autoDnd, boolean autoApplyOnLaunch,
            SmartRecordingProfileSelector.Mode recordingMode, boolean preferLandscape,
            SmartRecordingProfileSelector.AudioMode audioMode, Set<String> choices) {
        Set<String> approved = new java.util.TreeSet<>();
        for (String pkg : choices) {
            if (GameBoostCommands.isClosingCandidate(pkg, packageName)) approved.add(pkg);
        }
        closePackages = Collections.unmodifiableSet(approved);
        this.packageName = packageName;
        this.displayName = (displayName != null && !displayName.trim().isEmpty())
                ? displayName.trim()
                : packageName;
        this.boostProfile = boostProfile != null ? boostProfile : GameBoostCommands.BoostProfile.OFF;
        this.quietBg = quietBg && !closePackages.isEmpty();
        this.autoDnd = autoDnd;
        this.autoApplyOnLaunch = autoApplyOnLaunch;
        this.recordingMode = recordingMode != null
                ? recordingMode
                : SmartRecordingProfileSelector.Mode.BALANCED_30;
        this.preferLandscape = preferLandscape;
        this.audioMode = audioMode != null
                ? audioMode
                : SmartRecordingProfileSelector.AudioMode.GAME_AUDIO;
    }

    public static boolean isKnownGamePackage(String pkg) {
        if (pkg == null) {
            return false;
        }
        return KNOWN_GAME_PACKAGES.contains(pkg.trim());
    }

    public static GamePreset createDefault(String packageName, String displayName) {
        String cleanPkg = GameBoostCommands.isValidPackageName(packageName)
                ? packageName.trim()
                : GameBoostCommands.MLBB_PACKAGE;
        return new GamePreset(
                cleanPkg,
                displayName,
                GameBoostCommands.BoostProfile.OFF,
                false,
                true,
                false,
                SmartRecordingProfileSelector.Mode.BALANCED_30,
                true,
                SmartRecordingProfileSelector.AudioMode.GAME_AUDIO);
    }

    public GamePreset withDisplayName(String newDisplayName) {
        return new GamePreset(
                packageName,
                newDisplayName,
                boostProfile,
                quietBg,
                autoDnd,
                autoApplyOnLaunch,
                recordingMode,
                preferLandscape,
                audioMode, closePackages);
    }

    GamePreset withBoostProfile(GameBoostCommands.BoostProfile profile) {
        return withBoostSettings(profile, quietBg, autoDnd, autoApplyOnLaunch);
    }

    boolean shouldAutoApplyBoostOnLaunch() {
        return autoApplyOnLaunch && boostProfile != GameBoostCommands.BoostProfile.OFF;
    }

    public GamePreset withBoostSettings(
            GameBoostCommands.BoostProfile newProfile,
            boolean newQuietBg,
            boolean newAutoDnd,
            boolean newAutoApplyOnLaunch) {
        return new GamePreset(
                packageName,
                displayName,
                newProfile,
                newQuietBg,
                newAutoDnd,
                newAutoApplyOnLaunch,
                recordingMode,
                preferLandscape,
                audioMode, closePackages);
    }

    public GamePreset withRecordingSettings(
            SmartRecordingProfileSelector.Mode newRecordingMode,
            boolean newPreferLandscape,
            SmartRecordingProfileSelector.AudioMode newAudioMode) {
        return new GamePreset(
                packageName,
                displayName,
                boostProfile,
                quietBg,
                autoDnd,
                autoApplyOnLaunch,
                newRecordingMode,
                newPreferLandscape,
                newAudioMode, closePackages);
    }

    public GamePreset withClosePackages(Set<String> packages) {
        return new GamePreset(packageName, displayName, boostProfile, quietBg, autoDnd,
                autoApplyOnLaunch, recordingMode, preferLandscape, audioMode, packages);
    }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        sb.append("pkg=").append(escapeValue(packageName)).append('\n');
        sb.append("name=").append(escapeValue(displayName)).append('\n');
        sb.append("profile=").append(boostProfile.name()).append('\n');
        sb.append("close=").append(String.join(",", closePackages)).append('\n');
        sb.append("quiet=").append(quietBg).append('\n');
        sb.append("dnd=").append(autoDnd).append('\n');
        sb.append("autoLaunch=").append(autoApplyOnLaunch).append('\n');
        sb.append("recMode=").append(recordingMode.name()).append('\n');
        sb.append("landscape=").append(preferLandscape).append('\n');
        sb.append("audio=").append(audioMode.name());
        return sb.toString();
    }

    public static GamePreset deserialize(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        Map<String, String> map = new HashMap<>();
        String[] lines = raw.split("\\r?\\n");
        for (String line : lines) {
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            String val = unescapeValue(line.substring(eq + 1));
            map.put(key, val);
        }
        String pkg = map.get("pkg");
        if (!GameBoostCommands.isValidPackageName(pkg)) {
            return null;
        }
        String cleanPkg = pkg.trim();
        String name = map.get("name");
        GameBoostCommands.BoostProfile profile =
                GameBoostCommands.BoostProfile.fromPrefString(map.get("profile"));
        boolean quiet = parseBoolean(map.get("quiet"), false);
        boolean dnd = parseBoolean(map.get("dnd"), true);
        boolean autoLaunch = parseBoolean(map.get("autoLaunch"), false);
        SmartRecordingProfileSelector.Mode recMode =
                parseRecordingMode(map.get("recMode"));
        boolean landscape = parseBoolean(map.get("landscape"), true);
        SmartRecordingProfileSelector.AudioMode audio =
                parseAudioMode(map.get("audio"));

        return new GamePreset(
                cleanPkg,
                name,
                profile,
                quiet,
                dnd,
                autoLaunch,
                recMode,
                landscape,
                audio, new HashSet<>(Arrays.asList(map.getOrDefault("close", "").split(","))));
    }

    private static boolean parseBoolean(String value, boolean defaultVal) {
        if (value == null || value.trim().isEmpty()) {
            return defaultVal;
        }
        if ("true".equalsIgnoreCase(value.trim())) {
            return true;
        }
        if ("false".equalsIgnoreCase(value.trim())) {
            return false;
        }
        return defaultVal;
    }

    private static SmartRecordingProfileSelector.Mode parseRecordingMode(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return SmartRecordingProfileSelector.Mode.BALANCED_30;
        }
        try {
            return SmartRecordingProfileSelector.Mode.valueOf(raw.trim());
        } catch (IllegalArgumentException ex) {
            return SmartRecordingProfileSelector.Mode.BALANCED_30;
        }
    }

    private static SmartRecordingProfileSelector.AudioMode parseAudioMode(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return SmartRecordingProfileSelector.AudioMode.GAME_AUDIO;
        }
        try {
            return SmartRecordingProfileSelector.AudioMode.valueOf(raw.trim());
        } catch (IllegalArgumentException ex) {
            return SmartRecordingProfileSelector.AudioMode.GAME_AUDIO;
        }
    }

    private static String escapeValue(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\r", "").replace("\n", "\\n");
    }

    private static String unescapeValue(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                char next = value.charAt(i + 1);
                if (next == 'n') {
                    out.append('\n');
                    i++;
                    continue;
                }
                if (next == '\\') {
                    out.append('\\');
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }
}
