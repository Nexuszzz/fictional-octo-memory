package id.naufal.tellotouch.video;

/**
 * Bounded stream refresh decisions. The control worker, never the video worker, sends SDK commands.
 * 1.8.5: a refresh is requested ONLY when no video datagram has arrived for 3 s. While packets still
 * arrive, picture problems are the decoder's job; restarting the drone's stream would only add a
 * longer gap (streamoff + startup + wait for the first keyframe).
 */
public final class StreamRecovery {
    public static final long STARTUP_MS = 2200, NO_PACKETS_MS = 3000, COOLDOWN_MS = 6000;
    private long started = -1, nextRefresh;
    /** @param frames kept for API compatibility; packet arrival alone decides. */
    public synchronized String poll(long now, int frames, long lastPacket) {
        if (started < 0) started = now;
        if (now - started < STARTUP_MS || now < nextRefresh) return null;
        boolean silent = lastPacket == 0 ? now - started >= NO_PACKETS_MS : now - lastPacket > NO_PACKETS_MS;
        if (!silent) return null;
        nextRefresh = now + COOLDOWN_MS;
        return "Tidak ada paket video baru";
    }
}
