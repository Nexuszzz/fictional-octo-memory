import id.zekken.moontopia.core.*;

/** BLE registration state only; no Android framework, network or hardware. */
public final class BleRegistrationTests {
    private static int checks;
    private static void check(boolean yes,String message){checks++;if(!yes)throw new AssertionError(message);}
    private static Duml.Packet reply(int sender,int receiver,int sequence,int flags,int id,byte... payload){return new Duml.Packet(sender,receiver,sequence,flags,7,id,payload);}
    private static Duml.Packet status(int sequence,int value){return reply(7,2,sequence,0xc0,0x45,(byte)0,(byte)value);}
    public static void main(String[] args){
        int sequence=0xc002;BleRegistration pending=new BleRegistration(sequence);
        check(pending.receive(status(sequence,2),1000)==BleRegistration.Result.PENDING,"actual00/02 is pending, not success or rejection");
        check(pending.pending()&&pending.remaining(1000)==60_000,"first pending response starts a fixed60s budget");
        check(pending.receive(reply(7,2,sequence,0x40,0x46,(byte)1),2000)==BleRegistration.Result.IGNORED&&pending.pending()&&pending.remaining(2000)==59_000,"07/46 request is diagnostic only and cannot approve or extend pending registration");
        check(pending.receive(status(sequence,2),40_000)==BleRegistration.Result.PENDING&&pending.remaining(40_000)==21_000,"repeated pending status does not extend the deadline");
        check(pending.receive(status(sequence,1),60_999)==BleRegistration.Result.ACCEPTED&&!pending.pending(),"correlated00/01 before deadline approves pending registration");
        check(pending.receive(status(sequence,1),61_000)==BleRegistration.Result.IGNORED,"duplicate success cannot restart credential requests");

        BleRegistration initial=fresh(sequence);
        for(Duml.Packet wrong:new Duml.Packet[]{status(sequence+1,1),reply(3,2,sequence,0xc0,0x45,(byte)0,(byte)1),reply(7,3,sequence,0xc0,0x45,(byte)0,(byte)1),reply(7,2,sequence,0x40,0x45,(byte)0,(byte)1),reply(7,2,sequence,0xc0,0x46,(byte)1)}){
            check(initial.receive(wrong,1000)==BleRegistration.Result.IGNORED&&!initial.pending(),"wrong sequence/source/destination/request/approval opcode cannot approve registration");
        }
        check(initial.receive(status(sequence,1),1000)==BleRegistration.Result.ACCEPTED,"ignored unrelated packets do not consume a valid expected reply");

        BleRegistration expires=fresh(sequence);expires.receive(status(sequence,2),500);
        check(expires.receive(status(sequence+1,2),60_000)==BleRegistration.Result.IGNORED&&expires.remaining(60_000)==500,"uncorrelated pending cannot extend a running budget");
        check(expires.receive(status(sequence,1),60_500)==BleRegistration.Result.TIMED_OUT,"approval at/after fixed deadline does not bypass timeout");
        check(expires.receive(status(sequence,1),60_501)==BleRegistration.Result.IGNORED,"timed-out state cannot revive without a new registration");
        BleRegistration repeated=fresh(sequence);repeated.receive(status(sequence,2),0);
        check(repeated.receive(status(sequence,2),59_999)==BleRegistration.Result.PENDING&&repeated.remaining(59_999)==1,"pending budget works from monotonic time zero");
        check(repeated.receive(status(sequence,2),60_000)==BleRegistration.Result.TIMED_OUT,"repeated pending at deadline becomes timeout");

        byte[][] invalid={new byte[0],new byte[]{0},new byte[]{0,0},new byte[]{0,3},new byte[]{0,6},new byte[]{1,1},new byte[]{1,2},new byte[]{0,1,0},new byte[]{0,2,0}};
        for(byte[] value:invalid){BleRegistration denied=fresh(sequence);check(denied.receive(reply(7,2,sequence,0xc0,0x45,value),10)==BleRegistration.Result.REJECTED,"unknown/malformed/nonzero prefix never counts as approval");check(denied.receive(status(sequence,1),11)==BleRegistration.Result.IGNORED,"rejected session cannot accept a later reply");}
        BleRegistration deniedPending=fresh(sequence);deniedPending.receive(status(sequence,2),10);
        check(deniedPending.receive(status(sequence,6),20)==BleRegistration.Result.REJECTED&&!deniedPending.pending(),"unknown status terminates pending without approval");
        BleRegistration wrapped=new BleRegistration(0x1c002);
        check(wrapped.receive(status(sequence,1),1)==BleRegistration.Result.ACCEPTED,"expected sequence followsDUML16bit wrapping");
        System.out.println("PASS: "+checks+" BLE registration checks; correlated approval, pending budget, unknown rejection. No hardware or radio.");
    }
    private static BleRegistration fresh(int sequence){return new BleRegistration(sequence);}
}
