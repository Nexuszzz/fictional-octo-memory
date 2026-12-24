package id.zekken.moontopia.core;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * Streaming Annex-B H.265/HEVC Access-Unit assembler for DJI O4 RC-N3 USB-C (`0x574A`).
 * Handles both 3-byte (`00 00 01`) and 4-byte (`00 00 00 01`) start codes split across arbitrary
 * `55 CC 4A 57` chunk boundaries, flushing complete Access Units on AUD (35), VPS/SPS/PPS (32..34),
 * PREFIX_SEI (39), or a new VCL slice with `first_slice_segment_in_pic_flag == 1`.
 */
public final class HevcAccessUnitAssembler {
    private static final int MAX_AU_BYTES = 2 * 1024 * 1024;

    private final HevcStream stream;
    private byte[] pending = new byte[0];
    private final ByteArrayOutputStream au = new ByteArrayOutputStream(65536);
    private boolean auHasVcl;
    private boolean synced;
    private long lastChunkAt;
    private final byte[][] liveSets = new byte[3][];
    private Consumer<byte[]> onLiveConfiguration;
    public volatile long keyNals, vpsCount, spsCount, ppsCount;
    public volatile long accessUnits, droppedOversize, nalsSeen;

    public HevcAccessUnitAssembler(HevcStream stream) {
        this.stream = stream;
    }

    public void onLiveConfiguration(Consumer<byte[]> listener) {
        onLiveConfiguration = listener;
    }

    public synchronized void reset() {
        pending = new byte[0];
        au.reset();
        auHasVcl = false;
        synced = false;
        lastChunkAt = 0;
        Arrays.fill(liveSets, null);
        keyNals = vpsCount = spsCount = ppsCount = 0;
        accessUnits = droppedOversize = nalsSeen = 0;
        stream.discontinuity();
    }

    public synchronized void feed(byte[] chunk, long nowMs) {
        if (chunk == null || chunk.length == 0) return;
        lastChunkAt = nowMs;
        byte[] buf = pending.length == 0 ? chunk : Duml.concat(pending, chunk);
        int pos = findStartCode(buf, 0);
        if (pos < 0) {
            // Keep up to 3 trailing bytes in case a start code spans the next chunk boundary.
            int keep = Math.min(3, buf.length);
            pending = Arrays.copyOfRange(buf, buf.length - keep, buf.length);
            return;
        }

        if (!synced) {
            // Discard partial bytes before the very first Annex-B start code.
            synced = true;
        }

        while (pos >= 0 && pos < buf.length) {
            int scLen = startCodeLen(buf, pos);
            int next = findStartCode(buf, pos + scLen);
            if (next < 0) {
                // A new picture header already delimits the previous complete AU.
                // Never submit a partial slice merely because the USB link went idle.
                if (auHasVcl && startsPicture(buf, pos + scLen, buf.length)) flushAu(nowMs);
                if (buf.length - pos > MAX_AU_BYTES) {
                    droppedOversize++;
                    pending = Arrays.copyOfRange(buf, buf.length - 3, buf.length);
                    au.reset();
                    auHasVcl = false;
                    stream.discontinuity();
                    return;
                }
                pending = Arrays.copyOfRange(buf, pos, buf.length);
                return;
            }
            if (next - pos >= scLen + 2) {
                handleNal(buf, pos, next - pos, scLen, nowMs);
            }
            pos = next;
        }
        pending = new byte[0];
    }

    /** Optional timeout flush when video stops completely after a final complete AU. */
    public synchronized void flushIfIdle(long nowMs, long idleMs) {
        if (lastChunkAt == 0 || nowMs - lastChunkAt < idleMs) return;
        if (synced && pending.length >= 5 && findStartCode(pending, 0) == 0) {
            int scLen = startCodeLen(pending, 0);
            if (pending.length > scLen + 2) {
                handleNal(pending, 0, pending.length, scLen, nowMs);
                pending = new byte[0];
            }
        }
        if (auHasVcl) flushAu(nowMs);
    }

    private static boolean startsPicture(byte[] data, int head, int end) {
        if (head + 1 >= end || (data[head] & 0x80) != 0) return false;
        int type = (data[head] & 0x7e) >>> 1;
        if ((type >= 32 && type <= 35) || type == 39) return true;
        return type < 32 && head + 2 < end && (data[head + 2] & 0x80) != 0;
    }

    private void handleNal(byte[] buf, int off, int len, int scLen, long nowMs) {
        int h0 = Duml.u(buf[off + scLen]);
        // Reject impossible HEVC headers (forbidden_zero_bit must be 0).
        if ((h0 & 0x80) != 0) return;
        int nalType = (h0 >>> 1) & 0x3F;
        nalsSeen++;

        boolean isVcl = nalType < 32;
        if (auHasVcl && startsPicture(buf, off + scLen, off + len)) flushAu(nowMs);
        if (nalType >= 16 && nalType <= 21) keyNals++;
        if (nalType >= 32 && nalType <= 34 && len > scLen + 2 && len <= 2048) {
            if (nalType == 32) vpsCount++;
            if (nalType == 33) spsCount++;
            if (nalType == 34) ppsCount++;
            liveSets[nalType - 32] = Arrays.copyOfRange(buf, off, off + len);
            if (liveSets[0] != null && liveSets[1] != null && liveSets[2] != null) {
                if (onLiveConfiguration != null) onLiveConfiguration.accept(Duml.concat(liveSets));
                Arrays.fill(liveSets, null);
            }
        }

        // Ignore stray trailing non-VCL bytes before the first synced AU if buffer already grew huge.
        if (au.size() + len > MAX_AU_BYTES) {
            droppedOversize++;
            au.reset();
            auHasVcl = false;
            stream.discontinuity();
            return;
        }

        // Normalize 3B/4B start codes or preserve verbatim — HevcStream handles both; preserve verbatim for speed.
        au.write(buf, off, len);
        if (isVcl) auHasVcl = true;
    }

    private void flushAu(long nowMs) {
        if (au.size() == 0) {
            auHasVcl = false;
            return;
        }
        byte[] data = au.toByteArray();
        au.reset();
        auHasVcl = false;
        accessUnits++;
        stream.acceptOwned(data, nowMs);
    }

    private static int startCodeLen(byte[] b, int i) {
        if (i + 3 < b.length && b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 0 && b[i + 3] == 1) return 4;
        return 3;
    }

    private static int findStartCode(byte[] b, int from) {
        int limit = b.length - 3;
        for (int i = Math.max(0, from); i <= limit; i++) {
            if (b[i] == 0 && b[i + 1] == 0) {
                if (b[i + 2] == 1) return i;
                if (i + 3 < b.length && b[i + 2] == 0 && b[i + 3] == 1) return i;
            }
        }
        return -1;
    }
}
