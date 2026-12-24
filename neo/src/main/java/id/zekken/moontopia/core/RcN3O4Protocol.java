package id.zekken.moontopia.core;

import java.util.Arrays;
import java.util.List;

/**
 * DJI LogicLink (`55 CC <ch_lo> <ch_hi> <u32 LE len> <payload>`) framing and strict read/liveview-only
 * allowlist for DJI RC-N3 USB-C O4 FPV mode.
 *
 * SAFETY: Flight-control commands (01/0A sticks, 03/2A takeoff/land, 03/F9 mode, 06/xx RC) are
 * structurally forbidden from being transmitted over USB-C so factory O4 radio control stays 100% pure.
 */
public final class RcN3O4Protocol {
    public static final int CH_DUML = 0x5749;
    public static final int CH_VIDEO = 0x574A;
    public static final int MAX_FRAME_LEN = 196_608;
    private static final int MAX_BUFFER_LEN = 256 * 1024;

    public interface Sink {
        void control(byte[] dumlBytes, long nowMs);
        void video(byte[] hevcBytes, long nowMs);
    }

    private byte[] buffer = new byte[0];
    public volatile long controlFrames, videoFrames, otherFrames, resyncBytes;
    private int prefixZeros;
    private boolean nextHeader;
    public volatile long rawKeyHeaders;

    public synchronized void reset() {
        buffer = new byte[0];
        controlFrames = videoFrames = otherFrames = resyncBytes = 0;
        prefixZeros = 0;
        nextHeader = false;
        rawKeyHeaders = 0;
    }

    /**
     * Membaca aliran byte USB-C AOA dari DJI RC-N3, mencari header LogicLink (0x55 0xCC),
     * lalu memisahkan paket video HEVC (kanal 0x574A) dari paket telemetri/kontrol DUML (kanal 0x5749).
     */
    public synchronized void feed(byte[] chunk, int length, long nowMs, Sink sink) {
        if (chunk == null || length <= 0 || sink == null) return;
        int n = Math.min(length, chunk.length);
        byte[] slice = (n == chunk.length) ? chunk : Arrays.copyOf(chunk, n);
        byte[] buf = buffer.length == 0 ? slice : Duml.concat(buffer, slice);
        if (buf.length > MAX_BUFFER_LEN) {
            resyncBytes += buf.length - 65536;
            buf = Arrays.copyOfRange(buf, buf.length - 65536, buf.length);
        }
        int i = 0;
        while (i + 8 <= buf.length) {
            if (Duml.u(buf[i]) != 0x55 || Duml.u(buf[i + 1]) != 0xCC) {
                i++;
                resyncBytes++;
                continue;
            }
            int ch = Duml.u(buf[i + 2]) | (Duml.u(buf[i + 3]) << 8);
            long len = Duml.le32(buf, i + 4);
            if ((ch != CH_DUML && ch != CH_VIDEO) || len <= 0 || len > MAX_FRAME_LEN) {
                i++;
                resyncBytes++;
                continue;
            }
            if (i + 8 + len > buf.length) break;
            byte[] payload = Arrays.copyOfRange(buf, i + 8, (int) (i + 8 + len));
            if (ch == CH_DUML) {
                controlFrames++;
                sink.control(payload, nowMs);
            } else {
                videoFrames++;
                countKeyHeaders(payload);
                sink.video(payload, nowMs);
            }
            i += 8 + (int) len;
        }
        buffer = (i < buf.length) ? Arrays.copyOfRange(buf, i, buf.length) : new byte[0];
        if (buffer.length > MAX_BUFFER_LEN) buffer = new byte[0];
    }

    // Check Annex-B IRAP headers before AU assembly, even across LogicLink boundaries.
    private void countKeyHeaders(byte[] payload) {
        for (byte value : payload) {
            if (nextHeader) {
                int type = (value & 0x7e) >>> 1;
                if ((value & 0x80) == 0 && type >= 16 && type <= 21) rawKeyHeaders++;
                nextHeader = false;
            }
            if (value == 0) {
                prefixZeros++;
            } else {
                nextHeader = value == 1 && prefixZeros >= 2;
                prefixZeros = 0;
            }
        }
    }

    /**
     * Membungkus paket DUML kamera ke dalam amplop LogicLink (55 CC 49 57) sebelum dikirim ke RC-N3.
     * Menolak keras (throw exception) bila paket tidak lolos daftar izin kamera (0 perintah terbang lewat USB-C).
     */
    public static byte[] encodeControlEnvelope(byte[] duml) {
        if (!isAllowlistedCameraCommand(duml)) {
            throw new IllegalArgumentException("Blocked non-allowlisted DUML command on RC-N3 USB-C O4 link");
        }
        byte[] header = new byte[8];
        header[0] = 0x55;
        header[1] = (byte) 0xCC;
        Duml.put16(header, 2, CH_DUML);
        Duml.put32(header, 4, duml.length);
        return Duml.concat(header, duml);
    }

    /**
     * Daftar izin ketat (allowlist) keamanan jalur O4 USB-C: hanya perintah permintaan keyframe/kamera
     * (08/72, 09/FD, 02/EB) yang boleh dikirim; seluruh perintah terbang & motor diblokir total.
     */
    public static boolean isAllowlistedCameraCommand(byte[] duml) {
        if (duml == null || duml.length < 13 || duml.length > 39) return false;
        List<Duml.Packet> parsed = Duml.parse(duml);
        if (parsed.size() != 1) return false;
        Duml.Packet p = parsed.get(0);
        if (p.sender != 2 || p.type != 0x40 || !Arrays.equals(p.encode(), duml)) return false;
        if (p.set == 8 && p.id == 0x72) {
            byte[] data = p.payload;
            return (p.receiver == 0x0e || p.receiver == 9 || p.receiver == 8)
                    && data.length == 7 && data[0] == 1 && data[1] == 1 && data[2] == 0
                    && Duml.u(data[3]) != 255 && data[4] == 0 && data[5] == 0
                    && (data[6] == 1 || data[6] == 2);
        }
        if (p.receiver != 1) return false;
        if (p.set == 9 && p.id == 0xfd) {
            for (byte[] params : NeoWire.liveViewParams(() -> p.seq)) {
                if (Arrays.equals(duml, params)) return true;
            }
            return false;
        }
        return Arrays.equals(duml, NeoWire.requestIFrame(p.seq))
                || Arrays.equals(duml, NeoWire.cameraStart(p.seq))
                || Arrays.equals(duml, NeoWire.cameraFeedEb(p.seq))
                || Arrays.equals(duml, NeoWire.liveViewEnable(p.seq));
    }
}
