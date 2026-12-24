package id.naufal.tellotouch;

import id.naufal.tellotouch.ai.BoxMath;
import id.naufal.tellotouch.core.*;
import id.naufal.tellotouch.media.AnnotatedProfile;
import id.naufal.tellotouch.video.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import org.junit.Test;
import static org.junit.Assert.*;

public final class FpvRecoveryTest {
    @Test public void widePreviewAndBoxesUseCenteredCropWithoutDistortion() {
        BoxMath.Fit f=PreviewLayout.transform(2400,1080,960,720,PreviewLayout.Mode.FILL);
        assertEquals(0,f.left(),.01);assertEquals(-360,f.top(),.01);
        assertEquals(2400,f.width(),.01);assertEquals(1800,f.height(),.01);
        assertEquals(1200,f.left()+.5f*f.width(),.01);assertEquals(540,f.top()+.5f*f.height(),.01);
        assertEquals(f.width()/960,f.height()/720,.001);
        // A detection in the upper fifth is outside the crop; coordinates must not be clamped into view.
        assertTrue(f.top()+.1f*f.height()<0);
    }
    @Test public void wholeFrameAndStretchRemainAvailableInBothOrientations() {
        BoxMath.Fit fit=PreviewLayout.transform(2400,1080,960,720,PreviewLayout.Mode.FIT);
        assertEquals(480,fit.left(),.01);assertEquals(0,fit.top(),.01);assertEquals(1440,fit.width(),.01);assertEquals(1080,fit.height(),.01);
        BoxMath.Fit stretch=PreviewLayout.transform(2400,1080,960,720,PreviewLayout.Mode.STRETCH);
        assertEquals(new BoxMath.Fit(0,0,2400,1080),stretch);
        BoxMath.Fit portrait=PreviewLayout.transform(1080,2400,960,720,PreviewLayout.Mode.FILL);
        assertEquals(-1060,portrait.left(),.01);assertEquals(0,portrait.top(),.01);
        assertEquals(PreviewLayout.Mode.FILL,PreviewLayout.Mode.read("unknown"));
        assertEquals(PreviewLayout.Mode.FILL,PreviewLayout.Mode.read(null));
    }
    @Test(expected=IllegalArgumentException.class) public void previewRejectsInvalidDimensions() {
        PreviewLayout.transform(0,1080,960,720,PreviewLayout.Mode.FILL);
    }
    @Test public void refreshOnlyWhenPacketsStopForThreeSecondsWithCooldown() {
        StreamRecovery s=new StreamRecovery();
        assertNull(s.poll(1000,0,0));assertNull(s.poll(3199,0,0)); // startup grace
        assertNull(s.poll(3999,0,0));assertTrue(s.poll(4000,0,0).contains("paket")); // nothing ever arrived for 3 s
        assertNull(s.poll(9999,0,0));assertNotNull(s.poll(10000,0,0)); // 6 s cooldown
        // 1.8.5: frames stuck but packets still flowing never restarts the drone stream.
        for(long t=16000;t<40000;t+=100)assertNull(s.poll(t,5,t-50));
        assertNull(s.poll(42999,5,40000));assertNotNull(s.poll(43001,5,40000));
    }
    @Test public void decoderIsRebuiltOnlyWhenReallyStuckInSmoothMode() {
        assertFalse(DecoderWatch.stalled(true,1600,10,0));   // waiting for a keyframe after damage is normal
        assertFalse(DecoderWatch.stalled(true,4900,10,1));
        assertTrue(DecoderWatch.stalled(true,1600,10,2));    // two keyframes in, still no picture
        assertTrue(DecoderWatch.stalled(true,5100,10,0));
        assertFalse(DecoderWatch.stalled(true,9000,800,5));  // no input at all: not the decoder
        assertTrue(DecoderWatch.stalled(false,1600,10,0));   // strict mode keeps the 1.8.2 rule
        assertFalse(DecoderWatch.stalled(false,1400,10,0));
    }
    @Test public void healthyStreamNeverRequestsRefresh() {
        StreamRecovery s=new StreamRecovery();for(int n=0;n<300;n++)assertNull(s.poll(1000+n*100,3*n,1000+n*100));
    }
    private static void put(VideoQueue q,boolean key,long at) {q.offer(new byte[]{1},new byte[]{7},new byte[]{8},key,at);}
    @Test public void decoderRecoveryRetainsNewestRecentIdrAndFollowingReferences() throws Exception {
        VideoQueue q=new VideoQueue();put(q,true,1000);put(q,false,34000);put(q,true,67000);put(q,false,100000);
        long epoch=q.epoch();q.recoverAtKey(120000);assertEquals(epoch+1,q.epoch());assertFalse(q.waitingKey());
        VideoQueue.Unit key=q.poll(0);assertTrue(key.key());assertEquals(67000,key.atUs());assertEquals(q.epoch(),key.epoch());
        assertEquals(100000,q.poll(0).atUs());assertNull(q.poll(0));assertEquals(2,q.dropped());
    }
    @Test public void staleOrMissingIdrRequiresFreshIdrAfterRecovery() throws Exception {
        VideoQueue q=new VideoQueue();put(q,true,0);q.recoverAtKey(300000);assertTrue(q.waitingKey());assertNull(q.poll(0));
        put(q,false,310000);assertNull(q.poll(0));put(q,true,320000);assertTrue(q.poll(0).key());
        put(q,false,350000);q.recoverAtKey(360000);assertTrue(q.waitingKey());assertNull(q.poll(0));
    }
    @Test public void progressingLargeIdrMaySpanMoreThan150ms() {
        AnnexB a=new AnnexB();byte[] fragment=new byte[1460];fragment[3]=1;fragment[4]=0x65;fragment[5]=(byte)0x80;
        assertNull(a.packet(fragment,1460,0));fragment=new byte[1460];Arrays.fill(fragment,(byte)42);
        assertNull(a.packet(fragment,1460,100));assertNull(a.packet(fragment,1460,200));
        byte[] tail={42,42,42};assertEquals(4383,a.packet(tail,tail.length,250).length);assertFalse(a.consumeDiscontinuity());
    }
    @Test public void activeButUnboundedOrIdleAssembliesStillExpire() {
        AnnexB a=new AnnexB();byte[] data=new byte[1460];Arrays.fill(data,(byte)42);
        for(int n=0;n<=5;n++)assertNull(a.packet(data,1460,n*100));a.expire(501);assertTrue(a.consumeDiscontinuity());
        a.reset();a.packet(data,1460,1000);a.expire(1121);assertTrue(a.consumeDiscontinuity());
        byte[] fresh={0,0,0,1,0x65,(byte)0x80,42};assertArrayEquals(fresh,a.packet(fresh,fresh.length,1130));
    }
    @Test public void annotatedProfilesKeepSmoothDefaultAndDetailChoice() {
        assertEquals(AnnotatedProfile.SMOOTH,AnnotatedProfile.read(null));assertEquals(AnnotatedProfile.SMOOTH,AnnotatedProfile.read("old"));
        assertEquals(640,AnnotatedProfile.SMOOTH.side);assertEquals(960,AnnotatedProfile.SMOOTH.next().side);
        assertTrue(AnnotatedProfile.SMOOTH.intervalMs>=125);assertTrue(AnnotatedProfile.DETAIL.intervalMs>=200);
    }
    private static void await(BooleanSupplier done) throws Exception {
        long end=System.nanoTime()+2_000_000_000L;while(!done.getAsBoolean()&&System.nanoTime()<end)Thread.sleep(2);assertTrue("worker timed out",done.getAsBoolean());
    }
    private static final class Fake implements Transport {
        final List<String> commands=new CopyOnWriteArrayList<>();Listener listener;
        volatile boolean airborne;
        public void connect(Listener l){listener=l;}
        public void send(String command){commands.add(command);if(command.equals("takeoff"))airborne=true;}
        public void step(long now,double dt){if(listener!=null)listener.telemetry(new Telemetry(90,airborne?75:0,0,30,now));}
        public boolean simulator(){return false;}public void close(){}
    }
    @Test public void streamRefreshKeepsRcFlowAndIsRateLimited() throws Exception {
        AtomicLong now=new AtomicLong(1000);Fake fake=new Fake();
        try(ControlSession s=new ControlSession(now::get)){
            assertFalse(s.refreshVideo());assertTrue(s.connect(fake));await(()->s.policy.sdkReady()&&s.policy.telemetry()!=null);
            s.arm();s.takeoff();await(()->s.policy.phase()==FlightPolicy.Phase.FLYING);s.key("test",InputState.Key.W,true);
            await(()->s.output().pitch()>0);int before=fake.commands.size();assertTrue(s.refreshVideo());assertFalse(s.refreshVideo());
            await(()->fake.commands.subList(before,fake.commands.size()).contains("streamon"));
            assertFalse("1.8.5 never stops a running stream",fake.commands.contains("streamoff"));
            int on=fake.commands.lastIndexOf("streamon");await(()->fake.commands.size()>on+2);
            assertTrue(fake.commands.subList(on+1,fake.commands.size()).stream().anyMatch(x->x.equals("rc 0 25 0 0")));
            now.set(6999);assertFalse(s.refreshVideo());now.set(7000);s.heartbeat();assertTrue(s.refreshVideo());
        }
    }
    @Test public void refreshGoesOnlyToTheCurrentTransport() throws Exception {
        Fake first=new Fake(),second=new Fake();try(ControlSession s=new ControlSession(()->1000L)){
            assertTrue(s.connect(first));await(()->s.policy.sdkReady()&&!s.connecting());assertTrue(s.refreshVideo());
            await(()->first.commands.contains("streamon"));assertTrue(s.connect(second));await(()->s.policy.sdkReady()&&!s.connecting());
            Thread.sleep(180);assertFalse(second.commands.contains("streamon"));assertFalse(first.commands.contains("streamoff"));
        }
    }
    @Test public void backgroundBlocksRefresh() throws Exception {
        Fake fake=new Fake();try(ControlSession s=new ControlSession(()->1000L)){
            assertTrue(s.connect(fake));await(()->s.policy.sdkReady()&&!s.connecting());s.foreground(false);Thread.sleep(120);
            assertFalse(s.refreshVideo());assertFalse(fake.commands.contains("streamon"));
        }
    }
}
