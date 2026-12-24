package id.zekken.moontopia;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.view.Surface;
import id.zekken.moontopia.core.HevcStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Native Android HEVC decoder hardened for Moontopia 1.0.4:
 * - Service-persistent decoder: keeps decoding P-frames in background with releaseOutputBuffer(idx, false)
 *   so HEVC DPB reference frames stay 100% live across app switches without stalling the Surface BufferQueue.
 * - Seamless Surface handoff via MediaCodec.setOutputSurface() (API 23+) when MainActivity recreates,
 *   returning instant 1080p live video (~33 ms) without waiting for a new IDR!
 * - Bounded 24-frame queue; evicts oldest non-keyframe on transient stall without locking into black screen.
 */
public final class HevcDecoder {
    public interface Listener {
        void state(String text);
        void format(int width, int height);
        void rendered();
        default void needKeyframe() {}
        default void log(String message) {}
        default void error(String message, boolean wasBootstrap) {}
    }

    private volatile Listener listener;
    private record Job(int epoch, HevcStream.Frame frame, boolean o4, boolean softwareBootstrap) {}
    private final ArrayBlockingQueue<Job> queue = new ArrayBlockingQueue<>(24);
    private volatile long fullDrops;
    private volatile int queuePeak;
    private int codecEpoch = -1;
    private final Thread thread;
    private volatile Surface surface;
    private volatile boolean renderEnabled = true;
    private volatile boolean running = true;
    private volatile int generation;
    private volatile boolean needKey = true;
    private long lastKeyRequest;
    private MediaCodec codec;
    private Surface configuredSurface;
    private byte[] configuration;
    private boolean codecBootstrapped;
    private boolean usingSoftwareBootstrap;
    private int bootstrapInputs;
    public volatile long rendered, lastFrame, offered, decodedInputs, decoderErrors, droppedNoSurface, bgDecoded, surfaceSwaps;
    public volatile long renderedCurrent, offeredCurrent, inputsCurrent;
    public int generation() { return generation; }
    public int queuedFrames() { return queue.size(); }
    public boolean needsKeyframe() { return needKey; }
    public boolean hasActiveCodec() { return codec != null && !needKey; }
    public volatile int width, height;
    public volatile String lastState = "Menunggu kamera Neo", lastError = "", codecName = "";

    public HevcDecoder(Listener listener) {
        this.listener = listener;
        thread = new Thread(this::loop, "moontopia-hevc");
        thread.setDaemon(true);
        thread.start();
    }

    public void setListener(Listener value) {
        this.listener = value;
    }

    public void setRenderEnabled(boolean enabled) {
        this.renderEnabled = enabled;
    }

    public boolean renderEnabled() {
        return renderEnabled;
    }

    /** Full reset + bind a fresh Surface (used on cold start or explicit teardown). */
    public void surface(Surface value) {
        surface = value;
        reset();
    }

    /**
     * Attaches or seamlessly swaps the output Surface WITHOUT destroying the active MediaCodec or DPB references.
     * On API 23+, the decode thread calls codec.setOutputSurface(newSurface) so P-frames render immediately.
     */
    public synchronized void attachSurfacePreservingCodec(Surface value) {
        if (value == null) {
            renderEnabled = false;
            return;
        }
        surface = value;
        if (codec == null) {
            // Codec hasn't started yet; just keep waiting for initial IDR without wiping generation unnecessarily.
            lastState = "Menunggu VPS/SPS/PPS dan keyframe sesi ini";
        }
    }

    public synchronized void reset() {
        generation++;
        queue.clear();
        needKey = true;
        lastFrame = 0;
        renderedCurrent = offeredCurrent = inputsCurrent = 0;
        lastState = "Menunggu VPS/SPS/PPS dan keyframe sesi ini";
    }

    /** Menyerahkan frame HEVC Wi-Fi; frame bootstrap GDR otomatis memakai decoder software c2.android. */
    public void offer(HevcStream.Frame frame) {
        enqueue(frame, false, frame.bootstrap);
    }

    public void offerO4(HevcStream.Frame frame, boolean preferSoftware) {
        enqueue(frame, true, frame.bootstrap && preferSoftware);
    }

    private synchronized void enqueue(HevcStream.Frame frame, boolean o4, boolean softwareBootstrap) {
        offered++;
        offeredCurrent++;
        if (!running || surface == null) { droppedNoSurface++; return; }
        boolean canStart = frame.keyframe || frame.bootstrap;
        if (needKey) {
            if (!canStart) { requestKey(); return; }
            needKey = false;
        }
        // A fresh random-access picture supersedes queued O4 pre-roll.
        if (o4 && frame.keyframe) queue.clear();
        Job job = new Job(generation, frame, o4, softwareBootstrap);
        if (!queue.offer(job)) {
            fullDrops++;
            // Drop oldest frame to keep latency low without wiping continuity into a black screen.
            Job evicted = queue.poll();
            if (evicted != null && evicted.frame().keyframe) {
                // Keep the evicted keyframe if incoming is non-key; otherwise replace.
                if (!frame.keyframe) {
                    queue.offer(evicted);
                    return;
                }
            }
            if (!queue.offer(job)) {
                queue.clear();
                if (canStart) { needKey = false; queue.offer(job); }
                else { needKey = true; requestKey(); }
            }
        }
        queuePeak = Math.max(queuePeak, queue.size());
    }

    private synchronized void lost(int version) {
        if (version != generation) return;
        Job next = queue.peek();
        if (next != null && next.o4() && next.frame().keyframe) return;
        queue.clear();
        needKey = true;
        requestKey();
    }

    private synchronized void requestKey() {
        long now = System.nanoTime() / 1_000_000L;
        if (now - lastKeyRequest >= 3000) {
            lastKeyRequest = now;
            Listener l = listener;
            if (l != null) l.needKeyframe();
        }
    }

    private void setState(String text) {
        lastState = text;
        Listener l = listener;
        if (l != null) l.state(text);
    }

    private void emitLog(String text) {
        Listener l = listener;
        if (l != null) l.log(text);
    }

    private void emitFormat(int w, int h) {
        Listener l = listener;
        if (l != null) l.format(w, h);
    }

    private void emitRendered() {
        Listener l = listener;
        if (l != null) l.rendered();
    }

    public void close() { running = false; thread.interrupt(); }

    private void release() {
        if (codec != null) {
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
        }
        codec = null;
        configuration = null;
        configuredSurface = null;
        codecEpoch = -1;
        codecBootstrapped = false;
        usingSoftwareBootstrap = false;
        bootstrapInputs = 0;
    }

    private MediaFormat buildFormat(int w, int h, byte[] csd, int sampleLen, boolean lowLatency) {
        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, w, h);
        format.setByteBuffer("csd-0", ByteBuffer.wrap(csd));
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Math.max(1024 * 1024, sampleLen * 2));
        if (lowLatency && android.os.Build.VERSION.SDK_INT >= 30) {
            format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
        }
        return format;
    }

    /**
     * Membuat dekoder HEVC perangkat lunak (c2.android.hevc.decoder) untuk mode Auto-GDR (<1 detik)
     * saat aliran O4 RC-N3 belum mengirimkan keyframe IDR penuh.
     */
    private MediaCodec softwareHevc() throws Exception {
        try {
            return MediaCodec.createByCodecName("c2.android.hevc.decoder");
        } catch (Exception unavailable) {
            emitLog("c2.android.hevc.decoder tidak tersedia, mencoba OMX.google.hevc.decoder");
            return MediaCodec.createByCodecName("OMX.google.hevc.decoder");
        }
    }

    /**
     * Mengonfigurasi MediaCodec HEVC (software GDR atau hardware c2.mtk/Qualcomm) ke target Surface layar.
     */
    private void configureCodec(int w, int h, byte[] csd, int sampleLen, Surface target, boolean software) throws Exception {
        boolean wantLowLatency = !software && android.os.Build.VERSION.SDK_INT >= 30;
        MediaCodec created = software ? softwareHevc() : MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC);
        try {
            try {
                created.configure(buildFormat(w, h, csd, sampleLen, wantLowLatency), target, null, 0);
            } catch (Exception first) {
                if (!wantLowLatency) throw first;
                emitLog("Codec tolak KEY_LOW_LATENCY (" + first.getClass().getSimpleName() + "); retry tanpa low-latency");
                try { created.release(); } catch (Exception ignored) {}
                created = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC);
                created.configure(buildFormat(w, h, csd, sampleLen, false), target, null, 0);
            }
            created.start();
        } catch (Exception failed) {
            try { created.release(); } catch (Exception ignored) {}
            throw failed;
        }
        codec = created;
        usingSoftwareBootstrap = software;
        try { codecName = created.getName(); } catch (Exception ignored) { codecName = "-"; }
        configuredSurface = target;
        configuration = csd;
        width = w;
        height = h;
        emitLog("MediaCodec HEVC siap (" + codecName + ") " + w + "x" + h);
    }

    /**
     * Loop thread dekoder video H.265: memindahkan Surface secara mulus via setOutputSurface(),
     * melakukan auto-upgrade dari software GDR ke dekoder hardware saat IDR asli tiba, dan merender ke layar.
     */
    private void loop() {
        int version = generation;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        try {
            while (running) {
                Job job;
                try { job = queue.poll(16, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { continue; }
                Surface target;
                synchronized (this) {
                    version = generation;
                    target = surface;
                    if (job != null && job.epoch() != version) continue;
                }
                if (target == null || !target.isValid()) { release(); continue; }
                if (codec != null && codecEpoch != version) {
                    release();
                } else if (codec != null && target != configuredSurface) {
                    // Seamless output Surface handoff (API 23+): keeps H.265 DPB references alive!
                    try {
                        codec.setOutputSurface(target);
                        configuredSurface = target;
                        surfaceSwaps++;
                        emitLog("MediaCodec pindah Surface mulus tanpa reset IDR (#" + surfaceSwaps + ")");
                    } catch (Exception swapFailed) {
                        emitLog("setOutputSurface gagal (" + swapFailed.getClass().getSimpleName() + "); konfigurasi ulang");
                        release();
                        lost(version);
                        continue;
                    }
                }
                HevcStream.Frame frame = job == null ? null : job.frame();
                try {
                    if (frame != null) {
                        if (codec != null && ((usingSoftwareBootstrap && frame.keyframe)
                                || !Arrays.equals(configuration, frame.configuration))) release();
                        if (codec == null) {
                            if ((!frame.keyframe && !frame.bootstrap) || frame.configuration == null) continue;
                            int[] size = HevcStream.dimensions(frame.configuration);
                            if (size == null) {
                                size = new int[]{1920, 1080};
                                emitLog("Dimensi SPS tidak terbaca; fallback 1920x1080");
                            }
                            configureCodec(size[0], size[1], frame.configuration, frame.data.length, target, job.softwareBootstrap());
                            codecEpoch = version;
                            codecBootstrapped = frame.bootstrap;
                            if (generation != version) continue;
                            setState(frame.bootstrap ? "HEVC kontinu aktif · menunggu gambar" : "HEVC aktif · menunggu gambar pertama");
                        }
                        if (frame.keyframe) codecBootstrapped = false;
                        if (generation != version || (needKey && !frame.keyframe && !frame.bootstrap)) continue;
                        int input = codec.dequeueInputBuffer(5000);
                        if (input < 0) {
                            int out = codec.dequeueOutputBuffer(info, 0);
                            if (out >= 0) present(out, version, target);
                            input = codec.dequeueInputBuffer(frame.keyframe ? 45000 : 12000);
                        }
                        if (job.o4() && input < 0) {
                            // Cold software decoders may hold all input buffers across several
                            // USB frames. Drain output while waiting, bounded to the current epoch.
                            long deadline = System.nanoTime() + 750_000_000L;
                            while (input < 0 && running && generation == version && System.nanoTime() < deadline) {
                                Job next = queue.peek();
                                if (next != null && next.frame().keyframe) break;
                                int output = codec.dequeueOutputBuffer(info, 5000);
                                if (output >= 0) present(output, version, target);
                                input = codec.dequeueInputBuffer(10000);
                            }
                            if (generation != version || !running) continue;
                            Job pending = queue.peek();
                            if (input < 0 && pending != null && pending.frame().keyframe) continue;
                        }
                        if (input >= 0) {
                            ByteBuffer buffer = codec.getInputBuffer(input);
                            if (buffer != null) {
                                buffer.clear();
                                if (buffer.remaining() >= frame.data.length) {
                                    buffer.put(frame.data);
                                    codec.queueInputBuffer(input, 0, frame.data.length, frame.timeUs,
                                            frame.keyframe ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                                    decodedInputs++;
                                    if (codecBootstrapped && ++bootstrapInputs >= 150) {
                                        throw new IllegalStateException("O4 GDR: 150 input tanpa output awal");
                                    }
                                    synchronized (this) { if (version == generation && surface == target) inputsCurrent++; }
                                } else {
                                    emitLog("Buffer input terlalu kecil (" + buffer.remaining() + " < " + frame.data.length + ")");
                                    codec.queueInputBuffer(input, 0, 0, frame.timeUs, 0);
                                    lost(version);
                                }
                            } else {
                                codec.queueInputBuffer(input, 0, 0, frame.timeUs, 0);
                                lost(version);
                            }
                        } else {
                            if (codecBootstrapped) throw new IllegalStateException("O4 GDR: antrean input penuh");
                            emitLog("Antrean input MediaCodec penuh (key=" + frame.keyframe + ")");
                            lost(version);
                        }
                    }
                    if (codec != null) for (int i = 0; i < 16; i++) {
                        int output = codec.dequeueOutputBuffer(info, (i == 0 && frame != null && queue.size() <= 2) ? 5_000 : 0);
                        if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            MediaFormat f = codec.getOutputFormat();
                            if (f.containsKey("crop-right") && f.containsKey("crop-left")
                                    && f.containsKey("crop-bottom") && f.containsKey("crop-top")) {
                                width = f.getInteger("crop-right") - f.getInteger("crop-left") + 1;
                                height = f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1;
                            } else {
                                width = f.getInteger(MediaFormat.KEY_WIDTH);
                                height = f.getInteger(MediaFormat.KEY_HEIGHT);
                            }
                            emitLog("Output HEVC " + width + "x" + height);
                            emitFormat(width, height);
                        } else if (output >= 0) {
                            present(output, version, target);
                        } else break;
                    }
                } catch (Exception e) {
                    boolean wasBoot = codecBootstrapped || (frame != null && frame.bootstrap);
                    decoderErrors++;
                    lastError = e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
                    emitLog("Error MediaCodec: " + lastError);
                    release();
                    lost(version);
                    setState("Decoder HEVC: " + e.getClass().getSimpleName() + " · memulihkan video");
                    Listener l = listener;
                    if (l != null && version == generation) l.error(lastError, wasBoot);
                    requestKey();
                }
            }
        } finally {
            release();
        }
    }

    private void present(int index, int version, Surface target) {
        if (codecBootstrapped) bootstrapInputs = 0;
        boolean current = version == generation && surface == target;
        boolean doRender = current && renderEnabled;
        codec.releaseOutputBuffer(index, doRender);
        synchronized (this) {
            if (!current || generation != version || surface != target) return;
            if (!doRender) {
                bgDecoded++;
                return;
            }
            rendered++;
            renderedCurrent++;
            if (renderedCurrent == 1) emitLog("Output HEVC pertama sesi ini diajukan ke Surface " + width + "x" + height);
            lastFrame = System.nanoTime() / 1_000_000L;
            lastState = "Output HEVC aktif";
            emitRendered();
        }
    }

    public String summary() {
        return "state=" + lastState + " codec=" + (codecName.isEmpty() ? "-" : codecName)
                + " generation=" + generation + " offeredCurrent=" + offeredCurrent + " inCurrent=" + inputsCurrent + " outCurrent=" + renderedCurrent
                + " offeredLifetime=" + offered + " inLifetime=" + decodedInputs + " outLifetime=" + rendered
                + " bgDecoded=" + bgDecoded + " swaps=" + surfaceSwaps + " render=" + renderEnabled
                + " frameAgeMs=" + (lastFrame == 0 ? -1 : Math.max(0, System.nanoTime() / 1_000_000L - lastFrame))
                + " size=" + width + "x" + height + " noSurf=" + droppedNoSurface
                + " queuePeak=" + queuePeak + " queueOverflow=" + fullDrops + " errs=" + decoderErrors
                + (lastError.isEmpty() ? "" : " lastErr=" + lastError);
    }
}
