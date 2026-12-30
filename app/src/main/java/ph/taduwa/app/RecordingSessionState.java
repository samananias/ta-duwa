package ph.taduwa.app;

import ph.taduwa.app.SmartRecordingProfileSelector.AudioMode;

/** Only the owner of an active generation can start, stop or finalize it. */
final class RecordingSessionState {
    enum MicStatus { OFF, UNKNOWN, AVAILABLE, SILENCED, DENIED }

    private MicStatus mic = MicStatus.OFF;
    private MicStatus issue = MicStatus.OFF;
    private boolean warned;

    synchronized boolean updateMic(long id, boolean silenced) {
        if (generation != id || state != State.RECORDING
                || mic == MicStatus.OFF || mic == MicStatus.DENIED) return false;
        MicStatus next = silenced ? MicStatus.SILENCED : MicStatus.AVAILABLE;
        if (next == mic) return false;
        mic = next;
        if (silenced) issue = next;
        return true;
    }

    synchronized boolean takeMicWarning(long id) {
        if (generation != id || state != State.RECORDING || warned
                || (mic != MicStatus.SILENCED && mic != MicStatus.DENIED)) return false;
        warned = true;
        return true;
    }

    synchronized MicStatus micStatus() {
        return state == State.RECORDING ? mic : MicStatus.OFF;
    }

    synchronized MicStatus savedAudioIssue(long id) {
        return generation == id ? issue : MicStatus.OFF;
    }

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

    synchronized boolean markStarted(long id, AudioMode requested, boolean hasPermission) {
        if (generation != id || state != State.STARTING) return false;
        state = State.RECORDING;
        mic = requested != AudioMode.MUTE && !hasPermission ? MicStatus.DENIED
                : requested == AudioMode.MIC ? MicStatus.UNKNOWN : MicStatus.OFF;
        issue = mic == MicStatus.DENIED ? MicStatus.DENIED : MicStatus.OFF;
        warned = false;
        return true;
    }

    synchronized boolean setPaused(long id, boolean paused) {
        if (!isActive(id)) return false;
        if (paused && (mic == MicStatus.AVAILABLE || mic == MicStatus.SILENCED)) {
            mic = MicStatus.UNKNOWN;
        }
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
