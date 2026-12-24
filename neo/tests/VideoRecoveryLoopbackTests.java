import id.zekken.moontopia.core.*;
import java.net.*;
import java.lang.reflect.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Offline camera recovery integration. */
public final class VideoRecoveryLoopbackTests {
    static Object field(Object o,String name)throws Exception{Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}
    public static void main(String[] args)throws Exception{
        AtomicInteger frames=new AtomicInteger();
        try(SessionStartupTests.Peer peer=new SessionStartupTests.Peer(true)){
            NeoClient client=new NeoClient(WlmStatusStartTests.APP,new NeoClient.Listener(){
                public void event(String k,String m){}
                public void video(HevcStream.Frame f){frames.incrementAndGet();}
            });
            try{
                client.connect(DatagramSocket::new,"127.0.0.1",peer.socket.getLocalPort());
                SessionStartupTests.await(client::controlReady,3500,"synthetic WLM and telemetry ready");
                SessionStartupTests.await(()->peer.keyframe,1500,"initial camera request sent");
                byte[] au={0,0,0,1,0x40,1,0x11,0,0,0,1,0x42,1,0x22,0,0,0,1,0x44,1,0x33,0,0,0,1,0x26,1,0x55};
                NeoWire wire=(NeoWire)field(client,"wire");DatagramSocket local=(DatagramSocket)field(client,"socket");
                byte[] raw=OpenLoopAndGamepadTests.header(20+au.length,wire.session,2);
                Duml.put16(raw,4,wire.base+8);raw[7]=0;for(int i=0;i<7;i++)raw[7]^=raw[i];
                raw[16]=1;raw[17]=1;System.arraycopy(au,0,raw,20,au.length);
                peer.socket.send(new DatagramPacket(raw,raw.length,InetAddress.getByName("127.0.0.1"),local.getLocalPort()));
                SessionStartupTests.await(()->frames.get()>0,1000,"one real UDP video packet reaches HEVC listener");
                Thread.sleep(150);peer.keyframe=false;peer.config=false;
                long start=NeoClient.now();VideoRecovery recovery=new VideoRecovery();
                recovery.tick(start,true,true);
                while(NeoClient.now()-start<6500&&!peer.keyframe){
                    long age=client.age();
                    boolean eligible=client.linked()&&client.videoEnabled()&&age>=0&&age<1500
                            &&(client.negotiated()||(client.openLoop()&&client.wlmIdentityKnown()));
                    if(recovery.tick(NeoClient.now(),eligible,false))client.recoverVideo();
                    Thread.sleep(80);
                }
                SessionStartupTests.await(()->peer.keyframe&&peer.config,1500,"automatic recovery requests configuration/keyframe");
                if(recovery.total()!=1)throw new AssertionError("Unexpected request count");
                if(client.input.enabled())throw new AssertionError("Camera recovery must not arm control");
                System.out.println("PASS: stalled video, UDP alive, one automatic camera recovery after "+(NeoClient.now()-start)+"ms");
            }finally{client.stop();}
        }
    }
}
