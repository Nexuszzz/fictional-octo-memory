package id.naufal.tellotouch.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.HashSet;
import java.util.Set;
import id.naufal.tellotouch.core.ControlSession;
import id.naufal.tellotouch.core.InputState;

/** Split motion events + pointer IDs: lifting another finger cannot release this key. */
@android.annotation.SuppressLint("ViewConstructor") // Programmatic control with a required session; not XML-inflated.
public final class HoldKey extends View {
    private final ControlSession session;
    private final InputState.Key key;
    private final String label, source;
    private final Paint paint = new Paint(3);
    private final RectF rect = new RectF();
    private final Set<Integer> pointers = new HashSet<>();
    private boolean down;
    public HoldKey(Context context, ControlSession session, InputState.Key key, String label) {
        super(context); this.session = session; this.key = key; this.label = label; source = "touch-" + key;
        setContentDescription(key + ", " + label + ", tahan untuk bergerak"); setClickable(true); setFocusable(true); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }
    private float dp(float n) { return n * getResources().getDisplayMetrics().density; }
    private void update(boolean value) { if (down != value) { down = value; session.key(source, key, value); setPressed(value); invalidate(); } }
    public void release() { pointers.clear(); update(false); }
    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked(), index = event.getActionIndex();
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) { release(); if (action == MotionEvent.ACTION_UP) performClick(); return true; }
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            pointers.add(event.getPointerId(index)); getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (action == MotionEvent.ACTION_POINTER_UP) pointers.remove(event.getPointerId(index));
        boolean inside = false;
        for (int i = 0; i < event.getPointerCount(); i++) {
            if (pointers.contains(event.getPointerId(i)) && event.getX(i) >= 0 && event.getX(i) < getWidth() && event.getY(i) >= 0 && event.getY(i) < getHeight()) inside = true;
        }
        update(inside); return true;
    }
    @Override protected void onDetachedFromWindow() { release(); super.onDetachedFromWindow(); }
    @Override public boolean performClick() { return super.performClick(); }
    @Override protected void onDraw(Canvas c) {
        float d = dp(1); RectF r = rect; r.set(d, d, getWidth() - d, getHeight() - d);
        float radius = Math.min(dp(16), Math.min(getWidth(), getHeight()) / 2f); // SKOM DRONE: rounded square keys
        paint.setStyle(Paint.Style.FILL); paint.setColor(down ? 0xf055d9ed : 0x8c0d1726); c.drawRoundRect(r, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(d); paint.setColor(down ? Theme.LIME : 0xa03a5373); c.drawRoundRect(r, radius, radius, paint);
        int ink = down ? Theme.BG : Theme.TEXT;
        float cx = getWidth() / 2f, cy = getHeight() / 2f - dp(7), s = Math.min(getWidth(), getHeight()) / 64f;
        paint.setColor(ink); paint.setStrokeWidth(dp(2.2f)); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND);
        icon(c, cx, cy, s);
        paint.setStyle(Paint.Style.FILL); paint.setTextAlign(Paint.Align.CENTER); paint.setTypeface(id.skom.drone.share.HaloType.bold(getContext()));
        paint.setTextSize(dp(10)); c.drawText(label, cx, getHeight() / 2f + dp(17), paint);
        // Keyboard letter, small in the corner (USB/Bluetooth keyboard users).
        paint.setTypeface(Theme.MONO); paint.setTextSize(dp(8)); paint.setColor(down ? Theme.BG : Theme.MUTED); paint.setTextAlign(Paint.Align.LEFT);
        c.drawText(key.name(), dp(8), dp(14), paint);
    }
    /** Straight arrows for moves and climb, curved arrows for rotation; drawn around (cx, cy), ~22 dp. */
    private void icon(Canvas c, float cx, float cy, float s) {
        paint.setStyle(Paint.Style.STROKE); float u = 9 * s;
        switch (key) {
            case W, R -> arrow(c, cx, cy + u, cx, cy - u);
            case S, F -> arrow(c, cx, cy - u, cx, cy + u);
            case A -> arrow(c, cx + u, cy, cx - u, cy);
            case D -> arrow(c, cx - u, cy, cx + u, cy);
            case Q, E -> {
                boolean cw = key == InputState.Key.E; float start = cw ? 150 : 30, sweep = cw ? 270 : -270;
                c.drawArc(new RectF(cx - u, cy - u, cx + u, cy + u), start, sweep, false, paint);
                double end = Math.toRadians(start + sweep), dir = end + (cw ? Math.PI / 2 : -Math.PI / 2); // tangent at the arc end
                float ex = cx + (float) Math.cos(end) * u, ey = cy + (float) Math.sin(end) * u, h = 5 * s;
                for (int side = -1; side <= 1; side += 2) {
                    double b = dir + Math.PI + side * Math.PI / 4;
                    c.drawLine(ex, ey, (float) (ex + Math.cos(b) * h), (float) (ey + Math.sin(b) * h), paint);
                }
            }
        }
    }
    private void arrow(Canvas c, float x0, float y0, float x1, float y1) {
        c.drawLine(x0, y0, x1, y1, paint);
        double a = Math.atan2(y1 - y0, x1 - x0), h = Math.hypot(x1 - x0, y1 - y0) * .42;
        for (int side = -1; side <= 1; side += 2) {
            double b = a + Math.PI + side * Math.PI / 4;
            c.drawLine(x1, y1, (float) (x1 + Math.cos(b) * h), (float) (y1 + Math.sin(b) * h), paint);
        }
    }
    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info); info.setClassName("android.widget.Button"); info.setClickable(false);
        // TalkBack activation is deliberately not a latched flight movement.
    }
}
