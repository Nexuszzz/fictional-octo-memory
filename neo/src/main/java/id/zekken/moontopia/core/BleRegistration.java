package id.zekken.moontopia.core;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Local BLE registration state. Pending is not approval and never grants Wi-Fi/control. */
public final class BleRegistration {
    public enum Result { IGNORED, PENDING, ACCEPTED, REJECTED, TIMED_OUT }
    public static final long PENDING_TIMEOUT_MS=60_000;
    /** Only approval-notice metadata; never dumps identity or Wi-Fi credential frames. */
    public static String noticeDiagnostic(Duml.Packet p,BleRegistration state,long now){
        if(p.set!=7||p.id!=0x46)throw new IllegalArgumentException("Only BLE 07/46 notices");
        String payload=p.payload.length<=2?Duml.hex(p.payload).toUpperCase(Locale.ROOT):"[omitted]";
        boolean supportedLength=p.payload.length==1||(p.payload.length==2&&p.payload[0]==1);
        return String.format(Locale.ROOT,"Notifikasi BLE 07/46 · sumber=0x%02X · tujuan=0x%02X · seq=0x%04X · flags=0x%02X · panjang=%d · payload=%s · pending=%s · sisaMs=%d%s",
                p.sender,p.receiver,p.seq&65535,p.type,p.payload.length,payload,state!=null&&state.pending(),state==null?0:state.remaining(now),
                supportedLength?"":" · varian belum didukung; Wi-Fi menunggu hasil registrasi");
    }
    private final int sequence;
    private int retrySequence=-1;
    private boolean pending,terminal,confirmationReceived;
    private long pendingDeadline;
    public BleRegistration(int sequence){this.sequence=sequence&65535;}
    /** Drone-family pairing token ("DJI FLY"); accepts uppercase or lowercase 32-hex installation UUID. */
    public static Duml.Packet request(String identity,int sequence){
        if(identity==null)throw new IllegalArgumentException("Own installation UUID required");
        byte[] own=identity.getBytes(StandardCharsets.US_ASCII),token="DJI FLY".getBytes(StandardCharsets.US_ASCII);
        if(own.length!=32||!identity.matches("[A-Fa-f0-9]{32}"))throw new IllegalArgumentException("Own installation UUID required");
        return new Duml.Packet(2,7,sequence,0x40,7,0x45,Duml.concat(new byte[]{(byte)own.length},own,new byte[]{(byte)token.length},token));
    }
    /** Receipt for 01 or 01 xx; the optional detail byte is opaque, not a permission grant. */
    public Duml.Packet confirmationAck(Duml.Packet packet,long now){
        if(!pending()||remaining(now)==0||packet.set!=7||packet.id!=0x46||packet.sender!=7||packet.receiver!=2||packet.type!=0x40||
                (packet.payload.length!=1&&packet.payload.length!=2)||packet.payload[0]!=1)return null;
        confirmationReceived=true;
        return new Duml.Packet(2,7,packet.seq,0xc0,7,0x46,new byte[]{0});
    }
    /** Retry once after receipt. Keep the original request valid for a delayed success reply. */
    public Duml.Packet retryRequest(String identity,int nextSequence,long now){
        if(!pending()||remaining(now)==0||!confirmationReceived||retrySequence>=0||(nextSequence&65535)==sequence)return null;
        Duml.Packet retry=request(identity,nextSequence);
        retrySequence=retry.seq&65535;
        return retry;
    }
    /** Detects drone-side 20s pairing timeout notification (07/46, flags 0x40, payload 02). */
    public boolean isApprovalTimeout(Duml.Packet packet,long now){
        boolean expired=pending()&&remaining(now)>0&&packet.set==7&&packet.id==0x46&&packet.sender==7&&packet.receiver==2&&packet.type==0x40&&packet.payload.length==1&&packet.payload[0]==2;
        if(expired){terminal=true;pending=false;}
        return expired;
    }
    public boolean pending(){return pending&&!terminal;}
    public long remaining(long now){return pending()?Math.max(0,pendingDeadline-now):0;}
    public Result receive(Duml.Packet packet,long now){
        if(terminal||packet.set!=7||packet.id!=0x45||packet.sender!=7||packet.receiver!=2||
                (packet.seq!=sequence&&(retrySequence<0||packet.seq!=retrySequence))||(packet.type&0x80)==0)return Result.IGNORED;
        if(pending&&now>=pendingDeadline){terminal=true;return Result.TIMED_OUT;}
        if(packet.payload.length==2&&packet.payload[0]==0){
            if(packet.payload[1]==1){terminal=true;return Result.ACCEPTED;}
            if(packet.payload[1]==2){
                if(!pending){pending=true;pendingDeadline=now+PENDING_TIMEOUT_MS;}
                return Result.PENDING;
            }
        }
        terminal=true;return Result.REJECTED;
    }
}
