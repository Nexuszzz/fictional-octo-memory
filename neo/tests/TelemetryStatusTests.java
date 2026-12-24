import id.zekken.moontopia.core.*;

/** Full-byte status must never be masked into apparent start permission. */
public final class TelemetryStatusTests {
    static int checks;
    static void check(boolean ok,String label){checks++;if(!ok)throw new AssertionError(label);}
    static NeoTelemetry read(byte[] payload){return NeoTelemetry.parse(new Duml.Packet(3,2,42,0,3,0x43,payload),1000);}
    public static void main(String[] args){
        // Offsets from a documented older OSD layout; the 84-byte shape and
        // version32/byte51CA combination were observed on the user's USB link.
        byte[] payload=new byte[84];payload[47]=32;payload[51]=(byte)0xca;
        NeoTelemetry observed=read(payload);
        check(observed.startReason==0,"actual zero main status remains zero");
        check(observed.osdVersion==32&&observed.motorFailureRaw==0&&observed.noStartActionRaw==202,"observed extension bytes remain raw, without a flyaway interpretation");
        for(int value:new int[]{1,0x7f,0x80,0xca,0xff}){
            payload[38]=(byte)value;
            check(read(payload).startReason==value,"full status retained: "+value);
        }
        payload[50]=(byte)0x80;payload[51]=(byte)0xff;
        check(read(payload).motorFailureRaw==128&&read(payload).noStartActionRaw==255,"extension bytes preserve all eight bits");
        NeoTelemetry legacy=read(new byte[39]);
        check(legacy.osdVersion==-1&&legacy.motorFailureRaw==-1&&legacy.noStartActionRaw==-1,"absent extension bytes stay unavailable");
        check(observed.fresh(1500)&&!observed.fresh(2001),"status preservation does not extend freshness");
        check(NeoTelemetry.parse(new Duml.Packet(7,2,42,0,3,0x43,payload),1000)==null,"status from another source cannot become FC telemetry");
        System.out.println("PASS: "+checks+" full-byte telemetry status checks; raw extension fields, no error-code mapping or hardware operations.");
    }
}
