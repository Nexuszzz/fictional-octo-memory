package id.naufal.tellotouch.fpv;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;

/**
 * Low-level protocol video: every datagram starts with 2 bytes, [NAL number] [fragment number | 0x80 on the last
 * fragment], followed by an Annex B NAL fragment. NAL numbers increase by one per NAL (mod 256), so EVERY lost
 * datagram is detectable. On a loss the damaged picture is dropped, P pictures are discarded until the next IDR, and
 * {@link #consumeLoss()} tells the caller to request a keyframe from the drone (which answers within ~100 ms).
 *
 * Output: decodable pictures only, SPS/PPS prepended to each IDR. Tello sends one slice per picture, which is
 * forwarded immediately. If a multi-slice stream is detected (first_mb_in_slice != 0), slices are grouped per
 * picture and a picture is emitted when the next one starts.
 * Read with {@link #packet} and then {@link #poll} until null.
 */
public final class FpvAssembler {
    private final ByteArrayOutputStream nal = new ByteArrayOutputStream();
    private final ArrayDeque<byte[]> ready = new ArrayDeque<>();
    private int lastNumber = -1, lastFragment = -1;
    private boolean inNal, waitingKey = true, loss, multiSlice;
    private byte[] sps, pps;
    private ByteArrayOutputStream picture; private boolean pictureKey;
    private long losses, dropped, keyframes;

    public boolean waitingKey() { return waitingKey; }
    public long losses() { return losses; }
    public long dropped() { return dropped; }
    public long keyframes() { return keyframes; }
    /** True once after a detected loss: request a keyframe. */
    public boolean consumeLoss() { boolean r = loss; loss = false; return r; }
    public byte[] poll() { return ready.pollFirst(); }

    private static boolean startCode(byte[] b, int at, int length) {
        return at + 4 <= length && b[at] == 0 && b[at + 1] == 0 && (b[at + 2] == 1 || (b[at + 2] == 0 && at + 4 < length && b[at + 3] == 1));
    }
    private void lost() {
        losses++; loss = true; waitingKey = true; inNal = false; nal.reset(); picture = null;
    }
    /** @return the next complete, decodable picture, or null; call {@link #poll()} for more. */
    public byte[] packet(byte[] b, int length) {
        if (length >= 3) accept(b, length);
        return ready.pollFirst();
    }
    private void accept(byte[] b, int length) {
        int number = b[0] & 0xff, fragment = b[1] & 0x7f; boolean last = (b[1] & 0x80) != 0;
        if (lastNumber >= 0 && number == lastNumber && fragment <= lastFragment) { dropped++; return; } // duplicate
        boolean sequential = number == lastNumber && fragment == lastFragment + 1;
        boolean continuation = inNal && sequential;
        boolean skipping = !inNal && sequential; // rest of a NAL already declared lost: no new loss
        boolean nextNal = !inNal && number == ((lastNumber + 1) & 0xff) && fragment == 0;
        boolean first = lastNumber < 0;
        lastNumber = number; lastFragment = fragment;
        if (skipping) { dropped++; return; }
        if (!continuation && !nextNal && !first) lost();
        if (!continuation) {
            if (fragment != 0 || !startCode(b, 2, length)) { inNal = false; dropped++; return; } // first fragment missing
            inNal = true; nal.reset();
        }
        nal.write(b, 2, length - 2);
        if (!last) return;
        inNal = false; byte[] unit = nal.toByteArray(); nal.reset();
        complete(unit);
    }
    private void complete(byte[] unit) {
        int p = unit[2] == 1 ? 3 : 4; if (unit.length <= p) return;
        int type = unit[p] & 31;
        if (type != 1 && type != 5) {
            flush();
            if (type == 7) sps = unit; else if (type == 8) pps = unit; // AUD/SEI are not needed by the decoder
            return;
        }
        boolean firstSlice = unit.length > p + 1 && (unit[p + 1] & 0x80) != 0; // first_mb_in_slice == 0
        if (!firstSlice) {
            if (!multiSlice) { multiSlice = true; picture = null; waitingKey = true; loss = true; return; } // resync cleanly once
            if (picture == null) { dropped++; return; }
            if (type == 5) pictureKey = true;
            picture.write(unit, 0, unit.length); return;
        }
        flush();
        if (type == 5) {
            if (sps == null || pps == null) { dropped++; return; }
            picture = new ByteArrayOutputStream(sps.length + pps.length + unit.length); pictureKey = true;
            picture.write(sps, 0, sps.length); picture.write(pps, 0, pps.length);
        } else {
            if (waitingKey) { dropped++; return; }
            picture = new ByteArrayOutputStream(unit.length); pictureKey = false;
        }
        picture.write(unit, 0, unit.length);
        if (!multiSlice) flush();
    }
    private void flush() {
        if (picture == null) return;
        if (pictureKey) { waitingKey = false; keyframes++; }
        else if (waitingKey) { picture = null; dropped++; return; }
        ready.addLast(picture.toByteArray()); picture = null;
    }
}
