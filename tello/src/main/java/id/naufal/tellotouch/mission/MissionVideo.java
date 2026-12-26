package id.naufal.tellotouch.mission;

import android.media.*;
import android.net.Network;
import android.os.SystemClock;
import android.view.Surface;
import id.naufal.tellotouch.video.TelloVideo;
import id.naufal.tellotouch.media.RawClip;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.*;

/** Reuses TelloTouch's tested UDP/codec pipeline. Recording is bounded and never
 * blocks the video/flight loop; dataset clips are kept in app-private sessions. */
public final class MissionVideo implements AutoCloseable {
    public interface Listener { void event(String message); void frame(); }
    private final Network network;
    private final Listener listener;
    private final String host;
    private final int port;
    private TelloVideo video;
    private Surface surface;
    private Clip clip;
    public volatile boolean recording;
    private volatile boolean wanted, finishing;
    private boolean started;
    public MissionVideo(Network network, Listener listener) throws IOException {
        if (network == null) throw new IOException("Jaringan Wi-Fi Tello tidak tersedia");
        this.network = network; this.listener = listener; this.host = "192.168.10.1"; this.port = 11111;
    }
    /** Local replay injection; never used by the flight UI. */
    public MissionVideo(Listener listener, int loopbackPort) {
        this.network = null; this.listener = listener; this.host = "127.0.0.1"; this.port = loopbackPort;
    }
    public synchronized void start() { started = true; attach(); }
    public synchronized void surface(Surface value) {
        if (surface == value) return;
        if (video != null) { video.close(); video = null; stopRecord(); }
        surface = value; attach();
    }
    private void attach() {
        if (!started || video != null || surface == null || !surface.isValid()) return;
        video = new TelloVideo(host, port); video.start(network, surface); listener.event("Menunggu stream kamera Tello…");
    }
    public synchronized int width() { return video == null ? 960 : video.width(); }
    public synchronized int height() { return video == null ? 720 : video.height(); }
    public synchronized int fps() { return video == null ? 0 : video.fps(); }
    public synchronized String status() { return video == null ? "Buka tab Terbang untuk kamera" : video.status(); }
    public synchronized String diagnostics() { return video == null ? "video not attached" : video.diagnostics(); }
    public synchronized long lastFrameAt() {
        if (video == null || video.lastFrame() == 0) return 0;
        return TelloClient.now() - Math.max(0, SystemClock.elapsedRealtime() - video.lastFrame());
    }
    /** For live sharing: a number that changes with every picture, and the age of the newest one. */
    public synchronized int frames() { return video == null ? 0 : video.frames(); }
    public synchronized long age() { return video == null || video.lastFrame() == 0 ? Long.MAX_VALUE : SystemClock.elapsedRealtime() - video.lastFrame(); }
    public boolean recordingRequested() { return wanted || finishing; }
    public synchronized void record(File path) {
        if (video == null || wanted || finishing) { listener.event("Rekaman belum siap; tunggu kamera/penyimpanan"); return; }
        wanted = true; clip = new Clip(path); video.missionRecorder(clip); clip.start();
    }
    public synchronized void stopRecord() {
        wanted = false;
        if (video != null) video.missionRecorder(null);
        if (clip != null) { finishing = true; clip.accepting = false; }
    }
    private final class Clip implements TelloVideo.EncodedListener {
        private final File file;
        private final ArrayBlockingQueue<Unit> queue = new ArrayBlockingQueue<>(24);
        private volatile boolean accepting = true;
        private final java.util.concurrent.atomic.AtomicInteger bytes = new java.util.concurrent.atomic.AtomicInteger();
        private record Unit(byte[] data, byte[] sps, byte[] pps, int w, int h, long at, boolean key) { }
        Clip(File file) { this.file = file; }
        void start() { new Thread(this::run, "mission-mp4").start(); }
        /** Set by packet loss: drop frames until a keyframe, so the MP4 never contains corrupt references. */
        private volatile boolean waitKey;
        private final java.util.concurrent.atomic.AtomicInteger skipped = new java.util.concurrent.atomic.AtomicInteger();
        @Override public void damage() { waitKey = true; }
        @Override public void frame(byte[] data, byte[] sps, byte[] pps, int w, int h, long at, boolean key) {
            if (!accepting) return;
            if (waitKey) { if (!key) { skipped.incrementAndGet(); return; } waitKey = false; }
            int total = bytes.addAndGet(data.length);
            if (total > 6 * 1024 * 1024 || !queue.offer(new Unit(data, sps, pps, w, h, at, key))) { bytes.addAndGet(-data.length); accepting = false; }
        }
        @Override public void discontinuity() { accepting = false; }
        private void run() {
            MediaMuxer muxer = null; boolean started = false, wrote = false; int track = -1; long first = -1, last = -1;
            byte[] firstSps = null, firstPps = null;
            String error = null; long deadline = SystemClock.elapsedRealtime() + 8000;
            try {
                while (accepting || !queue.isEmpty()) {
                    Unit unit = queue.poll(100, TimeUnit.MILLISECONDS);
                    if (unit == null) { if (first < 0 && SystemClock.elapsedRealtime() > deadline) accepting = false; continue; }
                    bytes.addAndGet(-unit.data.length);
                    if (first < 0) {
                        if (!unit.key) continue;
                        muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                        MediaFormat format = MediaFormat.createVideoFormat("video/avc", unit.w, unit.h);
                        format.setByteBuffer("csd-0", ByteBuffer.wrap(unit.sps)); format.setByteBuffer("csd-1", ByteBuffer.wrap(unit.pps));
                        track = muxer.addTrack(format); muxer.start(); started = true;
                        first = unit.at; firstSps = unit.sps; firstPps = unit.pps; recording = true;
                    } else if (!Arrays.equals(firstSps, unit.sps) || !Arrays.equals(firstPps, unit.pps)) { accepting = false; break; }
                    byte[] sample = RawClip.sample(unit.data);
                    MediaCodec.BufferInfo info = new MediaCodec.BufferInfo(); long pts = Math.max(last + 1, unit.at - first); last = pts;
                    info.set(0, sample.length, pts, unit.key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                    muxer.writeSampleData(track, ByteBuffer.wrap(sample), info); wrote = true;
                    if (file.length() > 300L * 1024 * 1024) accepting = false;
                }
                if (muxer != null && started && wrote) {
                    MediaCodec.BufferInfo end = new MediaCodec.BufferInfo(); end.set(0, 0, last + 100000, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    muxer.writeSampleData(track, ByteBuffer.allocate(0), end); muxer.stop(); started = false;
                }
            } catch (Exception failure) { error = failure.getClass().getSimpleName(); wrote = false; }
            finally {
                if (muxer != null) { try { muxer.release(); } catch (RuntimeException ignored) { } }
                if (!wrote) file.delete();
                queue.clear();
                synchronized (MissionVideo.this) {
                    if (clip == this) { clip = null; recording = false; wanted = false; finishing = false; }
                }
                int gaps = skipped.get();
                listener.event(error != null ? "Rekaman gagal: " + error : wrote ? "Video MP4 sesi tersimpan" + (gaps > 0 ? " · " + gaps + " frame rusak dilewati" : "") : "Tidak ada keyframe valid untuk rekaman");
            }
        }
    }
    @Override public synchronized void close() { stopRecord(); if (video != null) video.close(); video = null; started = false; }
}
