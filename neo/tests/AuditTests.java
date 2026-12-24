import id.zekken.moontopia.core.*;
import java.util.Arrays;
import java.util.List;

/** Offline audit regressions. Byte inspection does not claim aircraft interoperability. */
public final class AuditTests {
    private static int checks;
    private static void check(boolean condition,String name){
        checks++;
        if(!condition)throw new AssertionError(name);
    }
    private static void rejects(Runnable action,String name){
        boolean rejected=false;
        try{action.run();}catch(IllegalStateException expected){rejected=true;}
        check(rejected,name);
    }
    private static int u(byte value){return value&255;}
    private static int le16(byte[] bytes,int offset){return u(bytes[offset])|(u(bytes[offset+1])<<8);}
    private static int channel(byte[] datagram,int channel){
        int value=0;
        // UDP/flow-control: 20 bytes; DUML header: 11 bytes; stick channels begin at bit 24.
        for(int bit=0;bit<11;bit++){
            int position=24+channel*11+bit;
            value|=((u(datagram[31+position/8])>>(position%8))&1)<<bit;
        }
        return value;
    }
    private static int crc(byte[] bytes,int start,int end,int initial,int polynomial){
        int[] table=new int[256];
        for(int value=0;value<256;value++){
            int remainder=value;
            for(int bit=0;bit<8;bit++)remainder=(remainder>>>1)^((remainder&1)==0?0:polynomial);
            table[value]=remainder;
        }
        int result=initial;
        for(int offset=start;offset<end;offset++)result=(result>>>8)^table[(result^u(bytes[offset]))&255];
        return result;
    }
    private static void validCommandDatagram(byte[] bytes,String label){
        check(bytes.length>=33&&((le16(bytes,0)&0x7fff)==bytes.length)&&u(bytes[6])==5,label+" UDP length/type");
        int xor=0;
        for(int offset=0;offset<7;offset++)xor^=u(bytes[offset]);
        check(xor==u(bytes[7]),label+" UDP checksum");
        int length=le16(bytes,21)&0x3ff;
        check(u(bytes[20])==0x55&&length==bytes.length-20,label+" DUML boundary");
        check(crc(bytes,20,23,0x77,0x8c)==u(bytes[23]),label+" DUML header CRC");
        check(crc(bytes,20,bytes.length-2,0x3692,0x8408)==le16(bytes,bytes.length-2),label+" DUML payload CRC");
    }
    private static byte[] protocol(int sequence){
        return new Duml.Packet(2,14,sequence,0x40,0,1,new byte[0]).encode();
    }
    private static void neutralRetryTests(){
        NeoWire wire=new NeoWire(0x2345,0xfff0);
        byte[] sent=wire.frame(NeoWire.stick(new double[]{1,-1,.5,-.25},0x1122,0x123456),100,true).clone();
        byte[] registration=wire.frame(protocol(0x3344),100,false).clone();
        check(channel(sent,0)==1684&&channel(sent,1)==364,"original wire bytes contain nonneutral input");
        wire.neutralizePendingSticks();
        List<byte[]> retries=wire.retry(201);
        check(retries.size()==2,"neutralization retains transport holes and protocol retries");
        byte[] neutral=retries.get(0);
        validCommandDatagram(neutral,"neutral retry");
        check(le16(neutral,4)==0xfff8&&le16(neutral,10)==0xfff8,"neutral retry preserves wrapped transport sequence");
        check(le16(neutral,26)==0x1122&&u(neutral[29])==1&&u(neutral[30])==0x0a,"neutral retry remains the original stick command");
        for(int axis=0;axis<4;axis++)check(channel(neutral,axis)==1024,"neutral retry clears axis "+axis);
        check(!Arrays.equals(sent,neutral),"retry does not retain obsolete movement bytes");
        check(Arrays.equals(registration,retries.get(1)),"neutralization leaves unrelated protocol command unchanged");
        wire.neutralizePendingSticks();
        check(Arrays.equals(neutral,wire.retry(305).get(0)),"repeated release is idempotent");
        wire.ack(0xfff8);
        check(wire.retry(410).size()==1,"neutralized packet retains normal cumulative ACK behavior");
    }
    private static void discreteFlightRetryTests(){
        for(int action:new int[]{1,2}){
            NeoWire wire=new NeoWire(0x2345,0xfff0);
            wire.frame(protocol(1),100,false);
            wire.frame(NeoWire.flight(action,2),100,true,false);
            check(wire.retry(200).isEmpty(),"flight action "+action+" waits through retry boundary");
            // Moontopia repairs an unacked flight slot >180ms in-place with neutral instead of killing the UDP session mid-flight.
            List<byte[]> repaired=wire.retry(285);
            check(repaired.size()==2,"unacknowledged flight action "+action+" repairs slot safely without killing link");
            Duml.Packet repairedSlot=Duml.parse(Arrays.copyOfRange(repaired.get(1),20,repaired.get(1).length)).get(0);
            check(repairedSlot.set==1&&repairedSlot.id==0x0a&&channel(repaired.get(1),0)==1024&&channel(repaired.get(1),2)==1024,"flight action "+action+" is NEVER replayed; slot replaced by neutral");
        }
        NeoWire accepted=new NeoWire(0x2345,0xfff0);
        accepted.frame(NeoWire.flight(1,1),100,true,false);
        accepted.ack(0xfff8);
        check(accepted.retry(1000).isEmpty(),"acknowledged discrete action does not cause later timeout");
        NeoWire defaultReplay=new NeoWire(0x2345,0xfff0);
        byte[] command=defaultReplay.frame(protocol(1),100,false);
        check(Arrays.equals(command,defaultReplay.retry(201).get(0)),"three argument frame retains protocol retry behavior");
    }
    private static void sendWindowTests(){
        NeoWire wire=new NeoWire(0x2345,0xfff0);
        for(int index=1;index<=NeoWire.MAX_PENDING;index++){
            check(wire.canSend(),"slot "+index+" available before filling window");
            byte[] datagram=wire.frame(protocol(index),100,false);
            check(le16(datagram,4)==((0xfff0+index*8)&0xffff),"send sequence advances by eight across wrap "+index);
            check(le16(datagram,8)==0xfff0,"unacknowledged send floor stays at seed "+index);
        }
        check(!wire.canSend(),"8 outstanding packets fill Moontopia safe send window");
        rejects(()->wire.frame(protocol(99),100,false),"9th outstanding packet is rejected");
        wire.ack(0x0100);
        check(!wire.canSend(),"ACK beyond latest sent sequence cannot open a slot");
        wire.ack(0xffe8);
        check(!wire.canSend(),"stale ACK cannot open a slot");
        wire.ack(0);
        check(wire.canSend(),"cumulative ACK across wrap frees two slots");
        int seqAfterFull=(0xfff0+(NeoWire.MAX_PENDING+1)*8)&0xffff;
        byte[] next1=wire.frame(protocol(100),100,false);
        check(le16(next1,4)==seqAfterFull&&le16(next1,8)==0,"rejected send consumed no sequence and floor follows ACK");
        check(wire.canSend(),"one of two freed slots remains");
        int seqLast=(0xfff0+(NeoWire.MAX_PENDING+2)*8)&0xffff;
        byte[] next2=wire.frame(protocol(101),100,false);
        check(le16(next2,4)==seqLast&&!wire.canSend(),"refilled window ends exactly at MAX_PENDING slots");
        wire.ack(seqLast);
        check(wire.canSend()&&wire.retry(201).isEmpty(),"cumulative ACK releases every pending packet");
    }
    private static Duml.Packet batteryPacket(int set,int id,byte[] payload){
        return new Duml.Packet(0x0b,2,1,0, set,id,payload);
    }
    private static void batteryTests()throws Exception{
        for(int length=0;length<21;length++)check(NeoBattery.parse(batteryPacket(0x0d,2,new byte[length]),1000)==null,"short battery payload rejected: "+length);
        byte[] payload=new byte[21];
        payload[19]=2;payload[20]=75;
        NeoBattery battery=NeoBattery.parse(batteryPacket(0x0d,2,payload),1000);
        check(battery!=null&&battery.percent==75,"Battery Dynamic Data uses unsigned SoC byte 20");
        check(battery.fresh(1000)&&battery.fresh(2000),"battery timestamp and inclusive one-second TTL");
        check(!battery.fresh(999)&&!battery.fresh(2001),"battery rejects future timestamp and expired reading");
        for(int percent:new int[]{0,100}){
            payload[20]=(byte)percent;
            NeoBattery edge=NeoBattery.parse(batteryPacket(0x0d,2,payload),1000);
            check(edge!=null&&edge.percent==percent,"valid battery percentage edge "+percent);
        }
        for(int percent:new int[]{101,255}){
            payload[20]=(byte)percent;
            check(NeoBattery.parse(batteryPacket(0x0d,2,payload),1000)==null,"invalid battery percentage rejected: "+percent);
        }
        payload[20]=75;
        check(NeoBattery.parse(batteryPacket(3,2,payload),1000)==null,"battery parser filters wrong command set");
        check(NeoBattery.parse(batteryPacket(0x0d,1,payload),1000)==null,"battery parser filters wrong command ID");
        byte[] extended=Arrays.copyOf(payload,31);extended[30]=99;
        check(NeoBattery.parse(batteryPacket(0x0d,2,extended),1000).percent==75,"longer battery variant keeps byte 20 as SoC");
        byte[] osd=new byte[42];osd[40]=84;
        Duml.Packet osdPacket=new Duml.Packet(3,2,2,0,3,0x43,osd);
        check(NeoBattery.parse(osdPacket,5000)==null&&!battery.fresh(5000),"fresh OSD does not refresh independent battery reading");
        NeoTelemetry telemetry=NeoTelemetry.parse(osdPacket,5000);
        check(telemetry!=null,"OSD still supplies other telemetry");
        try{
            check(NeoTelemetry.class.getField("battery").getInt(telemetry)==-1,"OSD byte 40 cannot supply displayed battery percentage");
        }catch(NoSuchFieldException removed){
            check(true,"OSD battery field removed");
        }
    }
    public static void main(String[] args)throws Exception{
        neutralRetryTests();
        discreteFlightRetryTests();
        sendWindowTests();
        batteryTests();
        System.out.println("PASS: "+checks+" offline audit checks; neutral retries, flight retry suppression, bounded send window and independent battery. No radio or hardware test.");
    }
}
