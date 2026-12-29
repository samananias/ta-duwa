package ph.taduwa.app;

/** Only the owner of an active generation can start, stop or finalize it. */
final class RecordingSessionState {
    private enum State { IDLE, STARTING, RECORDING, PAUSED, STOPPING }
    private State state = State.IDLE;
    private long generation;

    synchronized long begin() {
        if (state != State.IDLE) return 0;
        state = State.STARTING;
        return ++generation;
    }

    synchronized boolean mayPrepare(long id, long nowMs, long deadlineMs) {
        return generation == id && state == State.STARTING && nowMs < deadlineMs;
    }

    synchronized boolean markStarted(long id) {
        if (generation != id || state != State.STARTING) return false;
        state = State.RECORDING;
        return true;
    }

    synchronized boolean setPaused(long id, boolean paused) {
        if (!isActive(id)) return false;
        state = paused ? State.PAUSED : State.RECORDING;
        return true;
    }

    synchronized boolean beginStop(long id) {
        if (generation != id || state == State.IDLE || state == State.STOPPING) return false;
        state = State.STOPPING;
        return true;
    }

    synchronized void finish(long id) {
        if (generation == id && state == State.STOPPING) state = State.IDLE;
    }

    synchronized boolean isActive(long id) {
        return generation == id && (state == State.RECORDING || state == State.PAUSED);
    }

    synchronized boolean isBusy() {
        return state != State.IDLE;
    }
}
