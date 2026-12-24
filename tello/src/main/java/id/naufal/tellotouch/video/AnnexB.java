package id.naufal.tellotouch.video;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Bounded raw Tello UDP assembler; a short datagram terminates an access unit. */
public final class AnnexB {
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    private boolean dropping;
    private boolean discontinuity;
    private long startedAt = -1;
    private long lastPacketAt = -1;
    /** A picture that was closed without its short terminal datagram; see {@link #takeFlushed()}. */
    private byte[] flushed;
    public byte[] packet(byte[] data, int length) {
        return packet(data, length, System.nanoTime() / 1_000_000);
    }
    public byte[] packet(byte[] data, int length, long now) {
        if (length <= 0 || length > data.length) return null;
        expire(now);
        if (dropping && beginsPicture(data, length)) { dropping = false; pending.reset(); startedAt = -1; }
        if (pending.size() > 0 && beginsPicture(data, length)) {
            byte[] previous = pending.toByteArray();
            // The terminal datagram was lost, or the picture was an exact multiple of 1460 bytes.
            // Keep the picture for the decoder instead of discarding it; the caller decides.
            // Configuration-only data (SPS/PPS without a slice) still belongs to the next picture.
            if (hasVcl(previous)) { flushed = previous; discontinuity = true; pending.reset(); startedAt = -1; }
        }
        if (pending.size() == 0 && !dropping) startedAt = now;
        lastPacketAt = now;
        if (pending.size() + length > 2 * 1024 * 1024) { pending.reset(); dropping = true; discontinuity = true; }
        if (!dropping) pending.write(data, 0, length);
        if (length < 1460) {
            startedAt = -1;
            if (dropping) { dropping = false; return null; }
            byte[] result = pending.toByteArray(); pending.reset(); return result;
        }
        return null;
    }
    public void expire(long now) {
        // A large IDR can span a Wi-Fi burst longer than150ms. Bound idle time
        // separately from total assembly time instead of discarding an active AU.
        if (startedAt >= 0 && pending.size() > 0 && (now - lastPacketAt > 120 || now - startedAt > 500)) {
            byte[] partial = pending.toByteArray();
            // A partial slice is still decodable (the decoder conceals the missing rows).
            // Late fragments of this picture are discarded until a new picture begins.
            if (hasVcl(partial)) flushed = partial;
            pending.reset(); startedAt = -1; dropping = true; discontinuity = true;
        }
    }
    /** Picture closed early by a new picture start or by expiry, or null. Deliver it BEFORE the frame returned by packet(). */
    public byte[] takeFlushed() { byte[] result = flushed; flushed = null; return result; }
    public boolean consumeDiscontinuity() { boolean result = discontinuity; discontinuity = false; return result; }
    public void reset() { pending.reset(); dropping = false; discontinuity = false; flushed = null; startedAt = lastPacketAt = -1; }
    public record Picture(boolean key,boolean vcl,byte[] sps,byte[] pps){}
    /** Scan headers in place. Only rare SPS/PPS are copied; large slice payloads remain shared. */
    public static Picture inspect(byte[] data){
        boolean key=false,vcl=false;byte[] sps=null,pps=null;
        for(int i=0;i+3<=data.length;){
            int p=prefix(data,i);if(p==0){i++;continue;}
            int start=i;i+=p;if(i>=data.length)break;int type=data[i]&31;
            key|=type==5;vcl|=type==1||type==5;
            if(type==7||type==8){int end=i+1;while(end+3<=data.length&&prefix(data,end)==0)end++;if(end+3>data.length)end=data.length;
                byte[] config=Arrays.copyOfRange(data,start,end);if(type==7)sps=config;else pps=config;i=end;
            }
        }
        return new Picture(key,vcl,sps,pps);
    }
    private static boolean beginsPicture(byte[] data, int length) {
        int p = prefix(data, 0); if (p == 0 || length <= p) return false;
        int type = data[p] & 31;
        return type == 7 || type == 9 || ((type == 1 || type == 5) && length > p + 1 && (data[p + 1] & 128) != 0);
    }
    private static boolean hasVcl(byte[] data) {
        for (int i = 0; i + 4 < data.length; i++) { int p = prefix(data, i); if (p > 0 && i + p < data.length) { int t = data[i + p] & 31; if (t == 1 || t == 5) return true; } }
        return false;
    }
    public static List<byte[]> nals(byte[] data) {
        List<byte[]> result = new ArrayList<>(); int start = -1;
        for (int i = 0; i + 3 <= data.length;) {
            int size = prefix(data, i);
            if (size == 0) { i++; continue; }
            if (start >= 0 && i > start) result.add(Arrays.copyOfRange(data, start, i));
            start = i; i += size;
        }
        if (start >= 0 && start < data.length) result.add(Arrays.copyOfRange(data, start, data.length));
        return result;
    }
    public static int type(byte[] nal) { int p = prefix(nal, 0); return p > 0 && nal.length > p ? nal[p] & 31 : -1; }
    private static int prefix(byte[] d, int i) {
        if (i + 3 <= d.length && d[i] == 0 && d[i + 1] == 0) {
            if (d[i + 2] == 1) return 3;
            if (i + 4 <= d.length && d[i + 2] == 0 && d[i + 3] == 1) return 4;
        }
        return 0;
    }
}
