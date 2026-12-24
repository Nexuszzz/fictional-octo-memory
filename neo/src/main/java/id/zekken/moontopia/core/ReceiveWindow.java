package id.zekken.moontopia.core;

/**
 * Receive cursor for one downlink stream in the Neo 1 type-0x04 ACK.
 * Every hardware-verified Neo 1 client (neo-control, a01769810 neo_control, Osmosis/OpenCine)
 * acknowledges the latest received sequence twice followed by four zero bytes:
 *   [latest:u16][latest:u16][00 00 00 00]
 * A +8 contiguous floor with resend lists stalls on Neo video (sequence is not contiguous),
 * so no resend list is emitted; lost video is recovered by the HEVC keyframe gate instead.
 */
public final class ReceiveWindow {
    private int latest;
    private boolean seen;
    public ReceiveWindow(int seed){latest=seed&0xffff;}
    public static int ahead(int a,int b){return (a-b)&65535;}
    /** Seed from 34-byte type-0x01 status before live packets arrive; never rewinds an active stream. */
    public void syncCursor(int cursor){
        if(seen)return;
        latest=cursor&0xffff;
    }
    public void accept(int sequence,int senderFloor){
        int s=sequence&0xffff;
        if(!seen||ahead(s,latest)<32768)latest=s;
        seen=true;
    }
    public int cursor(){return latest;}
    public int floor(){return latest;}
    public int highest(){return latest;}
    public byte[] encode(){
        byte[] b=new byte[8];
        Duml.put16(b,0,latest);Duml.put16(b,2,latest);
        return b;
    }
}
