package id.zekken.moontopia.core;

/** Prioritizes actual presented video over inference; pure host-testable policy. */
public final class PersonPreviewBudget {
    public static final long RECOVERY_MS=2000;
    private int level;
    private long healthySince=-1,lastNow=-1;
    public void update(double fps,int queueDepth,long now){
        if(lastNow>=0&&now<lastNow)healthySince=-1;
        lastNow=now;
        boolean measured=Double.isFinite(fps)&&fps>=0;
        int requested;
        if(queueDepth>=8||(measured&&fps<15))requested=2;
        else if(queueDepth>=3||(measured&&fps<24))requested=1;
        else if(queueDepth<=1&&(!measured||fps>=26))requested=0;
        else requested=Math.max(1,level==2?1:level);
        if(requested>level){level=requested;healthySince=-1;}
        else if(requested<level){
            if(healthySince<0)healthySince=now;
            if(now>=healthySince&&now-healthySince>=RECOVERY_MS){level=requested;healthySince=-1;}
        }else healthySince=-1;
    }
    public boolean allowed(){return level<2;}
    public int level(){return level;}
    public long intervalFloorMs(){return level==0?500:level==1?1000:2000;}
}
