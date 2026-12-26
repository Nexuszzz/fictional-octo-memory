package id.skom.drone.share;

import android.content.Context;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/** The rounded letters of Halo, the same in the app as on the website. If they cannot be loaded, the phone's own are used. */
public final class HaloType {
    private static Typeface bold, black;
    private HaloType() { }

    public static Typeface bold(Context c) { if (bold == null) bold = load(c, R.font.rounded_bold, Typeface.DEFAULT); return bold; }
    public static Typeface black(Context c) { if (black == null) black = load(c, R.font.rounded_black, Typeface.DEFAULT_BOLD); return black; }
    private static Typeface load(Context c, int id, Typeface otherwise) {
        try { return c.getResources().getFont(id); } catch (RuntimeException missing) { return otherwise; }
    }
    /** Every text below this view. Bold text becomes the heavy cut; numbers in monospace keep their columns. */
    public static void apply(View v) {
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) apply(g.getChildAt(i)); }
        if (!(v instanceof TextView)) return;
        TextView t = (TextView) v; Typeface now = t.getTypeface();
        if (Typeface.MONOSPACE.equals(now)) return;
        t.setTypeface(now != null && now.isBold() ? black(v.getContext()) : bold(v.getContext()));
    }
}
