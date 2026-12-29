package ph.taduwa.app;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class InternalGameAudioRecorderPauseTest {

    @Test
    public void adjust_passesThroughMonotonicTimestampsWithoutPause() {
        InternalGameAudioRecorder.PausePtsAdjuster adjuster =
                new InternalGameAudioRecorder.PausePtsAdjuster(16_666L);

        assertEquals(100_000L, adjuster.adjust(100_000L));
        assertEquals(116_666L, adjuster.adjust(116_666L));
        assertEquals(133_333L, adjuster.adjust(133_333L));
    }

    @Test
    public void adjust_collapsesGapAcrossSingleAndMultiplePausesWithoutDrift() {
        InternalGameAudioRecorder.PausePtsAdjuster adjuster =
                new InternalGameAudioRecorder.PausePtsAdjuster(16_666L);

        assertEquals(1_000_000L, adjuster.adjust(1_000_000L));

        // 5-second pause
        adjuster.markResumePending();
        long afterFirstResume = adjuster.adjust(6_000_000L);
        assertEquals(1_016_666L, afterFirstResume);
        assertEquals(1_033_332L, adjuster.adjust(6_016_666L));

        // Second 4-second pause
        adjuster.markResumePending();
        long afterSecondResume = adjuster.adjust(10_016_666L);
        assertEquals(1_049_998L, afterSecondResume);
        assertEquals(1_066_664L, adjuster.adjust(10_033_332L));
    }

    @Test
    public void adjust_enforcesStrictMonotonicityOnDuplicateTimestamps() {
        InternalGameAudioRecorder.PausePtsAdjuster adjuster =
                new InternalGameAudioRecorder.PausePtsAdjuster(23_220L);

        long first = adjuster.adjust(500_000L);
        long dup = adjuster.adjust(500_000L);
        long backward = adjuster.adjust(490_000L);

        assertEquals(500_000L, first);
        assertTrue(dup > first);
        assertTrue(backward > dup);
    }

    @Test
    public void adjust_handlesResumeBeforeFirstWrittenFrameSafely() {
        InternalGameAudioRecorder.PausePtsAdjuster adjuster =
                new InternalGameAudioRecorder.PausePtsAdjuster(23_220L);

        adjuster.markResumePending();
        assertEquals(2_500_000L, adjuster.adjust(2_500_000L));
    }

    @Test public void resumeAt120Fps() {
        InternalGameAudioRecorder.PausePtsAdjuster pts =
                new InternalGameAudioRecorder.PausePtsAdjuster(InternalGameAudioRecorder.videoStepUs(120));
        pts.adjust(100000L);
        pts.markResumePending();
        assertEquals(108333L, pts.adjust(6000000L));
        assertEquals(11111L, InternalGameAudioRecorder.videoStepUs(90));
    }
}
