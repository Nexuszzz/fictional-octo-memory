package id.naufal.tellotouch.video;

/** Prefer a responsive preview over maximum analysis/annotation rate. Short hysteresis avoids oscillation. */
public final class PreviewBudget {
    private long limitedUntil;
    private int level;
    public void update(long now, int previewFps, long queueMs, long copyMs) {
        update(now,previewFps,queueMs,copyMs,0,0,0);
    }
    /** Android thermal status values: 0 none, 1 light, 2 moderate, 3 severe. */
    public void update(long now,int fps,long queueMs,long copyMs,long inferenceMs,int thermal,long frameGapMs){
        int pressure=(thermal>=3||(fps>0&&fps<20)||queueMs>160||copyMs>100||inferenceMs>350)?2:
            (thermal>=2||(fps>0&&fps<26)||queueMs>80||copyMs>50||inferenceMs>180||frameGapMs>100)?1:0;
        if(pressure>0){level=Math.max(level,pressure);limitedUntil=now+2000;}
        else if(now>=limitedUntil)level=0;
    }
    public long aiIntervalMs() { return level==2?600:level==1?400:200; }
    public long recordingIntervalMs() { return level==2?250:level==1?200:100; }
    public int level(){return level;}
}
