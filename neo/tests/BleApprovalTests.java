import id.zekken.moontopia.core.*;
import java.nio.charset.StandardCharsets;

/** Token formatting and positive-notification receipt must not grant registration. */
public final class BleApprovalTests {
    static int checks;
    static void check(boolean yes,String label){checks++;if(!yes)throw new AssertionError(label);}
    static Duml.Packet notice(int sender,int receiver,int flags,int value){return new Duml.Packet(sender,receiver,444,flags,7,0x46,new byte[]{(byte)value});}
    public static void main(String[] args){
        String own="0123456789ABCDEF0123456789ABCDEF";
        Duml.Packet request=BleRegistration.request(own,123);
        check(request.sender==2&&request.receiver==7&&request.id==0x45&&request.seq==123,"request targets Wi-Fi pairing endpoint with own sequence");
        check(request.payload.length==41&&request.payload[0]==32&&request.payload[33]==7,"pairing payload has two length-prefixed fields");
        check(new String(request.payload,1,32,StandardCharsets.US_ASCII).equals(own),"install identity remains unchanged");
        check(new String(request.payload,34,7,StandardCharsets.US_ASCII).equals("DJI FLY"),"second field is the explicit drone-family token under test");
        BleRegistration state=new BleRegistration(123);
        check(state.confirmationAck(notice(7,2,0x40,1),100)==null,"unsolicited confirmation before pending state is ignored");
        state.receive(new Duml.Packet(7,2,123,0xc0,7,0x45,new byte[]{0,2}),100);
        check(state.confirmationAck(notice(7,2,0x40,2),200)==null,"observed notification02 is never acknowledged as positive");
        check(state.confirmationAck(notice(3,2,0x40,1),200)==null,"wrong source cannot trigger ACK");
        check(state.confirmationAck(notice(7,3,0x40,1),200)==null,"wrong destination cannot trigger ACK");
        check(state.confirmationAck(notice(7,2,0xc0,1),200)==null,"a response cannot masquerade as an approval request");
        // Compatibility receipt ACK; byte1 is opaque and never grants registration.
        // These second-byte values are synthetic, not new physical captures.
        for(int second:new int[]{0,1,2,255}){
            Duml.Packet two=new Duml.Packet(7,2,444,0x40,7,0x46,new byte[]{1,(byte)second});
            Duml.Stream stream=new Duml.Stream();byte[] encoded=two.encode();
            check(stream.feed(java.util.Arrays.copyOf(encoded,8)).isEmpty(),"two-byte notice can span BLE notifications");
            Duml.Packet decoded=stream.feed(java.util.Arrays.copyOfRange(encoded,8,encoded.length)).get(0);
            check(decoded.payload.length==2&&Duml.u(decoded.payload[1])==second,"DUML preserves both notice bytes");
            check(state.confirmationAck(decoded,200)!=null&&state.pending(),"two-byte receipt ACK does not grant registration");
            String diagnostic=BleRegistration.noticeDiagnostic(decoded,state,200);
            check(diagnostic.contains("payload=01"+String.format("%02X",second))&&diagnostic.contains("panjang=2")&&diagnostic.contains("pending=true"),"diagnostic exposes exact second byte and pairing state");
        }
        String diagnostic=BleRegistration.noticeDiagnostic(notice(7,2,0x40,1),state,200);
        check(diagnostic.contains("sumber=0x07")&&diagnostic.contains("tujuan=0x02")&&diagnostic.contains("seq=0x01BC"),"diagnostic exposes endpoint and sequence context");
        check(!BleRegistration.noticeDiagnostic(new Duml.Packet(7,2,1,0x40,7,0x46,new byte[]{1,2,3}),state,200).contains("payload=010203"),"unexpected larger payload is not dumped");
        Duml.Packet ack=state.confirmationAck(notice(7,2,0x40,1),200);
        check(ack!=null&&ack.seq==444&&ack.sender==2&&ack.receiver==7&&ack.type==0xc0&&ack.payload.length==1&&ack.payload[0]==0,"receipt ACK mirrors sequence and carries the documented single zero");
        check(state.pending()&&state.remaining(200)==59900,"receipt ACK does not approve or extend registration");
        BleRegistration expired=new BleRegistration(123);expired.receive(new Duml.Packet(7,2,123,0xc0,7,0x45,new byte[]{0,2}),100);
        check(expired.confirmationAck(notice(7,2,0x40,1),60100)==null,"expired registration cannot acknowledge positive notifications");
        check(state.receive(new Duml.Packet(7,2,123,0xc0,7,0x45,new byte[]{0,1}),300)==BleRegistration.Result.ACCEPTED,"only the separately matched registration success grants approval");
        check(state.confirmationAck(notice(7,2,0x40,1),400)==null,"completed registration ignores later confirmations");
        System.out.println("PASS: "+checks+" BLE token/receipt checks; no credential/control grant from a notification. No hardware or radio.");
    }
}
