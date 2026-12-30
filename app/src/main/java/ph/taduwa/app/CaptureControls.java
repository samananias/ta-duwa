package ph.taduwa.app;

import java.util.UUID;

/** Independent of overlay window lifetime. All time values use elapsedRealtime. */
final class CaptureControls {
    final String token = UUID.randomUUID().toString();
    private final long owner;
    private boolean icon, finished, paused;
    private long segmentStart, accumulated;

    CaptureControls(long id, long now, boolean icon) {
        owner = id;
        segmentStart = now;
        this.icon = icon;
    }

    synchronized boolean visible() { return !finished && icon; }
    synchronized boolean accepts(String actionToken) { return !finished && token.equals(actionToken); }

    synchronized boolean setIconVisible(long id, boolean visible, boolean canNotify) {
        if (finished || owner != id || icon == visible || (!visible && !canNotify)) return false;
        icon = visible;
        return true;
    }

    synchronized void pause(boolean pause, long now) {
        if (finished || paused == pause) return;
        if (pause) accumulated = elapsedMs(now);
        else segmentStart = now;
        paused = pause;
    }

    synchronized void showFailed() { icon = false; }
    synchronized void finish() { finished = true; }
    synchronized long elapsedMs(long now) {
        return accumulated + (paused ? 0 : Math.max(0, now - segmentStart));
    }
}
