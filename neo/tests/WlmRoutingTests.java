import id.zekken.moontopia.core.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Endpoint-correlation regressions; in-memory packets only, no network or hardware. */
public final class WlmRoutingTests {
    private static final String APP="0123456789ABCDEFGHIJ";
    private static final String AIRCRAFT="ABCDEFGHIJKLMNOPQRST";
    private static int checks;
    private static void check(boolean yes,String message){checks++;if(!yes)throw new AssertionError(message);}
    private static NeoWlm fresh(){AtomicInteger seq=new AtomicInteger(100);return new NeoWlm(APP,seq::incrementAndGet);}
    private static byte[] announcement(){return Duml.concat(Duml.hex("00001a"),AIRCRAFT.getBytes(StandardCharsets.US_ASCII),new byte[]{0});}
    private static Duml.Packet peer(int receiver,int sequence,int flags,int id,byte[] payload){return new Duml.Packet(0xe9,receiver,sequence,flags,0x51,id,payload);}
    private static Duml.Packet inner(byte[] encoded){return Duml.parse(Duml.parse(encoded).get(0).payload).get(0);}
    private static Duml.Packet begin(NeoWlm wlm){
        List<byte[]> replies=wlm.receive(peer(0xee,55,0x40,8,announcement()));
        check(replies.size()==2&&wlm.identityKnown()&&!wlm.ready(),"EE announcement adopts identity and starts result exchange");
        Duml.Packet echo=inner(replies.get(0));
        check(echo.sender==0xee&&echo.receiver==0xe9&&echo.seq==55&&echo.type==0xc0&&Arrays.equals(echo.payload,announcement()),"EE announcement reply retains correct routing/sequence/payload");
        return inner(replies.get(1));
    }
    private static void rejected(NeoWlm wlm,Duml.Packet packet,String message){
        check(wlm.receive(packet).isEmpty(),message+": no response emitted");
        check(wlm.diagnostic().contains("tujuan handshake WLM tidak sesuai"),message+": metadata explains endpoint rejection");
        check(!wlm.diagnostic().contains(APP)&&!wlm.diagnostic().contains(AIRCRAFT)&&!wlm.diagnostic().contains("hasil="),message+": metadata includes no identity or payload status");
    }
    public static void main(String[] args){
        NeoWlm initial=fresh();
        rejected(initial,peer(0x02,55,0x40,8,announcement()),"wrong-target announcement");
        check(!initial.identityKnown()&&!initial.ready(),"wrong-target announcement cannot adopt identity or advance readiness");
        Duml.Packet result=begin(initial);
        rejected(initial,peer(0x02,result.seq,0xc0,6,new byte[]{0}),"wrong-target result response");
        initial.receive(peer(0xee,77,0x40,6,result.payload));
        check(!initial.ready(),"correct peer result cannot combine with a wrong-target response");
        initial.receive(peer(0xee,result.seq,0xc0,6,new byte[]{0}));
        check(initial.ready(),"correct EE result response completes the exchange after rejected response");

        NeoWlm resultRequest=fresh();Duml.Packet own=begin(resultRequest);
        resultRequest.receive(peer(0xee,own.seq,0xc0,6,new byte[]{0}));
        rejected(resultRequest,peer(0x02,78,0x40,6,own.payload),"wrong-target result request");
        check(!resultRequest.ready(),"wrong-target result request cannot supply the second result direction");
        List<byte[]> accepted=resultRequest.receive(peer(0xee,78,0x40,6,own.payload));
        check(resultRequest.ready()&&accepted.size()==1&&inner(accepted.get(0)).seq==78,"correct EE peer result request still completes and answers");

        byte[] reconnect=new byte[61];
        // Non-identity structure from the known61-byte reconnect variant.
        System.arraycopy(Duml.hex("0100001a"),0,reconnect,0,4);
        System.arraycopy(AIRCRAFT.getBytes(StandardCharsets.US_ASCII),0,reconnect,4,20);
        System.arraycopy(Duml.hex("040200"),0,reconnect,24,3);
        System.arraycopy(APP.substring(0,19).getBytes(StandardCharsets.US_ASCII),0,reconnect,27,19);
        reconnect[46]=0;
        System.arraycopy(Duml.hex("050404010000010201"),0,reconnect,47,9);
        NeoWlm reconnectState=fresh();
        rejected(reconnectState,peer(0x02,90,0x40,0x17,reconnect),"wrong-target reconnect");
        check(!reconnectState.ready()&&!reconnectState.identityKnown(),"wrong-target reconnect cannot adopt identity or declare ready");
        List<byte[]> rejoined=reconnectState.receive(peer(0xee,90,0x40,0x17,reconnect));
        check(reconnectState.ready()&&reconnectState.identityKnown()&&rejoined.size()==1,"correct EE reconnect remains accepted");
        Duml.Packet reply=inner(rejoined.get(0));byte[] expected=reconnect.clone();expected[53]=0;
        check(reply.sender==0xee&&reply.receiver==0xe9&&reply.seq==90&&reply.type==0xc0&&Arrays.equals(reply.payload,expected),"reconnect reply preserves all fields except the documented result byte");
        rejected(reconnectState,peer(0x02,91,0x40,8,announcement()),"wrong-target handshake after ready");
        check(reconnectState.ready(),"ignored wrong-target handshake cannot downgrade an established session");

        NeoWlm status=fresh();byte[] statusPayload=new byte[24];statusPayload[0]=5;
        System.arraycopy(AIRCRAFT.getBytes(StandardCharsets.US_ASCII),0,statusPayload,4,20);
        check(status.receive(peer(0,100,0,0x13,statusPayload)).isEmpty()&&status.identityKnown()&&!status.ready(),"separate existing51/13 status handling remains unchanged for broadcast destination");
        System.out.println("PASS: "+checks+" WLM routing checks; endpoint rejection and valid cold-start/reconnect. No network or hardware.");
    }
}
