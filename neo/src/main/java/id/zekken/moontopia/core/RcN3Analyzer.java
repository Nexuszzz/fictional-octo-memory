package id.zekken.moontopia.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Passive, read-only protocol analyzer & live stick decoder for DJI RC-N3 USB-C Android Open Accessory (AOA).
 * Inspects incoming byte streams without transmitting a single byte to the controller:
 * - Parses live physical RC-N3 stick positions from DUML 06/05 (DataRcGetPushParams) with strict bounds validation
 * - Tracks throughput (chunks, bytes, KB/s, chunk sizes) and first 12 distinct wire header prefixes
 * - Demuxes DJI LogicLink `55 CC` envelopes (`49 57` DUML, `4A 57` Video) + per-channel byte census
 * - Parses CRC-validated DUML frames + live OSD/Battery + `06/05` forensic samples (neutral vs moved/buttons)
 * - Captures `0x574A` O4 video NAL samples (both 3-byte and 4-byte Annex-B start codes) separately from DUML
 */
public final class RcN3Analyzer {
    private static final int SAMPLE_LIMIT = 12;
    private static final int SAMPLE_HEX_BYTES = 32;
    private static final int CENSUS_LIMIT = 48;
    private static final int MAX_LOGIC_BUFFER = 256 * 1024;
    private static final int VID_NAL_SAMPLE_LIMIT = 6;

    private long chunks, totalBytes, firstAt, lastAt;
    private int minChunk = Integer.MAX_VALUE, maxChunk = 0;
    private long len26Chunks, magic55CC, magic55AA, magic44BB, logicFrames, logicVideoBytes, logicControlBytes, dumlFrames;
    private long annexBStarts, avcSps, avcPps, avcIdr, avcSlice, hevcVps, hevcSps, hevcPps, hevcIdr, hevcTrail, hevcAud, hevcSei;
    private long stickFrames, stickRejected;
    private volatile Consumer<RcN3Sticks.Sample> stickListener;
    private RcN3Sticks.Sample lastSticks;
    private String firstRc0605 = "", movedRc0605 = "", rejectedRc0605 = "", firstOsd0E = "";
    private int firstRcButtons = -1;
    private NeoTelemetry lastTelemetry;
    private NeoBattery lastBattery;
    private final List<String> chunkSamples = new ArrayList<>();
    private final List<String> logicSamples = new ArrayList<>();
    private final List<String> vidNalSamples = new ArrayList<>();
    private final LinkedHashMap<Integer, Long> logicChannelCounts = new LinkedHashMap<>();
    private final LinkedHashMap<Integer, Long> logicChannelBytes = new LinkedHashMap<>();
    private final LinkedHashMap<Integer, Integer> dumlCensus = new LinkedHashMap<>();
    private final Duml.Stream rawDuml = new Duml.Stream();
    private final Duml.Stream logicDuml = new Duml.Stream();
    private byte[] logicBuf = new byte[0];

    public void onSticks(Consumer<RcN3Sticks.Sample> listener) {
        this.stickListener = listener;
    }

    public synchronized void reset() {
        chunks = totalBytes = firstAt = lastAt = 0;
        minChunk = Integer.MAX_VALUE;
        maxChunk = 0;
        len26Chunks = magic55CC = magic55AA = magic44BB = logicFrames = logicVideoBytes = logicControlBytes = dumlFrames = 0;
        annexBStarts = avcSps = avcPps = avcIdr = avcSlice = hevcVps = hevcSps = hevcPps = hevcIdr = hevcTrail = hevcAud = hevcSei = 0;
        stickFrames = stickRejected = 0;
        lastSticks = null;
        firstRc0605 = movedRc0605 = rejectedRc0605 = firstOsd0E = "";
        firstRcButtons = -1;
        lastTelemetry = null;
        lastBattery = null;
        chunkSamples.clear();
        logicSamples.clear();
        vidNalSamples.clear();
        logicChannelCounts.clear();
        logicChannelBytes.clear();
        dumlCensus.clear();
        logicBuf = new byte[0];
    }

    public void feed(byte[] data, int length, long nowMs) {
        if (data == null || length <= 0) return;
        List<RcN3Sticks.Sample> emittedSticks = null;
        synchronized (this) {
            int n = Math.min(length, data.length);
            byte[] slice = (n == data.length) ? data : Arrays.copyOf(data, n);

            chunks++;
            totalBytes += n;
            if (firstAt == 0) firstAt = nowMs;
            lastAt = nowMs;
            if (n < minChunk) minChunk = n;
            if (n > maxChunk) maxChunk = n;
            if (n == 26) len26Chunks++;

            if (chunkSamples.size() < SAMPLE_LIMIT) {
                int headLen = Math.min(SAMPLE_HEX_BYTES, n);
                String hex = Duml.hex(Arrays.copyOf(slice, headLen));
                String entry = String.format(Locale.ROOT, "#%d(len=%d):%s", chunks, n, hex);
                if (chunks <= 6 || chunkSamples.stream().noneMatch(s -> s.endsWith(":" + hex))) {
                    chunkSamples.add(entry);
                }
            }

            scanSignatures(slice);
            emittedSticks = feedLogicLink(slice, nowMs);
            if (logicVideoBytes == 0 && magic55CC == 0) {
                scanAnnexBNals(slice);
            }
            List<RcN3Sticks.Sample> rawSticks = feedRawDuml(slice, nowMs);
            if (rawSticks != null && !rawSticks.isEmpty()) {
                if (emittedSticks == null) emittedSticks = rawSticks;
                else emittedSticks.addAll(rawSticks);
            }
        }
        Consumer<RcN3Sticks.Sample> cb = stickListener;
        if (cb != null && emittedSticks != null) {
            for (RcN3Sticks.Sample s : emittedSticks) cb.accept(s);
        }
    }

    private void scanSignatures(byte[] b) {
        for (int i = 0; i + 1 < b.length; i++) {
            int b0 = Duml.u(b[i]), b1 = Duml.u(b[i + 1]);
            if (b0 == 0x55 && b1 == 0xCC) {
                magic55CC++;
                if (i + 3 < b.length) {
                    int ch = Duml.u(b[i + 2]) | (Duml.u(b[i + 3]) << 8);
                    recordChannelHit(ch);
                    if (logicSamples.size() < 8) {
                        int end = Math.min(b.length, i + 16);
                        String sample = String.format(Locale.ROOT, "ch=%04X:%s", ch, Duml.hex(Arrays.copyOfRange(b, i, end)));
                        if (!logicSamples.contains(sample)) logicSamples.add(sample);
                    }
                }
            } else if (b0 == 0x55 && b1 == 0xAA) {
                magic55AA++;
            } else if (b0 == 0x44 && b1 == 0xBB) {
                magic44BB++;
            }
        }
    }

    private void recordChannelHit(int ch) {
        Long prev = logicChannelCounts.get(ch);
        if (prev != null) logicChannelCounts.put(ch, prev + 1);
        else if (logicChannelCounts.size() < 24) logicChannelCounts.put(ch, 1L);
    }

    private void recordChannelBytes(int ch, long bytes) {
        Long prev = logicChannelBytes.get(ch);
        if (prev != null) logicChannelBytes.put(ch, prev + bytes);
        else if (logicChannelBytes.size() < 24) logicChannelBytes.put(ch, bytes);
    }

    /**
     * Streaming parser for DJI LogicLink `55 CC <ch_lo> <ch_hi> <u32 LE len> <payload>` envelopes.
     * Safe against false sync: only advances frame boundary when len is plausible (1..262144).
     */
    private List<RcN3Sticks.Sample> feedLogicLink(byte[] slice, long nowMs) {
        if (magic55CC == 0 && logicBuf.length == 0) return null;
        byte[] buf = logicBuf.length == 0 ? slice : Duml.concat(logicBuf, slice);
        if (buf.length > MAX_LOGIC_BUFFER) {
            buf = Arrays.copyOfRange(buf, buf.length - 65536, buf.length);
        }
        List<RcN3Sticks.Sample> out = null;
        int i = 0;
        while (i + 8 <= buf.length) {
            if (Duml.u(buf[i]) != 0x55 || Duml.u(buf[i + 1]) != 0xCC) {
                i++;
                continue;
            }
            int ch = Duml.u(buf[i + 2]) | (Duml.u(buf[i + 3]) << 8);
            long len = Duml.le32(buf, i + 4);
            if (len <= 0 || len > 196608) {
                i += 2;
                continue;
            }
            if (i + 8 + len > buf.length) break; // wait for rest of payload
            byte[] payload = Arrays.copyOfRange(buf, i + 8, (int) (i + 8 + len));
            logicFrames++;
            recordChannelBytes(ch, len);
            if (ch == 0x5749) {
                logicControlBytes += len;
                out = feedDumlStream(logicDuml, payload, nowMs, out);
            } else if (ch == 0x574A) {
                logicVideoBytes += len;
                scanAnnexBNals(payload);
                sampleVideoPayloadNals(payload);
            }
            i += 8 + (int) len;
        }
        logicBuf = (i < buf.length) ? Arrays.copyOfRange(buf, i, buf.length) : new byte[0];
        if (logicBuf.length > MAX_LOGIC_BUFFER) logicBuf = new byte[0];
        return out;
    }

    private void sampleVideoPayloadNals(byte[] b) {
        if (vidNalSamples.size() >= VID_NAL_SAMPLE_LIMIT || b.length < 6) return;
        for (int i = 0; i + 4 < b.length && vidNalSamples.size() < VID_NAL_SAMPLE_LIMIT; i++) {
            boolean sc4 = (i + 5 < b.length) && b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 0 && b[i + 3] == 1;
            boolean sc3 = !sc4 && b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1 && (i == 0 || b[i - 1] != 0);
            if (sc4 || sc3) {
                int hdrOff = sc4 ? i + 4 : i + 3;
                int h0 = Duml.u(b[hdrOff]);
                int h1 = hdrOff + 1 < b.length ? Duml.u(b[hdrOff + 1]) : 0;
                String tag = String.format(Locale.ROOT, "%s@%d:%02X%02X", sc4 ? "4B" : "3B", i, h0, h1);
                String prefix = tag + "=" + Duml.hex(Arrays.copyOfRange(b, i, Math.min(b.length, i + 16)));
                boolean dupType = false;
                for (String existing : vidNalSamples) {
                    if (existing.contains(":" + String.format(Locale.ROOT, "%02X%02X=", h0, h1))) { dupType = true; break; }
                }
                if (!dupType) vidNalSamples.add(prefix);
                i += sc4 ? 3 : 2;
            }
        }
    }

    private List<RcN3Sticks.Sample> feedRawDuml(byte[] slice, long nowMs) {
        // Avoid double-counting when clean LogicLink 0x5749 frames are already being demuxed.
        if (logicControlBytes > 0) return null;
        return feedDumlStream(rawDuml, slice, nowMs, null);
    }

    private List<RcN3Sticks.Sample> feedDumlStream(Duml.Stream stream, byte[] bytes, long nowMs, List<RcN3Sticks.Sample> out) {
        int off = 0;
        while (off < bytes.length) {
            int step = Math.min(32768, bytes.length - off);
            byte[] part = (off == 0 && step == bytes.length) ? bytes : Arrays.copyOfRange(bytes, off, off + step);
            for (Duml.Packet p : stream.feed(part)) {
                RcN3Sticks.Sample s = recordDuml(p, nowMs);
                if (s != null) {
                    if (out == null) out = new ArrayList<>(2);
                    out.add(s);
                }
                if (p.set == 0x51 && p.id == 1) {
                    for (Duml.Packet inner : Duml.parse(p.payload)) {
                        RcN3Sticks.Sample innerStick = recordDuml(inner, nowMs);
                        if (innerStick != null) {
                            if (out == null) out = new ArrayList<>(2);
                            out.add(innerStick);
                        }
                    }
                }
            }
            off += step;
        }
        return out;
    }

    private RcN3Sticks.Sample recordDuml(Duml.Packet p, long nowMs) {
        dumlFrames++;
        int key = (p.set << 24) | (p.id << 16) | (p.sender << 8) | p.receiver;
        Integer prev = dumlCensus.get(key);
        if (prev != null) dumlCensus.put(key, prev + 1);
        else if (dumlCensus.size() < CENSUS_LIMIT) dumlCensus.put(key, 1);

        NeoTelemetry tel = NeoTelemetry.parseO4(p, nowMs);
        if (tel != null) {
            lastTelemetry = tel;
            if (firstOsd0E.isEmpty() && p.sender == 0x0e) {
                firstOsd0E = "len=" + p.payload.length + " hex=" + Duml.hex(Arrays.copyOf(p.payload, Math.min(p.payload.length, 44)));
            }
        }
        NeoBattery bat = NeoBattery.parse(p, nowMs);
        if (bat != null) lastBattery = bat;

        if (RcN3Sticks.isStickPacket(p)) {
            if (firstRc0605.isEmpty()) {
                firstRc0605 = "len=" + p.payload.length + " hex=" + Duml.hex(Arrays.copyOf(p.payload, Math.min(p.payload.length, 32)));
            }
            RcN3Sticks.Sample sample = RcN3Sticks.parse(p, nowMs);
            if (sample != null) {
                stickFrames++;
                lastSticks = sample;
                if (firstRcButtons < 0) firstRcButtons = sample.buttons;
                if (movedRc0605.isEmpty() && (sample.active() || sample.buttons != firstRcButtons)) {
                    movedRc0605 = "len=" + p.payload.length + " hex=" + Duml.hex(Arrays.copyOf(p.payload, Math.min(p.payload.length, 32)));
                }
                return sample;
            } else {
                stickRejected++;
                if (rejectedRc0605.isEmpty()) {
                    rejectedRc0605 = "len=" + p.payload.length + " hex=" + Duml.hex(Arrays.copyOf(p.payload, Math.min(p.payload.length, 32)));
                }
            }
        }
        return null;
    }

    private void scanAnnexBNals(byte[] b) {
        for (int i = 0; i + 4 < b.length; i++) {
            boolean sc4 = (i + 5 < b.length) && b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 0 && b[i + 3] == 1;
            boolean sc3 = !sc4 && b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1 && (i == 0 || b[i - 1] != 0);
            if (!sc4 && !sc3) continue;
            int scLen = sc4 ? 4 : 3;
            int hdrOff = i + scLen;
            if (hdrOff + 1 >= b.length) continue;
            annexBStarts++;
            int h0 = Duml.u(b[hdrOff]);
            int h1 = Duml.u(b[hdrOff + 1]);
            // HEVC 2-byte NAL header (forbidden_zero=0, layer_id=0, temporal_id_plus1>=1 -> h1 == 0x01 typically)
            if ((h0 & 0x81) == 0 && (h1 & 0x07) >= 1 && (h1 & 0xF8) == 0) {
                int hevcType = (h0 >>> 1) & 0x3F;
                if (hevcType == 32) hevcVps++;
                else if (hevcType == 33) hevcSps++;
                else if (hevcType == 34) hevcPps++;
                else if (hevcType == 35) hevcAud++;
                else if (hevcType == 39 || hevcType == 40) hevcSei++;
                else if (hevcType == 19 || hevcType == 20 || hevcType == 21) hevcIdr++;
                else if (hevcType == 0 || hevcType == 1) hevcTrail++;
            }
            // H.264 1-byte NAL header fallback (only when not a classic HEVC h1=0x01 header)
            if ((h0 & 0x80) == 0 && h1 != 0x01) {
                int avcType = h0 & 0x1F;
                int nri = (h0 >>> 5) & 0x03;
                if (avcType == 7 && nri > 0) avcSps++;
                else if (avcType == 8 && nri > 0) avcPps++;
                else if (avcType == 5 && nri > 0) avcIdr++;
                else if (avcType == 1 && nri > 0) avcSlice++;
            }
            i += scLen - 1;
        }
    }

    public synchronized long chunks() { return chunks; }
    public synchronized long totalBytes() { return totalBytes; }
    public synchronized long logicFrames() { return logicFrames; }
    public synchronized long dumlFrames() { return dumlFrames; }
    public synchronized long len26Chunks() { return len26Chunks; }
    public synchronized long annexBStarts() { return annexBStarts; }
    public synchronized long stickFrames() { return stickFrames; }
    public synchronized long stickRejected() { return stickRejected; }
    public synchronized RcN3Sticks.Sample lastSticks() { return lastSticks; }
    public synchronized NeoTelemetry lastTelemetry() { return lastTelemetry; }
    public synchronized NeoBattery lastBattery() { return lastBattery; }

    public synchronized String detectedCodecHint() {
        long hevcStrong = hevcVps + hevcSps + hevcPps + hevcIdr + hevcAud + hevcSei;
        boolean hasHevc = hevcStrong > 0 || hevcTrail >= 3;
        boolean hasAvc = (avcSps + avcPps + avcIdr) > 0;
        if (hasHevc && (!hasAvc || hevcStrong >= (avcSps + avcPps + avcIdr))) return "HEVC/H.265";
        if (hasAvc && !hasHevc) return "AVC/H.264";
        if (hasHevc && hasAvc) return "HEVC+AVC(mixed)";
        return annexBStarts > 0 ? "AnnexB-unclassified" : "none";
    }

    public synchronized double kiloBytesPerSec() {
        long dt = Math.max(1, lastAt - firstAt);
        return totalBytes == 0 ? 0.0 : (totalBytes / 1024.0) / (dt / 1000.0);
    }

    public synchronized String compactStatus() {
        if (chunks == 0) return "0 paket (menunggu data USB-C)";
        return String.format(Locale.ROOT,
                "%d pkt · %.1f KB (%.1f KB/dtk) · DUML=%d · stik=%d · NAL=%d (%s)",
                chunks, totalBytes / 1024.0, kiloBytesPerSec(), dumlFrames, stickFrames, annexBStarts, detectedCodecHint());
    }

    public synchronized String report() {
        StringBuilder b = new StringBuilder();
        b.append(String.format(Locale.ROOT,
                "chunks=%d bytes=%d rateKBps=%.2f chunkLen=[%d..%d] len26=%d",
                chunks, totalBytes, kiloBytesPerSec(), chunks == 0 ? 0 : minChunk, maxChunk, len26Chunks));
        b.append(String.format(Locale.ROOT,
                " · markers[55CC=%d, 55AA=%d, 44BB=%d] logicFrames=%d logicCtrlB=%d logicVidB=%d duml=%d",
                magic55CC, magic55AA, magic44BB, logicFrames, logicControlBytes, logicVideoBytes, dumlFrames));
        b.append(String.format(Locale.ROOT,
                " · video[codec=%s annexB=%d avc(sps=%d,pps=%d,idr=%d,sl=%d) hevc(vps=%d,sps=%d,pps=%d,idr=%d,tr=%d,aud=%d,sei=%d)]",
                detectedCodecHint(), annexBStarts, avcSps, avcPps, avcIdr, avcSlice, hevcVps, hevcSps, hevcPps, hevcIdr, hevcTrail, hevcAud, hevcSei));
        if (!firstOsd0E.isEmpty()) {
            b.append(" · osd0E=(").append(firstOsd0E).append(')');
        }
        if (stickFrames > 0 || stickRejected > 0) {
            b.append(" · rc0605[ok=").append(stickFrames).append(",rej=").append(stickRejected);
            if (lastSticks != null) b.append(",last=").append(lastSticks.compactLabel()).append(String.format(Locale.ROOT, ",wheel=%d,btn=0x%02X", lastSticks.rawWheel, lastSticks.buttons));
            if (!firstRc0605.isEmpty()) b.append(",first=(").append(firstRc0605).append(')');
            if (!movedRc0605.isEmpty()) b.append(",moved=(").append(movedRc0605).append(')');
            if (!rejectedRc0605.isEmpty()) b.append(",rej0=(").append(rejectedRc0605).append(')');
            b.append(']');
        }
        if (lastTelemetry != null) {
            b.append(String.format(Locale.ROOT, " · osd[alt=%.1fm mode=0x%02X motors=%s]", lastTelemetry.height, lastTelemetry.mode, lastTelemetry.motors));
        }
        if (lastBattery != null) {
            b.append(" · bat=").append(lastBattery.percent).append('%');
        }
        if (!vidNalSamples.isEmpty()) {
            b.append("\n  RC-N3 0x574A Video NAL Samples: ").append(String.join(" | ", vidNalSamples));
        }
        if (!logicChannelCounts.isEmpty()) {
            b.append("\n  RC-N3 55CC Channels: ");
            boolean first = true;
            for (Map.Entry<Integer, Long> e : logicChannelCounts.entrySet()) {
                if (!first) b.append(", ");
                long bytes = logicChannelBytes.getOrDefault(e.getKey(), 0L);
                b.append(String.format(Locale.ROOT, "0x%04X(hits=%d,bytes=%d)", e.getKey(), e.getValue(), bytes));
                first = false;
            }
        }
        if (!logicSamples.isEmpty()) {
            b.append("\n  RC-N3 55CC Headers: ").append(String.join(" | ", logicSamples));
        }
        if (!dumlCensus.isEmpty()) {
            b.append("\n  RC-N3 DUML Census: ");
            boolean first = true;
            for (Map.Entry<Integer, Integer> e : dumlCensus.entrySet()) {
                if (!first) b.append(", ");
                int k = e.getKey();
                b.append(String.format(Locale.ROOT, "%02X/%02X(%02X->%02X):%d",
                        k >>> 24, (k >>> 16) & 255, (k >>> 8) & 255, k & 255, e.getValue()));
                first = false;
            }
        }
        if (!chunkSamples.isEmpty()) {
            b.append("\n  RC-N3 Chunk Samples: ").append(String.join(" | ", chunkSamples));
        }
        return b.toString();
    }
}
