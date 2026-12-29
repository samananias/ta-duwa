package ph.taduwa.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class BoostRestoreCompletionTest {
    private final List<String[]> commands = Arrays.asList(
            new String[] { "cmd", "notification", "set_dnd", "none" },
            new String[] { "settings", "delete", "global", "private_dns_mode" });
    private final AtomicInteger clearAttempts = new AtomicInteger();

    @Test
    public void partialRollbackRunsRemainingCommandsAndRetainsSessionUntilSuccessfulRetry() {
        AtomicInteger calls = new AtomicInteger();
        GameBoostCommands.CommandResult failure = GameBoostCommands.finishRestore(commands,
                command -> new GameBoostCommands.CommandResult(calls.getAndIncrement() == 0 ? 1 : 0, ""),
                this::clearSession);

        assertFalse(failure.isSuccess());
        assertTrue(failure.output.contains("will retry"));
        assertEquals(2, calls.get());
        assertEquals(0, clearAttempts.get());

        assertTrue(GameBoostCommands.finishRestore(commands, this::restored, this::clearSession).isSuccess());
        assertEquals(1, clearAttempts.get());
    }

    @Test
    public void transportFailureDoesNotClearRecoveryState() {
        IOException disconnected = new IOException("Shizuku disconnected");
        IOException failure = assertThrows(IOException.class, () -> GameBoostCommands.finishRestore(commands,
                command -> { throw disconnected; }, this::clearSession));
        assertSame(disconnected, failure);
        assertEquals(0, clearAttempts.get());
    }

    @Test
    public void failedSessionWriteDoesNotReportSuccessfulRestore() {
        GameBoostCommands.CommandResult failure = GameBoostCommands.finishRestore(commands,
                this::restored, () -> false);
        assertFalse(failure.isSuccess());
        assertTrue(failure.output.contains("Could not clear the saved Boost session"));
    }

    private boolean clearSession() {
        clearAttempts.incrementAndGet();
        return true;
    }

    private GameBoostCommands.CommandResult restored(String[] command) {
        // A successful retry sees the saved "none" setting on readback.
        return new GameBoostCommands.CommandResult(0, "get".equals(command[1]) ? "2" : "");
    }
}