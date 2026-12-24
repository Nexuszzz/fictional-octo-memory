package id.naufal.tellotouch.ai;

/** Shared fit/letterbox math; independent of Android for coordinate regression tests. */
public final class BoxMath {
    private BoxMath() { }
    public record Fit(float left, float top, float width, float height) { }
    public static Fit fit(float width, float height, float imageWidth, float imageHeight) {
        if (width <= 0 || height <= 0 || imageWidth <= 0 || imageHeight <= 0)
            throw new IllegalArgumentException("Invalid image dimensions");
        float scale = Math.min(width / imageWidth, height / imageHeight);
        float w = imageWidth * scale, h = imageHeight * scale;
        return new Fit((width - w) / 2, (height - h) / 2, w, h);
    }
    /** DetectionPostProcess emits [ymin, xmin, ymax, xmax]. Class zero is person in this pinned model. */
    public static PersonBox person(float[] yxyx, float classId, float score, float threshold, Fit inputFit, int size) {
        if (!Float.isFinite(classId) || Math.abs(classId) > .001f || !Float.isFinite(score)
                || score < threshold || score > 1 || yxyx.length != 4) return null;
        for (float v : yxyx) if (!Float.isFinite(v)) return null;
        float l = clamp((yxyx[1] * size - inputFit.left()) / inputFit.width());
        float t = clamp((yxyx[0] * size - inputFit.top()) / inputFit.height());
        float r = clamp((yxyx[3] * size - inputFit.left()) / inputFit.width());
        float b = clamp((yxyx[2] * size - inputFit.top()) / inputFit.height());
        return r > l && b > t ? new PersonBox(l, t, r, b, score) : null;
    }
    private static float clamp(float value) { return Math.max(0, Math.min(1, value)); }
}
