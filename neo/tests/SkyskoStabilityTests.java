import id.zekken.moontopia.core.*;
import java.net.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.nio.file.*;

/** Synthetic packets and a localhost-only peer. No radio or aircraft. */
public final class SkyskoStabilityTests {
    static void require(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    static final byte[] IDR=Duml.hex("00000001400111000000014201220000000144013300000001260155");
    static final byte[] P=Duml.hex("0000000102011122");
    static byte[] packet(int session,int id,int part,int count,byte[] data){
        byte[] raw=OpenLoopAndGamepadTests.header(20+data.length,session,2);
        Duml.put16(raw,4,(id*128+part)*8);
        raw[7]=0;for(int i=0;i<7;i++)raw[7]^=raw[i];
        raw[16]=(byte)id;raw[17]=(byte)((count&127)|((part&1)<<7));Duml.put16(raw,18,part>>1);
        System.arraycopy(data,0,raw,20,data.length);return raw;
    }
    static void launch(){
        LaunchReadiness r=new LaunchReadiness();
        for(long t=0;t<3500;t+=100){r.observe(t,true,true,25);require(!r.ready(t),"early");}
        r.observe(3500,true,true,45);require(r.ready(3500),"stable");
        require(!r.ready(4000),"stale UI");
        r.observe(4100,true,true,40);require(!r.ready(4100),"heartbeat gap");
        for(int i=0;i<4;i++){
            for(long t=6000;t<=10000;t+=100)r.observe(t,true,true,10);
            require(r.ready(10000),"recovered");
            r.observe(10100,i!=0,i!=1,i==2?-1:i==3?460:10);
            require(!r.ready(10100),"lost precondition "+i);
            r.reset();
        }
    }
    static void restart()throws Exception{
        List<HevcStream.Frame> output=new ArrayList<>();
        HevcStream stream=new HevcStream(output::add);NeoVideo video=new NeoVideo(stream);
        for(int i=0;i<1491;i++)video.accept(packet(1,i,0,1,P),100+i*33);
        require(stream.skipped==1491&&!stream.configured()&&output.isEmpty(),"must not show dependent frames as live");
        video.accept(packet(1,1491,0,1,IDR),50000);
        require(output.size()==1&&stream.configured(),"late initial IDR");
        video.accept(packet(1,1492+150,0,1,IDR),53000);
        require(output.size()==2,"rejoin far beyond half the frame counter");
        byte[] fixture=Files.readAllBytes(Paths.get("src/androidTest/assets/decoder-fixture-1080.hevc"));
        ByteArrayOutputStream unit=new ByteArrayOutputStream();int count=0;
        long start=System.nanoTime();
        for(byte[] nal:HevcStream.nals(fixture)){
            if(HevcStream.nalType(nal)==35&&unit.size()>0){
                stream.accept(unit.toByteArray(),55000+count++*33);unit.reset();
            }
            unit.write(nal);
        }
        stream.accept(unit.toByteArray(),55000+count++*33);
        require(output.size()==count+2&&HevcStream.dimensions(output.get(2).configuration)[0]==1920,"1080 fixture");
        System.out.println("PASS HEVC "+count+" access units, 1491 dependent frames gated, resync, parseMs="+(System.nanoTime()-start)/1000000);
    }
    static void early()throws Exception{
        try(DatagramSocket socket=new DatagramSocket(new InetSocketAddress("127.0.0.1",0))){
            socket.setSoTimeout(2000);
            AtomicInteger frames=new AtomicInteger();
            NeoClient client=new NeoClient(WlmStatusStartTests.APP,new NeoClient.Listener(){
                public void event(String k,String msg){}
                public void video(HevcStream.Frame f){frames.incrementAndGet();}
            });
            try{
                client.connect(DatagramSocket::new,"127.0.0.1",socket.getLocalPort());
                DatagramPacket open=new DatagramPacket(new byte[512],512);socket.receive(open);
                int session=Duml.le16(open.getData(),2);
                for(byte[] b:List.of(packet(session^7,0,0,1,IDR),packet(session,1,0,1,IDR)))
                    socket.send(new DatagramPacket(b,b.length,open.getSocketAddress()));
                Thread.sleep(50);
                require(!client.linked()&&frames.get()==0,"no video before valid session ack");
                byte[] ack=OpenLoopAndGamepadTests.header(9,session,1);
                socket.send(new DatagramPacket(ack,ack.length,open.getSocketAddress()));
                SessionStartupTests.await(()->frames.get()==1,1200,"first keyframe retained across ACK");
                require(client.videoPackets()==1&&!client.input.enabled(),"wrong session rejected");
            }finally{client.stop();}
        }
    }
    static void soft()throws Exception{
        AtomicInteger frames=new AtomicInteger(),resets=new AtomicInteger();
        CountDownLatch blocked=new CountDownLatch(1),go=new CountDownLatch(1);
        NeoClient client=new NeoClient(WlmStatusStartTests.APP,new NeoClient.Listener(){
            public void event(String k,String msg){}
            public void video(HevcStream.Frame f){
                if(frames.incrementAndGet()==1){blocked.countDown();try{go.await(2,TimeUnit.SECONDS);}catch(InterruptedException ignored){}}
            }
            public void videoReset(){resets.incrementAndGet();}
        });
        try(SessionStartupTests.Peer peer=new SessionStartupTests.Peer(true)){
            client.connect(DatagramSocket::new,"127.0.0.1",peer.socket.getLocalPort());
            SessionStartupTests.await(client::negotiated,3000,"ready");
            NeoWire wire=(NeoWire)VideoRecoveryLoopbackTests.field(client,"wire");
            DatagramSocket local=(DatagramSocket)VideoRecoveryLoopbackTests.field(client,"socket");
            SocketAddress dest=new InetSocketAddress("127.0.0.1",local.getLocalPort());
            byte[] b=packet(wire.session,1,0,1,IDR);peer.socket.send(new DatagramPacket(b,b.length,dest));
            require(blocked.await(1,TimeUnit.SECONDS),"first frame reaches video worker");
            int before=client.rx(),generation=resets.get();
            SessionStartupTests.await(()->client.rx()>=before+3,500,"UDP still processing during blocked video");
            go.countDown();Thread.sleep(2600);
            peer.keyframe=false;client.requestVideoKeyframe();
            SessionStartupTests.await(()->peer.keyframe,1200,"request without disabling P frames");
            b=packet(wire.session,2,0,1,P);peer.socket.send(new DatagramPacket(b,b.length,dest));
            SessionStartupTests.await(()->frames.get()==2,1000,"raw recording request preserves live reference");
            b=packet(wire.session,3,0,2,Arrays.copyOf(IDR,12));peer.socket.send(new DatagramPacket(b,b.length,dest));
            SessionStartupTests.await(()->client.videoPackets()==3,1000,"partial accepted");
            client.recoverVideo();Thread.sleep(30);
            b=packet(wire.session,3,1,2,Arrays.copyOfRange(IDR,12,IDR.length));peer.socket.send(new DatagramPacket(b,b.length,dest));
            SessionStartupTests.await(()->frames.get()==3,1000,"recovery retains partially assembled IDR");
            require(resets.get()==generation&&!client.input.enabled(),"no decoder reset or control change");
            System.out.println("PASS worker isolation, soft recovery and recording while receiving camera");
        }finally{go.countDown();client.stop();}
    }
    public static void main(String[] args)throws Exception{
        launch();restart();early();soft();
        System.out.println("PASS launch gate, session ACK ordering, loss handling");
    }
}
