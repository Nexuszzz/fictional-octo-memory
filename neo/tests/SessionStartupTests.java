import id.zekken.moontopia.core.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Synthetic UDP peer only: status-based WLM bootstrap and mode-switch grace. */
public final class SessionStartupTests {
    static int checks;
    static void check(boolean ok,String label){checks++;if(!ok)throw new AssertionError(label);}
    static void await(BooleanSupplier predicate,long timeout,String label)throws Exception{
        long end=NeoClient.now()+timeout;while(!predicate.getAsBoolean()&&NeoClient.now()<end)Thread.sleep(10);
        check(predicate.getAsBoolean(),label);
    }
    static final class Peer implements AutoCloseable {
        final DatagramSocket socket=new DatagramSocket(new InetSocketAddress("127.0.0.1",0));
        final boolean complete;volatile boolean alive=true,sentStatus,exchanged,config,keyframe;volatile int resultRequests;
        volatile int sticks;
        volatile long lastStickAt, maxStickGap;
        volatile Throwable error;final Thread thread;
        Peer(boolean complete)throws Exception{
            this.complete=complete;socket.setSoTimeout(100);
            thread=new Thread(()->{byte[] buffer=new byte[8192];while(alive)try{
                DatagramPacket incoming=new DatagramPacket(buffer,buffer.length);socket.receive(incoming);
                byte[] b=Arrays.copyOf(buffer,incoming.getLength());int session=Duml.le16(b,2),type=Duml.u(b[6]);
                byte[] ack=OpenLoopAndGamepadTests.header(type==0?9:34,session,1);
                if(type==5)Duml.put16(ack,24,Duml.le16(b,4));send(ack,incoming);
                if(type==5)for(Duml.Packet p:Duml.parse(Arrays.copyOfRange(b,20,b.length))){
                    if(p.set==1&&p.id==10){
                        long now=NeoClient.now();
                        if(lastStickAt>0)maxStickGap=Math.max(maxStickGap,now-lastStickAt);
                        lastStickAt=now;sticks++;
                    }
                    if(p.set==0x18&&(p.id==0x37||p.id==0x3c||p.id==0x47))config=true;
                    if(p.set==0x51&&p.id==1)for(Duml.Packet inner:Duml.parse(p.payload)){
                        if((inner.set==2&&inner.id==0xb5)||(inner.set==9&&inner.id==0xfd))keyframe=true;
                        if(inner.set==0x51&&inner.id==2&&!sentStatus){sentStatus=true;reply(WlmStatusStartTests.peer(WlmStatusStartTests.status()),session,incoming);}
                        if(inner.set==0x51&&inner.id==6&&inner.type==0x40){
                            resultRequests++;
                            if(complete){reply(new Duml.Packet(0xe9,0xee,inner.seq,0xc0,0x51,6,new byte[]{0}),session,incoming);reply(new Duml.Packet(0xe9,0xee,777,0x40,0x51,6,inner.payload),session,incoming);exchanged=true;}
                        }
                    }
                }
                if(exchanged&&type==4)reply(new Duml.Packet(3,2,100,0,3,0x43,new byte[84]),session,incoming);
            }catch(SocketTimeoutException ignored){}catch(Throwable e){if(alive)error=e;}},"status-only-peer");
            thread.setDaemon(true);thread.start();
        }
        void send(byte[] bytes,DatagramPacket destination)throws Exception{socket.send(new DatagramPacket(bytes,bytes.length,destination.getSocketAddress()));}
        void reply(Duml.Packet p,int session,DatagramPacket destination)throws Exception{
            byte[] payload=p.encode(),frame=OpenLoopAndGamepadTests.header(34+payload.length,session,1);
            System.arraycopy(payload,0,frame,34,payload.length);send(frame,destination);
        }
        public void close()throws Exception{alive=false;socket.close();thread.join(500);if(error!=null)throw new AssertionError(error);}
    }
    public static void main(String[] args)throws Exception{
        try(Peer peer=new Peer(true)){
            NeoClient client=new NeoClient(WlmStatusStartTests.APP,(k,m)->{});
            try{
                client.connect(DatagramSocket::new,"127.0.0.1",peer.socket.getLocalPort());
                await(client::controlReady,3500,"status-only peer completes WLM and OSD without51/08");
                await(()->peer.config&&peer.keyframe,1500,"video requests follow completed negotiation");
                check(peer.resultRequests==1,"status-only bootstrap sends one result request");
                check(client.videoPackets()==0,"no camera success fabricated when peer sends no video");
            }finally{client.stop();}
        }
        List<String> events=new CopyOnWriteArrayList<>();
        try(Peer peer=new Peer(false)){
            NeoClient client=new NeoClient(WlmStatusStartTests.APP,(k,m)->events.add(k+":"+m));
            try{
                client.openLoop(true);client.connect(DatagramSocket::new,"127.0.0.1",peer.socket.getLocalPort());
                await(client::linked,2000,"stalled status-only peer links in Open-Loop");
                await(()->peer.resultRequests==1,2000,"stalled peer received result probe");
                Thread.sleep(15200);
                check(client.linked()&&!client.negotiated(),"Open-Loop stays linked without fabricating negotiated");
                client.recoverVideo();Thread.sleep(80);
                check(events.stream().anyMatch(x->x.contains("Permintaan stream kamera Open-Loop dikirim")),"Open-Loop attempts camera startup once Neo identity is known");
                client.input.foreground(true);client.input.enable();client.input.update("W",NeoClient.now());
                client.openLoop(false);Thread.sleep(200);
                client.recoverVideo();Thread.sleep(100);
                check(events.stream().anyMatch(x->x.contains("Video menunggu negosiasi WLM")),"strict mode still gates video until bidirectional WLM completes");
                Thread.sleep(350);
                check(!client.openLoop()&&client.linked()&&!client.input.enabled(),"strict switch starts new grace while locking input");
                check(client.age()<250,"strict grace retains fresh transport replies");
                check(events.stream().noneMatch(x->x.startsWith("error:")),"strict switch does not reuse expired Open-Loop deadline");
                long repeated=events.stream().filter(x->x.contains("state:Open-Loop eksperimental · Negosiasi WLM · menunggu balasan 51/06")).count();
                check(repeated==1,"unchanged phase logged once instead of every second");
            }finally{client.stop();}
        }
        System.out.println("PASS: "+checks+" session-start checks with synthetic UDP peers; no hardware/rendering/flight.");
    }
}
