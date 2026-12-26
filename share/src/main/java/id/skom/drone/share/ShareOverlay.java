package id.skom.drone.share;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

/** Over the operator's video: the watch code, and what the viewers ask for. It never takes a touch. */
public final class ShareOverlay extends View implements ShareLink.Watcher {
    private static final int PANEL = 0xe60d1624, TEXT = 0xffeaf1f8, MINT = 0xff79ddbd, AMBER = 0xffffc56f, DARK = 0xff0a101a;
    private static final long SHOW_MS = 4000;
    private final ShareLink link;
    private final float top;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF(), area = new RectF();
    private String ask = "";
    private float x, y;
    private long askedAt = -SHOW_MS;

    /** @param topDp where the code is written, below the buttons of this flight screen */
    public ShareOverlay(Context context, float topDp) {
        super(context); link = ShareLink.get(context); top = topDp;
        setClickable(false); setFocusable(false); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
    }
    private float dp(float n) { return n * getResources().getDisplayMetrics().density; }
    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); link.watch(this); }
    @Override protected void onDetachedFromWindow() { link.unwatch(this); super.onDetachedFromWindow(); }
    @Override public void changed() { setContentDescription(link.sharing() ? link.summary() : null); invalidate(); }
    @Override public void asked(String text, float atX, float atY) {
        ask = text; x = atX; y = atY; askedAt = SystemClock.elapsedRealtime();
        announceForAccessibility(text); invalidate();
    }
    @Override protected void onDraw(Canvas c) {
        if (link.sharing()) label(c, link.summary(), getWidth() / 2f, dp(top), dp(13), PANEL, link.share.viewers > 0 ? MINT : TEXT);
        long left = SHOW_MS - (SystemClock.elapsedRealtime() - askedAt);
        if (left <= 0) return;
        ShareLink.Source source = link.source();
        if (x >= 0 && y >= 0 && source != null) {
            source.area(this, area);
            paint.setStyle(Paint.Style.STROKE);
            float cx = area.left + x * area.width(), cy = area.top + y * area.height();
            paint.setColor(DARK); paint.setStrokeWidth(dp(8)); c.drawCircle(cx, cy, dp(30), paint);
            paint.setColor(AMBER); paint.setStrokeWidth(dp(4)); c.drawCircle(cx, cy, dp(30), paint);
            paint.setStyle(Paint.Style.FILL);
        }
        label(c, ask, getWidth() / 2f, dp(top + 38), dp(17), AMBER, DARK);
        postInvalidateDelayed(left);
    }
    private void label(Canvas c, String text, float middle, float y, float size, int back, int front) {
        paint.setTextSize(size); paint.setTextAlign(Paint.Align.CENTER);
        float half = paint.measureText(text) / 2 + size * 0.8f, high = size * 1.9f;
        box.set(middle - half, y, middle + half, y + high);
        paint.setColor(back); c.drawRoundRect(box, high / 2, high / 2, paint);
        paint.setColor(front); c.drawText(text, middle, y + high / 2 + size * 0.36f, paint);
    }
}
