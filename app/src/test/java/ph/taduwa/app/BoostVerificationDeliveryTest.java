package ph.taduwa.app;

import static org.junit.Assert.assertEquals;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class BoostVerificationDeliveryTest {
    private final AtomicReference<String> currentSession = new AtomicReference<>("original-session");
    private final AtomicReference<String> delivered = new AtomicReference<>();

    @Test
    public void deliversReadbackWhileOriginalSessionRemainsActive() {
        queuedResult(true).run();
        assertEquals("true:readback", delivered.get());
    }

    @Test
    public void rejectsLateSuccessAfterSessionIsReplacedEvenForSameGame() {
        Runnable delivery = queuedResult(true);
        currentSession.set("replacement-session");
        delivery.run();
        assertEquals("false:session changed", delivered.get());
    }

    @Test
    public void rejectsLateErrorWhenRestoreMakesSessionUnverifiable() {
        Runnable delivery = queuedResult(false);
        currentSession.set(null);
        delivery.run();
        assertEquals("false:session changed", delivered.get());
    }

    @Test
    public void preservesVerificationFailureForCurrentSession() {
        queuedResult(false).run();
        assertEquals("false:readback", delivered.get());
    }

    private Runnable queuedResult(boolean verified) {
        String expectedSession = currentSession.get();
        return () -> BoostVerificationDelivery.deliver(expectedSession, currentSession.get(),
                verified, "readback", "session changed", (ok, text) -> delivered.set(ok + ":" + text));
    }
}