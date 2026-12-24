package id.naufal.tellotouch.video;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.net.Network;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;
import java.net.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/** Independent receive/input/output workers; lifecycle and cleanup never block the UI or RC. */
public final class TelloVideo implements AutoCloseable {
    private static final class RequestedRecovery extends Exception { }
    private final String host; private final int port;
    private final VideoQueue queue = new VideoQueue();
    private final FrameTiming timing = new FrameTiming();
    private final StreamRecovery streamRecovery = new StreamRecovery();
    private final AtomicReference<Decoder> activeDecoder = new AtomicReference<>();
    private final AtomicBoolean manualRecovery = new AtomicBoolean();
    private final AtomicInteger recoveries = new AtomicInteger(), decoderRestarts = new AtomicInteger(), socketRestarts = new AtomicInteger();
    private volatile boolean running, smooth = true;
    private final AtomicInteger damageEvents = new AtomicInteger(), keptPictures = new AtomicInteger();
    private volatile long lastDamage;
    private byte[] rxSps, rxPps; // receiver thread only
    private volatile long lastFrame, lastPacket, queueLatencyMs, maxQueueAgeUs;
    private volatile String status = "Menunggu stream H.264", decoder = "belum aktif", lastError = "-";
    private volatile int frames, fps, packets, decoded, inputWaits, width = 960, height = 720;
    private volatile int keyReceived, keySubmitted, submitted, generation;
    private volatile DatagramSocket socket;
    private volatile id.naufal.tellotouch.media.RawClip recorder;
    public interface EncodedListener {
        void frame(byte[] bytes, byte[] sps, byte[] pps, int width, int height, long atUs, boolean key);
        /** The stream ended (socket failure, camera closed): finish the file. */
        void discontinuity();
        /** Packet loss: frames until the next keyframe would be corrupt. Default: treat as the end. */
        default void damage() { discontinuity(); }
    }
    private volatile EncodedListener missionRecorder;
    public TelloVideo() { this("192.168.10.1", 11111); }
    /** Explicit local replay endpoint; the flight screen uses the default constructor. */
    public TelloVideo(String host, int port) { this.host = host; this.port = port; queue.smooth(smooth); }
    public void missionRecorder(EncodedListener value) { missionRecorder = value; }
    public void recorder(id.naufal.tellotouch.media.RawClip value) { recorder = value; }
    public long lastFrame() { return lastFrame; }
    public int frames() { return frames; }
    public int fps() { return fps; }
    public long queueLatencyMs() { return queueLatencyMs; }
    public int width() { return width; }
    public int height() { return height; }
    public boolean running() { return running; }
    public String status() { return status; }
    public FrameTiming.Snapshot frameTiming() { return timing.snapshot(); }
    public void resetFrameTiming() { timing.reset(); }
    public String pollStreamRefresh() { return running ? streamRecovery.poll(SystemClock.elapsedRealtime(), frames, lastPacket) : null; }
    public void recoverPreview() { if (running) manualRecovery.set(true); }
    /** Smooth (default): keep decoding through packet loss. Strict: 1.8.2 behaviour, wait for a clean IDR. */
    public void smooth(boolean value) { smooth = value; queue.smooth(value); }
    public boolean smooth() { return smooth; }
    public String diagnostics() {
        return "codec=" + decoder + " mode=" + (fpv != null ? "fpv" : smooth ? "lancar" : "bersih") + (fpv != null ? " fpvLoss=" + fpvLosses : "") + " packets=" + packets + " rendered=" + frames + " decoded=" + decoded + " fps=" + fps
                + " queue=" + queue.size() + " dropped=" + queue.dropped() + " damage=" + damageEvents + " kept=" + keptPictures
                + " queueDamage=" + queue.damaged() + " inputWaits=" + inputWaits
                + " recovery=" + recoveries + " codecRestarts=" + decoderRestarts + " socketRestarts=" + socketRestarts
                + " keys=" + keyReceived + "/" + keySubmitted + " input=" + submitted
                + " maxQueueMs=" + maxQueueAgeUs / 1000 + " lastError=" + lastError;
    }
    public synchronized void start(Network network, Surface surface) {
        if (running) return;
        running = true;
        Thread input = new Thread(() -> decode(surface), "tello-codec-input"); input.setDaemon(true); input.start();
        Thread output = new Thread(this::output, "tello-codec-output"); output.setDaemon(true); output.start();
        Thread receiver = new Thread(() -> receive(network), "tello-video-udp"); receiver.setDaemon(true); receiver.start();
    }
    /** Packet loss detected by the assembler (not a socket failure). */
    private void damage() {
        damageEvents.incrementAndGet(); lastDamage = SystemClock.elapsedRealtime();
        // Mission dataset clips skip to the next keyframe: damaged references never reach the file.
        EncodedListener observer = missionRecorder; if (observer != null) observer.damage();
        if (smooth) return; // keep the decoder and the original recording running
        queue.resetGop(); recoveries.incrementAndGet();
        id.naufal.tellotouch.media.RawClip raw = recorder;
        if (raw != null) raw.stop("Paket video terputus; video asli diselesaikan");
    }
    /** The receive socket failed and is being reopened: the stream is broken in every mode. */
    private void discontinuity() {
        queue.resetGop(); recoveries.incrementAndGet();
        id.naufal.tellotouch.media.RawClip raw = recorder;
        if (raw != null) raw.stop("Paket video terputus; video asli diselesaikan");
        EncodedListener observer = missionRecorder; if (observer != null) observer.discontinuity();
    }
    /** Receiver thread: publish one assembled access unit to the recorders and the decoder queue. */
    private void deliver(byte[] frame, boolean early) {
        AnnexB.Picture picture = AnnexB.inspect(frame);
        if (picture.sps() != null) {
            rxSps = picture.sps(); H264Size.Size size = H264Size.read(rxSps);
            if (size != null) { width = size.width(); height = size.height(); }
        }
        if (picture.pps() != null) rxPps = picture.pps();
        if (!picture.vcl() || rxSps == null || rxPps == null) return;
        if (early && !smooth) return; // strict mode discards pictures closed without a terminal datagram
        if (early) keptPictures.incrementAndGet();
        boolean key = picture.key(); if (key) keyReceived++;
        long at = SystemClock.elapsedRealtimeNanos() / 1000;
        id.naufal.tellotouch.media.RawClip raw = recorder;
        if (raw != null) raw.accept(frame, rxSps, rxPps, width, height, at, key);
        EncodedListener observer = missionRecorder;
        if (observer != null && !early) observer.frame(frame, rxSps, rxPps, width, height, at, key);
        queue.offer(frame, rxSps, rxPps, key, at);
    }
    private void receive(Network network) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE);
        rxSps = null; rxPps = null;
        while (running) {
            AnnexB assembler = new AnnexB(); DatagramSocket opened = null;
            try {
                InetAddress drone = InetAddress.getByName(host);
                opened = new DatagramSocket(null); socket = opened;
                if (network != null) network.bindSocket(opened);
                opened.setReceiveBufferSize(256 * 1024); opened.bind(new InetSocketAddress(port)); opened.setSoTimeout(40);
                byte[] bytes = new byte[65507]; DatagramPacket packet = new DatagramPacket(bytes, bytes.length);
                FpvTransportLink link = fpv;
                if (link != null) { receiveFpv(opened, drone, bytes, packet, link); continue; }
                while (running) {
                    byte[] frame = null;
                    try {
                        packet.setLength(bytes.length); opened.receive(packet);
                        if (!packet.getAddress().equals(drone)) continue;
                        packets++; lastPacket = SystemClock.elapsedRealtime(); frame = assembler.packet(bytes, packet.getLength(), lastPacket);
                    } catch (SocketTimeoutException expected) { assembler.expire(SystemClock.elapsedRealtime()); }
                    byte[] early = assembler.takeFlushed();
                    if (assembler.consumeDiscontinuity()) damage();
                    if (early != null) deliver(early, true);
                    if (frame != null) deliver(frame, false);
                }
            } catch (Exception error) {
                if (running) { socketRestarts.incrementAndGet(); lastError = "UDP " + error.getClass().getSimpleName(); status = "Memulihkan penerima video…"; discontinuity(); }
            } finally {
                if (opened != null) opened.close(); if (socket == opened) socket = null;
            }
            if (running) SystemClock.sleep(250);
        }
    }
    /** Keyframe request hook of the low-level protocol transport (kept as an interface for local tests). */
    public interface FpvTransportLink { void requestKeyframe(); }
    private volatile FpvTransportLink fpv;
    private final AtomicInteger fpvLosses = new AtomicInteger();
    /** Low-level protocol video on its own port: every loss is detected and answered with a keyframe request. */
    public TelloVideo(String host, int port, FpvTransportLink link) { this(host, port); fpv = link; }
    public int fpvLosses() { return fpvLosses.get(); }
    private void receiveFpv(DatagramSocket opened, InetAddress drone, byte[] bytes, DatagramPacket packet, FpvTransportLink link) throws Exception {
        id.naufal.tellotouch.fpv.FpvAssembler assembler = new id.naufal.tellotouch.fpv.FpvAssembler();
        long lastKey = SystemClock.elapsedRealtime(), lastAsk = 0; link.requestKeyframe();
        while (running) {
            byte[] frame = null;
            try {
                packet.setLength(bytes.length); opened.receive(packet);
                if (!packet.getAddress().equals(drone)) continue;
                packets++; lastPacket = SystemClock.elapsedRealtime(); frame = assembler.packet(bytes, packet.getLength());
            } catch (SocketTimeoutException expected) { }
            long now = SystemClock.elapsedRealtime();
            if (assembler.consumeLoss()) { fpvLosses.incrementAndGet(); damage(); link.requestKeyframe(); lastAsk = now; }
            // While waiting for a keyframe, keep asking (the request itself can be lost); otherwise refresh every 2 s.
            if ((assembler.waitingKey() && now - lastAsk >= 250) || now - lastKey >= 2000) { link.requestKeyframe(); lastAsk = now; if (now - lastKey >= 2000) lastKey = now; }
            for (; frame != null; frame = assembler.poll()) {
                if (AnnexB.inspect(frame).key()) lastKey = now;
                deliver(frame, false);
            }
        }
    }
    /** Input/output share read access; release waits for both operations to finish. */
    private final class Decoder implements AutoCloseable {
        final MediaCodec codec; final String name; final long began = SystemClock.elapsedRealtime();
        final AtomicReference<Exception> failure = new AtomicReference<>();
        final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);
        final int framesAtStart = frames;
        volatile boolean closed, pictures; volatile long lastReleased = began;
        /** Keyframes queued since the last displayed picture; reset by drain(). */
        volatile int keysSinceOutput;
        Decoder(MediaCodec codec) { this.codec = codec; name = codec.getName(); }
        boolean input(byte[] bytes, boolean key, long pts) {
            lock.readLock().lock();
            try {
                if (closed) return false;
                int index = codec.dequeueInputBuffer(5000); if (index < 0) { inputWaits++; return false; }
                ByteBuffer buffer = codec.getInputBuffer(index);
                if (buffer == null || buffer.capacity() < bytes.length) throw new IllegalStateException("AVC input capacity");
                buffer.clear(); buffer.put(bytes);
                codec.queueInputBuffer(index, 0, bytes.length, pts, key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                if (key) keysSinceOutput++;
                if (!pictures) lastReleased = SystemClock.elapsedRealtime();
                pictures = true; return true;
            } finally { lock.readLock().unlock(); }
        }
        void drain() {
            lock.readLock().lock();
            try {
                if (closed || failure.get() != null) return;
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo(); int newest = -1;
                for (int n = 0; n < 16; n++) {
                    int index = codec.dequeueOutputBuffer(info, n == 0 ? 10000 : 0);
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat f = codec.getOutputFormat(); width = f.getInteger(MediaFormat.KEY_WIDTH); height = f.getInteger(MediaFormat.KEY_HEIGHT);
                        if (f.containsKey("crop-right") && f.containsKey("crop-left")) width = f.getInteger("crop-right") - f.getInteger("crop-left") + 1;
                        if (f.containsKey("crop-bottom") && f.containsKey("crop-top")) height = f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1;
                        continue;
                    }
                    if (index < 0) break;
                    decoded++; if (newest >= 0) codec.releaseOutputBuffer(newest, false); newest = index;
                }
                if (newest >= 0) { codec.releaseOutputBuffer(newest, System.nanoTime()); lastReleased = SystemClock.elapsedRealtime(); keysSinceOutput = 0; }
            } finally { lock.readLock().unlock(); }
        }
        @Override public void close() {
            lock.writeLock().lock();
            try { if (closed) return; closed = true; try { codec.stop(); } catch (RuntimeException ignored) { } try { codec.release(); } catch (RuntimeException ignored) { } }
            finally { lock.writeLock().unlock(); }
        }
    }
    private void output() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        while (running) {
            Decoder owner = activeDecoder.get();
            if (owner == null || owner.failure.get() != null) { SystemClock.sleep(5); continue; }
            try { owner.drain(); } catch (Exception error) { owner.failure.compareAndSet(null, error); }
        }
    }
    private void decode(Surface surface) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        HandlerThread events = new HandlerThread("tello-frame-presented"); events.start();
        Decoder owner = null; byte[] sps = null, pps = null; boolean needKey = true, compatibility = false; int failures = 0;
        long epoch = queue.epoch(), lastPts = 0; VideoQueue.Unit pending = null;
        long[] fpsAt = {SystemClock.elapsedRealtime(), 0}; Set<String> excluded = new HashSet<>(); Map<String,Integer> codecFailures = new HashMap<>();
        try {
            while (running) {
                try {
                    if (!surface.isValid()) { status = "Menunggu permukaan kamera…"; SystemClock.sleep(50); continue; }
                    if (manualRecovery.getAndSet(false)) throw new RequestedRecovery();
                    if (owner != null) {
                        Exception fault = owner.failure.get(); if (fault != null) throw fault;
                        long nowMs = SystemClock.elapsedRealtime();
                        if (owner.pictures && DecoderWatch.stalled(smooth, nowMs - owner.lastReleased, nowMs - lastPacket, owner.keysSinceOutput))
                            throw new IllegalStateException("Decoder output stalled");
                    }
                    long currentEpoch = queue.epoch();
                    if (epoch != currentEpoch) {
                        epoch = currentEpoch; pending = null; needKey = true;
                        // Smooth catch-up jumps to a queued IDR: the running decoder can take it directly.
                        if (owner != null && owner.pictures && !smooth) {
                            // A discontinuity invalidates reference pictures. A fresh codec
                            // also reinstates CSD on drivers that stall after a synchronous flush.
                            activeDecoder.set(null); generation++; owner.close(); owner = null;
                            decoderRestarts.incrementAndGet();
                        }
                    }
                    if (pending == null) pending = queue.poll(owner == null ? 20 : 3);
                    if (pending == null) continue;
                    if (pending.epoch() != queue.epoch()) { pending = null; continue; }
                    if (owner == null || !Arrays.equals(sps, pending.sps()) || !Arrays.equals(pps, pending.pps())) {
                        activeDecoder.set(null); generation++; if (owner != null) owner.close();
                        sps = pending.sps(); pps = pending.pps(); needKey = true;
                        H264Size.Size size = H264Size.read(sps); final int token = generation;
                        AvcDecoder.Started started = AvcDecoder.start(size == null ? width : size.width(), size == null ? height : size.height(), sps, pps, surface,
                                (c, pts, nano) -> {
                                    if (!running || token != generation) return;
                                    timing.frame(nano > 0 ? nano : System.nanoTime()); frames++; lastFrame = SystemClock.elapsedRealtime(); status = "FPV aktif";
                                    fpsAt[1]++; if (lastFrame - fpsAt[0] >= 1000) { fps = Math.round(fpsAt[1] * 1000f / (lastFrame - fpsAt[0])); fpsAt[0] = lastFrame; fpsAt[1] = 0; }
                                }, new Handler(events.getLooper()), excluded, compatibility);
                        owner = new Decoder(started.codec()); decoder = started.description(); activeDecoder.set(owner);
                        status = "Decoder siap; menunggu keyframe";
                    }
                    if (pending.epoch() != queue.epoch()) { pending = null; continue; }
                    if (needKey && !pending.key()) { pending = null; continue; }
                    long age = SystemClock.elapsedRealtimeNanos() / 1000 - pending.atUs(); queueLatencyMs = age / 1000; maxQueueAgeUs = Math.max(maxQueueAgeUs, age);
                    if (age > VideoQueue.MAX_AGE_US) {
                        long nowUs = SystemClock.elapsedRealtimeNanos() / 1000; pending = null;
                        if (!smooth) { queue.recoverAtKey(nowUs); recoveries.incrementAndGet(); continue; }
                        // Catch up to live: prefer a queued IDR, otherwise skip only this stale unit.
                        if (!queue.skipToRecentKey(nowUs)) { damageEvents.incrementAndGet(); lastDamage = SystemClock.elapsedRealtime(); }
                        continue;
                    }
                    long pts = Math.max(lastPts + 1, System.nanoTime() / 1000);
                    if (!owner.input(pending.data(), pending.key(), pts)) continue;
                    lastPts = pts; submitted++; if (pending.key()) keySubmitted++; needKey = false; pending = null;
                    if (frames > owner.framesAtStart && SystemClock.elapsedRealtime() - lastFrame < 250) {
                        failures = 0;
                        if (SystemClock.elapsedRealtime() - owner.began > 5000) codecFailures.remove(owner.name);
                    }
                } catch (Exception error) {
                    if (!running) break;
                    lastError = error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage());
                    android.util.Log.w("TelloVideo", "Rebuild preview " + diagnostics(), error);
                    boolean requested = error instanceof RequestedRecovery;
                    // A fault right after damaged input is blamed on the stream, not the codec:
                    // never fall back to a slower software/compatibility decoder because of Wi-Fi loss.
                    boolean streamFault = smooth && SystemClock.elapsedRealtime() - lastDamage < 2000;
                    if (!requested && !streamFault) failures++;
                    decoderRestarts.incrementAndGet(); recoveries.incrementAndGet();
                    if (!requested && !streamFault && owner != null) {
                        int count = codecFailures.getOrDefault(owner.name, 0) + 1; codecFailures.put(owner.name, count);
                        if (count >= 2) { excluded.add(owner.name); compatibility = true; }
                    }
                    activeDecoder.set(null); generation++; if (owner != null) owner.close(); owner = null;
                    queue.recoverAtKey(SystemClock.elapsedRealtimeNanos() / 1000); pending = null; epoch = queue.epoch(); needKey = true;
                    status = "Memulihkan dekoder kamera…";
                    if (failures >= 3) { compatibility = true; excluded.clear(); SystemClock.sleep(750); } else SystemClock.sleep(80);
                }
            }
        } finally {
            activeDecoder.set(null); generation++; if (owner != null) owner.close(); events.quitSafely();
        }
    }
    @Override public synchronized void close() {
        running = false; queue.close(); DatagramSocket s = socket; if (s != null) s.close();
        EncodedListener observer = missionRecorder; missionRecorder = null; if (observer != null) observer.discontinuity();
        id.naufal.tellotouch.media.RawClip raw = recorder; recorder = null; if (raw != null) raw.stop("Kamera ditutup");
    }
}
