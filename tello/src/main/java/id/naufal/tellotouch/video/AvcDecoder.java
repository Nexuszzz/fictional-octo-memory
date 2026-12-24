package id.naufal.tellotouch.video;

import android.media.*;
import android.os.*;
import android.view.Surface;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;

/** Prefer supported hardware decoders, request low latency only where advertised, retain fallbacks. */
public final class AvcDecoder {
    private record Candidate(String name,boolean hardware,boolean lowLatency,int rank){}
    public record Started(MediaCodec codec,String description){}
    private AvcDecoder(){}
    public static Started start(int width,int height,byte[] sps,byte[] pps,Surface surface,
            MediaCodec.OnFrameRenderedListener listener,Handler handler)throws IOException{
        return start(width,height,sps,pps,surface,listener,handler,Collections.emptySet(),false);
    }
    public static Started start(int width,int height,byte[] sps,byte[] pps,Surface surface,
            MediaCodec.OnFrameRenderedListener listener,Handler handler,Set<String> excluded,boolean compatibility)throws IOException{
        List<Candidate> candidates=new ArrayList<>();
        try{
            for(MediaCodecInfo info:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()){
                if(info.isEncoder())continue;
                if(excluded.contains(info.getName()))continue;
                try{
                    MediaCodecInfo.CodecCapabilities caps=info.getCapabilitiesForType("video/avc");
                    if(!caps.getVideoCapabilities().isSizeSupported(width,height))continue;
                    boolean hardware=Build.VERSION.SDK_INT>=29&&info.isHardwareAccelerated();
                    boolean low=Build.VERSION.SDK_INT>=30&&caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency);
                    candidates.add(new Candidate(info.getName(),hardware,low,hardware?(low?0:1):2));
                }catch(IllegalArgumentException ignored){}
            }
        }catch(RuntimeException ignored){}
        candidates.sort(Comparator.comparingInt(Candidate::rank));
        // A final platform-selected attempt preserves support on incomplete vendor codec lists.
        candidates.add(new Candidate("",false,false,3));
        Exception last=null;
        for(Candidate candidate:candidates)for(int attempt=0;attempt<(candidate.lowLatency&&!compatibility?2:1);attempt++){
            MediaCodec codec=null;boolean low=candidate.lowLatency&&!compatibility&&attempt==0;
            try{
                MediaFormat format=MediaFormat.createVideoFormat("video/avc",width,height);
                format.setByteBuffer("csd-0",ByteBuffer.wrap(sps));format.setByteBuffer("csd-1",ByteBuffer.wrap(pps));
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,2*1024*1024);
                if(low)format.setInteger(MediaFormat.KEY_LOW_LATENCY,1);
                codec=candidate.name.isEmpty()?MediaCodec.createDecoderByType("video/avc"):MediaCodec.createByCodecName(candidate.name);
                if(excluded.contains(codec.getName())){codec.release();continue;}
                codec.configure(format,surface,null,0);codec.setOnFrameRenderedListener(listener,handler);codec.start();
                boolean actualHardware=Build.VERSION.SDK_INT>=29&&codec.getCodecInfo().isHardwareAccelerated();
                String text=codec.getName()+" hw="+actualHardware+" lowLatencyRequested="+low;
                android.util.Log.i("TelloVideo","Decoder "+text);return new Started(codec,text);
            }catch(IOException|RuntimeException failure){last=failure;if(codec!=null)try{codec.release();}catch(RuntimeException ignored){}}
        }
        throw new IOException("No usable AVC decoder",last);
    }
}
