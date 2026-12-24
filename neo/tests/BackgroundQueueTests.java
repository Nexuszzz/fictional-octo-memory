import id.zekken.moontopia.core.*;
import java.util.*;

public final class BackgroundQueueTests {
    static int checks;
    static void check(boolean yes,String message){checks++;if(!yes)throw new AssertionError(message);}
    static byte[] packet(int id,int sequence){return new Duml.Packet(2,1,sequence,0x40,2,id,new byte[]{(byte)sequence}).encode();}
    public static void main(String[] args){
        BackgroundProtocolQueue q=new BackgroundProtocolQueue();
        for(int i=0;i<100;i++)q.offer(packet(0xd8,i));
        check(q.size()==1,"unsent periodic backlog coalesces by command");
        q.offer(packet(0xe8,100));q.offer(packet(0xd8,101));
        check(q.size()==2,"different commands remain distinct");
        Duml.Packet first=Duml.parse(q.poll()).get(0);
        check(first.id==0xd8&&first.seq==101,"replacement preserves fairness but carries newest data");
        check(Duml.parse(q.poll()).get(0).id==0xe8&&q.poll()==null,"FIFO fairness and empty behavior");
        NeoWlm w=new NeoWlm("0123456789ABCDEFGHIJ",()->1);
        q.offer(w.tunnel(packet(0xd8,1)));q.offer(w.tunnel(packet(0xd8,2)));
        check(q.size()==1,"routing counters cannot defeat tunneled coalescing");
        byte[] wrapped=q.poll();Duml.Packet outer=Duml.parse(wrapped).get(0);
        check(Duml.parse(outer.payload).get(0).seq==2,"latest complete tunnel bytes are retained");
        byte[] copy=packet(1,3);q.offer(copy);Arrays.fill(copy,(byte)0);
        check(!Duml.parse(q.poll()).isEmpty(),"queue owns its byte array");
        for(int i=0;i<30;i++)q.offer(packet(i,i));
        check(q.size()==16,"unique commands are bounded");
        q.clear();q.offer(new byte[]{1,2,3});
        check(q.size()==0,"clear and malformed input do not leave commands");
        NeoWire wire=new NeoWire(0x2345,0x1000);wire.frame(packet(1,1),100,false);wire.frame(packet(2,2),110,false);
        String context=wire.summary(150);
        check(context.contains("pending=2")&&context.contains("oldest=02/01")&&context.contains("ageMs=50"),"failure context identifies pending command without payload");
        boolean deadline=false;try{wire.retry(2101);}catch(IllegalStateException e){deadline=e.getMessage().equals("ACK protokol tidak diterima");}
        check(deadline,"protocol deadline stays2000ms");
        check(FlightInput.INPUT_TTL_MS==250,"input TTL unchanged");
        System.out.println("PASS: "+checks+" background queue/deadline checks; no network or aircraft.");
    }
}
