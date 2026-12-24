package id.zekken.moontopia.media;

/** Raw video is never resized; this profile applies only to annotated video. */
public enum AnnotatedProfile {
    SMOOTH("Lancar HD · 960 px", 960, 60),
    DETAIL("Tajam 720p · 1280 px", 1280, 66);

    public final String label;
    public final int side;
    public final long intervalMs;

    AnnotatedProfile(String label, int side, long interval) {
        this.label = label;
        this.side = side;
        intervalMs = interval;
    }

    public AnnotatedProfile next() { return this == SMOOTH ? DETAIL : SMOOTH; }

    public static AnnotatedProfile read(String value) {
        try { return valueOf(value); } catch (IllegalArgumentException | NullPointerException ignored) { return SMOOTH; }
    }
}
