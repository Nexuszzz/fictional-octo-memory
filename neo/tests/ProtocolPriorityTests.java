import id.zekken.moontopia.core.*;
import java.lang.reflect.*;
import java.net.*;
import java.util.*;

/** Bounded localhost transport harness; no aircraft, radio, or flight command. */
public final class ProtocolPriorityTests {
    static int checks;
    static void check(boolean yes,String label){checks++;if(!yes)throw new AssertionError(label);}
    static void set(NeoClient c,String name,Object value)throws Exception{Field f=NeoClient.class.getDeclaredField(name);f.setAccessible(true);f.set(c,value);}
    static void invoke(NeoClient c,String name,Class<?>[] types,Object... args)throws Exception{
        Method m=NeoClient.class.getDeclaredMethod(name,types);m.setAccessible(true);m.invoke(c,args);
    }
    static Duml.Packet receive(DatagramSocket peer)throws Exception{byte[] b=new byte[4096];DatagramPacket p=new DatagramPacket(b,b.length);peer.receive(p);return Duml.parse(Arrays.copyOfRange(b,20,p.getLength())).get(0);}
    public static void main(String[] args)throws Exception{
        NeoClient c=new NeoClient("0123456789ABCDEFGHIJ",(k,m)->{});
        try(DatagramSocket peer=new DatagramSocket(new InetSocketAddress("127.0.0.1",0));DatagramSocket socket=new DatagramSocket()){
            peer.setSoTimeout(250);socket.connect(new InetSocketAddress("127.0.0.1",peer.getLocalPort()));
            NeoWire w=new NeoWire(0x2345,0x1000);set(c,"wire",w);set(c,"socket",socket);set(c,"linked",true);
            byte[] setup=new Duml.Packet(2,7,1,0x40,0,1,new byte[0]).encode();
            long at=NeoClient.now();for(int i=0;i<NeoWire.MAX_PENDING;i++)w.frame(setup,at,false);
            for(int i=0;i<10;i++)invoke(c,"framedBestEffort",new Class<?>[]{byte[].class},new Duml.Packet(0xee,0xe9,200+i,0,0x51,0x13,new byte[]{(byte)i}).encode());
            byte[] critical=new Duml.Packet(0xee,0xe9,777,0xc0,0x51,0x17,new byte[]{0}).encode();
            invoke(c,"framed",new Class<?>[]{byte[].class,boolean.class},critical,false);
            w.ack(0x1008);invoke(c,"flushDeferred",new Class<?>[0]);
            Duml.Packet first=receive(peer);
            check(first.id==0x17&&first.seq==777,"mandatory WLM reply must precede queued periodic status under window pressure; got51/"+Integer.toHexString(first.id));
            w.ack(0x1000+(NeoWire.MAX_PENDING+1)*8);invoke(c,"flushDeferred",new Class<?>[0]);
            Duml.Packet last=receive(peer);
            check(last.id==0x13&&last.seq==209&&last.payload[0]==9,"only latest unsent periodic status is retained");
            boolean extra=false;try{receive(peer);extra=true;}catch(SocketTimeoutException expected){}
            check(!extra,"periodic backlog is coalesced instead of replaying ten stale statuses");
            check(!c.input.enabled()&&FlightInput.INPUT_TTL_MS==250,"queue change cannot enable controls or alter TTL");
            set(c,"linked",false);
        }finally{set(c,"linked",false);c.stop();}
        recoveryOnDependentOnlyStream();
        System.out.println("PASS: "+checks+" protocol priority/coalescing checks; localhost only.");
    }
    static void recoveryOnDependentOnlyStream()throws Exception{
        NeoClient c=new NeoClient("0123456789ABCDEFGHIJ",(k,m)->{});
        try(DatagramSocket peer=new DatagramSocket(new InetSocketAddress("127.0.0.1",0));DatagramSocket socket=new DatagramSocket()){
            peer.setSoTimeout(250);socket.connect(new InetSocketAddress("127.0.0.1",peer.getLocalPort()));
            NeoWire wire=new NeoWire(0x2345,0x1000);HevcStream hevc=new HevcStream(f->{});
            set(c,"wire",wire);set(c,"socket",socket);set(c,"linked",true);set(c,"negotiated",true);
            set(c,"wlm",new NeoWlm("0123456789ABCDEFGHIJ",()->1));set(c,"hevc",hevc);set(c,"video",new NeoVideo(hevc));
            set(c,"videoWindow",new ReceiveWindow(0x1000));set(c,"dataWindow",new ReceiveWindow(0x1000));
            byte[] dependent=Duml.hex("000000010201aabb");hevc.accept(dependent,NeoClient.now());
            set(c,"videoPackets",1L);set(c,"cameraStarted",true);
            long at=NeoClient.now();
            for(String field:new String[]{"openedAt","negotiationAt","lastRx","lastStatus","lastMode","lastAuthority","lastCamKeepAlive","lastPing","lastRetry","lastAck","lastStick"})set(c,field,at);
            set(c,"lastRecovery",at-2600);
            invoke(c,"tick",new Class<?>[]{long.class},0L);
            Duml.Packet outer1=receive(peer),inner1=Duml.parse(outer1.payload).get(0);
            Duml.Packet outer2=receive(peer),inner2=Duml.parse(outer2.payload).get(0);
            check(inner1.set==2&&inner1.id==0xb5&&inner2.set==2&&inner2.id==0xeb,"dependent-only rejoin requests hardware-accepted Neo camera commands (02/B5 + 02/EB)");
            check(hevc.waiting()&&hevc.frames==0&&!c.input.enabled(),"recovery neither bypasses HEVC gate nor enables controls");
            set(c,"linked",false);
        }finally{set(c,"linked",false);c.stop();}
    }
}
