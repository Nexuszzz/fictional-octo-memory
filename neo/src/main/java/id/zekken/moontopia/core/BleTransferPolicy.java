package id.zekken.moontopia.core;

/** Host-testable GATT policy; Android callbacks still require physical validation. */
public final class BleTransferPolicy {
    public static final int MAX_MTU=500;
    public static final long SETTLE_MS=200,WRITE_GAP_MS=100;
    private int mtu=23;
    private boolean subscribed;
    private long nextWriteAt;
    // Android 14+ replaces the first explicit MTU request with 517. Stay at default MTU.
    public static boolean requestLargeMtu(int api){return api<34;}
    public void negotiated(int actual){
        if(actual<23||actual>MAX_MTU)throw new IllegalArgumentException("ATT MTU aktual tidak didukung: "+actual);
        mtu=actual;
    }
    public int chunkSize(){return mtu-3;}
    public void subscribed(long now){subscribed=true;nextWriteAt=now+SETTLE_MS;}
    public boolean ready(){return subscribed;}
    public long delay(long now){return Math.max(0,nextWriteAt-now);}
    public void sent(long now){nextWriteAt=Math.max(nextWriteAt,now+WRITE_GAP_MS);}
    public void completed(long now){nextWriteAt=Math.max(nextWriteAt,now+WRITE_GAP_MS);}
}
