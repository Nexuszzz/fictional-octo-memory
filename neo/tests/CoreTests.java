import id.zekken.moontopia.core.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Host tests use captured vectors and an independent UDP peer, never a real aircraft. */
public final class CoreTests {
    static int checks;
    static void check(boolean condition,String name){checks++;if(!condition)throw new AssertionError(name);}
    static byte[] header(int n,int session,int type){byte[] b=new byte[n];Duml.put16(b,0,n|0x8000);Duml.put16(b,2,session);b[6]=(byte)type;for(int i=0;i<7;i++)b[7]^=b[i];return b;}
    static int channel(byte[] payload,int k){int out=0;for(int bit=0;bit<11;bit++){int at=24+k*11+bit;out|=((payload[at/8]>>(at%8))&1)<<bit;}return out;}
    public static void main(String[] args)throws Exception{
        // This vector is from the upstream Neo 1 DJI Fly capture, not our encoder output.
        byte[] fixture=Duml.hex("550d0433020e44ef4000014537");
        Duml.Packet decoded=Duml.parse(fixture).get(0);
        check(decoded.sender==2&&decoded.receiver==14&&decoded.seq==0xef44&&decoded.set==0&&decoded.id==1,"independent captured vector");
        check(Arrays.equals(new Duml.Packet(2,14,0xef44,0x40,0,1,new byte[0]).encode(),fixture),"wire bytes match upstream capture");
        Duml.Stream stream=new Duml.Stream();check(stream.feed(Arrays.copyOf(fixture,7)).isEmpty(),"partial BLE notification retained");check(stream.feed(Arrays.copyOfRange(fixture,7,fixture.length)).size()==1,"split notification decoded");
        byte[] broken=fixture.clone();broken[11]^=1;check(Duml.parse(broken).isEmpty(),"bad CRC rejected");check(Duml.parse(Duml.concat(broken,fixture)).size()==1,"resync after corrupted frame");
        FlightInput input=new FlightInput();input.foreground(true);input.update("W",100);check(input.sample(101)[1]==0,"locked input blocked");input.enable();input.update("WDR",1000);double[] axes=input.sample(1001);check(Math.abs(Math.hypot(axes[0],axes[1])-.25)<1e-9&&axes[2]==.25&&axes[3]==0,"diagonal normalized, yaw zero");
        input.update("WASDRF",2000);check(Arrays.equals(input.sample(2001),new double[4]),"opposite directions cancel");input.update("W",3000);check(input.sample(3251)[1]==0,"input TTL");input.foreground(false);input.foreground(true);check(!input.enabled()&&input.sample(3001)[1]==0,"resume does not restore held movement");
        Duml.Packet stick=Duml.parse(NeoWire.stick(new double[]{-1,1,.25,0},7,0x123456)).get(0);check(channel(stick.payload,0)==364&&channel(stick.payload,1)==1684&&channel(stick.payload,2)==1189&&channel(stick.payload,3)==1024,"independently decode all four channels");check(Duml.u(stick.payload[20])==0x56&&Duml.u(stick.payload[22])==0x12,"stick message counter");
        NeoWire wire=new NeoWire(0x2345,0xfff8);byte[] syn=wire.open();check(syn.length==48&&NeoWire.validDatagram(syn,0x2345),"SYN capture length and checksum");
        wire.frame(NeoWire.stick(new double[]{1,0,0,0},10,1),100,false);wire.frame(NeoWire.stick(new double[]{0,1,0,0},11,2),110,true);wire.ack(0);check(wire.retry(250).size()==1,"cumulative ACK handles sequence wrap");
        List<byte[]> repaired=wire.retry(360);check(repaired.size()==1&&channel(Duml.parse(Arrays.copyOfRange(repaired.get(0),20,repaired.get(0).length)).get(0).payload,1)==1024,"expired movement neutralized in-place without killing session");
        boolean stalled=false;try{wire.retry(2111);}catch(IllegalStateException e){stalled=true;}check(stalled,"2000ms total ACK stall terminates link");
        Duml.Packet inner=Duml.parse(NeoWire.flight(1,100)).get(0);check(inner.set==3&&inner.id==0x2a&&inner.seq==100&&inner.payload[0]==1,"takeoff uses Neo command, not Tello text");
        nativeProtocolTests();
        AtomicBoolean live=new AtomicBoolean(true),respond=new AtomicBoolean(true),moved=new AtomicBoolean(false),neutralAfterMove=new AtomicBoolean(false),tookoff=new AtomicBoolean(false);
        AtomicInteger startReason=new AtomicInteger(0),takeoffCount=new AtomicInteger(0);
        DatagramSocket peer=new DatagramSocket(new InetSocketAddress("127.0.0.1",0));peer.setSoTimeout(150);List<String> events=new CopyOnWriteArrayList<>();
        Thread server=new Thread(()->{byte[] b=new byte[4096];while(live.get()){try{
            DatagramPacket p=new DatagramPacket(b,b.length);peer.receive(p);if(!respond.get())continue;byte[] received=Arrays.copyOf(b,p.getLength());int session=Duml.le16(received,2);
            if(received[6]==0){byte[] ack=header(9,session,1);peer.send(new DatagramPacket(ack,ack.length,p.getSocketAddress()));}
            else if(received[6]==4){
                byte[] osd=new byte[42];Duml.put16(osd,16,12);Duml.put32(osd,32,2);osd[38]=(byte)startReason.get();osd[40]=75;
                byte[] frame=new Duml.Packet(3,2,500,0,3,0x43,osd).encode();byte[] message=header(34+frame.length,session,1);System.arraycopy(frame,0,message,34,frame.length);
                peer.send(new DatagramPacket(message,message.length,p.getSocketAddress()));
            }
            else if(received[6]==5){
                byte[] ack=header(34,session,1);Duml.put16(ack,24,Duml.le16(received,4));peer.send(new DatagramPacket(ack,ack.length,p.getSocketAddress()));
                for(Duml.Packet frame:Duml.parse(Arrays.copyOfRange(received,20,received.length))){
                    if(frame.set==1&&frame.id==10){int pitch=channel(frame.payload,1);if(pitch>1024)moved.set(true);if(moved.get()&&pitch==1024)neutralAfterMove.set(true);}
                    if(frame.set==0x51&&frame.id==1)for(Duml.Packet nested:Duml.parse(frame.payload)){
                        if(nested.set==3&&nested.id==0x2a&&nested.payload[0]==1){tookoff.set(true);takeoffCount.incrementAndGet();}
                        if(nested.set==0x51&&nested.id==2){
                            byte[] announce=Duml.concat(Duml.hex("00001a"),"ABCDEFGHIJKLMNOPQRST".getBytes(),new byte[]{0});
                            reply(peer,p,session,new Duml.Packet(0xe9,0xee,55,0x40,0x51,8,announce));
                        }
                        if(nested.set==0x51&&nested.id==6&&(nested.type&0x80)==0){
                            reply(peer,p,session,new Duml.Packet(0xe9,0xee,nested.seq,0xc0,0x51,6,new byte[]{0}));
                            reply(peer,p,session,new Duml.Packet(0xe9,0xee,77,0x40,0x51,6,nested.payload));
                        }
                    }
                    check(!(frame.set==3&&frame.id==0xcd),"no captured FlySafe upload sent");
                }
            }
        }catch(SocketTimeoutException ignored){}catch(Exception e){if(live.get())throw new RuntimeException(e);}}},"fake-neo");server.setDaemon(true);server.start();
        NeoClient client=new NeoClient("0123456789ABCDEF0123456789ABCDEF",(k,m)->events.add(k+":"+m));
        try{
            client.connect(DatagramSocket::new,"127.0.0.1",peer.getLocalPort());waitFor(client::linked,2000,"live adapter accepts fake peer SYN ACK");
            waitFor(client::controlReady,2000,"interactive WLM exchange and fresh OSD required");
            client.input.foreground(true);client.input.enable();client.input.update("W",NeoClient.now());client.flight(1);
            // flight clears input; refresh like the foreground touch heartbeat.
            for(int i=0;i<5;i++){client.input.update("W",NeoClient.now());Thread.sleep(45);}
            waitFor(moved::get,1000,"W reaches UDP peer as forward stick");waitFor(tookoff::get,1000,"explicit takeoff reaches peer");
            waitFor(neutralAfterMove::get,1000,"expired UI heartbeat sends neutral");
            startReason.set(3);waitFor(()->client.telemetry()!=null&&client.telemetry().startReason==3,1000,"FC rejection observed from peer");
            int countBefore=takeoffCount.get();client.input.enable();client.flight(1);Thread.sleep(100);
            check(takeoffCount.get()==countBefore&&!client.input.enabled(),"FC rejection prevents takeoff packet instead of overriding protection");
            respond.set(false);waitFor(()->!client.linked(),3600,"lost ACK terminates link");check(!client.input.enabled(),"link loss locks input");
            check(events.stream().noneMatch(e->e.contains("Simulator mengudara")),"live adapter never invents flight state");
        }finally{client.stop();live.set(false);peer.close();server.join(300);}
        System.out.println("PASS: "+checks+" checks; captured vectors, input expiry, UDP fake-peer integration. No hardware flight test.");
    }
    static void reply(DatagramSocket peer,DatagramPacket source,int session,Duml.Packet frame)throws Exception{
        byte[] bytes=frame.encode(),message=header(34+bytes.length,session,1);System.arraycopy(bytes,0,message,34,bytes.length);
        peer.send(new DatagramPacket(message,message.length,source.getSocketAddress()));
    }
    static void nativeProtocolTests(){
        byte[] identity="0123456789ABCDEFGHIJ".getBytes();
        check(NeoWlm.hash(identity)==224888748L,"routing hash independently calculated as big-endian integer modulo prime");
        NeoWlm wlm=new NeoWlm("0123456789ABCDEFGHIJ0123456789AB",new NeoWlm.Sequence(){int n=100;public int next(){return ++n;}});
        byte[] announce=Duml.concat(Duml.hex("00001a"),"ABCDEFGHIJKLMNOPQRST".getBytes(),new byte[]{0});
        List<byte[]> answer=wlm.receive(new Duml.Packet(0xe9,0xee,55,0x40,0x51,8,announce));
        check(answer.size()==2&&!wlm.ready(),"51/08 answered then result requested; not ready yet");
        Duml.Packet a=Duml.parse(answer.get(0)).get(0),reply=Duml.parse(a.payload).get(0);
        check(reply.seq==55&&reply.type==0xc0&&Arrays.equals(reply.payload,announce),"WLM response matches peer request sequence and identity");
        byte[] trailer=Arrays.copyOfRange(a.payload,a.payload.length-22,a.payload.length);
        long app19Hash=NeoWlm.hash("0123456789ABCDEFGHI".getBytes());
        check(Duml.le32(trailer,0)==app19Hash&&trailer[4]==2&&Duml.le32(trailer,9)==1164905002L,"both route hashes and app node tag 0x02 derived from current identities");
        Duml.Packet result=Duml.parse(Duml.parse(answer.get(1)).get(0).payload).get(0);
        check(result.payload.length==51,"51/06 result request matches verified 51-byte wire length");
        wlm.receive(new Duml.Packet(0xe9,0xee,result.seq+1,0xc0,0x51,6,new byte[]{0}));check(!wlm.ready(),"wrong result sequence not accepted");
        wlm.receive(new Duml.Packet(0xe9,0xee,result.seq,0xc0,0x51,6,new byte[]{1}));check(!wlm.ready(),"negative result not accepted");
        wlm.receive(new Duml.Packet(0xe9,0xee,result.seq,0xc0,0x51,6,new byte[]{0}));check(!wlm.ready(),"one-way result cannot finish WLM");
        wlm.receive(new Duml.Packet(0xe9,0xee,78,0x40,0x51,6,result.payload));check(wlm.ready(),"both result directions complete negotiation");
        NeoWlm cold=new NeoWlm("0123456789ABCDEFGHIJ0123456789AB",()->1);
        byte[] recon=new byte[61];System.arraycopy("ABCDEFGHIJKLMNOPQRST".getBytes(),0,recon,4,20);System.arraycopy("0123456789ABCDEFGHI".getBytes(),0,recon,27,19);recon[46]=0;recon[53]=1;
        byte[] wrong=recon.clone();wrong[27]='X';check(cold.receive(new Duml.Packet(0xe9,0xee,0,0x40,0x51,0x17,wrong)).isEmpty()&&!cold.ready(),"reconnect for a different app identity rejected");
        List<byte[]> reconnect=cold.receive(new Duml.Packet(0xe9,0xee,0,0x40,0x51,0x17,recon));
        check(cold.ready()&&Duml.parse(Duml.parse(reconnect.get(0)).get(0).payload).get(0).payload[53]==0,"documented reconnect preserves fields and clears only result byte");
        ReceiveWindow win=new ReceiveWindow(0xfff0);win.accept(0xfff8,0xfff0);win.accept(8,0xfff0);
        byte[] cur=win.encode();check(cur.length==8&&win.cursor()==8&&Duml.le16(cur,0)==8&&Duml.le16(cur,2)==8&&Duml.le32(cur,4)==0,"latest cursor advances across wrap in verified [seq,seq,0000] layout");
        win.accept(0,0xfff0);check(win.cursor()==8,"late out-of-order packet never rewinds the ACK cursor");
        byte[] big=header(1472,0x2345,2);check(NeoWire.validDatagram(big,0x2345),"video MTU larger than 1023 accepted by UDP header parser");
        byte[] osd=new byte[42];Duml.put16(osd,16,-12);Duml.put16(osd,28,-450);Duml.put32(osd,32,2);osd[38]=3;osd[40]=75;
        NeoTelemetry t=NeoTelemetry.parse(new Duml.Packet(3,2,1,0,3,0x43,osd),1000);
        check(t.height==-1.2&&t.yaw==-45&&t.startReason==3&&t.fresh(1500)&&!t.fresh(2001),"OSD signed units, rejection and staleness");
        List<HevcStream.Frame> frames=new ArrayList<>();HevcStream hevc=new HevcStream(frames::add);
        byte[] config=Duml.hex("000000014001aa000000014201bb000000014401cc"),idr=Duml.hex("000000012601dd"),dependent=Duml.hex("000000010201ee");
        hevc.accept(dependent,1);check(frames.isEmpty(),"dependent picture rejected before HEVC configuration");
        hevc.accept(config,2);hevc.accept(dependent,3);check(frames.isEmpty(),"HEVC config alone does not permit dependent picture");
        hevc.accept(idr,4);hevc.accept(dependent,5);check(frames.size()==2&&frames.get(0).keyframe&&!frames.get(1).keyframe,"HEVC begins on random-access picture");
        hevc.discontinuity();hevc.accept(dependent,6);check(frames.size()==2,"loss waits for new random-access frame");
        HevcStream ordered=new HevcStream(frames::add);NeoVideo video=new NeoVideo(ordered);
        byte[] access=Duml.concat(config,idr);int before=frames.size();
        video.accept(fragment(1,1,2,Arrays.copyOfRange(access,10,access.length)),10);
        video.accept(fragment(1,0,2,Arrays.copyOf(access,10)),20);
        check(frames.size()==before+1&&Arrays.equals(frames.get(before).data,access),"reordered video fragments assembled before decoding");
        video.accept(fragment(1,0,2,Arrays.copyOf(access,10)),21);check(frames.size()==before+1,"duplicate frame not displayed twice");
        video.accept(fragment(2,0,2,new byte[]{1,2}),30);video.expire(300);
        video.accept(fragment(3,0,1,dependent),301);check(frames.size()==before+1&&video.dropped==1,"incomplete picture dropped and dependent picture gated");
    }
    static byte[] fragment(int frame,int part,int count,byte[] bytes){byte[] b=header(20+bytes.length,0x2345,2);b[16]=(byte)frame;b[17]=(byte)(count|((part&1)<<7));Duml.put16(b,18,part>>1);System.arraycopy(bytes,0,b,20,bytes.length);return b;}
    interface Condition{boolean yes();}
    static void waitFor(Condition condition,long timeout,String name)throws Exception{long start=System.currentTimeMillis();while(!condition.yes()&&System.currentTimeMillis()-start<timeout)Thread.sleep(20);check(condition.yes(),name);}
}
