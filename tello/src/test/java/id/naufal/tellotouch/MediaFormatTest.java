package id.naufal.tellotouch;

import id.naufal.tellotouch.media.CaptureMode;
import id.naufal.tellotouch.media.RawClip;
import id.naufal.tellotouch.video.AnnexB;
import org.junit.Test;
import static org.junit.Assert.*;

public final class MediaFormatTest {
    @Test public void formatsHaveIndependentOutputs() {
        assertTrue(CaptureMode.ASLI.original); assertFalse(CaptureMode.ASLI.annotated);
        assertFalse(CaptureMode.AI.original); assertTrue(CaptureMode.AI.annotated);
        assertTrue(CaptureMode.KEDUANYA.original && CaptureMode.KEDUANYA.annotated);
        assertEquals(CaptureMode.KEDUANYA, CaptureMode.KEDUANYA.next().next().next());
    }
    @Test public void codecConfigIsNotRepeatedAsVideoSamples() {
        byte[] au = {0,0,0,1,0x67,1, 0,0,1,0x68,2, 0,0,0,1,0x09,3, 0,0,1,0x65,4,5};
        byte[] sample = RawClip.sample(au);
        assertEquals(2, AnnexB.nals(sample).size());
        assertEquals(9, AnnexB.type(AnnexB.nals(sample).get(0)));
        assertEquals(5, AnnexB.type(AnnexB.nals(sample).get(1)));
        for (byte[] nal : AnnexB.nals(sample)) assertArrayEquals(new byte[]{0,0,0,1}, java.util.Arrays.copyOf(nal, 4));
        assertEquals(5, sample[sample.length - 1]);
    }
    @Test public void smallCameraNalGetsFullMuxerPrefix() {
        assertArrayEquals(new byte[]{0,0,0,1,0x41,0}, RawClip.sample(new byte[]{0,0,1,0x41,0}));
    }
}
