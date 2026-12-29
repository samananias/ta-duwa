package ph.taduwa.app;

import org.junit.Test;
import static org.junit.Assert.*;

public class RecordingThermalPolicyTest {
    @Test public void sustainedHeatOnly() {
        RecordingThermalPolicy policy = new RecordingThermalPolicy();
        assertFalse(policy.recommendLightweight(100000));
        policy.onStatus(2, 0);
        assertFalse(policy.recommendLightweight(29999));
        assertTrue(policy.recommendLightweight(30000));
        policy.onStatus(0, 31000);
        assertTrue(policy.recommendLightweight(32000));
    }

    @Test public void coolingResetsTimer() {
        RecordingThermalPolicy policy = new RecordingThermalPolicy();
        policy.onStatus(2, 0);
        policy.onStatus(1, 20000);
        assertFalse(policy.recommendLightweight(30000));
        policy.onStatus(3, 31000);
        assertTrue(policy.recommendLightweight(31000));
    }
}
