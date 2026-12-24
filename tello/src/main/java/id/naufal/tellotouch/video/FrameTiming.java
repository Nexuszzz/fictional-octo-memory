package id.naufal.tellotouch.video;
import java.util.Arrays;

/** Actual MediaCodec presentation timestamp gaps, not camera-to-display latency. Bounded rolling window. */
public final class FrameTiming {
    public record Snapshot(int samples,long p95Ms,long p99Ms,long maxMs,int gapsOver100Ms){}
    private final long[] gaps=new long[1024];private int size,next;private long previous;
    public synchronized void frame(long atNs){
        if(atNs<=0||previous>0&&atNs<=previous)return;
        if(previous>0&&atNs>previous){gaps[next]=(atNs-previous)/1000000;next=(next+1)%gaps.length;size=Math.min(gaps.length,size+1);}previous=atNs;
    }
    public synchronized void reset(){size=next=0;previous=0;}
    public synchronized Snapshot snapshot(){
        if(size==0)return new Snapshot(0,0,0,0,0);
        long[] values=Arrays.copyOf(gaps,size);Arrays.sort(values);int over=0;for(long n:values)if(n>100)over++;
        return new Snapshot(size,values[(int)Math.ceil(size*.95)-1],values[(int)Math.ceil(size*.99)-1],values[size-1],over);
    }
}
