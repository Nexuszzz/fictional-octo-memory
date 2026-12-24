package id.naufal.tellotouch.fpv;

import java.nio.charset.StandardCharsets;
import java.util.Calendar;

/**
 * Tello low-level ("FPV") UDP protocol framing, written from the public protocol description
 * (tellopilots wiki) and the Apache-2.0 TelloPy library; no code from closed-source apps.
 *
 * Packet: 0xCC | size<<3 (LE16, size = whole packet incl. CRC16) | CRC8(first 3 bytes)
 *         | type | command (LE16) | sequence (LE16) | payload | CRC16 (LE, over all previous bytes)
 * CRC8:  reflected poly 0x8C (Maxim), init 0x77.  CRC16: reflected poly 0x8408, init 0x3692.
 */
public final class FpvPacket {
    public static final int START = 0xCC;
    public static final int WIFI_MSG = 0x001a, VIDEO_ENCODER_RATE = 0x0020, VIDEO_DYN_RATE = 0x0021,
            VIDEO_START = 0x0025, VIDEO_MODE = 0x0031, EXPOSURE = 0x0034, TIME = 0x0046, STICK = 0x0050,
            TAKEOFF = 0x0054, LAND = 0x0055, FLIGHT_MSG = 0x0056, LOG_HEADER = 0x1050, LOG_DATA = 0x1051;
    private static final int[] CRC8 = new int[256], CRC16 = new int[256];
    static {
        for (int i = 0; i < 256; i++) {
            int c = i; for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? (c >>> 1) ^ 0x8C : c >>> 1; CRC8[i] = c;
            int d = i; for (int k = 0; k < 8; k++) d = (d & 1) != 0 ? (d >>> 1) ^ 0x8408 : d >>> 1; CRC16[i] = d;
        }
    }
    private FpvPacket() { }

    public static int crc8(byte[] b, int from, int to) { int c = 0x77; for (int i = from; i < to; i++) c = CRC8[(c ^ b[i]) & 0xff]; return c; }
    public static int crc16(byte[] b, int from, int to) { int c = 0x3692; for (int i = from; i < to; i++) c = CRC16[(c ^ b[i]) & 0xff] ^ (c >>> 8); return c & 0xffff; }

    public static byte[] build(int command, int type, int sequence, byte[] payload) {
        int size = 11 + payload.length; byte[] p = new byte[size];
        p[0] = (byte) START; p[1] = (byte) ((size << 3) & 0xff); p[2] = (byte) ((size << 3) >> 8);
        p[3] = (byte) crc8(p, 0, 3); p[4] = (byte) type;
        p[5] = (byte) command; p[6] = (byte) (command >> 8); p[7] = (byte) sequence; p[8] = (byte) (sequence >> 8);
        System.arraycopy(payload, 0, p, 9, payload.length);
        int crc = crc16(p, 0, size - 2); p[size - 2] = (byte) crc; p[size - 1] = (byte) (crc >> 8);
        return p;
    }
    /** "conn_req:" + video port (LE16). The drone answers "conn_ack:" and sends video to that port. */
    public static byte[] connRequest(int videoPort) {
        byte[] text = "conn_req:".getBytes(StandardCharsets.US_ASCII), p = new byte[text.length + 2];
        System.arraycopy(text, 0, p, 0, text.length); p[text.length] = (byte) videoPort; p[text.length + 1] = (byte) (videoPort >> 8); return p;
    }
    public static boolean isConnAck(byte[] b, int length) {
        return length >= 9 && new String(b, 0, 9, StandardCharsets.US_ASCII).equals("conn_ack:");
    }
    /** Raw ASCII, as used by TelloPy: stops all motors immediately. */
    public static byte[] emergency() { return "emergency".getBytes(StandardCharsets.US_ASCII); }

    /** Axis -1..1 to the 11-bit stick field (1024 +- 660). */
    static long axis(double v) { return Math.round(1024 + 660 * Math.max(-1, Math.min(1, v))) & 0x7ff; }
    /** roll right+, pitch forward+, throttle up+, yaw clockwise+, each -1..1. Payload: 6 bytes axes + h,m,s,ms(LE16). */
    public static byte[] stick(int sequence, double roll, double pitch, double throttle, double yaw, Calendar now) {
        long packed = axis(roll) | axis(pitch) << 11 | axis(throttle) << 22 | axis(yaw) << 33; // fast mode bit 44 = 0
        byte[] payload = new byte[11];
        for (int i = 0; i < 6; i++) payload[i] = (byte) (packed >> (8 * i));
        int ms = now.get(Calendar.MILLISECOND);
        payload[6] = (byte) now.get(Calendar.HOUR_OF_DAY); payload[7] = (byte) now.get(Calendar.MINUTE); payload[8] = (byte) now.get(Calendar.SECOND);
        payload[9] = (byte) ms; payload[10] = (byte) (ms >> 8);
        return build(STICK, 0x60, sequence, payload);
    }
    public static byte[] time(int sequence, Calendar now) {
        int ms = now.get(Calendar.MILLISECOND); int[] v = {now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), now.get(Calendar.SECOND), ms & 0xff, ms >> 8};
        byte[] payload = new byte[11]; for (int i = 0; i < 5; i++) { payload[1 + 2 * i] = (byte) v[i]; payload[2 + 2 * i] = (byte) (v[i] >> 8); }
        return build(TIME, 0x50, sequence, payload);
    }
    public static byte[] takeoff(int sequence) { return build(TAKEOFF, 0x68, sequence, new byte[0]); }
    public static byte[] land(int sequence) { return build(LAND, 0x68, sequence, new byte[]{0}); }
    /** Ask the encoder for SPS/PPS + a keyframe now. */
    public static byte[] requestKeyframe(int sequence) { return build(VIDEO_START, 0x60, sequence, new byte[0]); }
    /** 0 = auto, 1 = 1 Mbps, 2 = 1.5, 3 = 2, 4 = 3, 5 = 4 Mbps. */
    public static byte[] bitrate(int sequence, int rate) { return build(VIDEO_ENCODER_RATE, 0x68, sequence, new byte[]{(byte) Math.max(0, Math.min(5, rate))}); }
    public static byte[] logAck(int sequence, int id) { return build(LOG_HEADER, 0x50, sequence, new byte[]{0, (byte) id, (byte) (id >> 8)}); }

    /** A received, CRC-checked packet, or null. */
    public record Frame(int type, int command, int sequence, byte[] payload) { }
    public static Frame parse(byte[] b, int length) {
        if (length < 11 || (b[0] & 0xff) != START) return null;
        int size = ((b[1] & 0xff) | (b[2] & 0xff) << 8) >> 3;
        if (size != length || crc8(b, 0, 3) != (b[3] & 0xff)) return null;
        int crc = (b[size - 2] & 0xff) | (b[size - 1] & 0xff) << 8;
        if (crc != crc16(b, 0, size - 2)) return null;
        byte[] payload = new byte[size - 11]; System.arraycopy(b, 9, payload, 0, payload.length);
        return new Frame(b[4] & 0xff, (b[5] & 0xff) | (b[6] & 0xff) << 8, (b[7] & 0xff) | (b[8] & 0xff) << 8, payload);
    }
}
