package id.naufal.tellotouch.video;

/**
 * When to rebuild a decoder that stopped producing pictures. Rebuilding costs a wait for the next
 * keyframe, so in smooth mode it is reserved for a decoder that is really stuck: it has received
 * at least two keyframes without producing any output, or produced nothing for 5 s.
 * A hardware decoder fed damaged references may legitimately hold output until the next keyframe.
 */
public final class DecoderWatch {
    public static final long STRICT_MS = 1500, SMOOTH_KEYS_MS = 1500, SMOOTH_MAX_MS = 5000, INPUT_FRESH_MS = 500;
    private DecoderWatch() { }
    public static boolean stalled(boolean smooth, long sinceOutputMs, long sincePacketMs, int keysSinceOutput) {
        if (sincePacketMs >= INPUT_FRESH_MS) return false; // nothing arriving: not the decoder's fault
        if (!smooth) return sinceOutputMs > STRICT_MS;
        return (sinceOutputMs > SMOOTH_KEYS_MS && keysSinceOutput >= 2) || sinceOutputMs > SMOOTH_MAX_MS;
    }
}
