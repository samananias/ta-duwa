package ph.taduwa.app;

import static org.junit.Assert.*;
import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Collections;

public class BoostLaunchWindowTest {
    @Test public void queryFinishesAfterDeadline() {
        AtomicLong now = new AtomicLong();
        BoostLaunchWindow window = new BoostLaunchWindow(now::get, 4000);
        AtomicInteger stops = new AtomicInteger();
        QuietResult result = QuietResult.run(Collections.singleton("com.shopee.ph"), "ph.taduwa.app",
                "com.example.game", Collections::emptySet, window::canStart, cmd -> {
                    if (cmd[0].equals("pm")) {
                        now.set(4001);
                        return new GameBoostCommands.CommandResult(0, "package:com.shopee.ph");
                    }
                    stops.incrementAndGet();
                    return new GameBoostCommands.CommandResult(0, "");
                });
        assertEquals(0, stops.get());
        assertEquals(QuietResult.Status.TIMED_OUT, result.status);
    }

    @Test public void onlyOneLaunchAtDeadline() throws Exception {
        AtomicLong now = new AtomicLong(3);
        BoostLaunchWindow window = new BoostLaunchWindow(now::get, 4000);
        assertTrue(window.canStart());
        now.set(4003);
        assertFalse(window.canStart());
        AtomicInteger launches = new AtomicInteger();
        Runnable fire = () -> { if (window.claimLaunch()) launches.incrementAndGet(); };
        Thread worker = new Thread(fire);
        worker.start();
        fire.run();
        worker.join();
        assertEquals(1, launches.get());
    }

    @Test public void failedDiscoveryIsNotSuccess() {
        QuietResult result = QuietResult.run(Collections.singleton("com.shopee.ph"), "ph.taduwa.app",
                "com.example.game", Collections::emptySet, () -> true,
                cmd -> new GameBoostCommands.CommandResult(1, "Denied"));
        assertEquals(QuietResult.Status.FAILED, result.status);
        assertFalse(GameBoostCommands.buildBoostVerificationReport(GameBoostCommands.BoostProfile.OFF,
                36,true,"","",false,false,"",true,result,0).verifiedOk);
    }

    @Test public void recordingAndBoostBothMustFinish() {
        BoostLaunchWindow window = new BoostLaunchWindow(() -> 0L, 4000);
        window.waitForRecorder();
        window.boostFinished();
        assertFalse(window.readyToLaunch());
        window.recorderFinished();
        assertTrue(window.readyToLaunch());
        assertTrue(window.claimLaunch());
        assertFalse(window.readyToLaunch());
    }

    @Test public void workerMinimumAndLaunchClaimCutOffCommands() {
        AtomicLong now = new AtomicLong();
        BoostLaunchWindow window = new BoostLaunchWindow(now::get, 4000);
        assertEquals(4, window.timeoutSeconds(8));
        now.set(2001);
        assertTrue(window.timeoutSeconds(8) < 2);
        assertTrue(window.claimLaunch());
        assertFalse(window.canStart());
        assertEquals(0, window.timeoutSeconds(8));
    }

    @Test public void emptyChoicesNeverQueryInstalledApps() {
        QuietResult result = QuietResult.run(Collections.emptySet(), "ph.taduwa.app",
                "com.example.game", Collections::emptySet, () -> true,
                cmd -> { throw new AssertionError("Unexpected command"); });
        assertEquals(QuietResult.Status.SKIPPED, result.status);
    }

    @Test public void partialStopFailureIsVisible() {
        java.util.Set<String> selected = new java.util.HashSet<>(
                java.util.Arrays.asList("com.shopee.ph", "com.lazada.android"));
        QuietResult result = QuietResult.run(selected, "ph.taduwa.app", "com.example.game",
                Collections::emptySet, () -> true, cmd -> {
                    if ("pm".equals(cmd[0])) {
                        assertArrayEquals(new String[]{"pm","list","packages","-3","--user","current"}, cmd);
                        return new GameBoostCommands.CommandResult(0,
                                "package:com.shopee.ph\npackage:com.lazada.android");
                    }
                    return new GameBoostCommands.CommandResult("com.shopee.ph".equals(cmd[4]) ? 0 : 1, "");
                });
        assertEquals(QuietResult.Status.PARTIAL, result.status);
        assertEquals(1, result.succeeded);
        assertEquals(2, result.attempted);
    }

    @Test public void rotationDefersLaunchUntilNewOwnerIsReady() {
        AtomicLong now = new AtomicLong();
        BoostLaunchWindow window = new BoostLaunchWindow(now::get, 4000);
        window.waitForRecorder();
        window.boostFinished();
        window.recorderFinished();
        assertFalse(window.claimWhenAttached(false));
        assertTrue(window.claimWhenAttached(true));
        assertFalse(window.claimWhenAttached(true));
    }

    @Test public void lastCommandTimeoutIsNotSuccessOrFailure() {
        QuietResult result = QuietResult.run(Collections.singleton("com.shopee.ph"), "ph.taduwa.app",
                "com.example.game", Collections::emptySet, () -> true,
                cmd -> "pm".equals(cmd[0]) ? new GameBoostCommands.CommandResult(0, "package:com.shopee.ph")
                        : new GameBoostCommands.CommandResult(-2, "Timed out"));
        assertEquals(QuietResult.Status.TIMED_OUT, result.status);
        assertEquals(1, result.attempted);
    }

    @Test public void interruptedWorkerPreservesCompletedCount() throws Exception {
        java.util.Set<String> choices = new java.util.HashSet<>(
                java.util.Arrays.asList("com.shopee.ph", "com.lazada.android"));
        QuietResult result = QuietResult.run(choices, "ph.taduwa.app", "com.example.game",
                Collections::emptySet, () -> true, cmd -> {
                    if ("pm".equals(cmd[0])) return new GameBoostCommands.CommandResult(0,
                            "package:com.shopee.ph\npackage:com.lazada.android");
                    if (cmd[4].equals("com.lazada.android")) throw new java.io.IOException("Binder lost");
                    return new GameBoostCommands.CommandResult(0, "");
                });
        assertEquals(QuietResult.Status.PARTIAL, result.status);
        assertEquals(1, result.succeeded);
    }
    @Test public void timeoutWaitsForRollbackWhenAWriteStarted() {
        AtomicLong now = new AtomicLong();
        BoostLaunchWindow window = new BoostLaunchWindow(now::get, 4000);
        assertTrue(window.beginMutation());
        now.set(4000);
        assertFalse(window.claimWhenAttached(true));
        assertFalse(window.reserveCommit());
        window.boostFinished();
        assertTrue(window.claimWhenAttached(true));
        assertFalse(window.claimWhenAttached(true));
    }
}
