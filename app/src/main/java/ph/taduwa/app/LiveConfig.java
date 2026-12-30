package ph.taduwa.app;

/** Held only in memory. Never put the server or key in Intent extras or saved state. */
record LiveConfig(GamePreset game, int platform, StreamEndpoint destination,
                  int quality, boolean portrait, int gameVolume, int micVolume) {
    boolean audio() { return gameVolume > 0 || micVolume > 0; }
    String label() { return StreamEndpoint.NAMES[platform] + " / " + destination.host; }
}
