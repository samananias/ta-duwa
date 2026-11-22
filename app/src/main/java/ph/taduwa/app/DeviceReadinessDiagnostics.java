package ph.taduwa.app;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import android.view.WindowMetrics;

import java.util.Locale;

/**
 * One-shot device readiness snapshot and safe system/game intent helpers.
 * Never polls CPU/RAM continuously in the background.
 */
public final class DeviceReadinessDiagnostics {

    public static final String MLBB_PACKAGE = "com.mobile.legends";

    private DeviceReadinessDiagnostics() {
    }

    public static final class ReadinessReport {
        public final SmartRecordingProfileSelector.DeviceSnapshot snapshot;
        public final String ramSummary;
        public final String thermalSummary;
        public final String batterySaverSummary;
        public final String displaySummary;
        public final String networkSummary;
        public final boolean mlbbInstalled;

        public ReadinessReport(
                SmartRecordingProfileSelector.DeviceSnapshot snapshot,
                String ramSummary,
                String thermalSummary,
                String batterySaverSummary,
                String displaySummary,
                String networkSummary,
                boolean mlbbInstalled) {
            this.snapshot = snapshot;
            this.ramSummary = ramSummary;
            this.thermalSummary = thermalSummary;
            this.batterySaverSummary = batterySaverSummary;
            this.displaySummary = displaySummary;
            this.networkSummary = networkSummary;
            this.mlbbInstalled = mlbbInstalled;
        }
    }

    public static ReadinessReport collect(Context context) {
        return collect(context, true);
    }

    public static ReadinessReport collect(Context context, boolean preferLandscape) {
        Context appContext = context.getApplicationContext();

        ActivityManager am = (ActivityManager) appContext.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memInfo = new ActivityManager.MemoryInfo();
        if (am != null) {
            am.getMemoryInfo(memInfo);
        }

        PowerManager pm = (PowerManager) appContext.getSystemService(Context.POWER_SERVICE);
        boolean batterySaver = pm != null && pm.isPowerSaveMode();
        int thermalStatus = pm != null ? pm.getCurrentThermalStatus() : PowerManager.THERMAL_STATUS_NONE;
        float headroom = Float.NaN;
        if (pm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                headroom = pm.getThermalHeadroom(10);
            } catch (RuntimeException ignored) {
                headroom = Float.NaN;
            }
        }

        int[] displaySize = readDisplaySize(appContext);
        float refreshRateHz = readRefreshRate(appContext);
        String networkText = readNetworkTransport(appContext);
        boolean mlbbInstalled = appContext.getPackageManager().getLaunchIntentForPackage(MLBB_PACKAGE) != null;

        SmartRecordingProfileSelector.DeviceSnapshot snapshot =
                new SmartRecordingProfileSelector.DeviceSnapshot(
                        displaySize[0],
                        displaySize[1],
                        refreshRateHz,
                        memInfo.totalMem,
                        memInfo.availMem,
                        memInfo.lowMemory,
                        batterySaver,
                        thermalStatus,
                        headroom,
                        preferLandscape);

        double availGib = memInfo.availMem / (double) SmartRecordingProfileSelector.GIB;
        double totalGib = memInfo.totalMem / (double) SmartRecordingProfileSelector.GIB;
        String ramText = String.format(
                Locale.US,
                "RAM: %.2f GiB free / %.1f GiB total%s",
                availGib,
                totalGib,
                memInfo.lowMemory ? " (LOW MEMORY)" : "");

        String thermalText = formatThermalSummary(thermalStatus, headroom);
        String batteryText = "Battery Saver: " + (batterySaver ? "ON (forces Lightweight)" : "OFF");
        String displayText = String.format(
                Locale.US,
                "Display: %dx%d @ %.0f Hz",
                displaySize[0],
                displaySize[1],
                refreshRateHz);

        return new ReadinessReport(
                snapshot,
                ramText,
                thermalText,
                batteryText,
                displayText,
                "Network: " + networkText,
                mlbbInstalled);
    }

    public static void openInternetSettings(Context context) {
        Intent panelIntent = new Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY);
        if (panelIntent.resolveActivity(context.getPackageManager()) != null) {
            context.startActivity(panelIntent);
            return;
        }
        Intent fallback = new Intent(Settings.ACTION_WIRELESS_SETTINGS);
        if (fallback.resolveActivity(context.getPackageManager()) != null) {
            context.startActivity(fallback);
        }
    }

    public static void openDndSettings(Context context) {
        Intent zenIntent = new Intent("android.settings.ZEN_MODE_PRIORITY_SETTINGS");
        if (zenIntent.resolveActivity(context.getPackageManager()) != null) {
            context.startActivity(zenIntent);
            return;
        }
        Intent policyIntent = new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
        if (policyIntent.resolveActivity(context.getPackageManager()) != null) {
            context.startActivity(policyIntent);
            return;
        }
        Intent soundIntent = new Intent(Settings.ACTION_SOUND_SETTINGS);
        if (soundIntent.resolveActivity(context.getPackageManager()) != null) {
            context.startActivity(soundIntent);
        }
    }

    public static boolean launchMlbb(Context context) {
        Intent launchIntent = context.getPackageManager().getLaunchIntentForPackage(MLBB_PACKAGE);
        if (launchIntent == null) {
            return false;
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(launchIntent);
        return true;
    }

    private static int[] readDisplaySize(Context context) {
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (wm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowMetrics metrics = wm.getMaximumWindowMetrics();
                return new int[] {
                        metrics.getBounds().width(),
                        metrics.getBounds().height()
                };
            }
            int[] legacySize = readDisplaySizeLegacy(wm);
            if (legacySize != null) {
                return legacySize;
            }
        }
        return new int[] { 1080, 2400 };
    }

    @SuppressWarnings("deprecation")
    private static int[] readDisplaySizeLegacy(WindowManager wm) {
        DisplayMetrics dm = new DisplayMetrics();
        Display defaultDisplay = wm.getDefaultDisplay();
        if (defaultDisplay != null) {
            defaultDisplay.getRealMetrics(dm);
            if (dm.widthPixels > 0 && dm.heightPixels > 0) {
                return new int[] { dm.widthPixels, dm.heightPixels };
            }
        }
        return null;
    }

    private static float readRefreshRate(Context context) {
        DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        if (dm != null) {
            Display defaultDisplay = dm.getDisplay(Display.DEFAULT_DISPLAY);
            if (defaultDisplay != null && defaultDisplay.getRefreshRate() > 0f) {
                return defaultDisplay.getRefreshRate();
            }
        }
        return 60.0f;
    }

    private static String readNetworkTransport(Context context) {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return "Unavailable";
        }
        Network active = cm.getActiveNetwork();
        if (active == null) {
            return "Offline";
        }
        NetworkCapabilities caps = cm.getNetworkCapabilities(active);
        if (caps == null) {
            return "Connected (unknown type)";
        }
        boolean validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        String suffix = validated ? "" : " (no internet validation)";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            return "Wi-Fi" + suffix;
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            return "Mobile data" + suffix;
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            return "Ethernet" + suffix;
        }
        return "Connected" + suffix;
    }

    private static String formatThermalSummary(int status, float headroom) {
        String label;
        switch (status) {
            case PowerManager.THERMAL_STATUS_NONE:
                label = "Cool";
                break;
            case PowerManager.THERMAL_STATUS_LIGHT:
                label = "Warm (Light)";
                break;
            case PowerManager.THERMAL_STATUS_MODERATE:
                label = "Moderate heat";
                break;
            case PowerManager.THERMAL_STATUS_SEVERE:
                label = "Hot (Severe)";
                break;
            case PowerManager.THERMAL_STATUS_CRITICAL:
            case PowerManager.THERMAL_STATUS_EMERGENCY:
            case PowerManager.THERMAL_STATUS_SHUTDOWN:
                label = "Critical heat";
                break;
            default:
                label = "Unknown";
                break;
        }
        if (!Float.isNaN(headroom)) {
            return String.format(Locale.US, "Heat: %s (10s headroom load %.2f)", label, headroom);
        }
        return "Heat: " + label;
    }
}
