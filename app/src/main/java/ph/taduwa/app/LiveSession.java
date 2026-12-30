package ph.taduwa.app;

/** Only the explicit manual path can arm a broadcast. Stopping is terminal. */
final class LiveSession {
    private enum State { PREVIEW, REVIEW, ARMED, SENDING, STOPPED }
    private State state = State.PREVIEW;

    synchronized void previewReady() {
        if (state == State.PREVIEW) state = State.REVIEW;
    }

    synchronized boolean confirm(boolean accepted, boolean destinationReady) {
        if (!accepted || !destinationReady || state != State.REVIEW) return false;
        state = State.ARMED;
        return true;
    }

    synchronized void gameVisible() {
        if (state == State.ARMED) state = State.SENDING;
    }

    synchronized boolean canSend() { return state == State.SENDING; }
    synchronized boolean reviewing() { return state == State.REVIEW; }
    synchronized boolean stopped() { return state == State.STOPPED; }
    synchronized void stop() { state = State.STOPPED; }
}
