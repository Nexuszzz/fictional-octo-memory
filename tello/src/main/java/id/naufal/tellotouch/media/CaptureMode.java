package id.naufal.tellotouch.media;

public enum CaptureMode {
    ASLI("Asli", true, false), AI("AI", false, true), KEDUANYA("Keduanya", true, true);
    public final String label;
    public final boolean original, annotated;
    CaptureMode(String label, boolean original, boolean annotated) {
        this.label = label; this.original = original; this.annotated = annotated;
    }
    public CaptureMode next() { return values()[(ordinal() + 1) % values().length]; }
}
