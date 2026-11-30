package ph.taduwa.app;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class GameBoostCommandsTest {

    @Test
    public void buildApplyProfileCommands_smooth85_usesAndroid15SetAndCustomMode() {
        List<String[]> cmds = GameBoostCommands.buildApplyProfileCommands(
                GameBoostCommands.BoostProfile.SMOOTH_GPU_85,
                GameBoostCommands.MLBB_PACKAGE);

        assertEquals(2, cmds.size());
        assertArrayEquals(
                new String[] { "cmd", "game", "set", "--downscale", "0.85", "com.mobile.legends" },
                cmds.get(0));
        assertArrayEquals(
                new String[] { "cmd", "game", "mode", "custom", "com.mobile.legends" },
                cmds.get(1));
    }

    @Test
    public void buildApplyProfileCommands_maxCooling75_usesDownscale75() {
        List<String[]> cmds = GameBoostCommands.buildApplyProfileCommands(
                GameBoostCommands.BoostProfile.MAX_COOLING_75,
                GameBoostCommands.MLBB_PACKAGE);

        assertEquals(2, cmds.size());
        assertArrayEquals(
                new String[] { "cmd", "game", "set", "--downscale", "0.75", "com.mobile.legends" },
                cmds.get(0));
        assertArrayEquals(
                new String[] { "cmd", "game", "mode", "custom", "com.mobile.legends" },
                cmds.get(1));
    }

    @Test
    public void buildResetAllCommands_clearsOverlayRestoresStandardDisablesDndAndNetwork() {
        List<String[]> cmds = GameBoostCommands.buildResetAllCommands(GameBoostCommands.MLBB_PACKAGE);

        assertEquals(9, cmds.size());
        assertArrayEquals(
                new String[] { "cmd", "game", "set", "--downscale", "disable", "--fps", "0", "com.mobile.legends" },
                cmds.get(0));
        assertArrayEquals(new String[] { "cmd", "game", "mode", "standard", "com.mobile.legends" }, cmds.get(1));
        assertArrayEquals(new String[] { "device_config", "delete", "game_overlay", "com.mobile.legends" }, cmds.get(2));
        assertArrayEquals(new String[] { "cmd", "notification", "set_dnd", "off" }, cmds.get(3));
        assertArrayEquals(new String[] { "settings", "put", "global", "wifi_scan_always_enabled", "1" }, cmds.get(4));
        assertArrayEquals(new String[] { "settings", "put", "global", "ble_scan_always_enabled", "1" }, cmds.get(5));
        assertArrayEquals(new String[] { "cmd", "netpolicy", "set", "restrict-background", "false" }, cmds.get(6));
        assertArrayEquals(new String[] { "settings", "put", "global", "private_dns_mode", "opportunistic" }, cmds.get(7));
        assertArrayEquals(new String[] { "settings", "delete", "global", "private_dns_specifier" }, cmds.get(8));
    }

    @Test
    public void buildNetworkBoostCommands_enableWithUid_includesScansWhitelistAndRestrictBg() {
        List<String[]> onCmds = GameBoostCommands.buildNetworkBoostCommands(true, "10572");
        assertEquals(4, onCmds.size());
        assertArrayEquals(new String[] { "settings", "put", "global", "wifi_scan_always_enabled", "0" }, onCmds.get(0));
        assertArrayEquals(new String[] { "settings", "put", "global", "ble_scan_always_enabled", "0" }, onCmds.get(1));
        assertArrayEquals(new String[] { "cmd", "netpolicy", "add", "restrict-background-whitelist", "10572" }, onCmds.get(2));
        assertArrayEquals(new String[] { "cmd", "netpolicy", "set", "restrict-background", "true" }, onCmds.get(3));

        List<String[]> offCmds = GameBoostCommands.buildNetworkBoostCommands(false, null);
        assertEquals(3, offCmds.size());
        assertArrayEquals(new String[] { "settings", "put", "global", "wifi_scan_always_enabled", "1" }, offCmds.get(0));
        assertArrayEquals(new String[] { "cmd", "netpolicy", "set", "restrict-background", "false" }, offCmds.get(2));
    }

    @Test
    public void buildDnsCommands_mapsPresetsCleanly() {
        List<String[]> cf = GameBoostCommands.buildDnsCommands(GameBoostCommands.DnsPreset.CLOUDFLARE);
        assertEquals(2, cf.size());
        assertArrayEquals(new String[] { "settings", "put", "global", "private_dns_specifier", "one.one.one.one" }, cf.get(0));
        assertArrayEquals(new String[] { "settings", "put", "global", "private_dns_mode", "hostname" }, cf.get(1));

        List<String[]> gg = GameBoostCommands.buildDnsCommands(GameBoostCommands.DnsPreset.GOOGLE);
        assertEquals(2, gg.size());
        assertArrayEquals(new String[] { "settings", "put", "global", "private_dns_specifier", "dns.google" }, gg.get(0));
        assertArrayEquals(new String[] { "settings", "put", "global", "private_dns_mode", "hostname" }, gg.get(1));
    }

    @Test
    public void isSafeToQuietPackage_blocksSelfSystemVendorMlbbAndShizuku() {
        assertFalse(GameBoostCommands.isSafeToQuietPackage("ph.taduwa.app", "ph.taduwa.app"));
        assertFalse(GameBoostCommands.isSafeToQuietPackage("com.mobile.legends", "ph.taduwa.app"));
        assertFalse(GameBoostCommands.isSafeToQuietPackage("moe.shizuku.privileged.api", "ph.taduwa.app"));
        assertFalse(GameBoostCommands.isSafeToQuietPackage("com.vivo.daemonService", "ph.taduwa.app"));
        assertFalse(GameBoostCommands.isSafeToQuietPackage("com.android.systemui", "ph.taduwa.app"));
        assertFalse(GameBoostCommands.isSafeToQuietPackage("com.google.android.gms", "ph.taduwa.app"));
        assertTrue(GameBoostCommands.isSafeToQuietPackage("com.facebook.katana", "ph.taduwa.app"));
    }

    @Test
    public void parseUidAndWifiRadioSummary_handleVivoWifiStatusAndEdgeInputs() {
        String pmOut = "package:com.example.other uid:10300\npackage:com.mobile.legends uid:10572\n";
        assertEquals("10572", GameBoostCommands.parseUidFromPackageList(pmOut, "com.mobile.legends"));
        assertNull(GameBoostCommands.parseUidFromPackageList(pmOut, "com.missing.app"));

        String strong5g = "Wifi is connected to \"Home_5G\"\nRSSI: -52, Link speed: 866Mbps, Tx Link speed: 780Mbps, Frequency: 5180MHz\nsuccessfulTxPackets: 1000\nretriedTxPackets: 20\n";
        String strongSummary = GameBoostCommands.parseWifiRadioSummary(strong5g);
        assertTrue(strongSummary.contains("5 GHz"));
        assertTrue(strongSummary.contains("Tx 780Mbps"));
        assertTrue(strongSummary.contains("TX retries 2%"));
        assertFalse(strongSummary.contains("High wireless interference"));

        String congested24g = "RSSI: -66, Link speed: 72Mbps, Tx Link speed: 26Mbps, Frequency: 2467MHz\nsuccessfulTxPackets: 966117\nretriedTxPackets: 788161\n";
        String weakSummary = GameBoostCommands.parseWifiRadioSummary(congested24g);
        assertTrue(weakSummary.contains("2.4 GHz (2467 MHz)"));
        assertTrue(weakSummary.contains("Tx 26Mbps"));
        assertTrue(weakSummary.contains("TX retries 45%"));
        assertTrue(weakSummary.contains("High wireless interference"));
    }

    @Test
    public void parseRawResult_andTelemetryParsers_handleValidAndMissingInputs() {
        GameBoostCommands.CommandResult ok = GameBoostCommands.parseRawResult("EXIT=0\nSuccess\n");
        assertTrue(ok.isSuccess());
        assertEquals("Success", ok.output);

        GameBoostCommands.CommandResult fail = GameBoostCommands.parseRawResult("EXIT=1\nPermission denied");
        assertFalse(fail.isSuccess());
        assertEquals(1, fail.exitCode);

        assertEquals("34.5 °C", GameBoostCommands.parseBatteryTempSummary("level: 85\ntemperature: 345\n"));
        assertEquals("Unavailable", GameBoostCommands.parseBatteryTempSummary("level: 85\n"));

        String gfx = GameBoostCommands.parseGfxInfoSummary(
                "Total frames rendered: 1800\nJanky frames: 42 (2.33%)\n95th percentile: 14ms\nOther: ignore");
        assertTrue(gfx.contains("Total frames rendered: 1800"));
        assertTrue(gfx.contains("Janky frames: 42 (2.33%)"));
        assertFalse(gfx.contains("Other: ignore"));
    }

    @Test
    public void filterQuietTargets_excludesKeepAliveSelfAndProtectedPackages() {
        Set<String> installed = new HashSet<>(Arrays.asList(
                "com.discord",
                "com.facebook.orca",
                "com.facebook.katana",
                "com.mobile.legends",
                "com.android.systemui",
                "ph.taduwa.app"));
        Set<String> keepAlive = new HashSet<>(Arrays.asList("com.discord", "com.facebook.orca"));

        List<String> targets = GameBoostCommands.filterQuietTargets(
                installed, "ph.taduwa.app", keepAlive);

        assertEquals(Collections.singletonList("com.facebook.katana"), targets);
    }

    @Test
    public void parsePackageUids_andWhitelistedUids_andMultiUidNetworkCommands() {
        String pmOut = "package:com.discord.canary uid:10999\n"
                + "package:com.discord uid:10421\n"
                + "package:com.mobile.legends uid:10572\n";
        Map<String, String> uids = GameBoostCommands.parsePackageUids(
                pmOut, Arrays.asList("com.mobile.legends", "com.discord"));
        assertEquals(2, uids.size());
        assertEquals("10572", uids.get("com.mobile.legends"));
        assertEquals("10421", uids.get("com.discord"));

        Set<String> existingWl = GameBoostCommands.parseWhitelistedUids(
                "Restrict background whitelisted UIDs: 1000 10421\n");
        assertTrue(existingWl.contains("1000"));
        assertTrue(existingWl.contains("10421"));
        assertFalse(existingWl.contains("10572"));
        assertTrue(GameBoostCommands.parseWhitelistedUids("none").isEmpty());

        List<String[]> cmds = GameBoostCommands.buildNetworkBoostCommandsForUids(
                true, Arrays.asList("10572", "10421", "10572", "bad-uid", null));
        assertEquals(5, cmds.size());
        assertArrayEquals(new String[] { "cmd", "netpolicy", "add", "restrict-background-whitelist", "10572" }, cmds.get(2));
        assertArrayEquals(new String[] { "cmd", "netpolicy", "add", "restrict-background-whitelist", "10421" }, cmds.get(3));
        assertArrayEquals(new String[] { "cmd", "netpolicy", "set", "restrict-background", "true" }, cmds.get(4));
    }

    @Test
    public void buildRestoreCommands_restoresBaselineSnapshotAndNullFallsBackToResetAll() {
        assertEquals(
                GameBoostCommands.buildResetAllCommands("com.mobile.legends").size(),
                GameBoostCommands.buildRestoreCommands("com.mobile.legends", null).size());

        GameBoostCommands.BaselineSnapshot snapshot = new GameBoostCommands.BaselineSnapshot(
                "0",
                "1",
                "true",
                "2",
                "hostname",
                "dns.adguard.com",
                Arrays.asList("10572", "10421"),
                true,
                true,
                true);

        List<String[]> restore = GameBoostCommands.buildRestoreCommands("com.mobile.legends", snapshot);
        assertEquals(11, restore.size());
        assertArrayEquals(new String[] { "cmd", "notification", "set_dnd", "none" }, restore.get(3));
        assertArrayEquals(new String[] { "settings", "put", "global", "wifi_scan_always_enabled", "0" }, restore.get(4));
        assertArrayEquals(new String[] { "settings", "put", "global", "ble_scan_always_enabled", "1" }, restore.get(5));
        assertArrayEquals(new String[] { "cmd", "netpolicy", "set", "restrict-background", "true" }, restore.get(6));
        assertArrayEquals(new String[] { "cmd", "netpolicy", "remove", "restrict-background-whitelist", "10572" }, restore.get(7));
        assertArrayEquals(new String[] { "cmd", "netpolicy", "remove", "restrict-background-whitelist", "10421" }, restore.get(8));
        assertArrayEquals(new String[] { "settings", "put", "global", "private_dns_specifier", "dns.adguard.com" }, restore.get(9));
        assertArrayEquals(new String[] { "settings", "put", "global", "private_dns_mode", "hostname" }, restore.get(10));
    }

    @Test
    public void sdkProfiles_useReversibleOverlayAndModeForSelectedGame() {
        String pkg = "com.HoYoverse.test";
        GameBoostCommands.BoostProfile scaled = GameBoostCommands.BoostProfile.SMOOTH_GPU_85;
        assertTrue(GameBoostCommands.buildApplyProfileCommandsForSdk(scaled, pkg, 30).isEmpty());
        for (int sdk : new int[] { 31, 33, 34, 36 }) {
            List<String[]> apply = GameBoostCommands.buildApplyProfileCommandsForSdk(scaled, pkg, sdk);
            assertArrayEquals(new String[] { "device_config", "put", "game_overlay", pkg,
                    "mode=2,downscaleFactor=0.85" }, apply.get(0));
            assertArrayEquals(new String[] { "cmd", "game", "mode", "performance", pkg }, apply.get(1));
        }
        List<String[]> fallback = GameBoostCommands.buildFallbackProfileCommands(
                GameBoostCommands.BoostProfile.PERFORMANCE, pkg, 34);
        assertArrayEquals(new String[] { "cmd", "game", "mode", "performance", pkg }, fallback.get(0));
        assertTrue(GameBoostCommands.buildFallbackProfileCommands(scaled, pkg, 34).isEmpty());
        assertTrue(GameBoostCommands.buildApplyProfileCommandsForSdk(
                GameBoostCommands.BoostProfile.OFF, pkg, 34).isEmpty());
    }

    @Test
    public void filterQuietTargets_preservesActiveTargetAndKeepAlive() {
        Set<String> installed = new HashSet<>(Arrays.asList("com.discord", "com.spotify.music", "com.facebook.katana"));
        assertEquals(Collections.singletonList("com.facebook.katana"), GameBoostCommands.filterQuietTargets(
                installed, "ph.taduwa.app", Collections.singleton("com.spotify.music"), "com.discord"));
    }

    @Test
    public void restore_canRetryAfterPartialFailureAndAlreadyRemovedUid() {
        String pkg = "com.example.game";
        GameBoostCommands.BaselineSnapshot snapshot = new GameBoostCommands.BaselineSnapshot(
                "null", "0", "true", "3", "null", "null", Collections.singleton("10421"), true, true, true);
        List<String[]> restore = GameBoostCommands.buildRestoreCommands(snapshot,
                GameBoostCommands.buildGameModeRestoreCommands(pkg, "battery", "mode=3,downscaleFactor=0.75"));
        assertArrayEquals(new String[] { "device_config", "put", "game_overlay", pkg,
                "mode=3,downscaleFactor=0.75" }, restore.get(0));
        assertArrayEquals(new String[] { "cmd", "game", "mode", "battery", pkg }, restore.get(1));
        assertArrayEquals(new String[] { "cmd", "notification", "set_dnd", "alarms" }, restore.get(2));
        assertArrayEquals(new String[] { "settings", "delete", "global", "wifi_scan_always_enabled" }, restore.get(3));
        assertArrayEquals(new String[] { "settings", "delete", "global", "private_dns_mode" }, restore.get(8));

        Set<String> uids = new HashSet<>(Arrays.asList("10421", "10422"));
        GameBoostCommands.CommandResult first = GameBoostCommands.runRestoreCommands(restore, cmd -> {
            if ("remove".equals(cmd[2])) {
                uids.remove(cmd[4]);
            }
            return new GameBoostCommands.CommandResult("private_dns_mode".equals(cmd[3]) ? 1 : 0, "");
        });
        assertFalse(first.isSuccess());
        GameBoostCommands.CommandResult retry = GameBoostCommands.runRestoreCommands(restore, cmd -> {
            if ("remove".equals(cmd[2])) {
                return new GameBoostCommands.CommandResult(1, "UID not whitelisted");
            }
            return new GameBoostCommands.CommandResult(0, "Restrict background whitelisted UIDs: 10422");
        });
        assertTrue(retry.isSuccess());
        assertEquals(Collections.singleton("10422"), uids);
    }

    @Test
    public void verification_requiresCurrentModeAndReadableWhitelist() {
        GameBoostCommands.BoostVerificationReport noMode = verification(
                "com.example.game current mode: standard, available game modes: [standard,performance]",
                Collections.singleton("10421"));
        assertFalse(noMode.verifiedOk);
        assertTrue(noMode.formattedReport.contains("PARTIALLY VERIFIED"));
        String liveMode = "com.example.game current mode: performance, available game modes: [standard,performance]";
        assertTrue(verification(liveMode, Collections.singleton("10421")).verifiedOk);
        assertFalse(verification(liveMode, null).verifiedOk);
        assertNull(GameBoostCommands.readWhitelistedUids("Error: access denied for user 10421"));
        assertEquals("", GameBoostCommands.parseRestrictBackgroundFlag("Error: expected true or false"));
    }

    private static GameBoostCommands.BoostVerificationReport verification(String mode, Set<String> whitelist) {
        return GameBoostCommands.buildBoostVerificationReport(
                GameBoostCommands.BoostProfile.SMOOTH_GPU_85, 34, true, mode,
                "[Game Mode:2,Scaling:0.85,Use Angle:false,Fps:0]", false, false, "", true,
                "0", "0", "true", whitelist, Collections.singleton("10421"),
                GameBoostCommands.DnsPreset.DEFAULT, "", "", false, 0, 0);
    }

    @Test
    public void renderScaleReadback_distinguishesNumericMatchMismatchAndUnknown() {
        assertTrue(scaleVerification("0.750").verifiedOk);
        assertTrue(scaleVerification("0.750").formattedReport.contains("performance / 0.750"));
        assertFalse(scaleVerification("0.85").verifiedOk);
        assertTrue(scaleVerification("0.85").formattedReport.contains("configuration mismatch"));
        assertFalse(scaleVerification("unsupported").verifiedOk);
        assertTrue(scaleVerification("unsupported").formattedReport.contains("unrecognized readback"));
    }

    private static GameBoostCommands.BoostVerificationReport scaleVerification(String scale) {
        return GameBoostCommands.buildBoostVerificationReport(
                GameBoostCommands.BoostProfile.MAX_COOLING_75, 34, true,
                "com.example.game current mode: performance, available game modes: [standard,performance]",
                "[Game Mode:2,Scaling:" + scale + ",Use Angle:false,Fps:0]", false, false, "", false,
                "", "", "", null, Collections.emptyList(), GameBoostCommands.DnsPreset.DEFAULT,
                "", "", false, 0, 0);
    }

    @Test
    public void parseUidForegroundState_classifiesTopNonTopAndErrors() {
        assertEquals(
                BoostAutoRestoreTracker.TargetPresence.FOREGROUND,
                GameBoostCommands.parseUidForegroundState(new GameBoostCommands.CommandResult(0, "2 (TOP)")));
        assertEquals(
                BoostAutoRestoreTracker.TargetPresence.FOREGROUND,
                GameBoostCommands.parseUidForegroundState(new GameBoostCommands.CommandResult(0, "3 (BTOP) fg")));
        assertEquals(
                BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND,
                GameBoostCommands.parseUidForegroundState(new GameBoostCommands.CommandResult(0, "4 (FGS)")));
        assertEquals(
                BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND,
                GameBoostCommands.parseUidForegroundState(new GameBoostCommands.CommandResult(0, "19 (CACHED_EMPTY)")));
        assertEquals(
                BoostAutoRestoreTracker.TargetPresence.NOT_FOREGROUND,
                GameBoostCommands.parseUidForegroundState(new GameBoostCommands.CommandResult(0, "20 (NONEXISTENT)")));
        assertEquals(
                BoostAutoRestoreTracker.TargetPresence.UNKNOWN,
                GameBoostCommands.parseUidForegroundState(new GameBoostCommands.CommandResult(1, "SecurityException")));
        assertEquals(
                BoostAutoRestoreTracker.TargetPresence.UNKNOWN,
                GameBoostCommands.parseUidForegroundState(new GameBoostCommands.CommandResult(0, "")));
    }

    @Test
    public void executableAllowlistAndPackageValidation_rejectUnsafeInputs() {
        assertTrue(GameBoostCommands.isAllowedExecutable("cmd"));
        assertTrue(GameBoostCommands.isAllowedExecutable("dumpsys"));
        assertTrue(GameBoostCommands.isAllowedExecutable("settings"));
        assertTrue(GameBoostCommands.isAllowedExecutable("device_config"));
        assertTrue(GameBoostCommands.isAllowedExecutable("pm"));
        assertTrue(GameBoostCommands.isAllowedExecutable("am"));
        assertFalse(GameBoostCommands.isAllowedExecutable("sh"));
        assertFalse(GameBoostCommands.isAllowedExecutable("/system/bin/sh"));
        assertFalse(GameBoostCommands.isAllowedExecutable(null));

        assertTrue(GameBoostCommands.isValidPackageName("com.mobile.legends"));
        assertFalse(GameBoostCommands.isValidPackageName("--flag"));
        assertFalse(GameBoostCommands.isValidPackageName("com.mobile.legends; rm -rf /"));
        assertFalse(GameBoostCommands.isValidPackageName("singleword"));

        List<String[]> sanitized = GameBoostCommands.buildApplyProfileCommands(
                GameBoostCommands.BoostProfile.PERFORMANCE, "bad pkg;id");
        assertEquals("com.mobile.legends", sanitized.get(0)[3]);
        assertTrue(GameBoostCommands.buildApplyProfileCommandsForSdk(
                GameBoostCommands.BoostProfile.PERFORMANCE, "bad package", 34).isEmpty());
    }
}
