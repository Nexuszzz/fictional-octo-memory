package id.naufal.tellotouch.media;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.SystemClock;
import id.naufal.tellotouch.video.AnnexB;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Remuxes the original H.264 stream without inference or re-encoding. Never blocks the UDP worker. */
public final class RawClip {
    public interface Listener { void done(GalleryFile.Saved saved, String error); }
    private record Frame(byte[] bytes, byte[] sps, byte[] pps, int w, int h, long atUs, boolean key) { }
    private final ArrayBlockingQueue<Frame> queue = new ArrayBlockingQueue<>(32);
    private final AtomicInteger pendingBytes = new AtomicInteger();
    private volatile boolean accepting = true;
    private volatile String reason;
    public RawClip(Context c, String group, Listener listener) {
        Context context = c.getApplicationContext();
        new Thread(() -> record(context, group, listener), "tello-record-original").start();
    }
    public void accept(byte[] frame, byte[] sps, byte[] pps, int w, int h, long atUs, boolean key) {
        if (!accepting || sps == null || pps == null) return;
        int bytes = pendingBytes.addAndGet(frame.length);
        if (bytes > 8 * 1024 * 1024 || !queue.offer(new Frame(frame, sps, pps, w, h, atUs, key))) {
            pendingBytes.addAndGet(-frame.length); stop("Penyimpanan lambat; video asli dihentikan");
        }
    }
    public void stop(String why) { if (why != null && reason == null) reason = why; accepting = false; }
    public boolean accepting() { return accepting; }
    public static byte[] sample(byte[] frame) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(frame.length);
        // MPEG4Writer expects a FOUR-byte Annex B prefix per NAL. Camera AUs may mix 3 and 4.
        // Normalize delimiters without changing any encoded NAL payload; config belongs to the track.
        for (byte[] nal : AnnexB.nals(frame)) {
            int type = AnnexB.type(nal); if (type < 0 || type == 7 || type == 8) continue;
            int prefix = nal[2] == 1 ? 3 : 4;
            out.write(0); out.write(0); out.write(0); out.write(1); out.write(nal, prefix, nal.length - prefix);
        }
        return out.toByteArray();
    }
    private void record(Context context, String group, Listener listener) {
        Mp4File file = null; GalleryFile.Saved saved = null; String error = null;
        long first = -1, deadline = SystemClock.elapsedRealtime() + 8000; byte[] firstSps = null, firstPps = null;
        try {
            while (accepting || !queue.isEmpty()) {
                Frame frame = queue.poll(100, TimeUnit.MILLISECONDS);
                if (frame == null) { if (first < 0 && SystemClock.elapsedRealtime() > deadline) stop("Tidak mendapat keyframe kamera"); continue; }
                pendingBytes.addAndGet(-frame.bytes.length);
                if (first < 0) {
                    if (!frame.key) continue;
                    file = new Mp4File(context, group, false);
                    MediaFormat format = MediaFormat.createVideoFormat("video/avc", frame.w, frame.h);
                    format.setByteBuffer("csd-0", ByteBuffer.wrap(frame.sps)); format.setByteBuffer("csd-1", ByteBuffer.wrap(frame.pps));
                    file.start(format); first = frame.atUs; firstSps = frame.sps; firstPps = frame.pps;
                } else if (!Arrays.equals(firstSps, frame.sps) || !Arrays.equals(firstPps, frame.pps)) {
                    stop("Format kamera berubah; video asli diselesaikan"); queue.clear(); break;
                }
                byte[] sample = sample(frame.bytes); MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                info.set(0, sample.length, Math.max(0, frame.atUs - first), frame.key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                file.write(ByteBuffer.wrap(sample), info);
            }
            if (file != null) saved = file.finish(); else error = "Video asli belum memiliki keyframe";
        } catch (Exception e) { error = "Video asli gagal: " + e.getClass().getSimpleName(); android.util.Log.e("TelloMedia", error, e); }
        finally { accepting = false; queue.clear(); if (file != null) file.close(); }
        listener.done(saved, error != null ? error : reason);
    }
}
