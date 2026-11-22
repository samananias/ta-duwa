package ph.taduwa.app;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.util.Range;

/**
 * Pure capability-aware profile decision engine for TaDuwa Smart Recording.
 * Hardware-advertised H.264 surface support is necessary, not sufficient:
 * memory, thermal status, ADPF thermal headroom, Battery Saver, and display
 * refresh rate gate the attempted resolution and FPS.
 */
public final class SmartRecordingProfileSelector {

    public static final long GIB = 1024L * 1024L * 1024L;
    public static final int THERMAL_STATUS_MODERATE = 2;
    public static final float THERMAL_HEADROOM_THRESHOLD = 0.85f;
    private static final String MIME_AVC = "video/avc";

    private SmartRecordingProfileSelector() {
    }

    public enum Mode {
        AUTO,
        BALANCED_30,
        LIGHTWEIGHT,
        HIGH_FPS
    }

    public enum AudioMode {
        GAME_AUDIO,
        MIC,
        MUTE
    }

    public static String formatAudioLabel(AudioMode audioMode) {
        if (audioMode == null) {
            return "Mute";
        }
        switch (audioMode) {
            case GAME_AUDIO:
                return "Game Audio";
            case MIC:
                return "Mic";
            case MUTE:
            default:
                return "Mute";
        }
    }

    public interface EncoderSupportChecker {
        boolean isHardwareAvcSurfaceSupported(int width, int height, int fps);

        boolean isBaselineProfileSupported();

        String getInspectedCodecName();
    }

    public static final class DeviceSnapshot {
        public final int screenWidth;
        public final int screenHeight;
        public final float refreshRateHz;
        public final long totalRamBytes;
        public final long availRamBytes;
        public final boolean lowMemory;
        public final boolean batterySaver;
        public final int thermalStatus;
        public final float thermalHeadroomForecast;
        public final boolean preferLandscape;

        public DeviceSnapshot(
                int screenWidth,
                int screenHeight,
                float refreshRateHz,
                long totalRamBytes,
                long availRamBytes,
                boolean lowMemory,
                boolean batterySaver,
                int thermalStatus,
                float thermalHeadroomForecast) {
            this(
                    screenWidth,
                    screenHeight,
                    refreshRateHz,
                    totalRamBytes,
                    availRamBytes,
                    lowMemory,
                    batterySaver,
                    thermalStatus,
                    thermalHeadroomForecast,
                    true);
        }

        public DeviceSnapshot(
                int screenWidth,
                int screenHeight,
                float refreshRateHz,
                long totalRamBytes,
                long availRamBytes,
                boolean lowMemory,
                boolean batterySaver,
                int thermalStatus,
                float thermalHeadroomForecast,
                boolean preferLandscape) {
            this.screenWidth = screenWidth;
            this.screenHeight = screenHeight;
            this.refreshRateHz = refreshRateHz;
            this.totalRamBytes = totalRamBytes;
            this.availRamBytes = availRamBytes;
            this.lowMemory = lowMemory;
            this.batterySaver = batterySaver;
            this.thermalStatus = thermalStatus;
            this.thermalHeadroomForecast = thermalHeadroomForecast;
            this.preferLandscape = preferLandscape;
        }
    }

    public static final class RecordingProfile {
        public final Mode requestedMode;
        public final Mode appliedMode;
        public final int width;
        public final int height;
        public final int fps;
        public final int bitrateBps;
        public final boolean preferBaselineProfile;
        public final boolean safetyOverrideTriggered;
        public final String inspectedCodecName;
        public final String decisionReason;

        public RecordingProfile(
                Mode requestedMode,
                Mode appliedMode,
                int width,
                int height,
                int fps,
                int bitrateBps,
                boolean preferBaselineProfile,
                boolean safetyOverrideTriggered,
                String inspectedCodecName,
                String decisionReason) {
            this.requestedMode = requestedMode;
            this.appliedMode = appliedMode;
            this.width = width;
            this.height = height;
            this.fps = fps;
            this.bitrateBps = bitrateBps;
            this.preferBaselineProfile = preferBaselineProfile;
            this.safetyOverrideTriggered = safetyOverrideTriggered;
            this.inspectedCodecName = inspectedCodecName;
            this.decisionReason = decisionReason;
        }

        public String formatSummary() {
            int shortEdge = Math.min(width, height);
            String mbps = String.format(java.util.Locale.US, "%.1f Mbps", bitrateBps / 1_000_000.0);
            return shortEdge + "p @ " + fps + " FPS (" + width + "x" + height + ", " + mbps + ")";
        }
    }

    /**
     * Rounds down to a 16-pixel macroblock boundary without dropping below 16.
     */
    public static int alignDownTo16(int dimension) {
        if (dimension <= 16) {
            return 16;
        }
        return (dimension / 16) * 16;
    }

    /**
     * Preserves source aspect ratio with the target short edge, matching source
     * orientation, never upscaling, and aligning both axes to 16 px.
     */
    public static int[] computeCaptureSize(int screenWidth, int screenHeight, int targetShortEdge) {
        return computeCaptureSize(
                screenWidth,
                screenHeight,
                targetShortEdge,
                screenWidth >= screenHeight);
    }

    /**
     * Preserves source aspect ratio with the target short edge for the chosen
     * target orientation (landscape for MLBB, or portrait), never upscaling and
     * aligning both axes down to 16 px.
     */
    public static int[] computeCaptureSize(
            int screenWidth,
            int screenHeight,
            int targetShortEdge,
            boolean landscapeTarget) {
        int safeWidth = screenWidth > 0 ? screenWidth : 1080;
        int safeHeight = screenHeight > 0 ? screenHeight : 1920;
        int shortSide = Math.min(safeWidth, safeHeight);
        int longSide = Math.max(safeWidth, safeHeight);
        int boundedShort = Math.min(shortSide, Math.max(16, targetShortEdge));
        double scale = (double) boundedShort / (double) shortSide;
        int outShort = alignDownTo16(boundedShort);
        int outLong = alignDownTo16((int) Math.floor(longSide * scale));
        if (landscapeTarget) {
            return new int[] { outLong, outShort };
        }
        return new int[] { outShort, outLong };
    }

    public static int bitrateFor(int shortEdge, int fps) {
        if (shortEdge <= 480) {
            return fps <= 24 ? 1_200_000 : 1_500_000;
        }
        if (fps >= 120) {
            return 8_000_000;
        }
        if (fps >= 90) {
            return 6_000_000;
        }
        if (fps >= 60) {
            return 4_000_000;
        }
        return 2_500_000;
    }

    public static boolean isThermalConstrained(int thermalStatus, float thermalHeadroomForecast) {
        if (thermalStatus >= THERMAL_STATUS_MODERATE) {
            return true;
        }
        return !Float.isNaN(thermalHeadroomForecast)
                && thermalHeadroomForecast >= THERMAL_HEADROOM_THRESHOLD;
    }

    public static boolean isSafetyOverrideTriggered(DeviceSnapshot snap) {
        return snap.batterySaver
                || snap.lowMemory
                || isThermalConstrained(snap.thermalStatus, snap.thermalHeadroomForecast);
    }

    public static RecordingProfile selectProfile(
            Mode requestedMode,
            DeviceSnapshot snap,
            EncoderSupportChecker checker) {
        Mode mode = requestedMode != null ? requestedMode : Mode.AUTO;
        String codecName = checker != null ? checker.getInspectedCodecName() : "default-avc";
        boolean baseline = checker == null || checker.isBaselineProfileSupported();

        if (isSafetyOverrideTriggered(snap)) {
            return resolveLightweight(
                    mode,
                    snap,
                    checker,
                    baseline,
                    true,
                    codecName,
                    buildSafetyOverrideReason(snap));
        }

        if (mode == Mode.LIGHTWEIGHT) {
            return resolveLightweight(
                    mode,
                    snap,
                    checker,
                    baseline,
                    false,
                    codecName,
                    "Lightweight mode selected");
        }

        if (mode == Mode.BALANCED_30) {
            return resolveBalanced30(mode, snap, checker, baseline, codecName);
        }

        if (mode == Mode.HIGH_FPS) {
            int[] size720 = computeCaptureSize(
                    snap.screenWidth, snap.screenHeight, 720, snap.preferLandscape);
            if (snap.refreshRateHz >= 119.5f
                    && snap.totalRamBytes >= 8L * GIB
                    && snap.availRamBytes >= 2L * GIB
                    && isSupported(checker, size720[0], size720[1], 120)) {
                return buildProfile(mode, Mode.HIGH_FPS, size720, 720, 120, baseline, false, codecName,
                        "High FPS 720p/120 eligible (>=120 Hz, >=8 GiB RAM, >=2 GiB free, healthy heat)");
            }
            if (snap.refreshRateHz >= 89.5f
                    && snap.totalRamBytes >= 8L * GIB
                    && snap.availRamBytes >= 2L * GIB
                    && isSupported(checker, size720[0], size720[1], 90)) {
                return buildProfile(mode, Mode.HIGH_FPS, size720, 720, 90, baseline, false, codecName,
                        "High FPS stepped down to 720p/90");
            }
            if (snap.refreshRateHz >= 59.5f
                    && snap.totalRamBytes >= 6L * GIB
                    && snap.availRamBytes >= GIB
                    && isSupported(checker, size720[0], size720[1], 60)) {
                return buildProfile(mode, Mode.AUTO, size720, 720, 60, baseline, false, codecName,
                        "High FPS stepped down to 720p/60");
            }
            return resolveAuto(mode, snap, checker, baseline, codecName,
                    "High FPS ineligible; fell back to Auto");
        }

        return resolveAuto(mode, snap, checker, baseline, codecName, "Auto conservative selection");
    }

    private static RecordingProfile resolveAuto(
            Mode requestedMode,
            DeviceSnapshot snap,
            EncoderSupportChecker checker,
            boolean baseline,
            String codecName,
            String prefix) {
        int[] size720 = computeCaptureSize(
                snap.screenWidth, snap.screenHeight, 720, snap.preferLandscape);
        if (snap.refreshRateHz >= 59.5f
                && snap.totalRamBytes >= 6L * GIB
                && snap.availRamBytes >= GIB
                && isSupported(checker, size720[0], size720[1], 60)) {
            return buildProfile(requestedMode, Mode.AUTO, size720, 720, 60, baseline, false, codecName,
                    prefix + ": 720p/60 (>=6 GiB RAM, >=1 GiB free, >=60 Hz)");
        }
        if (snap.totalRamBytes >= 4L * GIB
                && isSupported(checker, size720[0], size720[1], 30)) {
            return buildProfile(requestedMode, Mode.AUTO, size720, 720, 30, baseline, false, codecName,
                    prefix + ": 720p/30 (>=4 GiB RAM conservative profile)");
        }

        int[] size480 = computeCaptureSize(
                snap.screenWidth, snap.screenHeight, 480, snap.preferLandscape);
        if (isSupported(checker, size480[0], size480[1], 30)) {
            return buildProfile(requestedMode, Mode.AUTO, size480, 480, 30, baseline, false, codecName,
                    prefix + ": 480p/30 for low-RAM/encoder compatibility");
        }
        return buildProfile(requestedMode, Mode.AUTO, size480, 480, 24, baseline, false, codecName,
                prefix + ": 480p/24 safest fallback");
    }

    private static RecordingProfile resolveBalanced30(
            Mode requestedMode,
            DeviceSnapshot snap,
            EncoderSupportChecker checker,
            boolean baseline,
            String codecName) {
        int[] size720 = computeCaptureSize(
                snap.screenWidth, snap.screenHeight, 720, snap.preferLandscape);
        if (snap.totalRamBytes >= 4L * GIB
                && isSupported(checker, size720[0], size720[1], 30)) {
            return buildProfile(requestedMode, Mode.BALANCED_30, size720, 720, 30, baseline, false, codecName,
                    "Smooth 30 gameplay-first profile: 720p/30 (lower GPU and encoder load)");
        }
        int[] size480 = computeCaptureSize(
                snap.screenWidth, snap.screenHeight, 480, snap.preferLandscape);
        if (isSupported(checker, size480[0], size480[1], 30)) {
            return buildProfile(requestedMode, Mode.BALANCED_30, size480, 480, 30, baseline, false, codecName,
                    "Smooth 30 low-RAM fallback: 480p/30");
        }
        return buildProfile(requestedMode, Mode.BALANCED_30, size480, 480, 24, baseline, false, codecName,
                "Smooth 30 safest fallback: 480p/24");
    }

    private static RecordingProfile resolveLightweight(
            Mode requestedMode,
            DeviceSnapshot snap,
            EncoderSupportChecker checker,
            boolean baseline,
            boolean safetyOverride,
            String codecName,
            String reason) {
        int[] size480 = computeCaptureSize(
                snap.screenWidth, snap.screenHeight, 480, snap.preferLandscape);
        if (isSupported(checker, size480[0], size480[1], 24)) {
            return buildProfile(requestedMode, Mode.LIGHTWEIGHT, size480, 480, 24,
                    baseline, safetyOverride, codecName, reason + ": 480p/24");
        }
        if (isSupported(checker, size480[0], size480[1], 30)) {
            return buildProfile(requestedMode, Mode.LIGHTWEIGHT, size480, 480, 30,
                    baseline, safetyOverride, codecName, reason + ": 480p/30 fallback");
        }
        return buildProfile(requestedMode, Mode.LIGHTWEIGHT, size480, 480, 24,
                baseline, safetyOverride, codecName, reason + ": 480p/24 default fallback");
    }

    private static RecordingProfile buildProfile(
            Mode requestedMode,
            Mode appliedMode,
            int[] size,
            int targetShortEdge,
            int fps,
            boolean baseline,
            boolean safetyOverride,
            String codecName,
            String reason) {
        return new RecordingProfile(
                requestedMode,
                appliedMode,
                size[0],
                size[1],
                fps,
                bitrateFor(targetShortEdge, fps),
                baseline,
                safetyOverride,
                codecName,
                reason);
    }

    private static boolean isSupported(EncoderSupportChecker checker, int width, int height, int fps) {
        return checker == null || checker.isHardwareAvcSurfaceSupported(width, height, fps);
    }

    private static String buildSafetyOverrideReason(DeviceSnapshot snap) {
        StringBuilder sb = new StringBuilder("Safety override -> Lightweight (");
        boolean first = true;
        if (snap.batterySaver) {
            sb.append("Battery Saver");
            first = false;
        }
        if (snap.lowMemory) {
            if (!first) sb.append(", ");
            sb.append("low memory");
            first = false;
        }
        if (isThermalConstrained(snap.thermalStatus, snap.thermalHeadroomForecast)) {
            if (!first) sb.append(", ");
            sb.append("device heat");
        }
        sb.append(")");
        return sb.toString();
    }

    /**
     * Inspects Android's MediaCodecList for hardware-accelerated H.264/AVC
     * encoders accepting COLOR_FormatSurface input.
     */
    public static final class AndroidAvcEncoderChecker implements EncoderSupportChecker {
        private final MediaCodecInfo[] codecInfos;
        private String matchedCodecName = "system-default";
        private boolean baselineSupported = false;

        public AndroidAvcEncoderChecker() {
            MediaCodecInfo[] infos;
            try {
                infos = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
            } catch (RuntimeException ex) {
                infos = new MediaCodecInfo[0];
            }
            this.codecInfos = infos;
            scanBaselineAndPrimaryName();
        }

        private void scanBaselineAndPrimaryName() {
            for (MediaCodecInfo info : codecInfos) {
                if (!isHardwareAvcEncoder(info)) {
                    continue;
                }
                if ("system-default".equals(matchedCodecName)) {
                    matchedCodecName = info.getName();
                }
                try {
                    MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(MIME_AVC);
                    if (caps.profileLevels == null || caps.profileLevels.length == 0) {
                        baselineSupported = true;
                    } else {
                        for (MediaCodecInfo.CodecProfileLevel pl : caps.profileLevels) {
                            if (pl.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline) {
                                baselineSupported = true;
                                break;
                            }
                        }
                    }
                } catch (IllegalArgumentException ignored) {
                    // Ignore codec entries that reject MIME capability lookup.
                }
            }
        }

        @Override
        public boolean isHardwareAvcSurfaceSupported(int width, int height, int fps) {
            for (MediaCodecInfo info : codecInfos) {
                if (!isHardwareAvcEncoder(info)) {
                    continue;
                }
                try {
                    MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(MIME_AVC);
                    if (!supportsSurfaceInput(caps)) {
                        continue;
                    }
                    MediaCodecInfo.VideoCapabilities videoCaps = caps.getVideoCapabilities();
                    if (videoCaps == null || !videoCaps.areSizeAndRateSupported(width, height, fps)) {
                        continue;
                    }
                    try {
                        Range<Double> achievable = videoCaps.getAchievableFrameRatesFor(width, height);
                        if (achievable != null && achievable.getUpper() < fps * 0.90d) {
                            continue;
                        }
                    } catch (IllegalArgumentException ignored) {
                        // Some devices omit achievable ranges while still supporting size/rate.
                    }
                    matchedCodecName = info.getName();
                    return true;
                } catch (IllegalArgumentException ignored) {
                    // Continue scanning remaining codecs.
                }
            }
            return false;
        }

        @Override
        public boolean isBaselineProfileSupported() {
            return baselineSupported;
        }

        @Override
        public String getInspectedCodecName() {
            return matchedCodecName;
        }

        private static boolean isHardwareAvcEncoder(MediaCodecInfo info) {
            if (info == null || !info.isEncoder()) {
                return false;
            }
            if (!info.isHardwareAccelerated() || info.isSoftwareOnly()) {
                return false;
            }
            for (String type : info.getSupportedTypes()) {
                if (MIME_AVC.equalsIgnoreCase(type)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean supportsSurfaceInput(MediaCodecInfo.CodecCapabilities caps) {
            if (caps == null || caps.colorFormats == null) {
                return false;
            }
            for (int format : caps.colorFormats) {
                if (format == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface) {
                    return true;
                }
            }
            return false;
        }
    }
}
