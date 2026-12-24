package id.naufal.tellotouch.video;

import id.naufal.tellotouch.ai.BoxMath;

/** The video Surface and normalized AI boxes must use this same transform. */
public final class PreviewLayout {
    public enum Mode {
        FILL("Luas · crop"), FIT("Utuh · tanpa crop"), STRETCH("Penuh · regang");
        public final String label;
        Mode(String label) { this.label = label; }
        public Mode next() { return values()[(ordinal() + 1) % values().length]; }
        public static Mode read(String text) {
            try { return valueOf(text); } catch (IllegalArgumentException | NullPointerException ignored) { return FILL; }
        }
    }
    private PreviewLayout() { }
    public static BoxMath.Fit transform(float width, float height, float imageWidth, float imageHeight, Mode mode) {
        if (width <= 0 || height <= 0 || imageWidth <= 0 || imageHeight <= 0) throw new IllegalArgumentException("dimensions");
        if (mode == Mode.STRETCH) return new BoxMath.Fit(0, 0, width, height);
        if (mode == Mode.FIT) return BoxMath.fit(width, height, imageWidth, imageHeight);
        float scale = Math.max(width / imageWidth, height / imageHeight);
        float w = imageWidth * scale, h = imageHeight * scale;
        return new BoxMath.Fit((width - w) / 2, (height - h) / 2, w, h);
    }
}
