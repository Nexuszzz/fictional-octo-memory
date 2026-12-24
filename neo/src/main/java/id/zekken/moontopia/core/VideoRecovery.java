package id.zekken.moontopia.core;

/** Main-thread policy, independent of decoder resets. One successful frame cannot reset a retry storm. */
public final class VideoRecovery {
    private long due=-1, healthySince=-1;
    private int failures, total;
    public void reset(){due=healthySince=-1;failures=0;}
    public int total(){return total;}
    public boolean tick(long now,boolean eligible,boolean displayed){
        if(!eligible){reset();return false;}
        if(displayed){
            if(healthySince<0)healthySince=now;
            if(now-healthySince>=2000)failures=0;
            due=now+delay();return false;
        }
        healthySince=-1;
        if(due<0)due=now+delay();
        if(now<due)return false;
        failures=Math.min(3,failures+1);total++;due=now+delay();
        return true;
    }
    private long delay(){return Math.min(20000,3500L<<failures);}
}
