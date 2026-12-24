import id.zekken.moontopia.core.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.*;

/** Status shape from historical USB metadata; all identities/data here are synthetic. */
public final class WlmStatusStartTests {
    static final String APP="0123456789ABCDEFGHIJ",AIRCRAFT="ABCDEFGHIJKLMNOPQRST";
    static int checks;
    static void check(boolean ok,String label){checks++;if(!ok)throw new AssertionError(label);}
    static byte[] status(){byte[] p=new byte[55];System.arraycopy(Duml.hex("0500001a"),0,p,0,4);System.arraycopy(AIRCRAFT.getBytes(StandardCharsets.US_ASCII),0,p,4,20);p[24]=p[25]=p[26]=1;return p;}
    static Duml.Packet peer(byte[] payload){return new Duml.Packet(0xe9,0xee,55,0,0x51,0x13,payload);}
    static NeoWlm fresh(){AtomicInteger n=new AtomicInteger(100);return new NeoWlm(APP,n::incrementAndGet);}
    static Duml.Packet inner(byte[] b){return Duml.parse(Duml.parse(b).get(0).payload).get(0);}
    public static void main(String[] args){
        NeoWlm w=fresh();
        List<byte[]> first=w.receive(peer(status()));
        check(first.size()==3,"recognized targeted55-byte51/13 must emit 51/02 + 51/06 + 51/08 engage triple");
        Duml.Packet link=inner(first.get(0));
        check(link.set==0x51&&link.id==2&&link.sender==0xee&&link.receiver==0xe9&&link.type==0x40,"engage begins with 51/02 link request");
        Duml.Packet request=inner(first.get(1));
        check(request.set==0x51&&request.id==6&&request.sender==0xee&&request.receiver==0xe9&&request.type==0x40,"continuation uses existing result request endpoints/flags");
        check(request.payload.length==51,"51/06 payload is exact 51 bytes");
        check(new String(request.payload,3,19,StandardCharsets.US_ASCII).equals(APP.substring(0,19))&&request.payload[22]==0,"result uses own NUL-terminated 19-char installation identity");
        Duml.Packet ack08=inner(first.get(2));
        check(ack08.set==0x51&&ack08.id==8&&ack08.sender==0xee&&ack08.receiver==0xe9&&ack08.type==0xc0&&ack08.payload.length==24,"engage includes 24-byte 51/08 announce reply");
        check(w.identityKnown()&&!w.ready()&&w.phase().contains("menunggu balasan 51/06"),"status starts exchange without granting ready");
        String diagnostic=w.diagnostic();
        check(diagnostic.contains("result diminta setelah status 51/13")&&diagnostic.contains("prefix=0500001a")&&diagnostic.contains("raw24_26=010101"),"known layout and actual continuation diagnosed");
        check(diagnostic.contains("sumber=0xE9")&&diagnostic.contains("tujuan=0xEE")&&diagnostic.contains("flags=0x00"),"status endpoint/flags visible");
        check(!diagnostic.contains(APP)&&!diagnostic.contains(AIRCRAFT)&&!diagnostic.contains(Duml.hex(APP.getBytes(StandardCharsets.US_ASCII))),"diagnostics exclude identities and hex");
        check(w.receive(peer(status())).isEmpty()&&!w.diagnostic().contains("result diminta"),"duplicate status cannot send duplicate result requests");
        w.receive(new Duml.Packet(0xe9,0xee,request.seq+1,0xc0,0x51,6,new byte[]{0}));
        check(!w.ready()&&w.diagnostic().contains("sequence result tidak cocok"),"wrong sequence ignored");
        w.receive(new Duml.Packet(0xe9,0xee,request.seq,0xc0,0x51,6,new byte[]{7}));
        check(!w.ready()&&w.diagnostic().contains("hasil=0x07"),"denied result stays not ready");
        w.receive(new Duml.Packet(0xe9,0xee,request.seq,0xc0,0x51,6,new byte[]{0}));
        check(!w.ready()&&w.phase().contains("menunggu result dari Neo"),"one-way result insufficient");
        List<byte[]> peerAck=w.receive(new Duml.Packet(0xe9,0xee,777,0x40,0x51,6,request.payload));
        check(w.ready()&&peerAck.size()==1&&inner(peerAck.get(0)).seq==777,"two-way result completes via status-only bootstrap");
        check(w.receive(peer(status())).isEmpty()&&w.ready(),"repeated status preserves ready");
        for(int destination:new int[]{0,2}){
            NeoWlm guarded=fresh();
            check(guarded.receive(new Duml.Packet(0xe9,destination,1,0,0x51,0x13,status())).isEmpty()&&!guarded.ready(),"broadcast/other target cannot trigger active probe");
            if(destination==2)check(!guarded.identityKnown(),"wrong target cannot adopt identity");
        }
        NeoWlm response=fresh();
        check(response.receive(new Duml.Packet(0xe9,0xee,1,0xc0,0x51,0x13,status())).isEmpty()&&!response.identityKnown(),"response cannot masquerade as status");
        NeoWlm wrongSource=fresh();
        check(wrongSource.receive(new Duml.Packet(0xee,0xee,1,0,0x51,0x13,status())).isEmpty()&&!wrongSource.identityKnown(),"wrong source ignored");
        check(fresh().receive(peer(Arrays.copyOf(status(),54))).isEmpty(),"unknown54-byte variant cannot trigger probe");
        byte[] unknown=status();unknown[1]=1;
        check(fresh().receive(peer(unknown)).isEmpty(),"unknown prefix remains passive");
        byte[] invalid=status();invalid[4]=0;NeoWlm bad=fresh();
        check(bad.receive(peer(invalid)).isEmpty()&&!bad.identityKnown(),"malformed identity cannot start exchange");
        NeoWlm changed=fresh();changed.receive(new Duml.Packet(0xe9,0,1,0,0x51,0x13,Arrays.copyOf(status(),24)));
        byte[] replacement=status();replacement[4]='Z';
        check(changed.receive(peer(replacement)).isEmpty()&&changed.diagnostic().contains("identitas pengumuman berubah"),"changed identity cannot initiate result");
        Duml.Packet sent=inner(fresh().status(3,1000));
        check(sent.payload[24]==1&&sent.payload[25]==1&&sent.payload[26]==1&&sent.payload[27]==0,"liveness triplet at24..26 leaves reserved27 clear");
        check(sent.payload[33]==1&&sent.payload[34]==0&&sent.payload[36]==1&&sent.payload[37]==1&&sent.payload[38]==1,"verified 51/13 liveness flags at offsets 33 and 36..38");
        check(Duml.le32(sent.payload,39)==3&&Duml.le32(sent.payload,43)==1000,"counter/timestamp unchanged");
        String fc=NeoClient.flightReplyDiagnostic(new Duml.Packet(3,2,999,0xc0,3,0x2a,new byte[]{7}),55);
        check(fc.contains("matched=false")&&fc.contains("hasil=0x07")&&fc.contains("seq=0x03E7")&&fc.contains("expected=0x0037"),"unmatched FC response exposes code and sequences");
        check(NeoClient.flightReplyDiagnostic(new Duml.Packet(3,2,55,0xc0,3,0x2a,new byte[]{0}),55).contains("matched=true"),"correct FC correlation");
        check(NeoClient.flightReplyDiagnostic(new Duml.Packet(3,7,55,0xc0,3,0x2a,new byte[]{0}),55).contains("matched=false"),"wrong target cannot match");
        check(NeoClient.flightReplyDiagnostic(new Duml.Packet(3,2,55,0x40,3,0x2a,new byte[]{0}),55).isEmpty(),"request is not FC response");
        check(FlightInput.INPUT_TTL_MS==250,"failsafe TTL remains250ms");
        System.out.println("PASS: "+checks+" WLM status-start checks.");
    }
}
