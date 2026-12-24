import id.zekken.moontopia.core.*;
import java.nio.charset.StandardCharsets;

public final class BleTransferTests {
    static int checks;
    static void check(boolean ok,String msg){checks++;if(!ok)throw new AssertionError(msg);}
    static Duml.Packet reply(int sender,int seq,int id,byte[] value){return new Duml.Packet(sender,2,seq,0xc0,7,id,value);}
    static byte[] value(String s){return Duml.concat(new byte[]{0,0},s.getBytes(StandardCharsets.UTF_8));}
    public static void main(String[] args){
        check(BleTransferPolicy.requestLargeMtu(33),"Android 13 permits bounded MTU request");
        check(!BleTransferPolicy.requestLargeMtu(34)&&!BleTransferPolicy.requestLargeMtu(35),"Android 14+ never explicitly requests MTU (517 override)");
        BleTransferPolicy p=new BleTransferPolicy();check(p.chunkSize()==20&&!p.ready(),"default ATT MTU 23; no writes before subscription");
        p.negotiated(500);check(p.chunkSize()==497,"MTU 500 payload is 497");
        boolean rejected=false;try{p.negotiated(517);}catch(IllegalArgumentException e){rejected=true;}
        check(rejected&&p.chunkSize()==497,"actual 517 rejected rather than clamped into apparent 500");
        p.subscribed(1000);check(p.ready()&&p.delay(1199)==1&&p.delay(1200)==0,"CCCD settle 200ms");
        p.sent(1200);p.completed(1205);
        check(p.delay(1210)==95&&p.delay(1304)==1&&p.delay(1305)==0,"enqueue cannot bypass completion-to-write pacing");
        BleCredentials c=new BleCredentials();c.expect(7,10);c.expect(14,11);
        check(c.receive(reply(7,9,7,value("old")))==BleCredentials.Result.IGNORED,"wrong sequence ignored");
        check(c.receive(reply(3,10,7,value("wrong source")))==BleCredentials.Result.IGNORED,"wrong source ignored");
        check(c.receive(new Duml.Packet(7,2,10,0x40,7,7,value("request")))==BleCredentials.Result.IGNORED,"non-response ignored");
        check(c.receive(reply(7,10,7,new byte[]{1,0,65}))==BleCredentials.Result.INVALID,"nonzero result rejected");
        check(c.receive(reply(7,10,7,new byte[]{0,0,(byte)0xc3,0x28}))==BleCredentials.Result.INVALID,"malformed UTF-8 rejected");
        check(c.receive(reply(7,10,7,new byte[]{0,0,65,0,66}))==BleCredentials.Result.INVALID,"interior NUL cannot truncate credential");
        check(c.receive(reply(7,10,7,Duml.concat(value(" DJI-NEO "),new byte[]{0,0})))==BleCredentials.Result.VALUE,"terminal NUL padding accepted");
        check(c.ssid().equals(" DJI-NEO "),"SSID whitespace preserved");
        check(c.receive(reply(7,11,14,value(" password ")))==BleCredentials.Result.COMPLETE&&c.password().equals(" password "),"password whitespace preserved; pair complete");
        check(c.receive(reply(7,11,14,value("again")))==BleCredentials.Result.IGNORED,"credentials delivered once");
        BleCredentials renewed=new BleCredentials();renewed.expect(7,12);
        check(renewed.receive(reply(7,10,7,value("old session")))==BleCredentials.Result.IGNORED,"reset/new query excludes old reply");
        BleRegistration reg=new BleRegistration(50);reg.receive(reply(7,50,0x45,new byte[]{0,2}),1000);
        check(reg.isApprovalTimeout(new Duml.Packet(7,2,51,0x40,7,0x46,new byte[]{2}),1100),"07/46=02 terminates pending registration");
        check(reg.confirmationAck(new Duml.Packet(7,2,52,0x40,7,0x46,new byte[]{1}),1200)==null,"late positive notification cannot revive timed-out pairing");
        check(reg.receive(reply(7,50,0x45,new byte[]{0,1}),1300)==BleRegistration.Result.IGNORED,"late registration response cannot revive timeout");
        check(FlightInput.INPUT_TTL_MS==250,"failsafe TTL remains 250ms");
        FlightInput input=new FlightInput();input.foreground(true);input.enable();input.update("",1000);
        check(input.fresh(1250)&&!input.fresh(1251),"neutral heartbeat uses exact existing TTL");input.foreground(false);
        check(!input.fresh(1010)&&input.sample(1010)[2]==0,"lost focus cannot be made fresh");
        System.out.println("PASS: "+checks+" BLE transfer, credential and heartbeat checks.");
    }
}
