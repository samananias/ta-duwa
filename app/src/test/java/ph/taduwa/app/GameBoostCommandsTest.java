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
    public void legacyMissingModeUsesVersionAwareRollback() {
        String game = GameBoostCommands.MLBB_PACKAGE;
        assertTrue(GameBoostCommands.buildLegacyGameModeRestoreCommands(game, 30).isEmpty());
        assertEquals(2, GameBoostCommands.buildLegacyGameModeRestoreCommands(game, 31).size());
        List<String[]> commands = GameBoostCommands.buildLegacyGameModeRestoreCommands(game, 34);
        assertEquals(3, commands.size());
        assertArrayEquals(new String[]{"cmd","game","mode","standard",game}, commands.get(1));
        assertArrayEquals(new String[]{"device_config","delete","game_overlay",game}, commands.get(2));
    }

    @Test
    public void newSessionRestoreOnlyTouchesDnd() {
        GameBoostCommands.BaselineSnapshot snapshot = new GameBoostCommands.BaselineSnapshot("0", true);
        List<String[]> commands = GameBoostCommands.buildRestoreCommands(snapshot, Collections.emptyList());
        assertEquals(1, commands.size());
        assertArrayEquals(GameBoostCommands.buildDndCommand(false), commands.get(0));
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
    public void parseUidFindsInstalledGame() {
        String pmOut = "package:com.example.other uid:10300\npackage:com.mobile.legends uid:10572\n";
        assertEquals("10572", GameBoostCommands.parseUidFromPackageList(pmOut, "com.mobile.legends"));
        assertNull(GameBoostCommands.parseUidFromPackageList(pmOut, "com.missing.app"));

    }

    @Test
    public void parseRawResultHandlesSuccessAndFailure() {
        GameBoostCommands.CommandResult ok = GameBoostCommands.parseRawResult("EXIT=0\nSuccess\n");
        assertTrue(ok.isSuccess());
        assertEquals("Success", ok.output);

        GameBoostCommands.CommandResult fail = GameBoostCommands.parseRawResult("EXIT=1\nPermission denied");
        assertFalse(fail.isSuccess());
        assertEquals(1, fail.exitCode);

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
                installed, "ph.taduwa.app", keepAlive, "com.example.game", installed);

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

    }

    @Test
    public void buildRestoreCommands_restoresLegacyBaselineSnapshot() {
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

        List<String[]> restore = GameBoostCommands.buildRestoreCommands(snapshot,
                GameBoostCommands.buildLegacyGameModeRestoreCommands("com.mobile.legends", 34));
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
                installed, "ph.taduwa.app", Collections.singleton("com.spotify.music"), "com.discord", installed));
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
            if ("list-modes".equals(cmd[2])) return new GameBoostCommands.CommandResult(0, "current mode: battery");
            if ("game_overlay".equals(cmd[2])) return new GameBoostCommands.CommandResult(0, "mode=3,downscaleFactor=0.75");
            if ("zen_mode".equals(cmd[3])) return new GameBoostCommands.CommandResult(0, "3");
            return new GameBoostCommands.CommandResult(0, "Restrict background whitelisted UIDs: 10422");
        });
        assertTrue(retry.isSuccess());
        assertEquals(Collections.singleton("10422"), uids);
    }

    @Test
    public void verification_requiresCurrentMode() {
        GameBoostCommands.BoostVerificationReport noMode = verification(
                "com.example.game current mode: standard, available game modes: [standard,performance]");
        assertFalse(noMode.verifiedOk);
        assertTrue(noMode.formattedReport.contains("PARTIALLY VERIFIED"));
        String liveMode = "com.example.game current mode: performance, available game modes: [standard,performance]";
        assertTrue(verification(liveMode).verifiedOk);
    }

    private static GameBoostCommands.BoostVerificationReport verification(String mode) {
        return GameBoostCommands.buildBoostVerificationReport(
                GameBoostCommands.BoostProfile.SMOOTH_GPU_85, 34, true, mode,
                "[Game Mode:2,Scaling:0.85,Use Angle:false,Fps:0]", false, false, "",
                false, null, 0);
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
                null, 0);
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

        assertTrue(GameBoostCommands.buildApplyProfileCommandsForSdk(
                GameBoostCommands.BoostProfile.PERFORMANCE, "bad package", 34).isEmpty());
    }

    @Test public void explicitSelectionExcludesCallsAndKeepAlive() {
        Set<String> all = new HashSet<>(GameBoostCommands.CURATED_BG_PACKAGES);
        Set<String> allowed = new HashSet<>(Arrays.asList("com.shopee.ph", "com.discord",
                "com.facebook.orca", "org.telegram.messenger", "com.spotify.music"));
        assertEquals(Collections.singletonList("com.shopee.ph"), GameBoostCommands.filterQuietTargets(
                all, "ph.taduwa.app", Collections.singleton("com.spotify.music"), "com.example.game", allowed));
        assertTrue(GameBoostCommands.filterQuietTargets(all, "ph.taduwa.app", allowed,
                "com.example.game", allowed).isEmpty());
        assertTrue(GameBoostCommands.filterQuietTargets(all, "ph.taduwa.app", Collections.emptySet(),
                "com.example.game", Collections.emptySet()).isEmpty());
        assertArrayEquals(new String[]{"am","force-stop","--user","current","com.shopee.ph"},
                GameBoostCommands.buildForceStopCommand("com.shopee.ph"));
    }

    @Test public void exactPackageWins() {
        String rows = "package:com.mobile.legends.extra uid:10123\npackage:com.mobile.legends uid:10456";
        assertEquals("10456", GameBoostCommands.parseUidFromPackageList(rows, "com.mobile.legends"));
        assertNull(GameBoostCommands.parseUidFromPackageList(rows, "com.mobile"));
        assertNull(GameBoostCommands.parseUidFromPackageList("package:com.example.game uid:12x","com.example.game"));
    }

    @Test public void successfulExitWithMismatchedReadbackKeepsBaseline() {
        List<String[]> commands = GameBoostCommands.buildGameModeRestoreCommands("com.example.game","battery","null");
        assertFalse(GameBoostCommands.runRestoreCommands(commands, command ->
                new GameBoostCommands.CommandResult(0, "current mode: performance")).isSuccess());
    }

    @Test public void strictDndIsPreserved() {
        assertTrue(GameBoostCommands.shouldEnablePriority("0"));
        for (String zen : Arrays.asList("1","2","3","")) {
            assertFalse(GameBoostCommands.shouldEnablePriority(zen));
        }
    }

    @Test public void newerDndChoiceIsPreservedAndUnavailableDndStaysPending() {
        List<String[]> restore = GameBoostCommands.buildRestoreCommands(
                new GameBoostCommands.BaselineSnapshot("0", true), Collections.emptyList());
        for (String zen : new String[] { "0", "2", "3", "unreadable" }) {
            GameBoostCommands.CommandResult result = GameBoostCommands.runRestoreCommands(restore, cmd -> {
                assertArrayEquals(new String[] { "settings", "get", "global", "zen_mode" }, cmd);
                return new GameBoostCommands.CommandResult(0, zen);
            });
            assertEquals(!"unreadable".equals(zen), result.isSuccess());
        }
    }

    @Test public void failedDndReadbackKeepsRestorePending() {
        List<String[]> restore = GameBoostCommands.buildRestoreCommands(
                new GameBoostCommands.BaselineSnapshot("0", true), Collections.emptyList());
        assertFalse(GameBoostCommands.runRestoreCommands(restore,
                cmd -> new GameBoostCommands.CommandResult(0, "1")).isSuccess());
    }
}
