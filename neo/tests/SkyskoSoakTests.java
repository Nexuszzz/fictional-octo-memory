import id.zekken.moontopia.core.*;
import java.net.*;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Optional 60s localhost soak. Synthetic peer, neutral input, no aircraft or physical network. */
public final class SkyskoSoakTests {
    static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static List<byte[]> fixture()throws Exception{
        List<byte[]> units=new ArrayList<>();
        ByteArrayOutputStream unit=new ByteArrayOutputStream();
        for(byte[] nal:HevcStream.nals(Files.readAllBytes(Paths.get("src/androidTest/assets/decoder-fixture-1080.hevc")))){
            if(HevcStream.nalType(nal)==35&&unit.size()>0){units.add(unit.toByteArray());unit.reset();}
            unit.write(nal);
        }
        if(unit.size()>0)units.add(unit.toByteArray());
        return units;
    }
    public static void main(String[] args)throws Exception{
        List<byte[]> units=fixture();
        AtomicInteger output=new AtomicInteger(),keyframes=new AtomicInteger();
        AtomicLong lastFrame=new AtomicLong();
        NeoClient client=new NeoClient(WlmStatusStartTests.APP,new NeoClient.Listener(){
            public void event(String k,String message){if(k.equals("error"))System.out.println(message);}
            public void video(HevcStream.Frame f){
                if(f.keyframe)keyframes.incrementAndGet();
                if(output.incrementAndGet()==160){
                    try{Thread.sleep(550);}catch(InterruptedException ex){Thread.currentThread().interrupt();}
                }
                lastFrame.set(NeoClient.now());
            }
        });
        try(SessionStartupTests.Peer peer=new SessionStartupTests.Peer(true)){
            client.connect(DatagramSocket::new,"127.0.0.1",peer.socket.getLocalPort());
            SessionStartupTests.await(client::controlReady,4000,"strict link with telemetry");
            int session=((NeoWire)VideoRecoveryLoopbackTests.field(client,"wire")).session;
            int port=((DatagramSocket)VideoRecoveryLoopbackTests.field(client,"socket")).getLocalPort();
            InetSocketAddress dest=new InetSocketAddress("127.0.0.1",port);
            client.input.foreground(true);client.input.enable();
            long start=NeoClient.now(),maxAck=0,maxInputGap=0,lastInput=start;
            int inject=0,seq=0;
            for(int frame=0;frame<1800;frame++){
                long due=start+frame*1000L/30;
                long wait=due-NeoClient.now();
                if(wait>0)Thread.sleep(wait);
                long now=NeoClient.now();
                maxInputGap=Math.max(maxInputGap,now-lastInput);lastInput=now;
                require(client.input.enabled()&&client.controlReady(),"unexpected lock at "+frame);
                client.input.update("",now);
                long ack=client.ackAge();
                if(frame>10)require(ack>=0,"no ACK progress");
                maxAck=Math.max(maxAck,ack);
                byte[] unit=units.get(frame%units.size());
                int count=(unit.length+1451)/1452;
                for(int part=0;part<count;part++){
                    seq++;
                    if(frame%300==54&&part==0){inject++;continue;}
                    byte[] b=SkyskoStabilityTests.packet(session,frame,part,count,
                        Arrays.copyOfRange(unit,part*1452,Math.min(unit.length,(part+1)*1452)));
                    Duml.put16(b,4,seq*8);b[7]=0;for(int i=0;i<7;i++)b[7]^=b[i];
                    peer.socket.send(new DatagramPacket(b,b.length,dest));
                }
            }
            long elapsed=NeoClient.now()-start;
            System.out.println("Localhost elapsedMs="+elapsed+" injectedLoss="+inject+" blockedVideoMs=550 neutralSticks="+peer.sticks
                +" maxStickGapMs="+peer.maxStickGap+" maxInputGapMs="+maxInputGap+" maxSampledAckAgeMs="+maxAck);
            System.out.println("Output="+output.get()+" keyframes="+keyframes.get()+" "+client.videoSummary());
            require(elapsed>=59900&&inject==6&&client.videoDrops()>=6&&output.get()>1000&&NeoClient.now()-lastFrame.get()<500,"video recovery");
            require(peer.sticks>900&&peer.maxStickGap<250&&maxInputGap<250&&maxAck<250,"neutral stream or ACK delay");
            require(client.input.enabled()&&client.controlReady()&&!client.openLoop(),"strict control remained enabled");
            System.out.println("PASS 60s localhost video loss, consumer stall, neutral stick timing and ACK progress");
        }finally{client.stop();}
    }
}
