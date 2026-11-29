package ph.taduwa.app;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class NetworkLatencyCheckerTest {

    @Test
    public void summarizeLatencies_computesMinAvgMaxWhenAllSucceed() {
        NetworkLatencyChecker.ProbeResult result =
                NetworkLatencyChecker.summarizeLatencies(new long[] { 24L, 30L, 36L });

        assertEquals(3, result.succeeded);
        assertEquals(3, result.total);
        assertEquals(24L, result.minMs);
        assertEquals(30L, result.avgMs);
        assertEquals(36L, result.maxMs);
        assertTrue(result.formatDisplayText().contains("not MLBB ping"));
    }

    @Test
    public void summarizeLatencies_ignoresFailedSamplesInAverages() {
        NetworkLatencyChecker.ProbeResult result =
                NetworkLatencyChecker.summarizeLatencies(new long[] { 20L, -1L, 40L });

        assertEquals(2, result.succeeded);
        assertEquals(3, result.total);
        assertEquals(20L, result.minMs);
        assertEquals(30L, result.avgMs);
        assertEquals(40L, result.maxMs);
    }

    @Test
    public void summarizeLatencies_handlesAllFailuresSafely() {
        NetworkLatencyChecker.ProbeResult result =
                NetworkLatencyChecker.summarizeLatencies(new long[] { -1L, -1L, -1L });

        assertEquals(0, result.succeeded);
        assertEquals(3, result.total);
        assertEquals(-1L, result.avgMs);
        assertTrue(result.formatDisplayText().contains("0/3"));
    }

    @Test
    public void summarizeStability_classifiesUniformModerateSpikyAndOffline() {
        NetworkLatencyChecker.StabilityResult uniform = NetworkLatencyChecker.summarizeStability(
                new long[] { 18L, 20L, 19L, 21L, 18L, 19L });
        assertEquals("UNIFORM / STABLE", uniform.rating);
        assertEquals(0, uniform.spikeCount);
        assertTrue(uniform.jitterMs <= 8L);

        NetworkLatencyChecker.StabilityResult spiky = NetworkLatencyChecker.summarizeStability(
                new long[] { 20L, 120L, 22L, 140L, 19L });
        assertEquals("SPIKY / UNSTABLE", spiky.rating);
        assertEquals(2, spiky.spikeCount);
        assertTrue(spiky.jitterMs > 25L);

        NetworkLatencyChecker.StabilityResult partialLoss = NetworkLatencyChecker.summarizeStability(
                new long[] { 20L, -1L, 22L, 21L });
        assertEquals("SPIKY / UNSTABLE", partialLoss.rating);
        assertEquals(3, partialLoss.succeeded);

        NetworkLatencyChecker.StabilityResult offline = NetworkLatencyChecker.summarizeStability(
                new long[] { -1L, -1L });
        assertEquals("OFFLINE / FAILED", offline.rating);
        assertEquals(0, offline.succeeded);
    }

    @Test
    public void summarizeStability_treatsInterruptedTailFailuresAsFailedAndChecksSpikeBoundary() {
        NetworkLatencyChecker.StabilityResult interrupted = NetworkLatencyChecker.summarizeStability(
                new long[] { 20L, 21L, 19L, -1L, -1L });
        assertEquals(3, interrupted.succeeded);
        assertEquals(5, interrupted.total);
        assertEquals(19L, interrupted.minMs);
        assertEquals("SPIKY / UNSTABLE", interrupted.rating);

        NetworkLatencyChecker.StabilityResult boundarySpike = NetworkLatencyChecker.summarizeStability(
                new long[] { 20L, 54L, 20L, 55L, 20L });
        assertEquals(1, boundarySpike.spikeCount);
        assertEquals("SPIKY / UNSTABLE", boundarySpike.rating);
    }
}
