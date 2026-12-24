package id.zekken.moontopia.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Moontopia reliable UDP/DUML wire layer for DJI Neo 1.
 * Wire formats adapted from neo-control (MIT), hardened against mid-flight ACK deadlocks:
 * - 8-slot reliable window (strictly well under DJI Neo 1's 20-slot 0x0014 SYN receive window; 12-slot safety margin!)
 * - Paced head-of-line retransmission (max 2 packets, or 1 when peer end26 confirms later packets arrived) with refreshed sendFloor header
 * - Only genuinely stale sticks (>= 180 ms) are neutralized; fresh sticks are never clobbered
 * - Unacked discrete takeoff/land slots are repaired in-place with neutral (never replayed, never killing the UDP socket)
 * - Session stall timeout stays 2000 ms instead of aborting on 100-200 ms Wi-Fi spikes
 */
public final class NeoWire {
    /** Strictly < Neo 1's 20-slot (0x0014) SYN window so peer reorder buffer never overflows or deadlocks. */
    public static final int MAX_PENDING = 8;
    public static final int MAX_RETRY_BURST = 2;
    public static final long STALE_STICK_MS = 180;
    public static final long FLIGHT_REPAIR_MS = 180;
    public static final long RETRY_PACE_MS = 100;
    public static final long STALL_TIMEOUT_MS = 2000;

    public final int session, base;
    private int seq, previous, sendFloor, counter = 1;
    private int lastAck = -1;
    private long lastAckAt, lastAckProgressAt;
    private volatile long retransmitCount, repairedSlots, neutralizedSticks;
    private final ArrayDeque<Pending> pending = new ArrayDeque<>();

    private static final byte[] SYN = Duml.hex("c0af64006400c005140000640000019001c005140000640014006400c00514000064000101040102");
    private static final byte[] STICK = Duml.hex("010d00000420000108400002000006550104560846f81200000000000000");

    private static final class Pending {
        final int seq;
        byte[] bytes;
        final long at;
        long lastSentAt;
        boolean motion, replayable;

        Pending(int seq, byte[] bytes, long at, boolean motion, boolean replayable) {
            this.seq = seq;
            this.bytes = bytes;
            this.at = at;
            this.lastSentAt = at;
            this.motion = motion;
            this.replayable = replayable;
        }
    }

    public NeoWire(int session, int base) {
        this.session = session & 65535;
        this.base = base & 65535;
        seq = (base + 8) & 65535;
        sendFloor = previous = this.base;
    }

    private byte[] header(int length, int type, int s) {
        byte[] b = new byte[8];
        Duml.put16(b, 0, length | 0x8000);
        Duml.put16(b, 2, session);
        Duml.put16(b, 4, s);
        b[6] = (byte) type;
        for (int i = 0; i < 7; i++) b[7] ^= b[i];
        return b;
    }

    public byte[] open() {
        byte[] tail = SYN.clone();
        Duml.put16(tail, 0, base);
        return Duml.concat(header(8 + tail.length, 0, 0), tail);
    }

    public synchronized byte[] ackFrame(ReceiveWindow video, ReceiveWindow data) {
        byte[] send = new byte[10];
        Duml.put16(send, 0, sendFloor);
        Duml.put16(send, 2, previous);
        byte[] body = Duml.concat(video.encode(), data.encode(), send);
        return Duml.concat(header(8 + body.length, 4, 0), body);
    }

    public synchronized byte[] frame(byte[] duml, long now, boolean motion) {
        return frame(duml, now, motion, true);
    }

    public synchronized boolean canSend() {
        return pending.size() < MAX_PENDING;
    }

    public synchronized int pendingCount() {
        return pending.size();
    }

    public long retransmits() { return retransmitCount; }
    public long repairedSlots() { return repairedSlots; }
    public long neutralizedSticks() { return neutralizedSticks; }

    public synchronized long oldestMotionAge(long now) {
        long oldest = -1;
        for (Pending p : pending) {
            if (p.motion) {
                long age = Math.max(0, now - p.at);
                if (age > oldest) oldest = age;
            }
        }
        return oldest;
    }

    public synchronized long oldestPendingAge(long now) {
        Pending first = pending.peek();
        return first == null ? -1 : Math.max(0, now - first.at);
    }

    public synchronized byte[] frame(byte[] duml, long now, boolean motion, boolean replayable) {
        if (!canSend()) throw new IllegalStateException("Jendela kirim menunggu ACK");
        byte[] h = new byte[20];
        System.arraycopy(header(20 + duml.length, 5, seq), 0, h, 0, 8);
        Duml.put16(h, 8, sendFloor);
        Duml.put16(h, 10, seq);
        h[16] = (byte) counter++;
        h[17] = 1;
        byte[] b = Duml.concat(h, duml);
        pending.add(new Pending(seq, b, now, motion, replayable));
        previous = seq;
        seq = (seq + 8) & 65535;
        return b;
    }

    private void replaceWithNeutral(Pending p, int dumlSeq, int stickCount) {
        byte[] neutral = stick(new double[4], dumlSeq, stickCount);
        byte[] prefix = Arrays.copyOf(p.bytes, 20);
        System.arraycopy(header(20 + neutral.length, 5, p.seq), 0, prefix, 0, 8);
        Duml.put16(prefix, 8, sendFloor);
        p.bytes = Duml.concat(prefix, neutral);
        p.motion = false;
        p.replayable = true;
    }

    private boolean neutralizeStickSlot(Pending p) {
        for (Duml.Packet old : Duml.parse(Arrays.copyOfRange(p.bytes, 20, p.bytes.length))) {
            if (old.set == 1 && old.id == 10 && old.payload.length >= 23) {
                int count = Duml.u(old.payload[20]) | (Duml.u(old.payload[21]) << 8) | (Duml.u(old.payload[22]) << 16);
                replaceWithNeutral(p, old.seq, count);
                neutralizedSticks++;
                return true;
            }
        }
        return false;
    }

    /** Immediately neutralizes ALL pending motion sticks (used on explicit Neutral / Lock / Disconnect). */
    public synchronized void neutralizePendingSticks() {
        for (Pending p : pending) {
            if (p.motion && p.replayable) {
                neutralizeStickSlot(p);
            }
        }
    }

    /** Only neutralizes pending motion sticks whose age has reached STALE_STICK_MS, preserving fresh pilot input. */
    public synchronized void neutralizeStalePendingSticks(long now) {
        for (Pending p : pending) {
            if (p.motion && p.replayable && now - p.at >= STALE_STICK_MS) {
                neutralizeStickSlot(p);
            }
        }
    }

    public synchronized boolean ack(int acknowledged) {
        lastAck = acknowledged & 65535;
        lastAckAt = System.nanoTime() / 1_000_000L;
        if (((previous - acknowledged) & 65535) >= 32768) return false;
        boolean moved = false;
        if (((acknowledged - sendFloor) & 65535) < 32768 && acknowledged != sendFloor) {
            sendFloor = acknowledged;
            moved = true;
        }
        while (!pending.isEmpty() && ((acknowledged - pending.peek().seq) & 65535) < 32768) {
            pending.remove();
            moved = true;
        }
        if (moved) lastAckProgressAt = lastAckAt;
        return moved;
    }

    public synchronized String summary(long now) {
        Pending first = pending.peek();
        String command = "none";
        if (first != null) {
            List<Duml.Packet> parsed = Duml.parse(Arrays.copyOfRange(first.bytes, 20, first.bytes.length));
            if (!parsed.isEmpty()) {
                Duml.Packet p = parsed.get(0);
                if (p.set == 0x51 && p.id == 1) {
                    List<Duml.Packet> inner = Duml.parse(p.payload);
                    if (!inner.isEmpty()) p = inner.get(0);
                }
                command = String.format(Locale.ROOT, "%02X/%02X %02X->%02X seq=%04X", p.set, p.id, p.sender, p.receiver, p.seq);
            }
        }
        return String.format(Locale.ROOT,
                "pending=%d max=%d floor=%04X lastSent=%04X lastAck=%s ackAgeMs=%d progressAgeMs=%d oldest=%s ageMs=%d motion=%s retries=%d repairs=%d",
                pending.size(), MAX_PENDING, sendFloor, previous,
                lastAck < 0 ? "none" : String.format(Locale.ROOT, "%04X", lastAck),
                lastAckAt == 0 ? -1 : Math.max(0, now - lastAckAt),
                lastAckProgressAt == 0 ? -1 : Math.max(0, now - lastAckProgressAt),
                command, first == null ? -1 : Math.max(0, now - first.at),
                first != null && first.motion, retransmitCount, repairedSlots);
    }

    /**
     * Retransmits stalled slots without flooding Wi-Fi or tearing down the session on transient jitter.
     * - Refreshes bytes [8:10] (sendFloor) on retransmit so Neo never receives an obsolete pre-ack24 floor.
     * - Caps burst to maxBurst (default 2, or 1 when peer end26 proves only the head-of-line gap is missing).
     * - Stale sticks (>=180ms) are neutralized in-place so old movement is NEVER replayed.
     * - Unacked non-replayable flight actions (>180ms) are repaired in-place with a safe neutral slot so the ordered stream never wedges and Takeoff is NEVER replayed.
     * - Only a genuine >=2000ms total ACK stall terminates the session.
     */
    public synchronized List<byte[]> retry(long now) {
        return retry(now, MAX_RETRY_BURST);
    }

    public synchronized List<byte[]> retry(long now, int maxBurst) {
        int limit = Math.max(1, Math.min(MAX_RETRY_BURST, maxBurst));
        List<byte[]> out = new ArrayList<>();
        int n = 0;
        for (Pending p : pending) {
            long age = now - p.at;
            if (age > STALL_TIMEOUT_MS) {
                throw new IllegalStateException("ACK protokol tidak diterima");
            }
            if (!p.replayable && age > FLIGHT_REPAIR_MS) {
                replaceWithNeutral(p, p.seq, 0);
                repairedSlots++;
                p.lastSentAt = now;
                if (n++ < limit) {
                    retransmitCount++;
                    out.add(p.bytes);
                }
                continue;
            }
            if (p.motion && age >= STALE_STICK_MS) {
                neutralizeStickSlot(p);
            }
            if (age > RETRY_PACE_MS && now - p.lastSentAt >= RETRY_PACE_MS && p.replayable && n++ < limit) {
                if (Duml.le16(p.bytes, 8) != sendFloor) {
                    Duml.put16(p.bytes, 8, sendFloor);
                }
                p.lastSentAt = now;
                retransmitCount++;
                out.add(p.bytes);
            }
        }
        return out;
    }

    public static boolean validDatagram(byte[] b, int session) {
        if (b.length < 8 || (Duml.le16(b, 0) & 32767) != b.length || Duml.le16(b, 2) != session) return false;
        int c = 0;
        for (int i = 0; i < 7; i++) c ^= Duml.u(b[i]);
        return c == Duml.u(b[7]);
    }

    public static boolean sessionAcknowledgement(byte[] b, int session) {
        if (!validDatagram(b, session)) return false;
        int type = Duml.u(b[6]);
        if ((b.length == 8 || b.length == 9) && (type == 0 || type == 1)) return true;
        if (b.length != 15 || type != 0 || Duml.le16(b, 4) != 0 || (Duml.le16(b, 0) & 0x8000) == 0 || b[8] != 1) return false;
        for (int i = 9; i < 15; i++) if (b[i] != 0) return false;
        return true;
    }

    /**
     * Mengemas 4 sumbu stik kendali (Roll, Pitch, Throttle, Yaw) menjadi paket biner DUML 01/0A
     * dengan format 11-bit (rentang 364..1024..1684; 1024 = netral) + checksum CRC8/CRC16.
     */
    public static byte[] stick(double[] axes, int sequence, int count) {
        byte[] b = STICK.clone();
        for (int k = 0; k < 4; k++) {
            int v = (int) Math.round(1024 + Math.max(-1, Math.min(1, axes[k])) * 660);
            for (int bit = 0; bit < 11; bit++) {
                int pos = 24 + k * 11 + bit;
                if ((v & (1 << bit)) != 0) b[pos / 8] |= (byte) (1 << (pos % 8));
                else b[pos / 8] &= (byte) ~(1 << (pos % 8));
            }
        }
        b[20] = (byte) count;
        b[21] = (byte) (count >> 8);
        b[22] = (byte) (count >> 16);
        return new Duml.Packet(2, 0xa9, sequence, 0, 1, 0x0a, b).encode();
    }

    /**
     * Membentuk paket perintah terbang DUML 03/2A untuk Flight Controller DJI Neo 1:
     * 0x01 = Takeoff otomatis, 0x02 = Auto Landing, 0x1E = Force Landing (konfirmasi mendarat).
     */
    public static byte[] flight(int action, int innerSeq) {
        if (action != 1 && action != 2 && action != 0x1e) throw new IllegalArgumentException("Only takeoff/land/force-land");
        return new Duml.Packet(2, 3, innerSeq, 0x40, 3, 0x2a, new byte[]{(byte) action}).encode();
    }

    /** Membentuk paket registrasi sesi WLM (DUML 07/93) saat HP pertama kali terhubung lewat Wi-Fi Neo. */
    public static byte[] registration(String identity, int sequence) {
        byte[] token = new byte[20];
        byte[] ascii = identity.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(ascii, 0, token, 0, Math.min(19, ascii.length));
        return new Duml.Packet(2, 7, sequence, 0x40, 7, 0x93, Duml.concat(new byte[]{1, 0x2b, 0x23, 0}, token)).encode();
    }

    public static byte[] modeManual(int innerSeq) {
        return new Duml.Packet(2, 0x17, innerSeq, 0x40, 3, 0xf9, Duml.hex("878867a309000000")).encode();
    }

    public static byte[] flycAuthority(int innerSeq, long unixSeconds) {
        byte[] body = new byte[13];
        body[0] = 2;
        Duml.put32(body, 9, unixSeconds & 0xffffffffL);
        return new Duml.Packet(2, 3, innerSeq, 0x40, 3, 0x20, body).encode();
    }

    /** Reactive ACK for drone 03/D7 flight-record / transfer requests (prevents unacked retry flood). */
    public static byte[] dataTransferAck(Duml.Packet req, int seq) {
        byte[] p = req.payload;
        if (p == null || p.length < 3) return null;
        byte[] ackPayload;
        if (p[1] == 0x01) {
            ackPayload = new byte[]{0x01, 0x01, 0x00, 0x00};
        } else if (p[1] == 0x04 && p.length >= 7) {
            ackPayload = new byte[]{0x01, 0x04, 0x00, 0x00, p[5], p[6], 0x00, 0x00};
        } else {
            return null;
        }
        return new Duml.Packet(0x02, 0x03, seq, 0x80, 0x03, 0xd7, ackPayload).encode();
    }

    public static List<byte[]> initFrames(NeoWlm.Sequence seq) {
        List<byte[]> out = new ArrayList<>();
        out.add(new Duml.Packet(2, 0x28, seq.next(), 0x40, 0, 0xb7, Duml.hex("0101000c00")).encode());
        out.add(new Duml.Packet(2, 0x28, seq.next(), 0x40, 0, 0x51, new byte[]{6}).encode());
        out.add(new Duml.Packet(2, 3, seq.next(), 0x40, 0, 0x51, new byte[]{4}).encode());
        out.addAll(sdrVideoInit());
        return out;
    }

    public static List<byte[]> sdrVideoInit() {
        List<byte[]> out = new ArrayList<>();
        byte[] sdr37 = new byte[54];
        sdr37[0] = 1;
        sdr37[1] = 2;
        sdr37[15] = 1;
        out.add(new Duml.Packet(0xce, 0xc8, 0, 0, 0x18, 0x37, sdr37).encode());
        byte[] sdr3c = new byte[48];
        System.arraycopy(Duml.hex("0d0004000105"), 0, sdr3c, 0, 6);
        sdr3c[14] = 1;
        sdr3c[15] = 2;
        sdr3c[28] = 1;
        sdr3c[29] = 1;
        out.add(new Duml.Packet(0xce, 0xc8, 0, 0x40, 0x18, 0x3c, sdr3c).encode());
        return out;
    }

    /** Permintaan keyframe / IDR AirLink DJI (08/72 ke receiver 0x0E / 0x09 / 0x08). */
    public static byte[] requestLinkKeyframe(int receiver, int innerSeq) {
        return new Duml.Packet(2, receiver, innerSeq, 0x40, 8, 0x72, new byte[]{1, 1, 0, 0, 0, 0, 2}).encode();
    }

    /** Official DJI DataCameraRequestForIFrame (02/B3, APP->CAMERA, REQUEST|NEEDACK, empty 0-byte payload). */
    public static byte[] requestIFrame(int innerSeq) {
        return new Duml.Packet(2, 1, innerSeq, 0x40, 2, 0xb3, new byte[0]).encode();
    }

    public static byte[] cameraStart(int innerSeq) {
        return new Duml.Packet(2, 1, innerSeq, 0x40, 2, 0xb5, new byte[4]).encode();
    }

    /** Modern DJI live-view enable / IDR PLI refresh command (09/A8 to camera 0x01). */
    public static byte[] liveViewEnable(int innerSeq) {
        return new Duml.Packet(2, 1, innerSeq, 0x40, 0x09, 0xa8, Duml.hex("00040200000000000000")).encode();
    }

    /** DJI Neo 1 live-view stream parameter setup commands (09/FD to camera 0x01, captured from Neo 1 init). */
    public static List<byte[]> liveViewParams(NeoWlm.Sequence seq) {
        List<byte[]> out = new ArrayList<>();
        byte[] p1 = new byte[26]; p1[0] = 1; p1[1] = 5; p1[2] = 0x3c;
        byte[] p2 = new byte[26]; p2[0] = 1; p2[1] = 2; p2[2] = 1;
        byte[] p3 = new byte[26]; p3[0] = 1; p3[1] = 3; p3[2] = 0x0a;
        out.add(new Duml.Packet(2, 1, seq.next(), 0x40, 0x09, 0xfd, p1).encode());
        out.add(new Duml.Packet(2, 1, seq.next(), 0x40, 0x09, 0xfd, p2).encode());
        out.add(new Duml.Packet(2, 1, seq.next(), 0x40, 0x09, 0xfd, p3).encode());
        return out;
    }

    public static byte[] cameraPollD8(int innerSeq) {
        byte[] p = new byte[9];
        p[0] = 1;
        return new Duml.Packet(2, 1, innerSeq, 0x40, 2, 0xd8, p).encode();
    }

    public static byte[] cameraPollE8(int innerSeq) {
        return new Duml.Packet(2, 1, innerSeq, 0x40, 2, 0xe8, new byte[0]).encode();
    }

    public static byte[] cameraFeedEbInit(int innerSeq) {
        return new Duml.Packet(2, 1, innerSeq, 0x40, 2, 0xeb, Duml.hex("00ff03112700000a0001000800")).encode();
    }

    public static byte[] cameraFeedEb(int innerSeq) {
        return new Duml.Packet(2, 1, innerSeq, 0x40, 2, 0xeb, Duml.hex("00ff03112700000a00030008007517d107")).encode();
    }
}
