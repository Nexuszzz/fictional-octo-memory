package id.naufal.tellotouch.ai;

/** Audio is allowed only for current live detections while the flight screen is active. */
public final class PersonAlertPolicy {
    private PersonAlertPolicy() { }
    public static boolean audible(boolean enabled, boolean foreground, boolean aiEnabled,
                                  long videoAt, PeopleResult result, long now) {
        return enabled && foreground && aiEnabled && videoAt > 0 && now >= videoAt
                && now - videoAt <= FrameGate.MAX_AGE_MS
                && result != null && result.fresh(now) && !result.boxes().isEmpty();
    }
}
