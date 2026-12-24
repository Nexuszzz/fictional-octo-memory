package id.naufal.tellotouch;

import id.naufal.tellotouch.video.*;
import org.junit.Test;
import static org.junit.Assert.*;

public final class VideoQueueTest {
    private void put(VideoQueue q, boolean key, long at) { q.offer(new byte[]{1}, new byte[]{7}, new byte[]{8}, key, at); }
    @Test public void queueRequiresKeyAndPreservesOrder() throws Exception {
        VideoQueue q = new VideoQueue(); put(q, false, 0); assertNull(q.poll(0));
        put(q, true, 1000); put(q, false, 34000);
        assertTrue(q.poll(0).key()); assertFalse(q.poll(0).key()); assertEquals(0, q.size());
    }
    @Test public void temporaryConsumerWaitKeepsSameUnit() throws Exception {
        VideoQueue q = new VideoQueue(); put(q, true, 1); put(q, false, 33000);
        VideoQueue.Unit pending = q.poll(0); long epoch = q.epoch();
        for (int i = 0; i < 10; i++) { assertTrue(pending.key()); assertEquals(epoch, q.epoch()); }
        assertFalse(q.poll(0).key()); assertEquals(0, q.dropped());
    }
    @Test public void overflowClearsReferencesUntilNextKey() throws Exception {
        VideoQueue q = new VideoQueue(); put(q, true, 0);
        for (int i = 1; i <= VideoQueue.CAPACITY; i++) put(q, false, i * 1000);
        assertTrue(q.epoch() > 0); assertNull(q.poll(0));
        put(q, false, 20000); assertNull(q.poll(0));
        put(q, true, 30000); assertTrue(q.poll(0).key());
    }
    @Test public void ageLimitResyncsInsteadOfAccumulatingDelay() throws Exception {
        VideoQueue q = new VideoQueue(); put(q, true, 0); put(q, false, 300000);
        assertNull(q.poll(0)); put(q, true, 310000); assertEquals(310000, q.poll(0).atUs());
    }
    @Test public void closeWakesAndRejectsNewWork() throws Exception {
        VideoQueue q = new VideoQueue(); q.close(); put(q, true, 0); assertNull(q.poll(100));
    }
    @Test public void missingTerminalDoesNotMergeNextPicture() {
        AnnexB a = new AnnexB(); byte[] first = new byte[1460]; first[3] = 1; first[4] = 0x65; first[5] = (byte) 0x80;
        assertNull(a.packet(first, first.length, 0));
        byte[] next = {0,0,0,1,0x41,(byte) 0x80,23};
        assertArrayEquals(next, a.packet(next, next.length, 33)); assertTrue(a.consumeDiscontinuity()); assertFalse(a.consumeDiscontinuity());
    }
    @Test public void timedOutFragmentRecoversAtFreshKeyframe() {
        AnnexB a = new AnnexB(); byte[] first = new byte[1460]; first[3] = 1; first[4] = 0x41; first[5] = (byte) 0x80;
        a.packet(first, first.length, 0); a.expire(200); assertTrue(a.consumeDiscontinuity());
        byte[] next = {0,0,0,1,0x65,(byte) 0x80,23}; assertArrayEquals(next, a.packet(next, next.length, 210));
    }
    @Test public void nalBoundaryBetweenFragmentsIsNotAlwaysNewPicture() {
        AnnexB a = new AnnexB(); byte[] first = new byte[1460]; first[3] = 1; first[4] = 0x41; first[5] = (byte) 0x80;
        a.packet(first, first.length, 0);
        byte[] continuation = {0,0,0,1,0x41,0x40,23}; // first_mb_in_slice > 0: same picture's next slice
        assertEquals(1467, a.packet(continuation, continuation.length, 1).length); assertFalse(a.consumeDiscontinuity());
    }
    @Test public void malformedSpsCannotAllocateOrLoopUnbounded() {
        assertNull(H264Size.read(new byte[]{0,0,0,1,0x67}));
        assertNull(H264Size.read(new byte[200])); assertNull(H264Size.read(new byte[0]));
    }
    @Test public void previewPressureReducesOnlyOptionalWorkWithHysteresis() {
        PreviewBudget budget = new PreviewBudget(); budget.update(1000, 30, 10, 5);
        assertEquals(200, budget.aiIntervalMs()); assertEquals(100, budget.recordingIntervalMs());
        budget.update(1100, 20, 10, 5); assertEquals(400, budget.aiIntervalMs()); assertEquals(200, budget.recordingIntervalMs());
        budget.update(2500, 30, 10, 5); assertEquals(400, budget.aiIntervalMs());
        budget.update(3200, 30, 10, 5); assertEquals(200, budget.aiIntervalMs());
    }
    @Test public void queueDelayOrExpensiveCopyAlsoReducesOptionalWork() {
        PreviewBudget budget = new PreviewBudget(); budget.update(1000, 30, 150, 1); assertEquals(200, budget.recordingIntervalMs());
        budget.update(4000, 30, 1, 80); assertEquals(400, budget.aiIntervalMs());
        budget.update(7000, 0, 1, 1); assertEquals(100, budget.recordingIntervalMs());
    }
}
