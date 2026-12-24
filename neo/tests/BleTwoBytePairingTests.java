import id.zekken.moontopia.core.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Reproduces the screenshot's length2/byte0=01 shape; byte1 fixtures are synthetic. */
public final class BleTwoBytePairingTests {
    static int checks;
    static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    static Duml.Packet notice(int second){return new Duml.Packet(7,2,444,0x40,7,0x46,new byte[]{1,(byte)second});}
    static BleRegistration pending(int sequence){BleRegistration r=new BleRegistration(sequence);r.receive(new Duml.Packet(7,2,sequence,0xc0,7,0x45,new byte[]{0,2}),1000);return r;}
    static final String OWN="0123456789ABCDEF0123456789ABCDEF";
    static Duml.Packet wire(Duml.Packet p){return Duml.parse(p.encode()).get(0);}
    static Duml.Packet reply(int seq,int id,byte[] payload){return wire(new Duml.Packet(7,2,seq,0xc0,7,id,payload));}
    static byte[] value(String text){return Duml.concat(new byte[]{0,0},text.getBytes(StandardCharsets.UTF_8));}
    static void credentialsAfterAccepted(BleRegistration r,int responseSeq){
        check(r.receive(reply(responseSeq,0x45,new byte[]{0,1}),1500)==BleRegistration.Result.ACCEPTED,"matched registration result accepts after receipt/retry");
        BleCredentials credentials=new BleCredentials();credentials.expect(7,600);credentials.expect(14,601);
        check(credentials.receive(reply(599,7,value("wrong")))==BleCredentials.Result.IGNORED,"credentials remain query-correlated after approval");
        check(credentials.receive(reply(600,7,value("DJI-NEO-TEST")))==BleCredentials.Result.VALUE,"SSID reply parsed after accepted registration");
        check(credentials.receive(reply(601,14,value("test-pass")))==BleCredentials.Result.COMPLETE,"password completes credentials for Android Wi-Fi request");
        check(credentials.ssid().equals("DJI-NEO-TEST")&&credentials.password().equals("test-pass"),"exact Wi-Fi credentials preserved");
        check(credentials.receive(reply(601,14,value("test-pass")))==BleCredentials.Result.IGNORED,"duplicate credential result cannot repeat Wi-Fi delivery");
    }
    public static void main(String[] args){
        BleRegistration r=pending(123);
        check(r.confirmationAck(notice(0),1100)!=null,"two-byte 01 xx notice must receive a receipt ACK while registration is pending");
        check(r.pending(),"receipt must not grant registration");
        for(int second:new int[]{0,1,2,255}){
            BleRegistration registration=pending(123);
            byte[] encoded=notice(second).encode();Duml.Stream stream=new Duml.Stream();
            check(stream.feed(Arrays.copyOf(encoded,9)).isEmpty(),"partial two-byte notice retained");
            Duml.Packet decoded=stream.feed(Arrays.copyOfRange(encoded,9,encoded.length)).get(0);
            Duml.Packet ack=registration.confirmationAck(decoded,1100);
            check(ack!=null&&ack.seq==444&&ack.sender==2&&ack.receiver==7&&ack.type==0xc0&&Arrays.equals(ack.payload,new byte[]{0}),"two-byte notice receives matching single-zero receipt ACK");
            check(registration.pending()&&registration.remaining(1100)==59900,"opaque detail byte cannot grant registration or extend deadline");
            check(registration.confirmationAck(decoded,1150)!=null,"retransmitted notice can receive another ACK");
            check(!BleRegistration.noticeDiagnostic(decoded,registration,1150).contains("belum didukung"),"supported length2 no longer labelled unsupported");
            Duml.Packet retry=registration.retryRequest(OWN,321,1200);
            check(retry!=null&&retry.set==7&&retry.id==0x45&&retry.seq==321,"receipt continues pairing with correlated registration retry");
            check(Arrays.equals(retry.payload,BleRegistration.request(OWN,321).payload),"retry retains own identity and DJI FLY token");
            check(registration.retryRequest(OWN,322,1250)==null,"only one retry allowed");
            check(registration.receive(reply(999,0x45,new byte[]{0,1}),1300)==BleRegistration.Result.IGNORED,"unrelated success cannot grant registration");
            check(registration.receive(reply(321,0x45,new byte[]{0,2}),1400)==BleRegistration.Result.PENDING&&registration.remaining(1400)==59600,"retry pending does not restart original 60s budget");
            credentialsAfterAccepted(registration,second%2==0?123:321);
            check(registration.receive(reply(321,0x45,new byte[]{0,1}),1600)==BleRegistration.Result.IGNORED,"second success is terminally ignored");
        }
        BleRegistration fresh=new BleRegistration(123);
        check(fresh.confirmationAck(notice(0),1000)==null&&fresh.retryRequest(OWN,321,1000)==null,"unsolicited notice cannot start pairing continuation");
        BleRegistration unconfirmed=pending(123);
        check(unconfirmed.retryRequest(OWN,321,1100)==null,"no retry without a valid receipt notification");
        int[][] invalid={{3,2,0x40,7,0x46},{7,3,0x40,7,0x46},{7,2,0xc0,7,0x46},{7,2,0,7,0x46},{7,2,0x40,3,0x46},{7,2,0x40,7,0x45}};
        for(int[] fields:invalid){
            BleRegistration guarded=pending(123);
            check(guarded.confirmationAck(new Duml.Packet(fields[0],fields[1],444,fields[2],fields[3],fields[4],new byte[]{1,0}),1100)==null,"wrong endpoints/flags/command cannot elicit approval receipt");
            check(guarded.retryRequest(OWN,321,1200)==null,"invalid notice cannot authorize a registration retry");
        }
        for(byte[] payload:new byte[][]{new byte[0],{0,1},{2,0},{(byte)255,0},{1,0,0}}){
            BleRegistration guarded=pending(123);
            check(guarded.confirmationAck(new Duml.Packet(7,2,444,0x40,7,0x46,payload),1100)==null,"unknown status or oversized payload ignored");
        }
        BleRegistration expired=pending(123);
        check(expired.confirmationAck(notice(0),61000)==null&&expired.retryRequest(OWN,321,61000)==null,"expired pending cannot continue");
        check(expired.receive(reply(123,0x45,new byte[]{0,1}),61000)==BleRegistration.Result.TIMED_OUT,"expired original success cannot grant approval");
        BleRegistration rejected=pending(123);rejected.confirmationAck(notice(255),1100);rejected.retryRequest(OWN,321,1200);
        check(rejected.receive(reply(321,0x45,new byte[]{1,0}),1300)==BleRegistration.Result.REJECTED,"nonzero registration failure remains rejection after receipt");
        check(rejected.receive(reply(123,0x45,new byte[]{0,1}),1400)==BleRegistration.Result.IGNORED&&!rejected.pending(),"late success cannot override rejection");
        BleRegistration timeout=pending(123);timeout.confirmationAck(notice(0),1100);timeout.retryRequest(OWN,321,1200);
        check(timeout.isApprovalTimeout(new Duml.Packet(7,2,444,0x40,7,0x46,new byte[]{2}),1300),"legacy02 still closes pending retry");
        check(timeout.confirmationAck(notice(0),1400)==null,"two-byte receipt cannot revive timeout");
        BleRegistration wrap=pending(65535);wrap.confirmationAck(notice(0),1100);
        check(wrap.retryRequest(OWN,65536,1200)!=null,"retry supports sequence wrap");
        check(wrap.receive(reply(0,0x45,new byte[]{0,1}),1300)==BleRegistration.Result.ACCEPTED,"wrapped wire sequence matches retry");
        byte[] corrupt=notice(0).encode();corrupt[corrupt.length-1]^=1;
        check(new Duml.Stream().feed(corrupt).isEmpty(),"bad CRC rejected before any receipt handling");
        System.out.println("PASS: "+checks+" two-byte pairing regression checks.");
    }
}
