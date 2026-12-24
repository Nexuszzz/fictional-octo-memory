import id.zekken.moontopia.core.HevcStream;
import id.zekken.moontopia.core.NeoVideo;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Deterministic host regressions for video ordering; no sockets or Android APIs. */
public final class VideoOrderTests {
    private static int checks;
    private static final byte[] CONFIG = {
        0,0,0,1,0x40,1,0x11,
        0,0,0,1,0x42,1,0x22,
        0,0,0,1,0x44,1,0x33
    };

    private static final class Pipeline {
        final List<HevcStream.Frame> emitted = new ArrayList<>();
        final HevcStream stream = new HevcStream(emitted::add);
        final NeoVideo video = new NeoVideo(stream);

        void frame(int id, boolean key, boolean configuration, long at) {
            video.accept(fragment(id,0,1,picture(id,key,configuration)),at);
        }

        void order(String label, int... ids) {
            int[] actual = new int[emitted.size()];
            for (int i=0;i<actual.length;i++) {
                byte[] data=emitted.get(i).data;
                actual[i]=data[data.length-1]&255;
            }
            check(Arrays.equals(actual,ids),label+": expected "+Arrays.toString(ids)+", got "+Arrays.toString(actual));
        }
    }

    public static void main(String[] args) {
        completeFramesWaitForEarlierId();
        partialFramesDrainById();
        wholeFrameLossRequiresRandomAccess();
        frameIdWrapOrdersCorrectly();
        duplicateAndLateFramesAreIgnored();
        partialFrameLossKeepsQueuedKeyframe();
        System.out.println("PASS: "+checks+" video ordering/loss checks; synthetic HEVC, no radio or MediaCodec.");
    }

    private static void completeFramesWaitForEarlierId() {
        Pipeline p=new Pipeline();
        p.frame(1,true,true,1000);
        p.frame(3,false,false,1010);
        p.order("complete frame 3 waits for missing frame 2",1);
        p.video.expire(1189);
        p.order("missing frame stays within 180ms reorder window",1);
        p.frame(2,false,false,1189);
        p.order("1,3,2 arrival emits 1,2,3",1,2,3);
        check(p.video.dropped==0,"reordering without loss does not count a drop");
        check(Arrays.equals(p.emitted.get(2).data,picture(3,false,false)),"reordering preserves complete access-unit bytes");
    }

    private static void partialFramesDrainById() {
        Pipeline p=new Pipeline();
        p.frame(1,true,true,2000);
        byte[] third=picture(3,false,false);
        p.video.accept(fragment(3,0,2,Arrays.copyOf(third,4)),2010);
        p.frame(2,false,false,2020);
        p.order("complete frame 2 passes an incomplete later frame",1,2);
        p.video.accept(fragment(3,1,2,Arrays.copyOfRange(third,4,third.length)),2030);
        p.order("fragment first-arrival order does not reverse references",1,2,3);
        check(Arrays.equals(p.emitted.get(2).data,third),"fragment concatenation preserves exact bytes");
        check(p.video.dropped==0,"cross-frame fragment reordering does not count a drop");
    }

    private static void wholeFrameLossRequiresRandomAccess() {
        Pipeline p=new Pipeline();
        p.frame(1,true,true,3000);
        p.frame(3,false,false,3010);
        p.video.expire(3189);
        p.order("whole-frame gap waits before deadline",1);
        p.video.expire(3191);
        p.order("dependent picture after lost frame is not emitted",1);
        check(p.video.dropped>=1,"entirely absent frame is counted as loss");
        check(p.stream.waiting(),"whole-frame gap restores HEVC random-access gate");
        p.frame(4,false,false,3192);
        p.order("additional dependent picture remains gated",1);
        p.frame(5,true,false,3193);
        p.order("next random-access picture recovers using cached configuration",1,5);
        check(!p.stream.waiting(),"new keyframe clears recovery gate");
        check(p.emitted.get(1).keyframe,"recovery output retains keyframe metadata");
    }

    private static void frameIdWrapOrdersCorrectly() {
        Pipeline p=new Pipeline();
        p.frame(254,true,true,4000);
        p.frame(0,false,false,4010);
        p.order("wrapped frame 0 waits for 255",254);
        p.frame(255,false,false,4020);
        p.order("254,0,255 arrival follows modular order",254,255,0);
        p.frame(1,false,false,4030);
        p.order("stream continues past frame-ID wrap",254,255,0,1);
        check(p.video.dropped==0,"frame-ID wrap is not reported as loss");
    }

    private static void duplicateAndLateFramesAreIgnored() {
        Pipeline p=new Pipeline();
        p.frame(1,true,true,5000);
        byte[] second=picture(2,false,false);
        byte[] tail=fragment(2,1,2,Arrays.copyOfRange(second,4,second.length));
        p.video.accept(tail,5010);
        p.video.accept(tail,5011);
        p.order("duplicate tail cannot complete a partial frame",1);
        p.video.accept(fragment(2,0,2,Arrays.copyOf(second,4)),5012);
        p.order("duplicate fragment is assembled once",1,2);
        p.frame(2,false,false,5013);
        p.frame(1,true,true,5014);
        p.frame(0,false,false,5015);
        p.order("complete duplicates and old frames are ignored",1,2);
        p.frame(3,false,false,5016);
        p.order("late frames cannot move completed ID backwards",1,2,3);
        check(p.video.dropped==0,"duplicates and rejected late frames do not break decoding");
        check(!p.stream.waiting(),"duplicates do not spuriously require another keyframe");

        Pipeline wrapped=new Pipeline();
        wrapped.frame(254,true,true,5100);
        wrapped.frame(255,false,false,5101);
        wrapped.frame(0,false,false,5102);
        wrapped.frame(255,false,false,5103);
        wrapped.frame(254,true,true,5104);
        wrapped.frame(0,false,false,5105);
        wrapped.frame(1,false,false,5106);
        wrapped.order("late pre-wrap IDs stay rejected after wrap",254,255,0,1);
        check(wrapped.video.dropped==0,"late pre-wrap frames do not create a gap");
    }

    private static void partialFrameLossKeepsQueuedKeyframe() {
        Pipeline p=new Pipeline();
        p.frame(1,true,true,6000);
        byte[] second=picture(2,false,false);
        p.video.accept(fragment(2,0,2,Arrays.copyOf(second,4)),6010);
        p.frame(3,true,false,6020);
        p.video.expire(6189);
        p.order("incomplete older frame blocks later key before deadline",1);
        // A delayed expiry must retain an already complete keyframe even when
        // both the incomplete frame and queued key are older than the deadline.
        p.video.expire(6500);
        p.order("expired partial frame releases queued complete keyframe",1,3);
        check(p.video.dropped>=1,"partial frame is counted as loss");
        check(!p.stream.waiting(),"queued keyframe recovers immediately after partial loss");
        p.frame(4,false,false,6501);
        p.order("dependent picture after queued keyframe is decoded",1,3,4);
    }

    private static byte[] picture(int marker, boolean key, boolean configuration) {
        // Only NAL boundaries/types are parsed by HevcStream. These generated
        // fixtures deliberately do not claim to be MediaCodec-decodable video.
        byte[] nal={0,0,0,1,(byte)(key?0x26:0x02),1,(byte)0x80,(byte)marker};
        if(!configuration)return nal;
        byte[] result=Arrays.copyOf(CONFIG,CONFIG.length+nal.length);
        System.arraycopy(nal,0,result,CONFIG.length,nal.length);
        return result;
    }

    private static byte[] fragment(int id, int part, int count, byte[] data) {
        byte[] packet=new byte[20+data.length];
        packet[6]=2;
        packet[16]=(byte)id;
        packet[17]=(byte)(count|((part&1)<<7));
        packet[18]=(byte)(part>>>1);
        packet[19]=(byte)(part>>>9);
        System.arraycopy(data,0,packet,20,data.length);
        return packet;
    }

    private static void check(boolean condition, String message) {
        checks++;
        if(!condition)throw new AssertionError(message);
    }
}
