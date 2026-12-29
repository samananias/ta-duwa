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

    public static final class EncoderMatch {
        public final String codecName;
        public final boolean baselineSupported;

        public EncoderMatch(String codecName, boolean baselineSupported) {
            this.codecName = codecName;
            this.baselineSupported = baselineSupported;
        }
    }

    public interface EncoderSupportChecker {
        EncoderMatch findHardwareAvc(int width, int height, int fps);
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
        public final boolean hardwareVerified;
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
            this.hardwareVerified = inspectedCodecName != null;
            this.inspectedCodecName = hardwareVerified ? inspectedCodecName : "system-default";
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

    static RecordingProfile selectForAudio(Mode requested, DeviceSnapshot snapshot,
            EncoderSupportChecker checker, AudioMode audio) {
        if (audio == AudioMode.GAME_AUDIO) return selectProfile(requested, snapshot, checker);
        // MediaRecorder controls the actual encoder. Do not advertise a named codec or
        // send experimental 90/120 FPS requests down this path.
        RecordingProfile target = selectProfile(requested == Mode.HIGH_FPS ? Mode.AUTO : requested,
                snapshot, checker);
        return new RecordingProfile(requested, target.appliedMode, target.width, target.height,
                target.fps, target.bitrateBps, target.preferBaselineProfile,
                target.safetyOverrideTriggered, null, target.decisionReason);
    }

    public static RecordingProfile selectProfile(
            Mode requestedMode,
            DeviceSnapshot snap,
            EncoderSupportChecker checker) {
        Mode mode = requestedMode != null ? requestedMode : Mode.AUTO;
        boolean safety = isSafetyOverrideTriggered(snap);
        boolean light = safety || mode == Mode.LIGHTWEIGHT;
        Mode applied = light ? Mode.LIGHTWEIGHT : mode == Mode.BALANCED_30 ? mode : Mode.AUTO;
        if (!light && snap.totalRamBytes >= 4L * GIB) {
            int[] size = computeCaptureSize(snap.screenWidth, snap.screenHeight, 720, snap.preferLandscape);
            for (int fps : new int[]{120, 90, 60, 30}) {
                if (fps > 60 && (mode != Mode.HIGH_FPS || snap.totalRamBytes < 8L * GIB
                        || snap.availRamBytes < 2L * GIB)) continue;
                if (fps > 30 && (mode == Mode.BALANCED_30 || snap.refreshRateHz < fps - 0.5f
                        || snap.totalRamBytes < 6L * GIB || snap.availRamBytes < GIB)) continue;
                EncoderMatch match = checker == null ? null : checker.findHardwareAvc(size[0], size[1], fps);
                if (match != null) {
                    return profile(mode, fps > 60 ? Mode.HIGH_FPS : applied, size, 720, fps, match,
                            false, "Hardware recording target");
                }
            }
        }
        int[] size = computeCaptureSize(snap.screenWidth, snap.screenHeight, 480, snap.preferLandscape);
        String reason = safety ? buildSafetyOverrideReason(snap) : "Lightweight recording target";
        for (int fps : light ? new int[]{24, 30} : new int[]{30, 24}) {
            EncoderMatch match = checker == null ? null : checker.findHardwareAvc(size[0], size[1], fps);
            if (match != null) return profile(mode, applied, size, 480, fps, match, safety, reason);
        }
        return profile(mode, Mode.LIGHTWEIGHT, size, 480, 24, null, safety,
                reason + ". Hardware support unconfirmed");
    }

    private static RecordingProfile profile(Mode requested, Mode applied, int[] size, int edge, int fps,
            EncoderMatch match, boolean safety, String reason) {
        return new RecordingProfile(requested, applied, size[0], size[1], fps, bitrateFor(edge, fps),
                match != null && match.baselineSupported, safety, match == null ? null : match.codecName, reason);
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

        public AndroidAvcEncoderChecker() {
            MediaCodecInfo[] infos;
            try {
                infos = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
            } catch (RuntimeException ex) {
                infos = new MediaCodecInfo[0];
            }
            this.codecInfos = infos;
        }

        @Override
        public EncoderMatch findHardwareAvc(int width, int height, int fps) {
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
                    boolean baseline = false;
                    if (caps.profileLevels != null) {
                        for (MediaCodecInfo.CodecProfileLevel level : caps.profileLevels) {
                            if (level.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline) {
                                baseline = true;
                                break;
                            }
                        }
                    }
                    return new EncoderMatch(info.getName(), baseline);
                } catch (IllegalArgumentException ignored) {
                    // Continue scanning remaining codecs.
                }
            }
            return null;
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
