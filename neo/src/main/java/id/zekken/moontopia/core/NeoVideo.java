package id.zekken.moontopia.core;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.TreeMap;

/**
 * Bounded packet, sized-frame, AND frame-ID reordering for DJI Neo 1 HEVC video.
 * Moontopia 1.0.7:
 * - Smart packet[19] firmware-flag handling: uses 9-bit part index (0..511, up to ~743 KB/frame) whenever
 *   packet[19] != 0 on normal frames so small firmware flags (0x01..0x03) no longer shift part 0 to 512/1024/1536!
 * - Zero-overhead forensic capture of first noHead frame header (packet[16..31] + part range) & observed byte-19 flags.
 * - 450 ms startup IDR assembly window + 320 ms large-frame window + 20-frame reorder map + fragment-#0 VPS/SPS/PPS sniffing.
 */
public final class NeoVideo {
    private static final int MAX_FRAME = 4 * 1024 * 1024, MAX_PARTS = 2048, MAX_BUFFERED_FRAMES = 20;
    private static final int LARGE_17BIT_BYTES = 450 * 1400; // >=630 KB already assembled before treating byte[19] as part bits 9..16
    private static final int WAIT_MS = 180;
    private static final int WAIT_LARGE_MS = 320;
    private static final int WAIT_STARTUP_MS = 450;

    private static final class Assembly {
        final int id;
        final long at;
        final TreeMap<Integer, byte[]> parts = new TreeMap<>();
        int expected = -1, size;
        int minPart = Integer.MAX_VALUE, minPartLen;
        byte[] minPartRaw;
        boolean shortEnd, countWrapped, firstFullMtu;
        Assembly(int id, long at) { this.id = id; this.at = at; }
        long waitLimit(boolean awaitingFirstKey) {
            if (awaitingFirstKey) return WAIT_STARTUP_MS;
            if (!parts.containsKey(0) || parts.size() >= 15 || size >= 20_000 || expected > 32 || countWrapped || firstFullMtu) {
                return WAIT_LARGE_MS;
            }
            return WAIT_MS;
        }
    }

    private final HashMap<Integer, Assembly> frames = new HashMap<>();
    private final HevcStream stream;
    private int next = -1;
    private boolean sizedMode;
    private int sizedExpected = -1, lastSizedSeq = -1;
    private ByteArrayOutputStream sizedBuf;
    private volatile String firstPkt = "", firstPart0 = "", firstB19 = "", firstNoHead = "";
    private volatile int b19Mask;
    public volatile long packets, dropped, bytes, delivered, ignoredParts, flag19Parts, dupB19Parts;
    private volatile long late, partial, missingHead, wholeGap, resync;
    private long lastAcceptedAt = -1;

    public NeoVideo(HevcStream stream) { this.stream = stream; }

    public void reset() {
        frames.clear();
        next = -1;
        lastAcceptedAt = -1;
        sizedMode = false;
        sizedExpected = -1;
        lastSizedSeq = -1;
        sizedBuf = null;
        stream.discontinuity();
    }

    private static boolean hasDjiMarker(byte[] buf, int off) {
        return buf.length - off >= 16 && buf[off] == 0 && buf[off + 1] == 0 && buf[off + 2] == 1 && Duml.u(buf[off + 3]) == 0xff;
    }

    private void acceptSized(byte[] packet, boolean marker, long decl, long now) {
        int seq = Duml.le16(packet, 4);
        if (seq == lastSizedSeq) return;
        if (marker && firstPart0.isEmpty()) {
            firstPart0 = "len=" + packet.length + " h16=" + Duml.hex(Arrays.copyOfRange(packet, 16, Math.min(packet.length, 40)));
        }
        if (marker) {
            if (sizedExpected > 0) drop(1);
            if (packet.length > 36) stream.sniffParameterSets(Arrays.copyOfRange(packet, 36, packet.length));
            sizedBuf = new ByteArrayOutputStream(decl > 0 && decl <= MAX_FRAME ? (int) decl + 16 : 4096);
            sizedExpected = decl > 0 && decl <= MAX_FRAME ? (int) (decl + 16) : -1;
            lastSizedSeq = -1;
        }
        if (sizedExpected < 0 || sizedBuf == null) return;
        if (lastSizedSeq >= 0 && seq != ((lastSizedSeq + 8) & 0xffff)) {
            drop(1);
            sizedExpected = -1;
            sizedBuf = null;
            lastSizedSeq = seq;
            return;
        }
        lastSizedSeq = seq;
        int len = packet.length - 20;
        if (sizedBuf.size() + len > sizedExpected) {
            drop(1);
            sizedExpected = -1;
            sizedBuf = null;
            return;
        }
        sizedBuf.write(packet, 20, len);
        if (sizedBuf.size() == sizedExpected) {
            byte[] all = sizedBuf.toByteArray();
            byte[] au = Arrays.copyOfRange(all, 16, all.length);
            sizedExpected = -1;
            sizedBuf = null;
            delivered++;
            stream.acceptOwned(au, now);
        }
    }

    public void accept(byte[] packet, long now) {
        if (packet.length <= 20 || Duml.u(packet[6]) != 2) return;
        packets++;
        bytes += packet.length - 20;
        if (firstPkt.isEmpty()) {
            firstPkt = "len=" + packet.length + " h16=" + Duml.hex(Arrays.copyOfRange(packet, 16, Math.min(packet.length, 24)));
        }
        boolean marker = hasDjiMarker(packet, 20);
        long decl = marker ? Duml.le32(packet, 24) : 0;
        if (sizedMode || (marker && decl > 0 && decl <= MAX_FRAME)) {
            if (!sizedMode) { sizedMode = true; frames.clear(); next = -1; }
            acceptSized(packet, marker, decl, now);
            return;
        }
        int id = Duml.u(packet[16]), count = Duml.u(packet[17]) & 127;
        int b19 = Duml.u(packet[19]);
        int part9 = (Duml.u(packet[18]) << 1) | (Duml.u(packet[17]) >> 7);
        int part17 = (Duml.le16(packet, 18) << 1) | (Duml.u(packet[17]) >> 7);
        Assembly existing = frames.get(id);
        int part;
        if (b19 == 0) {
            part = part9;
        } else {
            b19Mask |= b19;
            if (firstB19.isEmpty()) {
                firstB19 = "len=" + packet.length + " h16=" + Duml.hex(Arrays.copyOfRange(packet, 16, Math.min(packet.length, 32)));
            }
            // Treat packet[19] as high part bits ONLY when this frame already spans >450 MTU fragments (~630 KB).
            // Otherwise packet[19] carries firmware flags (e.g. 0x01..0x03 on newer Neo 1 firmware), so use 9-bit part (0..511 = ~743 KB)!
            if (part17 < MAX_PARTS && existing != null
                    && (existing.size >= LARGE_17BIT_BYTES || existing.parts.size() >= 450)
                    && !existing.parts.containsKey(part17)) {
                part = part17;
            } else {
                part = part9;
                flag19Parts++;
            }
        }
        if (part >= MAX_PARTS) { ignoredParts++; return; }
        if (part == 0 && firstPart0.isEmpty()) {
            firstPart0 = "len=" + packet.length + " h16=" + Duml.hex(Arrays.copyOfRange(packet, 16, Math.min(packet.length, 40)));
        }
        if (next >= 0 && part == 0 && lastAcceptedAt >= 0 && now - lastAcceptedAt >= 2000 && ((id - next) & 255) >= 128) {
            reset();
            resync++;
        }
        if (next < 0) next = id;
        if (((id - next) & 255) >= 128) { late++; return; }
        lastAcceptedAt = now;
        Assembly a = frames.get(id);
        if (a == null) {
            while (frames.size() >= MAX_BUFFERED_FRAMES) { frames.remove(next); drop(1); next = (next + 1) & 255; }
            if (((id - next) & 255) >= 128) return;
            a = new Assembly(id, now);
            frames.put(id, a);
        }
        if (!a.parts.containsKey(part)) {
            byte[] fragment = Arrays.copyOfRange(packet, 20, packet.length);
            if (part == 0) {
                a.minPart = 0;
                a.minPartRaw = null;
                int off = hasDjiMarker(fragment, 0) ? 16 : 0;
                if (fragment.length > off + 6) {
                    stream.sniffParameterSets(off == 0 ? fragment : Arrays.copyOfRange(fragment, off, fragment.length));
                }
            } else if (firstNoHead.isEmpty() && part < a.minPart) {
                a.minPart = part;
                a.minPartLen = packet.length;
                a.minPartRaw = Arrays.copyOfRange(packet, 16, Math.min(packet.length, 32));
            }
            if (a.size + fragment.length > MAX_FRAME) {
                frames.remove(id);
                drop(1);
                if (id == next) next = (next + 1) & 255;
                drain(now);
                return;
            }
            a.parts.put(part, fragment);
            a.size += fragment.length;
            if (part == 0 && fragment.length >= 1400) a.firstFullMtu = true;
            if (count > 0 && part >= count) { a.countWrapped = true; a.expected = -1; }
            else if (!a.countWrapped && count > 0 && part < count) a.expected = count;
            if (fragment.length < 1452) a.shortEnd = true;
        } else if (b19 != 0) {
            dupB19Parts++;
        }
        drain(now);
    }

    private static boolean contiguous(Assembly a) {
        return !a.parts.isEmpty() && a.parts.firstKey() == 0 && a.parts.lastKey() + 1 == a.parts.size();
    }

    private boolean complete(Assembly a, long now, boolean awaitingFirstKey) {
        if (!contiguous(a)) return false;
        boolean hasNext = frames.containsKey((a.id + 1) & 255);
        boolean lastShort = a.parts.lastEntry().getValue().length < 1452;
        if (a.expected > 0 && !a.countWrapped && a.parts.size() == a.expected) {
            return a.shortEnd || hasNext || now - a.at >= a.waitLimit(awaitingFirstKey);
        }
        if (a.expected < 0 && a.shortEnd && (hasNext || now - a.at >= a.waitLimit(awaitingFirstKey))) return true;
        return a.firstFullMtu && lastShort && hasNext;
    }

    private void deliver(Assembly a, long now) {
        byte[] data = new byte[a.size];
        int offset = 0;
        for (byte[] p : a.parts.values()) {
            System.arraycopy(p, 0, data, offset, p.length);
            offset += p.length;
        }
        if (hasDjiMarker(data, 0)) data = Arrays.copyOfRange(data, 16, data.length);
        delivered++;
        stream.acceptOwned(data, now);
    }

    private void drain(long now) {
        boolean awaitingFirstKey = stream.continuityEnabled() && !stream.hasReceivedKeyframe();
        while (next >= 0 && !frames.isEmpty()) {
            Assembly a = frames.get(next);
            if (a != null) {
                if (complete(a, now, awaitingFirstKey)) {
                    deliver(a, now);
                    frames.remove(next);
                    next = (next + 1) & 255;
                    awaitingFirstKey = stream.continuityEnabled() && !stream.hasReceivedKeyframe();
                    continue;
                }
                if (now - a.at >= a.waitLimit(awaitingFirstKey)) {
                    partial++;
                    if (!a.parts.containsKey(0)) {
                        missingHead++;
                        if (firstNoHead.isEmpty()) {
                            firstNoHead = "id=" + a.id + " n=" + a.parts.size()
                                    + " range=" + (a.parts.isEmpty() ? "-" : a.parts.firstKey() + ".." + a.parts.lastKey())
                                    + " exp=" + a.expected + " sz=" + a.size
                                    + (a.minPartRaw != null ? " len=" + a.minPartLen + " h16=" + Duml.hex(a.minPartRaw) : "");
                        }
                    }
                    frames.remove(next);
                    drop(1);
                    next = (next + 1) & 255;
                    continue;
                }
                return;
            }
            Assembly nearest = null;
            int distance = 256;
            for (Assembly future : frames.values()) {
                int delta = (future.id - next) & 255;
                if (delta < distance) { distance = delta; nearest = future; }
            }
            if (nearest == null || distance >= 128) { frames.clear(); stream.discontinuity(); return; }
            if (now - nearest.at < (awaitingFirstKey ? WAIT_STARTUP_MS : WAIT_MS)) return;
            wholeGap += distance;
            drop(distance);
            next = nearest.id;
        }
    }

    public void expire(long now) { drain(now); }

    private void drop(int count) {
        dropped += count;
        stream.discontinuity();
    }

    public String summary() {
        return "aus=" + delivered + " ignoredParts=" + ignoredParts + " late=" + late + " partial=" + partial
                + " noHead=" + missingHead + " absent=" + wholeGap + " resync=" + resync
                + (flag19Parts > 0 || b19Mask != 0
                        ? String.format(Locale.ROOT, " flag19=%d dup19=%d b19Mask=0x%02X", flag19Parts, dupB19Parts, b19Mask)
                        : "")
                + (sizedMode ? " sized=true" : "")
                + (firstPkt.isEmpty() ? "" : " pkt0=[" + firstPkt + "]")
                + (firstPart0.isEmpty() ? "" : " part0=[" + firstPart0 + "]")
                + (firstB19.isEmpty() ? "" : " b19_0=[" + firstB19 + "]")
                + (firstNoHead.isEmpty() ? "" : " noHead0=[" + firstNoHead + "]");
    }
}
