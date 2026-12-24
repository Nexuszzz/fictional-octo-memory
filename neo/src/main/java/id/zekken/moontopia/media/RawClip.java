package id.zekken.moontopia.media;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.SystemClock;
import id.zekken.moontopia.core.HevcStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Remuxes the original HEVC stream without inference or re-encoding. Never blocks the UDP worker. */
public final class RawClip {
    public interface Listener { void done(GalleryFile.Saved saved, String error); }
    private final ArrayBlockingQueue<HevcStream.Frame> queue = new ArrayBlockingQueue<>(32);
    private final AtomicInteger pendingBytes = new AtomicInteger();
    private volatile boolean accepting = true;
    private volatile String reason;
    public RawClip(Context c, String group, Listener listener) {
        Context context = c.getApplicationContext();
        new Thread(() -> record(context, group, listener), "moontopia-record-original").start();
    }
    public void accept(HevcStream.Frame frame) {
        if (!accepting) return;
        if (pendingBytes.addAndGet(frame.data.length) > 8 * 1024 * 1024 || !queue.offer(frame)) {
            pendingBytes.addAndGet(-frame.data.length);
            stop("Penyimpanan lambat, video asli dihentikan");
        }
    }
    public void stop(String why) { if (why != null && reason == null) reason = why; accepting = false; }
    public boolean accepting() { return accepting; }
    public static byte[] sample(byte[] frame) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(frame.length);
        // MPEG4Writer expects a FOUR-byte Annex B prefix per NAL. Camera AUs may mix 3 and 4.
        // Normalize delimiters without changing any encoded NAL payload; config belongs to the track.
        for (byte[] nal : HevcStream.nals(frame)) {
            int type = HevcStream.nalType(nal); if (type < 0 || (type >= 32 && type <= 35)) continue;
            int prefix = nal[2] == 1 ? 3 : 4;
            out.write(0); out.write(0); out.write(0); out.write(1); out.write(nal, prefix, nal.length - prefix);
        }
        return out.toByteArray();
    }
    private void record(Context context, String group, Listener listener) {
        Mp4File file = null; GalleryFile.Saved saved = null; String error = null;
        long first = -1, deadline = SystemClock.elapsedRealtime() + 8000; byte[] config = null;
        try {
            while (accepting || !queue.isEmpty()) {
                if (first < 0 && SystemClock.elapsedRealtime() > deadline) { stop("Tidak mendapat keyframe kamera"); break; }
                HevcStream.Frame frame = queue.poll(100, TimeUnit.MILLISECONDS);
                if (frame == null) { if (first < 0 && SystemClock.elapsedRealtime() > deadline) stop("Tidak mendapat keyframe kamera"); continue; }
                pendingBytes.addAndGet(-frame.data.length);
                if (first < 0) {
                    if (!frame.keyframe) continue;
                    file = new Mp4File(context, group, false);
                    int[] size = HevcStream.dimensions(frame.configuration);
                    if (size == null) throw new IllegalArgumentException("Ukuran HEVC tidak valid");
                    MediaFormat format = MediaFormat.createVideoFormat("video/hevc", size[0], size[1]);
                    config = frame.configuration;
                    ByteArrayOutputStream csd = new ByteArrayOutputStream();
                    for (byte[] nal : HevcStream.nals(config)) {
                        int offset = nal[2] == 1 ? 3 : 4;
                        csd.write(new byte[]{0,0,0,1});
                        csd.write(nal,offset,nal.length-offset);
                    }
                    format.setByteBuffer("csd-0", ByteBuffer.wrap(csd.toByteArray()));
                    file.start(format); first = frame.timeUs;
                } else if (!Arrays.equals(config, frame.configuration)) {
                    stop("Format kamera berubah; video asli diselesaikan"); queue.clear(); break;
                }
                byte[] sample = sample(frame.data); MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                info.set(0, sample.length, Math.max(0, frame.timeUs - first), frame.keyframe ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                file.write(ByteBuffer.wrap(sample), info);
            }
            if (file != null) saved = file.finish(); else error = "Video asli belum memiliki keyframe";
        } catch (Exception e) { error = "Video asli gagal: " + e.getClass().getSimpleName(); android.util.Log.e("MoontopiaMedia", error, e); }
        finally { accepting = false; queue.clear(); if (file != null) file.close(); }
        listener.done(saved, error != null ? error : reason);
    }
}
