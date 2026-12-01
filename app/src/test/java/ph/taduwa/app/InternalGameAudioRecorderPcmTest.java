package ph.taduwa.app;

import org.junit.Test;

import java.nio.ByteBuffer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class InternalGameAudioRecorderPcmTest {

    @Test
    public void copiesOnlyCompleteFramesAndRetainsRemainingBytes() {
        InternalGameAudioRecorder.PendingPcm pcm = new InternalGameAudioRecorder.PendingPcm(48000);
        for (int i = 0; i < 12; i++) {
            pcm.bytes[i] = (byte) i;
        }
        pcm.begin(12, 1_000_000L);
        ByteBuffer target = ByteBuffer.allocate(10);
        int firstCount = pcm.copyChunk(target);
        assertEquals(8, firstCount);
        assertEquals(firstCount, target.position());
        byte[] first = new byte[firstCount];
        target.flip();
        target.get(first);
        assertArrayEquals(new byte[] {0, 1, 2, 3, 4, 5, 6, 7}, first);

        pcm.consume(firstCount);
        assertTrue(pcm.hasData());
        int lastCount = pcm.copyChunk(target);
        assertEquals(4, lastCount);
        byte[] last = new byte[lastCount];
        target.flip();
        target.get(last);
        assertArrayEquals(new byte[] {8, 9, 10, 11}, last);
        pcm.consume(lastCount);
        assertFalse(pcm.hasData());
    }

    @Test
    public void advancesTimestampsByPcmFramesNotByRetryTime() {
        InternalGameAudioRecorder.PendingPcm pcm = new InternalGameAudioRecorder.PendingPcm(48000);
        pcm.begin(3840, 1_000_000L);
        assertEquals(980_000L, pcm.presentationTimeUs());
        int count = pcm.copyChunk(ByteBuffer.allocate(1920));
        assertEquals(980_000L, pcm.presentationTimeUs());
        pcm.consume(count);
        assertEquals(990_000L, pcm.presentationTimeUs());
        pcm.consume(count);
        assertEquals(1_000_000L, pcm.endOfStreamTimeUs());
        pcm.begin(3840, 1_015_000L);
        assertEquals(1_000_000L, pcm.presentationTimeUs());
    }

    @Test
    public void discardingAPartialReadDoesNotAdvanceSubmittedAudio() {
        InternalGameAudioRecorder.PendingPcm pcm = new InternalGameAudioRecorder.PendingPcm(48000);
        pcm.begin(3840, 1_000_000L);
        pcm.consume(1920);
        pcm.discard();
        assertFalse(pcm.hasData());
        assertEquals(990_000L, pcm.endOfStreamTimeUs());
        pcm.begin(3840, 2_000_000L);
        assertEquals(1_980_000L, pcm.presentationTimeUs());
    }

    @Test(expected = IllegalStateException.class)
    public void rejectsInputBufferThatCannotHoldAStereoFrame() {
        InternalGameAudioRecorder.PendingPcm pcm = new InternalGameAudioRecorder.PendingPcm(48000);
        pcm.begin(8, 1_000_000L);
        pcm.copyChunk(ByteBuffer.allocate(3));
    }
}