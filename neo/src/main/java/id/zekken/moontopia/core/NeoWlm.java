package id.zekken.moontopia.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Experimental WLM negotiation. No captured aircraft/account identity is used. */
public final class NeoWlm {
    public interface Sequence { int next(); }
    private final byte[] app;
    private final Sequence sequence;
    private byte[] aircraft;
    private int aircraftTag=0x1a;
    private int resultSequence=-1,prevResultSequence=-1,routingSequence;
    private boolean ownResult,peerResult,ready,resultSentAfter08;
    private String diagnostic="",lastPeerTriplet="";
    public NeoWlm(String identity,Sequence sequence){
        if(identity.length()<20||!identity.substring(0,20).matches("[A-Za-z0-9_-]{20}"))throw new IllegalArgumentException("20 ASCII identity characters required");
        // DJI wire format uses a 20-byte NUL-terminated C-string (19 ASCII chars + 0x00) for app identity.
        app=new byte[20];
        System.arraycopy(identity.substring(0,19).getBytes(StandardCharsets.US_ASCII),0,app,0,19);
        this.sequence=sequence;
    }
    /** Routing hash over C-string prefix (stopping at NUL) + "_0", big-endian mod 4294967291. */
    public static long hash(byte[] identity){
        int len=0;while(len<identity.length&&identity[len]!=0)len++;
        long h=0;
        for(int i=0;i<len;i++)h=(h*256+Duml.u(identity[i]))%4294967291L;
        h=(h*256+'_')%4294967291L;
        h=(h*256+'0')%4294967291L;
        return h;
    }
    public boolean ready(){return ready;}
    public boolean identityKnown(){return aircraft!=null;}
    public String peerTriplet(){return lastPeerTriplet;}
    /** Metadata only; never contains app/aircraft identities, hashes or payload bytes. */
    public String diagnostic(){return diagnostic;}
    public String phase(){return ready?"WLM dua arah selesai":aircraft==null?"Menunggu identitas Neo":ownResult?"Negosiasi WLM · menunggu result dari Neo":resultSequence>=0?"Negosiasi WLM · menunggu balasan 51/06":"Negosiasi WLM · identitas dikenal, belum ada result request";}
    private byte[] identity(){return Duml.concat(new byte[]{4,2,0},app);}
    private Duml.Packet packet(int id,int seq,int flags,byte[] data){return new Duml.Packet(0xee,0xe9,seq,flags,0x51,id,data);}
    /**
     * 51/01 transparent-transmission tunnel with verified 22-byte trailer:
     *   [0..3]  src hash (LE u32)   [4] 0x02 (app node type)
     *   [5..8]  route seq (LE u32)  [9..12] dst hash (aircraft hash for peer WLM, 0xffffffff for general bus)
     *   [13]    0x01 (aircraft)     [14] 0x82 (flags)   [15..21] 7 zero bytes
     */
    private byte[] tunnel(byte[] inner,boolean targetPeer){
        int route=++routingSequence;
        byte[] tail=new byte[22];
        Duml.put32(tail,0,hash(app));
        tail[4]=2;
        Duml.put32(tail,5,route);
        Duml.put32(tail,9,targetPeer&&aircraft!=null?hash(aircraft):0xffffffffL);
        tail[13]=1;
        tail[14]=(byte)0x82;
        return new Duml.Packet(0x3b,0xe9,route&65535,0,0x51,1,Duml.concat(inner,tail)).encode();
    }
    public byte[] tunnel(byte[] inner){return tunnel(inner,false);}
    public byte[] tunnelPeer(byte[] inner){return tunnel(inner,true);}
    /** Bare 51/34 WLM node registration (38 bytes: 00 04 02 00 00 + app[20] + 13 zeros). */
    public byte[] nodeRegistration(){
        byte[] payload=new byte[38];
        payload[1]=4;payload[2]=2;
        System.arraycopy(app,0,payload,5,20);
        return packet(0x34,sequence.next(),0x40,payload).encode();
    }
    public byte[] linkRequest(){return tunnelPeer(packet(2,sequence.next(),0x40,Duml.hex("0504040000000200020000")).encode());}
    private byte[] resultRequest(){
        prevResultSequence=resultSequence;
        resultSequence=sequence.next();
        // Exact 51-byte 51/06 payload: 04 02 00 + app(19+NUL) + 00 00 <tag> + aircraft(20) + 5 zeros.
        byte[] payload=Duml.concat(identity(),new byte[]{0,0,(byte)aircraftTag},aircraft,new byte[5]);
        return tunnelPeer(packet(6,resultSequence,0x40,payload).encode());
    }
    private byte[] announceReply(int seq,byte[] payload){
        return tunnelPeer(new Duml.Packet(0xee,0xe9,seq,0xc0,0x51,8,payload).encode());
    }
    private boolean isIdentityEcho(byte[] payload){
        return payload.length>=23&&payload[0]==4&&payload[1]==2&&payload[2]==0
            &&Arrays.equals(Arrays.copyOfRange(payload,3,23),app);
    }
    public List<byte[]> receive(Duml.Packet p){
        List<byte[]> out=new ArrayList<>();
        diagnostic="";
        if(p.set!=0x51)return out;
        if(p.sender!=0xe9){diagnose(p,"diabaikan: sumber WLM tidak sesuai");return out;}
        if((p.id==8||p.id==6||p.id==0x17)&&p.receiver!=0xee){diagnose(p,"diabaikan: tujuan handshake WLM tidak sesuai");return out;}
        if(p.id==0x13&&p.receiver!=0xee&&p.receiver!=0){diagnose(p,"diabaikan: tujuan status WLM tidak sesuai");return out;}
        boolean response=(p.type&0x80)!=0;
        boolean acceptedAnnouncement=false;
        String outcome="diabaikan: varian tidak didukung";
        if(!response&&(p.id==8||p.id==0x13)){
            int offset=p.id==8?3:4;
            if(p.payload.length>=offset+20){byte[] found=Arrays.copyOfRange(p.payload,offset,offset+20);boolean valid=true;
                for(byte b:found)if(Duml.u(b)<32||Duml.u(b)>126)valid=false;
                if(valid&&(aircraft==null||Arrays.equals(aircraft,found))){
                    aircraft=found;
                    int tag=Duml.u(p.payload[offset-1]);
                    if(tag!=0)aircraftTag=tag;
                    acceptedAnnouncement=true;outcome="pengumuman identitas diterima";
                }
                else outcome=valid?"diabaikan: identitas pengumuman berubah":"ditolak: identitas pengumuman tidak valid";
            }else outcome="ditolak: pengumuman terlalu pendek";
        }
        if(p.id==0x13&&!response&&p.payload.length==55){
            lastPeerTriplet=Duml.hex(Arrays.copyOfRange(p.payload,24,27));
        }
        if(p.id==8&&!response&&aircraft!=null&&p.payload.length>=23&&p.payload.length<=64){
            // Neo 1 sends a 49-byte 51/08 challenge (serial + app id); the wire response is the 24-byte aircraft record.
            byte[] replyPayload=p.payload.length>24?Duml.concat(new byte[]{0,0,(byte)aircraftTag},aircraft,new byte[]{0}):p.payload;
            out.add(announceReply(p.seq,replyPayload));
            outcome+="; jawaban pengumuman diantrekan";
            if(!ownResult&&!resultSentAfter08){resultSentAfter08=true;out.add(resultRequest());outcome+="; result diminta";}
        }
        // Observed Neo 1 status-only bootstrap: targeted EE status, len 55, prefix 05 00 00 1A.
        // Emit 51/02 + 51/06 (51B) + 51/08 (24B) engage triple; never infer ready from status alone.
        if(p.id==0x13&&!response&&p.type==0&&p.receiver==0xee&&acceptedAnnouncement&&
                p.payload.length==55&&p.payload[0]==5&&p.payload[1]==0&&p.payload[2]==0&&p.payload[3]==0x1a&&resultSequence<0){
            out.add(linkRequest());
            out.add(resultRequest());
            out.add(announceReply(0,Duml.concat(new byte[]{0,0,(byte)aircraftTag},aircraft,new byte[]{0})));
            outcome+="; result diminta setelah status 51/13 (51/02+51/06+51/08)";
        }
        if(p.id==6&&aircraft!=null){
            if(response){
                boolean seqMatch=(p.seq==resultSequence)||(prevResultSequence>=0&&p.seq==prevResultSequence);
                if(!seqMatch)outcome="diabaikan: sequence result tidak cocok";
                else if(p.payload.length==0)outcome="ditolak: status result kosong";
                else if(p.payload[0]==0){ownResult=true;outcome="result diterima";}
                else if(isIdentityEcho(p.payload)){ownResult=true;outcome="result diterima (echo identitas)";}
                else outcome="result ditolak Neo";
            }
            if(!response&&p.payload.length>=23&&p.payload.length<=128){
                // Answer Neo's 51/06 peer challenge with the exact 24-byte aircraft record (00 00 <tag> <serial:20> 00).
                byte[] replyPayload=Duml.concat(new byte[]{0,0,(byte)aircraftTag},aircraft,new byte[]{0});
                out.add(tunnelPeer(new Duml.Packet(p.receiver,p.sender,p.seq,0xc0,0x51,6,replyPayload).encode()));peerResult=true;
                if(resultSequence<0)out.add(resultRequest());
                outcome="permintaan result dijawab (echo 24B)";
            }
            else if(!response)outcome="ditolak: panjang permintaan result tidak didukung";
            ready=ownResult&&peerResult;
        }
        else if(p.id==6)outcome="diabaikan: identitas Neo belum tersedia";
        if(p.id==0x17&&!response&&p.payload.length==61){
            // Only the documented reconnect variant is supported. Match our app identity.
            byte[] requested=Arrays.copyOfRange(p.payload,27,47);
            byte[] announced=Arrays.copyOfRange(p.payload,4,24);boolean valid=true;
            for(byte b:announced)if(Duml.u(b)<32||Duml.u(b)>126)valid=false;
            if(valid&&Arrays.equals(requested,app)){
                aircraft=announced;
                int tag=Duml.u(p.payload[3]);if(tag!=0)aircraftTag=tag;
                byte[] payload=p.payload.clone();payload[53]=0;
                out.add(tunnelPeer(new Duml.Packet(p.receiver,p.sender,p.seq,0xc0,0x51,0x17,payload).encode()));ready=true;
                outcome="reconnect diterima";
            }else outcome=valid?"diabaikan: tujuan reconnect berbeda":"ditolak: identitas reconnect tidak valid";
        }
        else if(p.id==0x17&&!response)outcome="ditolak: panjang reconnect tidak didukung";
        diagnose(p,outcome);
        return out;
    }
    private void diagnose(Duml.Packet p,String outcome){
        if(p.id!=8&&p.id!=6&&p.id!=0x13&&p.id!=0x17)return;
        boolean response=(p.type&0x80)!=0;
        diagnostic=String.format(Locale.ROOT,"51/%02X %s len=%d · %s",p.id,response?"response":"request",p.payload.length,outcome);
        diagnostic+=String.format(Locale.ROOT," · sumber=0x%02X · tujuan=0x%02X · flags=0x%02X",p.sender,p.receiver,p.type);
        if(p.id==0x13&&p.sender==0xe9&&p.payload.length==55){
            diagnostic+=" · prefix="+Duml.hex(Arrays.copyOf(p.payload,4))+" · raw24_26="+Duml.hex(Arrays.copyOfRange(p.payload,24,27));
        }
        // Only 51/06 responses have a known status-byte layout; for 51/06 requests log only safe 3-byte prefix.
        if(p.sender==0xe9&&p.receiver==0xee&&p.id==6&&response&&p.payload.length>0)diagnostic+=String.format(Locale.ROOT," · hasil=0x%02X",Duml.u(p.payload[0]));
        if(p.sender==0xe9&&p.receiver==0xee&&p.id==6&&!response&&p.payload.length>=23)diagnostic+=" · prefix3="+Duml.hex(Arrays.copyOf(p.payload,3));
    }
    public byte[] status(int count,long elapsed){
        byte[] payload=new byte[55];payload[0]=5;System.arraycopy(identity(),0,payload,1,23);
        // Mirror 04 04 04 ONLY once Neo itself has granted 04 04 04 and WLM is ready; otherwise keep 01 01 01.
        boolean granted=ready&&"040404".equals(lastPeerTriplet);
        payload[24]=payload[25]=payload[26]=(byte)(granted?4:1);
        payload[33]=1;payload[36]=payload[37]=payload[38]=1;
        Duml.put32(payload,39,count);Duml.put32(payload,43,elapsed);
        Duml.put16(payload,49,(int)(elapsed&0xffff));payload[51]=0x54;
        if(granted){payload[52]=2;payload[53]=1;}
        return tunnel(packet(0x13,sequence.next(),0,payload).encode());
    }
}
