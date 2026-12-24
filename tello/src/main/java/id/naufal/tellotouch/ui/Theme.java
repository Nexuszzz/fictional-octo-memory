package id.naufal.tellotouch.ui;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;

/** SKOM DRONE palette (1.13.0): midnight navy surfaces, cyan accent, mint for "connected". */
public final class Theme {
    public static final int BG = 0xff0a101a, PANEL = 0xff111c2b, KEY = 0xff1a2940, LINE = 0xff26364d;
    public static final int TEXT = 0xffeaf1f8, MUTED = 0xff8fa3b8, AMBER = 0xffffc56f, RED = 0xffe5555f, GREEN = 0xff79ddbd;
    /** Accent. Kept under its old name so every existing call site follows the new palette. */
    public static final int LIME = 0xff55d9ed, ACCENT = LIME;
    public static final Typeface MONO = Typeface.create("monospace", Typeface.NORMAL);
    public static GradientDrawable box(int color, float radius, int stroke) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(radius); if (stroke != 0) d.setStroke(1, stroke); return d;
    }
    private Theme() { }
}
