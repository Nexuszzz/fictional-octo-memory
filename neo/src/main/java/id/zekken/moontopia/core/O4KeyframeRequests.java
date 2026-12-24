package id.zekken.moontopia.core;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntSupplier;

/** One bounded live-view request cycle per O4 video outage. All times use NeoClient.now(). */
public final class O4KeyframeRequests {
    private static final int[] RECEIVERS = {0x0e, 0x09, 0x08};
    public static final int ATTEMPTS = RECEIVERS.length * 2;
    private static final int INTERVAL_MS = 2800;
    private static final int STARTUP_MS = 1200;
    private static final int HISTORY = 64;
    private record Sent(int receiver, int set, int id, long at) {}
    private final Map<Integer, Sent> sent = new LinkedHashMap<>();
    private final Map<String, Integer> replies = new LinkedHashMap<>();
    private int automatic, manual, cameraType;
    private long lastRequest, lastLive;
    private boolean displayLive;

    public synchronized void reset() {
        automatic = manual = cameraType = 0;
        lastRequest = lastLive = 0;
        displayLive = false;
        autoParamsSent = false;
        replies.clear();
        sent.clear();
    }

    public synchronized void restartAuto() { automatic = 0; }
    public synchronized int attempts() { return automatic; }

    public synchronized void display(boolean live, long now) {
        if (live) {
            lastLive = now;
            automatic = 0;
        }
        displayLive = live;
    }

    // 02/80 GetPushStateInfo carries the camera type at byte 33. For a single
    // primary camera use source 0, index 0 and channel 0. Log the actual ID on TX.
    public synchronized void observeCamera(Duml.Packet p) {
        if (p.sender == 1 && p.receiver == 2 && (p.type & 0x80) == 0 && p.set == 2
                && p.id == 0x80 && p.payload.length > 33 && Duml.u(p.payload[33]) != 255) {
            cameraType = Duml.u(p.payload[33]);
        }
    }

    public synchronized byte[] automatic(long now, long firstVideo, long lastVideo, IntSupplier nextSeq) {
        if (firstVideo == 0 || now - firstVideo < STARTUP_MS || now - lastVideo > 1000
                || displayLive || (lastLive != 0 && now - lastLive < STARTUP_MS) || automatic >= ATTEMPTS
                || (lastRequest != 0 && now - lastRequest < INTERVAL_MS)) return null;
        lastRequest = now;
        return linkRequest(automatic++, nextSeq.getAsInt());
    }

    /**
     * When a fresh install has no cached VPS/SPS/PPS yet (or 08/72 yielded no IDR), allows one
     * bounded automatic 09/FD parameter-init burst per O4 session to prompt the Neo 1 camera to emit
     * VPS/SPS/PPS + IDR. Returns true at most once per session until reset().
     */
    private boolean autoParamsSent;

    public synchronized boolean shouldAutoSendParams(long now, long firstVideo, long lastVideo,
                                                     boolean hasConfig, boolean hasKeyframe) {
        if (autoParamsSent || hasKeyframe || displayLive) return false;
        if (firstVideo == 0 || lastVideo == 0 || now - lastVideo > 1000) return false;
        // Without cached VPS/SPS/PPS, trigger early (900 ms); with cache, wait until after 08/72 #1 (3.2 s).
        long delayMs = hasConfig ? 3200 : 900;
        if (now - firstVideo < delayMs) return false;
        autoParamsSent = true;
        return true;
    }

    public synchronized byte[] manual(long now, int seq) {
        lastRequest = now;
        int step = manual;
        manual = (manual + 1) % ATTEMPTS;
        return linkRequest(step, seq);
    }

    private byte[] linkRequest(int step, int seq) {
        int receiver = RECEIVERS[step % RECEIVERS.length];
        int demand = step < RECEIVERS.length ? 2 : 1;
        byte[] payload = {1, 1, 0, (byte) cameraType, 0, 0, (byte) demand};
        return new Duml.Packet(2, receiver, seq, 0x40, 8, 0x72, payload).encode();
    }

    public synchronized void sending(Duml.Packet p, long now) {
        if (sent.size() >= HISTORY) sent.remove(sent.keySet().iterator().next());
        sent.put(p.seq, new Sent(p.receiver, p.set, p.id, now));
        lastRequest = now;
    }

    public synchronized String reply(Duml.Packet p, long now) {
        if ((p.type & 0x80) == 0 || p.receiver != 2) return null;
        boolean video = (p.set == 8 && p.id == 0x72)
                || (p.set == 2 && (p.id == 0xeb || p.id == 0xb3 || p.id == 0xb5))
                || (p.set == 9 && (p.id == 0xfd || p.id == 0xa8));
        if (!video) return null;
        Sent request = sent.get(p.seq);
        boolean matched = request != null && request.receiver == p.sender
                && request.set == p.set && request.id == p.id;
        String code = p.payload.length == 0 ? "empty" : String.format(Locale.ROOT, "0x%02X", Duml.u(p.payload[0]));
        String result = String.format(Locale.ROOT, "%02X/%02X dari %02X %s", p.set, p.id, p.sender, code);
        if (replies.containsKey(result) || replies.size() < HISTORY) replies.merge(result, 1, Integer::sum);
        return result + " seq=" + p.seq + (matched ? " " + (now - request.at) + "ms" : " tanpa pasangan");
    }

    public synchronized String summary() {
        return "auto=" + automatic + "/" + ATTEMPTS + " cameraType=" + cameraType + " replies=" + replies;
    }
}
