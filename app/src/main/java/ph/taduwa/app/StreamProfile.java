package ph.taduwa.app;

import java.util.function.IntPredicate;

final class StreamProfile {
    static final String[] LABELS = {"Auto", "Tipid 480p / 30", "Balanced 720p / 30",
            "Smooth 720p / 60", "Full HD 1080p / 30", "Ultra 1080p / 60 (experimental)"};
    private static final int[] WIDTH = {0, 848, 1280, 1280, 1920, 1920};
    private static final int[] HEIGHT = {0, 480, 720, 720, 1080, 1080};
    private static final int[] FPS = {0, 30, 30, 60, 30, 60};
    private static final int[] KBPS = {0, 1500, 3000, 4500, 5500, 6000};
    final int width, height, fps, rate, index;

    StreamProfile(int index, boolean portrait, int platform) {
        this.index = index;
        width = portrait ? HEIGHT[index] : WIDTH[index];
        height = portrait ? WIDTH[index] : HEIGHT[index];
        fps = FPS[index];
        rate = platform == 0 ? new int[]{0, 1800, 4000, 6000, 8000, 12000}[index]
                : platform == 2 && index == 4 ? 4500 : KBPS[index];
    }

    static int dataMb(int kbps) { return Math.round((kbps + 128) * 0.45f); }

    static int select(int requested, boolean low, IntPredicate supported) {
        if (requested != 0) return supported.test(requested) ? requested : -1;
        if (!low && supported.test(2)) return 2;
        return supported.test(1) ? 1 : -1;
    }
}
