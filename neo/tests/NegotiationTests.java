import id.zekken.moontopia.core.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

/** Loopback-only regression: active transport traffic must not hide a stalled WLM handshake. */
public final class NegotiationTests {
    private static final String APP="0123456789ABCDEFGHIJ_PRIVATE_TEST";
    private static final String AIRCRAFT="ABCDEFGHIJKLMNOPQRST";
    private static int checks;
    private static void check(boolean yes,String label){checks++;if(!yes)throw new AssertionError(label);}
    private static void waitFor(BooleanSupplier condition,long timeout,String label)throws Exception{
        long end=NeoClient.now()+timeout;
        while(NeoClient.now()<end){if(condition.getAsBoolean()){check(true,label);return;}Thread.sleep(15);}
        throw new AssertionError(label);
    }
    private static byte[] header(int length,int session,int type){
        byte[] b=new byte[length];Duml.put16(b,0,length|0x8000);Duml.put16(b,2,session);b[6]=(byte)type;
        for(int i=0;i<7;i++)b[7]^=b[i];return b;
    }
    private static String hex(String text){StringBuilder b=new StringBuilder();for(byte value:text.getBytes(StandardCharsets.US_ASCII))b.append(String.format(Locale.ROOT,"%02x",value&255));return b.toString();}
    private static List<String> diagnostics(List<String> events,int start){
        List<String> found=new ArrayList<>();for(int i=start;i<events.size();i++)if(events.get(i).startsWith("WLM:"))found.add(events.get(i));return found;
    }
    public static void main(String[] args)throws Exception{
        announcementDiagnostics();
        List<String> events=new CopyOnWriteArrayList<>();AtomicLong deadlineErrorAt=new AtomicLong();
        NeoClient client=new NeoClient(APP,(kind,message)->{events.add(kind+":"+message);if(kind.equals("error")&&message.contains("WLM melewati 15 detik"))deadlineErrorAt.set(NeoClient.now());});
        try{
            try(Peer peer=new Peer(false)){
                client.connect(DatagramSocket::new,"127.0.0.1",peer.socket.getLocalPort());
                waitFor(client::linked,2000,"stalled peer completes the real UDP SYN/ACK");
                waitFor(()->diagnostics(events,0).size()==24,2500,"WLM diagnostics stop at24 unique summaries");
                Thread.sleep(200);
                List<String> metadata=diagnostics(events,0);
                check(metadata.size()==24,"duplicate/further WLM packets cannot expand the metadata budget");
                check(metadata.stream().filter(s->s.contains("51/13 request len=0 ")).count()==1,"repeated identical WLM metadata is deduplicated");
                check(metadata.stream().anyMatch(s->s.contains("51/06 response")&&s.contains("hasil=0x07")),"known result response logs its status byte");
                check(metadata.stream().filter(s->s.contains("sumber WLM tidak sesuai")).noneMatch(s->s.contains("hasil=")),"wrong-source payloads are not diagnosed as known result status");
                check(metadata.stream().filter(s->!s.contains("51/06 response")).noneMatch(s->s.contains("hasil=")),"other command payloads are never interpreted as result bytes");
                client.input.foreground(true);client.input.enable();client.input.update("WR",NeoClient.now());
                check(client.input.enabled(),"test seeds active input before the negotiation deadline");
                waitFor(()->deadlineErrorAt.get()!=0,18000,"WLM deadline fires despite continuous transport STAT/ACK traffic");
                check(!client.linked()&&!client.negotiated()&&!client.input.enabled(),"negotiation timeout disconnects and locks input");
                long elapsed=deadlineErrorAt.get()-peer.firstAckAt.get();
                check(elapsed>=14900&&elapsed<18000,"15s deadline is measured from UDP acknowledgement: "+elapsed+"ms");
                check(client.age()<500,"receive traffic remains fresh when WLM deadline fires");
                check(events.stream().anyMatch(s->s.startsWith("error:")&&s.contains("WLM melewati 15 detik")&&s.contains("Negosiasi WLM")),"deadline reports the last WLM phase");
                check(peer.failure.get()==null,"stalled fake peer completed without server failure: "+peer.failure.get());
            }
            int previous=events.size();
            try(Peer peer=new Peer(true)){
                long started=NeoClient.now();client.connect(DatagramSocket::new,"127.0.0.1",peer.socket.getLocalPort());
                waitFor(client::controlReady,3000,"normal bidirectional WLM and fresh OSD succeed before deadline");
                check(NeoClient.now()-started<3000,"normal negotiation does not wait for deadline");
                List<String> metadata=diagnostics(events,previous);
                check(metadata.size()>=2&&metadata.size()<=24,"diagnostic budget resets on a new connection");
                check(metadata.stream().anyMatch(s->s.contains("51/06 response")&&s.contains("result diterima")&&s.contains("hasil=0x00")),"normal accepted result is diagnosed");
                check(peer.failure.get()==null,"normal fake peer completed without server failure: "+peer.failure.get());
            }
            String log=String.join("\n",events);String lower=log.toLowerCase(Locale.ROOT);
            check(!log.contains(APP)&&!log.contains(APP.substring(0,20))&&!log.contains(AIRCRAFT),"diagnostic/state logs never expose app or aircraft identities");
            check(!lower.contains(hex(APP.substring(0,20)))&&!lower.contains(hex(AIRCRAFT))&&!log.contains("ZZZZZZZZZZZZZZZZZZZZ"),"diagnostic/state logs never expose identity hex or payload markers");
        }finally{client.stop();}
        System.out.println("PASS: "+checks+" negotiation checks; live loopback traffic, 15s WLM deadline, bounded/redacted metadata. No hardware or radio.");
    }
    private static void announcementDiagnostics(){
        AtomicInteger sequence=new AtomicInteger();NeoWlm wlm=new NeoWlm(APP,sequence::incrementAndGet);
        byte[] announcement=Duml.concat(Duml.hex("00001a"),AIRCRAFT.getBytes(StandardCharsets.US_ASCII),new byte[]{0});
        check(wlm.receive(new Duml.Packet(0xe9,0xee,1,0x40,0x51,8,announcement)).size()==2&&wlm.diagnostic().contains("result diminta"),"initial announcement reports the result request actually created");
        check(wlm.receive(new Duml.Packet(0xe9,0xee,2,0x40,0x51,8,announcement)).size()==1&&!wlm.diagnostic().contains("result diminta"),"repeated announcement does not claim another result request");
        byte[] changed=Duml.concat(Duml.hex("00001a"),"ZYXWVUTSRQPONMLKJIHG".getBytes(StandardCharsets.US_ASCII),new byte[]{0});
        check(wlm.receive(new Duml.Packet(0xe9,0xee,3,0x40,0x51,8,changed)).size()==1&&wlm.diagnostic().contains("identitas pengumuman berubah")&&wlm.diagnostic().contains("jawaban pengumuman diantrekan"),"changed identity warning survives the existing response path");
        byte[] invalid=new byte[24];
        check(wlm.receive(new Duml.Packet(0xe9,0xee,4,0x40,0x51,8,invalid)).size()==1&&wlm.diagnostic().contains("identitas pengumuman tidak valid")&&wlm.diagnostic().contains("jawaban pengumuman diantrekan"),"invalid identity warning survives the existing response path");
    }
    private static final class Peer implements AutoCloseable {
        final DatagramSocket socket;
        final AtomicLong firstAckAt=new AtomicLong();
        final AtomicReference<Throwable> failure=new AtomicReference<>();
        private final AtomicBoolean live=new AtomicBoolean(true);
        private final boolean normal;
        private final Thread server;
        private SocketAddress destination;private int session;private long lastStat;private boolean burstSent;
        Peer(boolean normal)throws Exception{
            this.normal=normal;socket=new DatagramSocket(new InetSocketAddress("127.0.0.1",0));socket.setSoTimeout(15);
            server=new Thread(this::run,"fake-neo-negotiation");server.setDaemon(true);server.start();
        }
        private void send(byte[] bytes)throws Exception{socket.send(new DatagramPacket(bytes,bytes.length,destination));}
        private void reply(Duml.Packet p)throws Exception{byte[] frame=p.encode(),message=header(34+frame.length,session,1);System.arraycopy(frame,0,message,34,frame.length);send(message);}
        private void run(){
            byte[] buffer=new byte[4096];
            try{while(live.get()){
                try{
                    DatagramPacket incoming=new DatagramPacket(buffer,buffer.length);socket.receive(incoming);destination=incoming.getSocketAddress();
                    byte[] bytes=Arrays.copyOf(buffer,incoming.getLength());session=Duml.le16(bytes,2);
                    if(bytes[6]==0){firstAckAt.compareAndSet(0,NeoClient.now());send(header(9,session,1));}
                    if(bytes[6]==5){
                        byte[] ack=header(34,session,1);Duml.put16(ack,24,Duml.le16(bytes,4));send(ack);
                        for(Duml.Packet outer:Duml.parse(Arrays.copyOfRange(bytes,20,bytes.length)))if(outer.set==0x51&&outer.id==1)
                            for(Duml.Packet inner:Duml.parse(outer.payload))handle(inner);
                    }
                }catch(SocketTimeoutException ignored){}
                if(destination!=null&&NeoClient.now()-lastStat>=40){
                    if(normal){byte[] osd=new byte[42];Duml.put32(osd,32,2);reply(new Duml.Packet(3,2,300,0,3,0x43,osd));}
                    else send(header(34,session,1));
                    lastStat=NeoClient.now();
                }
            }}catch(Throwable problem){if(live.get())failure.set(problem);}
        }
        private void handle(Duml.Packet p)throws Exception{
            if(p.set!=0x51)return;
            if(p.id==2&&!burstSent){
                burstSent=true;
                if(normal){
                    byte[] identity=Duml.concat(Duml.hex("00001a"),AIRCRAFT.getBytes(StandardCharsets.US_ASCII),new byte[]{0});
                    reply(new Duml.Packet(0xe9,0xee,55,0x40,0x51,8,identity));
                }else{
                    reply(new Duml.Packet(0xee,0xee,0,0xc0,0x51,6,new byte[]{7}));
                    reply(new Duml.Packet(0xe9,0xee,1,0xc0,0x51,6,new byte[]{7}));
                    reply(new Duml.Packet(0xe9,0xee,2,0xc0,0x51,8,new byte[]{7}));
                    for(int duplicate=0;duplicate<6;duplicate++)reply(new Duml.Packet(0xe9,0xee,10+duplicate,0x40,0x51,0x13,new byte[0]));
                    for(int length=1;length<=40;length++){byte[] payload=new byte[length];Arrays.fill(payload,(byte)'Z');reply(new Duml.Packet(0xe9,0xee,100+length,0x40,0x51,0x13,payload));}
                }
            }
            if(normal&&p.id==6&&(p.type&0x80)==0){
                reply(new Duml.Packet(0xe9,0xee,p.seq,0xc0,0x51,6,new byte[]{0}));
                reply(new Duml.Packet(0xe9,0xee,77,0x40,0x51,6,p.payload));
            }
        }
        @Override public void close()throws Exception{live.set(false);socket.close();server.join(1000);}
    }
}
