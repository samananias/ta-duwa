package ph.taduwa.app;

import android.app.ActivityManager;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.PowerManager;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import android.view.WindowMetrics;

/** Device inputs used by the recording profile selector. */
final class RecordingDeviceState {
    private RecordingDeviceState() {}

    static SmartRecordingProfileSelector.DeviceSnapshot collect(Context context, boolean preferLandscape) {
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
        return new SmartRecordingProfileSelector.DeviceSnapshot(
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
}
