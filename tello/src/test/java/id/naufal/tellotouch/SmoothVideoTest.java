package id.naufal.tellotouch;

import id.naufal.tellotouch.video.*;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

/** 1.8.3: packet loss must not freeze the preview in smooth mode; strict mode keeps 1.8.2 behaviour. */
public final class SmoothVideoTest {
    private static byte[] slice(int type, int length, boolean firstMb) {
        byte[] b = new byte[length]; Arrays.fill(b, (byte) 42);
        b[0] = 0; b[1] = 0; b[2] = 0; b[3] = 1; b[4] = (byte) type; b[5] = (byte) (firstMb ? 0x80 : 0x40); return b;
    }
    private static byte[] fill(int length) { byte[] b = new byte[length]; Arrays.fill(b, (byte) 42); return b; }
    private static void put(VideoQueue q, boolean key, long at) { q.offer(new byte[]{1}, new byte[]{7}, new byte[]{8}, key, at); }

    @Test public void lostTerminalKeepsPreviousPictureForDecoder() {
        AnnexB a = new AnnexB(); byte[] first = slice(0x41, 1460, true);
        assertNull(a.packet(first, 1460, 0)); assertNull(a.packet(fill(1460), 1460, 1));
        byte[] next = slice(0x41, 300, true);
        assertArrayEquals(next, a.packet(next, next.length, 33));
        byte[] kept = a.takeFlushed(); assertNotNull(kept); assertEquals(2920, kept.length);
        assertTrue(a.consumeDiscontinuity()); assertNull(a.takeFlushed());
    }
    @Test public void pictureExactlyMultipleOf1460IsNotLost() {
        AnnexB a = new AnnexB(); byte[] whole = slice(0x65, 1460, true);
        assertNull(a.packet(whole, 1460, 0)); // no short terminal datagram follows this picture
        byte[] next = slice(0x41, 500, true); assertArrayEquals(next, a.packet(next, next.length, 33));
        assertArrayEquals(whole, a.takeFlushed());
    }
    @Test public void configurationWithoutSliceStillJoinsNextPicture() {
        AnnexB a = new AnnexB(); byte[] config = new byte[1460]; Arrays.fill(config, (byte) 42);
        config[0] = 0; config[1] = 0; config[2] = 0; config[3] = 1; config[4] = 0x67;
        assertNull(a.packet(config, 1460, 0));
        byte[] idr = slice(0x65, 400, true); assertEquals(1860, a.packet(idr, idr.length, 1).length);
        assertNull(a.takeFlushed()); assertFalse(a.consumeDiscontinuity());
    }
    @Test public void idleStallFlushesPartialPictureAndDropsLateFragments() {
        AnnexB a = new AnnexB(); assertNull(a.packet(slice(0x41, 1460, true), 1460, 0));
        a.expire(130); assertEquals(1460, a.takeFlushed().length); assertTrue(a.consumeDiscontinuity());
        assertNull(a.packet(fill(300), 300, 140)); // late tail of the flushed picture is not glued onto anything
        assertNull(a.takeFlushed());
        byte[] fresh = slice(0x41, 200, true); assertArrayEquals(fresh, a.packet(fresh, fresh.length, 160));
    }
    @Test public void resetClearsFlushedPicture() {
        AnnexB a = new AnnexB(); a.packet(slice(0x41, 1460, true), 1460, 0); a.expire(200); a.reset(); assertNull(a.takeFlushed());
    }
    @Test public void smoothOverflowDropsOldestInsteadOfWaitingForKey() throws Exception {
        VideoQueue q = new VideoQueue(); q.smooth(true); put(q, true, 0);
        for (int i = 1; i <= VideoQueue.CAPACITY + 2; i++) put(q, false, i * 1000);
        assertEquals(0, q.epoch()); assertFalse(q.waitingKey()); assertEquals(VideoQueue.CAPACITY, q.size());
        VideoQueue.Unit head = q.poll(0); assertFalse(head.key()); assertEquals(3000, head.atUs());
        assertEquals(3, q.damaged());
    }
    @Test public void smoothStaleUnitsAreTrimmedWithoutGopReset() throws Exception {
        VideoQueue q = new VideoQueue(); q.smooth(true); put(q, true, 0); put(q, false, 33000); put(q, false, 400000);
        assertEquals(0, q.epoch()); assertEquals(1, q.size()); assertEquals(400000, q.poll(0).atUs());
    }
    @Test public void smoothNewKeyframeReplacesBacklog() throws Exception {
        VideoQueue q = new VideoQueue(); q.smooth(true); put(q, true, 0); put(q, false, 33000); put(q, true, 66000);
        assertEquals(1, q.size()); assertTrue(q.poll(0).key()); assertEquals(0, q.damaged());
    }
    @Test public void smoothStillRequiresFirstKeyframe() throws Exception {
        VideoQueue q = new VideoQueue(); q.smooth(true); put(q, false, 0); assertNull(q.poll(0));
        put(q, true, 1000); put(q, false, 2000); assertTrue(q.poll(0).key()); assertFalse(q.poll(0).key());
    }
    @Test public void skipToRecentKeyNeverResetsWhenNoKeyQueued() throws Exception {
        VideoQueue q = new VideoQueue(); q.smooth(true); put(q, true, 0); assertTrue(q.poll(0).key());
        put(q, false, 33000); assertFalse(q.skipToRecentKey(40000)); assertFalse(q.waitingKey()); assertEquals(1, q.size());
        put(q, true, 66000); put(q, false, 99000); assertTrue(q.skipToRecentKey(100000)); assertTrue(q.poll(0).key());
    }
    @Test public void strictQueueKeeps182Behaviour() throws Exception {
        VideoQueue q = new VideoQueue(); assertFalse(q.smooth()); put(q, true, 0);
        for (int i = 1; i <= VideoQueue.CAPACITY; i++) put(q, false, i * 1000);
        assertTrue(q.waitingKey()); assertNull(q.poll(0));
    }
}
