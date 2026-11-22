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
}
