package ph.taduwa.app;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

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
}
