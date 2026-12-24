package id.zekken.moontopia.core;

/** Admission for a new takeoff only. Never blocks landing or changes an ongoing input session. */
public final class LaunchReadiness {
    static final long WINDOW = 3500;
    static final long MAX_ACK_AGE_MS = 450;
    static final long MAX_OBSERVE_GAP_MS = 450;

    private long since = -1, previous = -1;

    public void reset() {
        since = previous = -1;
    }

    public String observe(long now, boolean strictReady, boolean textureMoving, long ackAge) {
        if (!strictReady || !textureMoving || ackAge < 0 || ackAge > MAX_ACK_AGE_MS) {
            reset();
            if (!strictReady) return "Takeoff terkunci · tunggu WLM dan telemetri dalam mode ketat";
            if (!textureMoving) return "Takeoff terkunci · tunggu video aktif";
            return "Takeoff terkunci · tunggu ACK Neo";
        }
        if (previous < 0 || now < previous || now - previous > MAX_OBSERVE_GAP_MS) since = now;
        previous = now;
        long left = WINDOW - (now - since);
        return left <= 0 ? "" : "Memeriksa video dan koneksi · " + ((left + 999) / 1000) + " dtk";
    }

    public boolean ready(long now) {
        return since >= 0 && now - since >= WINDOW && now >= previous && now - previous <= MAX_OBSERVE_GAP_MS;
    }
}
