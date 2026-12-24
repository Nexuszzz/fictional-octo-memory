import id.zekken.moontopia.core.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

/** Synthetic UDP peer: proves emitted packets and failsafes, never physical flight. */
public final class SafetyRegressionTests {
    static int checks, failures;
    static void check(boolean ok,String label){checks++;System.out.println((ok?"PASS: ":"FAIL: ")+label);if(!ok)failures++;}
    static void await(BooleanSupplier condition,String label)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while(!condition.getAsBoolean()&&System.nanoTime()<end)Thread.sleep(5);
        if(!condition.getAsBoolean())throw new AssertionError("fixture timeout: "+label);
    }
    static final class Peer implements AutoCloseable {
        final DatagramSocket socket=new DatagramSocket(new InetSocketAddress("127.0.0.1",0));
        volatile boolean alive=true;volatile int startReason=-1;volatile long lastDown;volatile int takeoffs, sticks;
        volatile Throwable error;volatile long ackAt,maxAckGap;
        final Thread thread;
        Peer()throws Exception{
            socket.setSoTimeout(100);
            thread=new Thread(()->{
                byte[] buf=new byte[8192];
                while(alive)try{
                    DatagramPacket p=new DatagramPacket(buf,buf.length);socket.receive(p);
                    byte[] b=Arrays.copyOf(buf,p.getLength());int session=Duml.le16(b,2),type=Duml.u(b[6]);
                    if(type==4){long t=NeoClient.now();if(ackAt>0)maxAckGap=Math.max(maxAckGap,t-ackAt);ackAt=t;}
                    byte[] ack=OpenLoopAndGamepadTests.header(type==0?9:34,session,1);
                    if(type==5)Duml.put16(ack,24,Duml.le16(b,4));
                    if(type==0||type==4||type==5)socket.send(new DatagramPacket(ack,ack.length,p.getSocketAddress()));
                    if(type==5)for(Duml.Packet frame:Duml.parse(Arrays.copyOfRange(b,20,b.length))){
                        if(frame.set==1&&frame.id==10){sticks++;if(OpenLoopAndGamepadTests.channel(frame.payload,2)<600)lastDown=NeoClient.now();}
                        if(frame.set==0x51&&frame.id==1)for(Duml.Packet inner:Duml.parse(frame.payload))
                            if(inner.set==3&&inner.id==0x2a&&inner.payload[0]==1)takeoffs++;
                    }
                    if(startReason>=0&&type==4){
                        byte[] osd=new byte[84];osd[38]=(byte)startReason;
                        byte[] payload=new Duml.Packet(3,2,123,0,3,0x43,osd).encode();
                        byte[] h=OpenLoopAndGamepadTests.header(8+payload.length,session,1);
                        byte[] reply=Duml.concat(Arrays.copyOf(h,8),payload);socket.send(new DatagramPacket(reply,reply.length,p.getSocketAddress()));
                    }
                }catch(SocketTimeoutException ignored){}catch(Throwable e){if(alive)error=e;}
            },"safety-fixture");thread.setDaemon(true);thread.start();
        }
        public void close()throws Exception{alive=false;socket.close();thread.join(500);if(error!=null)throw new AssertionError(error);}
    }
    public static void main(String[] args)throws Exception{
        AtomicBoolean block=new AtomicBoolean();CountDownLatch entered=new CountDownLatch(1),resume=new CountDownLatch(1);
        NeoClient.Listener listener=new NeoClient.Listener(){
            public void event(String k,String m){}
            public void videoReset(){if(block.compareAndSet(true,false)){entered.countDown();try{if(!resume.await(3,TimeUnit.SECONDS))throw new AssertionError("worker latch");}catch(InterruptedException e){throw new AssertionError(e);}}}
        };
        try(Peer peer=new Peer()){
            NeoClient client=new NeoClient("0123456789ABCDEF0123456789ABCDEF",listener);
            try{
                client.openLoop(true);client.connect(DatagramSocket::new,"127.0.0.1",peer.socket.getLocalPort());
                await(client::controlReady,"link");client.input.foreground(true);client.input.enable();
                client.forceLand();await(()->peer.lastDown>0,"force land starts");
                Thread.sleep(420);
                check(!client.forceLanding()&&NeoClient.now()-peer.lastDown>100,"Force Land cancels when heartbeat exceeds 250 ms");
                client.cancelForceLand();client.input.lock();long previousDown=peer.lastDown;
                client.forceLand();Thread.sleep(120);
                check(!client.forceLanding()&&peer.lastDown==previousDown,"disabled input cannot start throttle-down");

                client.input.enable();client.forceLand();int stickStart=peer.sticks;
                long end=NeoClient.now()+600;
                while(NeoClient.now()<end){client.input.update("",NeoClient.now());Thread.sleep(25);}
                check(client.forceLanding()&&NeoClient.now()-peer.lastDown<110,"fresh neutral heartbeat keeps manual descent active beyond 250ms without WLM/OSD");
                int stickCount=peer.sticks-stickStart;
                check(stickCount>=8&&stickCount<=15,"stick scheduler near 20Hz: "+stickCount+" frames over ~600ms (host timing)");
                check(peer.maxAckGap>0&&peer.maxAckGap<460,"host observed ACK intervals below 460ms: max="+peer.maxAckGap+"ms");

                client.cancelForceLand();client.input.enable();
                client.flight(1);await(()->peer.takeoffs>0,"initial takeoff packet");int first=peer.takeoffs;
                Thread.sleep(650);
                check(peer.takeoffs==first,"no takeoff auto-retry after stale UI heartbeat");

                client.cancelForceLand();block.set(true);client.videoEnabled(false);
                if(!entered.await(2,TimeUnit.SECONDS))throw new AssertionError("worker did not block");
                client.forceLand();client.input.foreground(false);client.release();
                client.input.foreground(true);client.input.enable();previousDown=peer.lastDown;resume.countDown();Thread.sleep(150);
                check(!client.forceLanding()&&peer.lastDown==previousDown,"focus loss invalidates an already queued Force Land intent");

                client.cancelForceLand();peer.startReason=0x80;
                await(()->client.telemetry()!=null&&client.telemetry().startReason==0x80,"FC refusal");
                peer.startReason=-1;Thread.sleep(1150);
                check(!client.controlReady(),"known FC rejection remains blocked after OSD freshness expires");
                peer.startReason=0;await(()->client.telemetry()!=null&&client.telemetry().startReason==0,"new FC status");
                check(client.controlReady(),"new zero FC status can clear the remembered rejection");
                check(peer.sticks>10,"synthetic peer received stick stream without WLM negotiation");
            }finally{resume.countDown();client.stop();}
        }
        if(failures!=0)throw new AssertionError(failures+" of "+checks+" safety regressions failed");
        System.out.println("PASS: "+checks+" safety regression checks (synthetic peer only).");
    }
}
