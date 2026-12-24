package id.zekken.moontopia.core;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** One bounded, session-owned reassembly worker with HEVC continuity and VPS/SPS/PPS caching. */
final class VideoPump implements AutoCloseable {
    private record Part(byte[] packet, long received) {}
    private final ArrayBlockingQueue<Part> queue = new ArrayBlockingQueue<>(512);
    private final Thread thread;
    private final Object delivery = new Object();
    private volatile boolean active = true;
    private final Consumer<HevcStream.Frame> sink;
    final HevcStream stream;
    final NeoVideo assembly;
    volatile long overflow, stale, errors, lagMax;
    volatile int peak;

    VideoPump(Consumer<HevcStream.Frame> sink) {
        this(sink, null, null);
    }

    VideoPump(Consumer<HevcStream.Frame> sink, byte[] cachedConfig, Consumer<byte[]> onConfig) {
        this.sink = sink;
        stream = new HevcStream(frame -> {
            synchronized (delivery) {
                if (active) this.sink.accept(frame);
            }
        }, true);
        if (onConfig != null) stream.onConfiguration(onConfig);
        if (cachedConfig != null) stream.seedConfiguration(cachedConfig);
        assembly = new NeoVideo(stream);
        thread = new Thread(this::loop, "moontopia-video-assembly");
        thread.setDaemon(true);
        thread.start();
    }

    void offer(byte[] b, long at) {
        if (!active) return;
        if (b.length > 8192 || !queue.offer(new Part(b, at))) { overflow++; return; }
        peak = Math.max(peak, queue.size());
    }

    private void loop() {
        long discarded = 0;
        while (active) {
            try {
                Part p = queue.poll(25, TimeUnit.MILLISECONDS);
                if (!active) break;
                long now = NeoClient.now();
                if (p == null) { assembly.expire(now); continue; }
                long lag = now - p.received;
                lagMax = Math.max(lagMax, lag);
                if (lag > 450) { stale++; discarded++; continue; }
                if (discarded > 0) { assembly.reset(); discarded = 0; }
                assembly.accept(p.packet, p.received);
            } catch (InterruptedException e) {
                if (!active) return;
            } catch (RuntimeException e) {
                errors++;
                assembly.reset();
            }
        }
    }

    String summary() {
        return "videoQ=" + queue.size() + " peak=" + peak + " overflow=" + overflow
                + " stale=" + stale + " errors=" + errors + " lagMaxMs=" + lagMax;
    }

    @Override
    public void close() {
        synchronized (delivery) { active = false; }
        queue.clear();
        thread.interrupt();
    }
}
