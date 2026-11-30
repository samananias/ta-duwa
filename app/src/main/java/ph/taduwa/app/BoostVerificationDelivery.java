package ph.taduwa.app;

import java.util.Objects;
import java.util.function.BiConsumer;

/** Guards delayed verification delivery against a replacement or pending restore. */
final class BoostVerificationDelivery {
    private BoostVerificationDelivery() {}

    static void deliver(String expectedSession, String currentSession, boolean verified,
            String summary, String staleMessage, BiConsumer<Boolean, String> callback) {
        boolean sameSession = expectedSession != null && Objects.equals(expectedSession, currentSession);
        callback.accept(sameSession && verified, sameSession ? summary : staleMessage);
    }
}