package id.skom.drone;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.widget.TextView;

/** Tulisan bergaris tepi tebal, seperti judul di poster anime: terbaca di atas gambar apa pun. */
public final class InkText extends TextView {
    private static final int INK = 0xFF0A101A;
    public InkText(Context context, AttributeSet attributes) { super(context, attributes); }
    @Override protected void onDraw(Canvas canvas) {
        int fill = getCurrentTextColor(); Paint paint = getPaint();
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeJoin(Paint.Join.ROUND); paint.setStrokeWidth(getTextSize() * 0.2f);
        setTextColor(INK); super.onDraw(canvas);
        paint.setStyle(Paint.Style.FILL); paint.setStrokeWidth(0);
        setTextColor(fill); super.onDraw(canvas);
    }
    /** Mengganti warna di dalam onDraw tidak perlu menggambar ulang lagi. */
    @Override public void invalidate() { if (!drawing()) super.invalidate(); }
    private boolean drawing() { return getPaint() != null && getPaint().getStyle() == Paint.Style.STROKE; }
}
