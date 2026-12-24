import id.zekken.moontopia.core.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

/** Captured transport response plus scrubbed OSD layout; all network tests use loopback only. */
public final class TransportCaptureTests {
    private static final int SESSION=0xa118;
    // USB RNDIS, one HELLO-only probe, 2026-11-27. Session is ephemeral, not an aircraft identity.
    private static final byte[] OBSERVED_REPLY=Duml.hex("0f8018a10000003601000000000000");
    // Header/layout from one captured03/43, with every payload byte zeroed for privacy.
    // CRC16 was recomputed independently offline after scrubbing; this is not raw telemetry.
    private static final byte[] SCRUBBED_OSD=Duml.hex(
            "55610424030a8bb7000343"+
            "000000000000000000000000000000000000000000000000000000000000000000000000000000000000"+
            "000000000000000000000000000000000000000000000000000000000000000000000000000000000000"+
            "fa44");
    private static int checks;
    private static void check(boolean yes,String name){checks++;if(!yes)throw new AssertionError(name);}
    private static void waitFor(BooleanSupplier condition,long timeout,String name)throws Exception{
        long until=NeoClient.now()+timeout;
        while(NeoClient.now()<until){if(condition.getAsBoolean()){check(true,name);return;}Thread.sleep(10);}
        throw new AssertionError(name);
    }
    private static void checksum(byte[] bytes){bytes[7]=0;for(int i=0;i<7;i++)bytes[7]^=bytes[i];}
    private static byte[] datagram(int length,int session,int type){
        byte[] b=new byte[length];Duml.put16(b,0,length|0x8000);Duml.put16(b,2,session);b[6]=(byte)type;checksum(b);return b;
    }
    public static void main(String[] args)throws Exception{
        acknowledgementClassifier();
        datagramResynchronization();
        extendedReplyLoopback();
        System.out.println("PASS: "+checks+" transport capture checks; strict15-byte response, complete-datagram resync, BLE partial-frame preservation and loopback readiness gates. No aircraft/radio commands.");
    }
    private static void acknowledgementClassifier(){
        check(OBSERVED_REPLY.length==15&&Duml.le16(OBSERVED_REPLY,4)==0&&OBSERVED_REPLY[6]==0,"fixture is the observed fifteen-byte type0 response");
        check(NeoWire.validDatagram(OBSERVED_REPLY,SESSION),"captured reply passes independent length/session/header checksum requirements");
        check(NeoWire.sessionAcknowledgement(OBSERVED_REPLY,SESSION),"observed response recognized");
        check(!NeoWire.sessionAcknowledgement(OBSERVED_REPLY,SESSION^8),"reply for another session rejected");
        byte[] wrong=OBSERVED_REPLY.clone();wrong[7]^=1;
        check(!NeoWire.sessionAcknowledgement(wrong,SESSION),"bad header checksum rejected");
        wrong=OBSERVED_REPLY.clone();wrong[0]=14;checksum(wrong);
        check(!NeoWire.sessionAcknowledgement(wrong,SESSION),"declared/actual length mismatch rejected");
        for(int i=8;i<15;i++){
            wrong=OBSERVED_REPLY.clone();wrong[i]=i==8?0:(byte)1;
            check(!NeoWire.sessionAcknowledgement(wrong,SESSION),"unobserved extended response payload rejected atbyte"+i);
        }
        wrong=OBSERVED_REPLY.clone();Duml.put16(wrong,4,8);checksum(wrong);
        check(!NeoWire.sessionAcknowledgement(wrong,SESSION),"extended reply requires sequencezero");
        wrong=OBSERVED_REPLY.clone();wrong[6]=1;checksum(wrong);
        check(!NeoWire.sessionAcknowledgement(wrong,SESSION),"fifteen-byte type1 is not the observed reply");
        wrong=OBSERVED_REPLY.clone();wrong[1]&=0x7f;checksum(wrong);
        check(!NeoWire.sessionAcknowledgement(wrong,SESSION),"extended reply requires observed upper header flag");
        for(int length:new int[]{14,16,34,48}){
            wrong=datagram(length,SESSION,0);wrong[8]=1;
            check(!NeoWire.sessionAcknowledgement(wrong,SESSION),"arbitrary type0 length not accepted: "+length);
        }
        for(int length:new int[]{8,9})for(int type:new int[]{0,1})
            check(NeoWire.sessionAcknowledgement(datagram(length,SESSION,type),SESSION),"legacy short reply preserved length"+length+" type"+type);
        check(!NeoWire.sessionAcknowledgement(datagram(9,SESSION,2),SESSION),"short packet with another type rejected");
        check(!NeoWire.sessionAcknowledgement(new byte[7],SESSION),"truncated transport header rejected");
    }
    private static void datagramResynchronization(){
        check(SCRUBBED_OSD.length==97,"scrubbed observed OSD retains84-byte payload layout");
        List<Duml.Packet> clean=Duml.parse(SCRUBBED_OSD);
        check(clean.size()==1&&clean.get(0).set==3&&clean.get(0).id==0x43&&clean.get(0).payload.length==84,"pinned scrubbed OSD has valid DUML header and payload CRC");
        byte[] status=datagram(34+SCRUBBED_OSD.length,SESSION,1);
        // Independent transport-window fixture:96 outstanding video slots, no resend state.
        Duml.put16(status,8,0x55c8);Duml.put16(status,10,0x58c8);
        Duml.put16(status,16,0x1000);Duml.put16(status,18,0x1000);
        System.arraycopy(SCRUBBED_OSD,0,status,34,SCRUBBED_OSD.length);
        check(NeoWire.validDatagram(status,SESSION),"STAT fixture has correct transport header checksum");
        check(Duml.crc8(status,9,12)==Duml.u(status[12])&&(Duml.le16(status,10)&1023)==200,"window bytes form an incomplete CRC8-valid200-byte DUML candidate");
        List<Duml.Packet> decoded=Duml.parse(Arrays.copyOfRange(status,8,status.length));
        check(decoded.size()==1&&decoded.get(0).set==3&&decoded.get(0).id==0x43,"transport metadata cannot hide the later complete OSD");
        byte[] invalid=SCRUBBED_OSD.clone();invalid[invalid.length-1]^=1;
        decoded=Duml.parse(Duml.concat(invalid,Arrays.copyOfRange(status,8,status.length)));
        check(decoded.size()==1&&decoded.get(0).id==0x43,"bad CRC and incomplete candidate both resynchronize to the next valid frame");
        Duml.Stream ble=new Duml.Stream();
        check(ble.feed(Arrays.copyOf(SCRUBBED_OSD,6)).isEmpty(),"BLE stream preserves a partial frame instead of skipping it");
        decoded=ble.feed(Arrays.copyOfRange(SCRUBBED_OSD,6,SCRUBBED_OSD.length));
        check(decoded.size()==1&&decoded.get(0).payload.length==84,"BLE stream completes the original fragmented OSD");
        check(Duml.parse(Arrays.copyOf(SCRUBBED_OSD,6)).isEmpty(),"complete-datagram scanner emits no incomplete frame");
    }
    private static void extendedReplyLoopback()throws Exception{
        List<String> events=new CopyOnWriteArrayList<>();
        NeoClient client=new NeoClient("0123456789ABCDEFGHIJKLMNOPQRSTUV",(kind,message)->events.add(kind+":"+message));
        AtomicBoolean live=new AtomicBoolean(true);AtomicReference<Throwable> failure=new AtomicReference<>();
        AtomicInteger linkRequests=new AtomicInteger(),flightCommands=new AtomicInteger();
        try(DatagramSocket peer=new DatagramSocket(new InetSocketAddress("127.0.0.1",0))){
            peer.setSoTimeout(40);
            Thread server=new Thread(()->{
                byte[] buffer=new byte[4096];SocketAddress target=null;int session=0;long lastStatus=0;
                try{while(live.get()){
                    try{
                        DatagramPacket packet=new DatagramPacket(buffer,buffer.length);peer.receive(packet);target=packet.getSocketAddress();
                        byte[] bytes=Arrays.copyOf(buffer,packet.getLength());session=Duml.le16(bytes,2);
                        if(bytes[6]==0){
                            byte[] response=OBSERVED_REPLY.clone();Duml.put16(response,2,session);checksum(response);
                            peer.send(new DatagramPacket(response,response.length,target));
                        }
                        if(bytes[6]==5){
                            byte[] ack=datagram(34,session,1);Duml.put16(ack,24,Duml.le16(bytes,4));
                            peer.send(new DatagramPacket(ack,ack.length,target));
                            for(Duml.Packet outer:Duml.parse(Arrays.copyOfRange(bytes,20,bytes.length))){
                                if(outer.set==3&&outer.id==0x2a)flightCommands.incrementAndGet();
                                if(outer.set==0x51&&outer.id==1)for(Duml.Packet inner:Duml.parse(outer.payload)){
                                    if(inner.set==0x51&&inner.id==2)linkRequests.incrementAndGet();
                                    if(inner.set==3&&inner.id==0x2a)flightCommands.incrementAndGet();
                                }
                            }
                        }
                    }catch(SocketTimeoutException ignored){}
                    if(target!=null&&NeoClient.now()-lastStatus>=40){
                        byte[] status=datagram(34,session,1);peer.send(new DatagramPacket(status,status.length,target));lastStatus=NeoClient.now();
                    }
                }}catch(Throwable problem){if(live.get())failure.set(problem);}
            },"fake-neo-extended-session");
            server.setDaemon(true);server.start();
            try{
                client.connect(DatagramSocket::new,"127.0.0.1",peer.getLocalPort());
                try{waitFor(client::linked,2000,"observed fifteen-byte variant passes the real UDP initial gate");}
                catch(AssertionError problem){throw new AssertionError(problem.getMessage()+"; events="+events+"; peer="+failure.get(),problem);}
                waitFor(()->linkRequests.get()>0,1500,"client starts WLM after the extended transport reply");
                check(events.stream().anyMatch(s->s.equals("transport:Respons sesi Neo 15 byte dikenali")),"new variant is reported without dumping packet/session identifiers");
                check(!client.negotiated()&&!client.controlReady()&&!client.input.enabled(),"transport acknowledgement alone never grants WLM or control readiness");
                client.flight(1);Thread.sleep(150);
                check(flightCommands.get()==0&&!client.negotiated(),"takeoff remains blocked without WLM and fresh OSD");
                check(failure.get()==null,"loopback peer completed without failure: "+failure.get());
            }finally{client.stop();live.set(false);peer.close();server.join(1000);}
        }
    }
}
