package id.naufal.tellotouch.ai;

/** A single in-flight frame, rate limiting, and generation/age rejection. All times monotonic. */
public final class FrameGate {
    public static final long INTERVAL_MS = 200, MAX_AGE_MS = 1000;
    public record Ticket(long epoch, long frameAt) { }
    private long epoch, lastStart = -INTERVAL_MS;
    private Ticket pending;
    public synchronized Ticket acquire(long now) {
        return acquire(now, INTERVAL_MS);
    }
    public synchronized Ticket acquire(long now, long intervalMs) {
        if (pending != null || now - lastStart < Math.max(INTERVAL_MS, intervalMs)) return null;
        lastStart = now; return pending = new Ticket(epoch, now);
    }
    public synchronized boolean complete(Ticket ticket, long now) {
        if (pending != ticket) return false;
        pending = null;
        return ticket.epoch() == epoch && now >= ticket.frameAt() && now - ticket.frameAt() <= MAX_AGE_MS;
    }
    // Keep the pending slot occupied until its worker finishes, even across off/on or reconnection.
    public synchronized void invalidate() { epoch++; lastStart = -INTERVAL_MS; }
}
