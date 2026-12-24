package id.zekken.moontopia.core;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** DUML framing. Derived from neo-control, Copyright 2026 Leonardo Silva (MIT). */
public final class Duml {
    private Duml() {}
    public static int u(byte b) { return b & 255; }
    public static int le16(byte[] b, int o) { return u(b[o]) | u(b[o + 1]) << 8; }
    public static void put16(byte[] b, int o, int v) { b[o] = (byte)v; b[o+1] = (byte)(v >> 8); }
    public static long le32(byte[] b,int o) { return (long)le16(b,o)|((long)le16(b,o+2)<<16); }
    public static void put32(byte[] b,int o,long v) { for(int i=0;i<4;i++)b[o+i]=(byte)(v>>(8*i)); }
    public static int crc8(byte[] b, int start, int end) {
        int c = 0x77;
        for (int i=start;i<end;i++) { c ^= u(b[i]); for(int j=0;j<8;j++) c=(c&1)!=0?(c>>1)^0x8c:c>>1; }
        return c;
    }
    public static int crc16(byte[] b, int start, int end) {
        int c = 0x3692;
        for (int i=start;i<end;i++) { c ^= u(b[i]); for(int j=0;j<8;j++) c=(c&1)!=0?(c>>1)^0x8408:c>>1; }
        return c;
    }
    public static final class Packet {
        public final int sender, receiver, seq, type, set, id;
        public final byte[] payload;
        public Packet(int sender, int receiver, int seq, int type, int set, int id, byte[] payload) {
            this.sender=sender; this.receiver=receiver; this.seq=seq; this.type=type; this.set=set; this.id=id;
            this.payload=payload.clone();
        }
        public byte[] encode() {
            int n=payload.length+13;
            if(n>1023) throw new IllegalArgumentException("DUML frame > 1023 bytes");
            byte[] b=new byte[n]; b[0]=0x55; put16(b,1,n|0x400); b[3]=(byte)crc8(b,0,3);
            b[4]=(byte)sender; b[5]=(byte)receiver; put16(b,6,seq);
            b[8]=(byte)type; b[9]=(byte)set; b[10]=(byte)id;
            System.arraycopy(payload,0,b,11,payload.length); put16(b,n-2,crc16(b,0,n-2)); return b;
        }
    }
    /** Preserve partial frames across BLE notifications; validate both CRCs. */
    public static final class Stream {
        private byte[] pending=new byte[0];
        public synchronized List<Packet> feed(byte[] chunk) {
            if(chunk.length>65536) throw new IllegalArgumentException("chunk too large");
            byte[] b=concat(pending,chunk); List<Packet> out=new ArrayList<>(); int i=0;
            while(i+4<=b.length) {
                if(u(b[i])!=0x55 || crc8(b,i,i+3)!=u(b[i+3])) { i++; continue; }
                int n=le16(b,i+1)&1023;
                if(n<13) { i++; continue; }
                if(i+n>b.length) break;
                if(crc16(b,i,i+n-2)!=le16(b,i+n-2)) { i++; continue; }
                out.add(new Packet(u(b[i+4]),u(b[i+5]),le16(b,i+6),u(b[i+8]),u(b[i+9]),u(b[i+10]),Arrays.copyOfRange(b,i+11,i+n-2)));
                i+=n;
            }
            pending=Arrays.copyOfRange(b,i,b.length);
            if(pending.length>1023) pending=new byte[0];
            return out;
        }
    }
    /** Scan a complete datagram; incomplete candidates are noise, not a future chunk. */
    public static List<Packet> parse(byte[] b) {
        if(b.length>65536)throw new IllegalArgumentException("chunk too large");
        List<Packet> out=new ArrayList<>();int i=0;
        while(i+13<=b.length){
            if(u(b[i])!=0x55||crc8(b,i,i+3)!=u(b[i+3])){i++;continue;}
            int n=le16(b,i+1)&1023;
            // Transport metadata can accidentally resemble a CRC8-valid DUML header.
            // Unlike BLE's Stream, this complete datagram cannot supply missing bytes later.
            if(n<13||i+n>b.length){i++;continue;}
            if(crc16(b,i,i+n-2)!=le16(b,i+n-2)){i++;continue;}
            out.add(new Packet(u(b[i+4]),u(b[i+5]),le16(b,i+6),u(b[i+8]),u(b[i+9]),u(b[i+10]),Arrays.copyOfRange(b,i+11,i+n-2)));
            i+=n;
        }
        return out;
    }
    public static byte[] concat(byte[]... arrays) {
        ByteArrayOutputStream b=new ByteArrayOutputStream(); for(byte[] a:arrays) b.write(a,0,a.length); return b.toByteArray();
    }
    public static byte[] hex(String s) {
        if((s.length()&1)!=0) throw new IllegalArgumentException("odd hex");
        byte[] b=new byte[s.length()/2]; for(int i=0;i<b.length;i++) b[i]=(byte)Integer.parseInt(s.substring(i*2,i*2+2),16); return b;
    }
    public static String hex(byte[] b) { StringBuilder s=new StringBuilder(); for(byte v:b)s.append(String.format("%02x",u(v)));return s.toString(); }
}
