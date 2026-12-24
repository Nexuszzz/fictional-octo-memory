package id.naufal.tellotouch.media;

/** Raw video is never resized; this profile applies only to annotated video. */
public enum AnnotatedProfile {
    SMOOTH("Lancar · maks 640 px", 640, 125), DETAIL("Detail · maks 960 px", 960, 200);
    public final String label; public final int side; public final long intervalMs;
    AnnotatedProfile(String label, int side, long interval) { this.label = label; this.side = side; intervalMs = interval; }
    public AnnotatedProfile next() { return this == SMOOTH ? DETAIL : SMOOTH; }
    public static AnnotatedProfile read(String value) {
        try { return valueOf(value); } catch (IllegalArgumentException | NullPointerException ignored) { return SMOOTH; }
    }
}
