package id.naufal.tellotouch.video;

import java.util.ArrayDeque;

/**
 * Bounded compressed-video queue.
 * Strict mode (1.8.2 behaviour): an overflow invalidates the GOP and waits for the next IDR (clean, but freezes).
 * Smooth mode (default from 1.8.3): drop only the oldest units and keep decoding; a damaged reference
 * shows artefacts until the next IDR instead of freezing the picture.
 */
public final class VideoQueue {
    public record Unit(byte[] data, byte[] sps, byte[] pps, boolean key, long atUs, long epoch) { }
    private final ArrayDeque<Unit> queue = new ArrayDeque<>();
    private long epoch, dropped, damaged;
    private boolean closed, waitingKey = true, smooth;
    public static final int CAPACITY = 8;
    public static final long MAX_AGE_US = 250_000;
    public synchronized void smooth(boolean value) { smooth = value; }
    public synchronized boolean smooth() { return smooth; }
    public synchronized void offer(byte[] data, byte[] sps, byte[] pps, boolean key, long atUs) {
        if (closed) return;
        if (smooth) {
            if (waitingKey && !key) { dropped++; return; } // the very first picture must be an IDR
            waitingKey = false;
            if (key) {
                // A fresh IDR makes every older queued unit unnecessary: jump straight to it.
                if (!queue.isEmpty()) { dropped += queue.size(); queue.clear(); }
            } else {
                while (!queue.isEmpty() && (queue.size() >= CAPACITY || atUs - queue.peekFirst().atUs() > MAX_AGE_US)) {
                    queue.pollFirst(); dropped++; damaged++;
                }
            }
            queue.addLast(new Unit(data, sps, pps, key, atUs, epoch)); notifyAll();
            return;
        }
        if (queue.size() >= CAPACITY || (!queue.isEmpty() && atUs - queue.peekFirst().atUs() > MAX_AGE_US)) resetGop();
        if (waitingKey && !key) { dropped++; return; }
        waitingKey = false;
        queue.addLast(new Unit(data, sps, pps, key, atUs, epoch)); notifyAll();
    }
    public synchronized Unit poll(long timeoutMs) throws InterruptedException {
        if (queue.isEmpty() && !closed && timeoutMs > 0) wait(timeoutMs);
        return queue.pollFirst();
    }
    public synchronized long epoch() { return epoch; }
    public synchronized int size() { return queue.size(); }
    public synchronized boolean waitingKey() { return waitingKey; }
    public synchronized long dropped() { return dropped; }
    /** Units dropped in smooth mode while the reference chain continued (artefacts, not a freeze). */
    public synchronized long damaged() { return damaged; }
    public synchronized void resetGop() { dropped += queue.size(); queue.clear(); waitingKey = true; epoch++; notifyAll(); }
    /** Resume at a recent complete queued IDR rather than always waiting for another one over RF. */
    public synchronized void recoverAtKey(long nowUs) {
        if (!skipToRecentKey(nowUs)) resetGop();
    }
    /** Smooth catch-up: drop everything before the newest recent queued IDR. Returns false when none is queued. */
    public synchronized boolean skipToRecentKey(long nowUs) {
        Unit latest = null;
        for (Unit unit : queue) if (unit.key() && nowUs - unit.atUs() <= MAX_AGE_US) latest = unit;
        if (latest == null) return false;
        while (!queue.isEmpty() && queue.peekFirst() != latest) { queue.removeFirst(); dropped++; }
        epoch++; waitingKey = false;
        ArrayDeque<Unit> retained = new ArrayDeque<>();
        for (Unit unit : queue) retained.add(new Unit(unit.data(), unit.sps(), unit.pps(), unit.key(), unit.atUs(), epoch));
        queue.clear(); queue.addAll(retained); notifyAll();
        return true;
    }
    public synchronized void close() { closed = true; queue.clear(); notifyAll(); }
}
