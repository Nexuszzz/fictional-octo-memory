package id.naufal.tellotouch;
import id.naufal.tellotouch.video.*;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;

public final class FpvOptimizationTest {
    @Test public void headersAreScannedWithoutCopyingSlicePayloads(){
        byte[] au={0,0,0,1,0x67,12,23,0,0,1,0x68,34,0,0,0,1,0x65,45,56};
        AnnexB.Picture p=AnnexB.inspect(au);assertTrue(p.key());assertTrue(p.vcl());
        assertArrayEquals(new byte[]{0,0,0,1,0x67,12,23},p.sps());assertArrayEquals(new byte[]{0,0,1,0x68,34},p.pps());
        au[5]=99;assertEquals(12,p.sps()[5]);
        AnnexB.Picture delta=AnnexB.inspect(new byte[]{0,0,1,0x41,8,7});assertFalse(delta.key());assertTrue(delta.vcl());assertNull(delta.sps());
    }
    @Test public void malformedOrConfigurationOnlyUnitsAreNotPictures(){
        for(byte[] data:new byte[][]{new byte[0],{0,0,1},{0,0,0,1},{5,4,3}}){AnnexB.Picture p=AnnexB.inspect(data);assertFalse(p.key());assertFalse(p.vcl());}
        AnnexB.Picture config=AnnexB.inspect(new byte[]{0,0,1,0x67,1});assertNotNull(config.sps());assertFalse(config.vcl());
    }
    @Test public void inspectMatchesOriginalParserAcrossMixedNalPrefixes(){
        Random random=new Random(41);
        for(int run=0;run<100;run++){
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();boolean key=false,vcl=false;
            for(int n=0;n<6;n++){int type=new int[]{7,8,1,5,9,6}[random.nextInt(6)];if(random.nextBoolean())bytes.write(0);bytes.write(0);bytes.write(0);bytes.write(1);bytes.write(type);for(int k=0;k<50;k++)bytes.write(20+random.nextInt(200));key|=type==5;vcl|=type==1||type==5;}
            AnnexB.Picture p=AnnexB.inspect(bytes.toByteArray());assertEquals(key,p.key());assertEquals(vcl,p.vcl());
            byte[] sps=null,pps=null;for(byte[] nal:AnnexB.nals(bytes.toByteArray())){if(AnnexB.type(nal)==7)sps=nal;if(AnnexB.type(nal)==8)pps=nal;}assertArrayEquals(sps,p.sps());assertArrayEquals(pps,p.pps());
        }
    }
    @Test public void loadBudgetPreservesFeaturesButBoundsHeavyWork(){
        PreviewBudget b=new PreviewBudget();b.update(1000,30,1,1,70,0,33);assertEquals(200,b.aiIntervalMs());assertEquals(100,b.recordingIntervalMs());
        b.update(1100,30,1,1,190,0,33);assertEquals(400,b.aiIntervalMs());assertEquals(200,b.recordingIntervalMs());
        b.update(1200,30,1,1,70,3,33);assertEquals(600,b.aiIntervalMs());assertEquals(250,b.recordingIntervalMs());
        b.update(2500,30,1,1,70,0,33);assertEquals(2,b.level());
        b.update(3300,30,1,1,70,0,33);assertEquals(0,b.level());assertEquals(100,b.recordingIntervalMs());
        b.update(3400,30,1,1,70,0,180);assertEquals(1,b.level());
    }
    @Test public void frameTimingExposesTailLatencyAndResetsBetweenPhases(){
        FrameTiming timing=new FrameTiming();long at=1000000000;timing.frame(at);
        for(int n=0;n<99;n++){at+=33000000;timing.frame(at);}at+=250000000;timing.frame(at);
        FrameTiming.Snapshot s=timing.snapshot();assertEquals(100,s.samples());assertEquals(33,s.p95Ms());assertEquals(33,s.p99Ms());assertEquals(250,s.maxMs());assertEquals(1,s.gapsOver100Ms());
        timing.reset();assertEquals(0,timing.snapshot().samples());
    }
    @Test public void timingWindowIsBoundedAndIgnoresBackwardsIntervals(){
        FrameTiming timing=new FrameTiming();for(int i=1;i<=1200;i++)timing.frame(i*33000000L);assertEquals(1024,timing.snapshot().samples());assertEquals(33,timing.snapshot().maxMs());
        timing.frame(1);assertEquals(1024,timing.snapshot().samples());timing.frame(1201*33000000L);assertEquals(33,timing.snapshot().maxMs());
    }
}
