package ph.taduwa.app;

final class LiveAudioMixer {
    private LiveAudioMixer() {}
    static int mix(int game, int mic, int gamePercent, int micPercent) {
        int value = (game * gamePercent + mic * micPercent) / 100;
        return Math.min(32767, Math.max(-32768, value));
    }
}
