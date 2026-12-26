package id.naufal.tellotouch.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.widget.Button;

/** Code-drawn icons: compact FPV tools with visible labels and normal Button semantics. */
@android.annotation.SuppressLint("ViewConstructor") // Programmatic tool with an explicit icon; not XML-inflated.
public final class FpvButton extends Button {
    public enum Icon { MENU, MEDIA, AI, SOUND, PHOTO, RECORD, STOP, HOVER, MIC, FOLLOW, GEAR, HOME }
    private final Icon icon;
    private final Paint paint = new Paint(3);
    private final Path path = new Path();
    public FpvButton(Context context, Icon icon, String label, String description) {
        super(context); this.icon = icon; setText(label); setContentDescription(description);
        setAllCaps(false); setTextColor(Theme.TEXT); setPadding(0, 0, 0, 0);
        setMinWidth(0); setMinimumWidth(0); setMinHeight(0); setMinimumHeight(0);
        setBackgroundColor(android.graphics.Color.TRANSPARENT); setElevation(0);
    }
    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
    @Override protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f, cy = dp(19), r = dp(17);
        paint.setStyle(Paint.Style.FILL); paint.setColor(isPressed() ? 0xe8245a73 : 0x9c0d1726);
        canvas.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(1)); paint.setColor(isSelected() ? 0xcc55d9ed : 0x8c4a6385);
        canvas.drawCircle(cx, cy, r, paint);
        canvas.save(); canvas.translate(cx, cy); canvas.scale(dp(1), dp(1));
        paint.setColor(getCurrentTextColor()); paint.setStrokeWidth(1.6f); paint.setStrokeCap(Paint.Cap.ROUND);
        switch (icon) {
            case MENU -> { for (int y = -6; y <= 6; y += 6) canvas.drawLine(-7, y, 7, y, paint); }
            case GEAR -> {
                canvas.drawCircle(0, 0, 3.2f, paint); canvas.drawCircle(0, 0, 7, paint);
                for (int i = 0; i < 8; i++) { double a = i * Math.PI / 4; canvas.drawLine((float) Math.cos(a) * 7, (float) Math.sin(a) * 7, (float) Math.cos(a) * 10, (float) Math.sin(a) * 10, paint); }
            }
            case MEDIA -> {
                canvas.drawRoundRect(-9, -7, 9, 7, 2, 2, paint);
                path.reset(); path.moveTo(-7, 5); path.lineTo(-1, -1); path.lineTo(3, 2); path.lineTo(7, -2); canvas.drawPath(path, paint);
                canvas.drawCircle(-4, -3, 1, paint);
            }
            case PHOTO -> {
                path.reset(); path.moveTo(-9, -5); path.lineTo(-4, -5); path.lineTo(-2, -8); path.lineTo(3, -8); path.lineTo(5, -5); path.lineTo(9, -5); path.lineTo(9, 7); path.lineTo(-9, 7); path.close(); canvas.drawPath(path, paint);
                canvas.drawCircle(0, 1, 4, paint);
            }
            case RECORD -> {
                paint.setColor(getText().toString().contains("Stop") ? Theme.AMBER : 0xffff776e);
                canvas.drawCircle(0, 0, 8, paint); paint.setStyle(Paint.Style.FILL);
                if (getText().toString().contains("Stop")) canvas.drawRoundRect(-4, -4, 4, 4, 1, 1, paint);
                else canvas.drawCircle(0, 0, 5, paint);
            }
            case STOP -> {
                path.reset(); for (int i = 0; i < 8; i++) { double a = Math.PI / 8 + i * Math.PI / 4; float x = (float)Math.cos(a) * 10, y = (float)Math.sin(a) * 10; if (i == 0) path.moveTo(x, y); else path.lineTo(x, y); } path.close(); canvas.drawPath(path, paint);
                paint.setStyle(Paint.Style.FILL); paint.setTextSize(6); paint.setTypeface(Theme.MONO); paint.setTextAlign(Paint.Align.CENTER); canvas.drawText("STOP", 0, 2, paint);
            }
            case FOLLOW -> {
                canvas.drawCircle(2, -6, 2.5f, paint); canvas.drawLine(2, -3, 2, 4, paint);
                canvas.drawLine(2, 4, -1, 10, paint); canvas.drawLine(2, 4, 5, 10, paint); canvas.drawLine(-2, -1, 6, -1, paint);
                path.reset(); path.moveTo(-11, 0); path.lineTo(-5, 0); canvas.drawPath(path, paint);
                canvas.drawLine(-7, -3, -4, 0, paint); canvas.drawLine(-7, 3, -4, 0, paint);
                if (isSelected()) canvas.drawCircle(0, 0, 13, paint);
            }
            case MIC -> {
                canvas.drawRoundRect(-4, -10, 4, 3, 4, 4, paint);
                canvas.drawArc(-7, -6, 7, 6, 0, 180, false, paint); canvas.drawLine(0, 6, 0, 10, paint); canvas.drawLine(-4, 10, 4, 10, paint);
                if (!isSelected()) canvas.drawLine(-9, -9, 9, 9, paint);
            }
            case HOME -> {
                path.reset(); path.moveTo(-10, -1); path.lineTo(0, -10); path.lineTo(10, -1); canvas.drawPath(path, paint);
                canvas.drawLine(-7, -3, -7, 9, paint); canvas.drawLine(7, -3, 7, 9, paint); canvas.drawLine(-7, 9, 7, 9, paint);
                canvas.drawLine(-3, 0, -3, 6, paint); canvas.drawLine(3, 0, 3, 6, paint); canvas.drawLine(-3, 3, 3, 3, paint);
                if (isSelected()) canvas.drawCircle(0, 0, 13, paint);
            }
            case HOVER -> { canvas.drawCircle(0, 0, 9, paint); canvas.drawCircle(0, 0, 4, paint); canvas.drawLine(-12, 0, -7, 0, paint); canvas.drawLine(7, 0, 12, 0, paint); }
            case AI -> {
                for (int sx = -1; sx <= 1; sx += 2) for (int sy = -1; sy <= 1; sy += 2) { canvas.drawLine(sx * 5, sy * 9, sx * 9, sy * 9, paint); canvas.drawLine(sx * 9, sy * 9, sx * 9, sy * 5, paint); }
                canvas.drawCircle(0, -3, 2.5f, paint); canvas.drawLine(-4, 6, -3, 2, paint); canvas.drawLine(-3, 2, 3, 2, paint); canvas.drawLine(3, 2, 4, 6, paint);
            }
            case SOUND -> {
                path.reset(); path.moveTo(-9, -3); path.lineTo(-5, -3); path.lineTo(0, -8); path.lineTo(0, 8);
                path.lineTo(-5, 3); path.lineTo(-9, 3); path.close(); canvas.drawPath(path, paint);
                if (isSelected()) { canvas.drawArc(0, -6, 9, 6, -65, 130, false, paint); canvas.drawArc(0, -10, 16, 10, -60, 120, false, paint); }
                else { canvas.drawLine(4, -4, 11, 4, paint); canvas.drawLine(4, 4, 11, -4, paint); }
            }
        }
        canvas.restore(); paint.setStyle(Paint.Style.FILL); paint.setColor(getCurrentTextColor());
        paint.setTypeface(id.skom.drone.share.HaloType.bold(getContext())); paint.setTextSize(dp(9)); paint.setTextAlign(Paint.Align.CENTER);
        paint.setShadowLayer(dp(2), 0, dp(1), 0xff000000);
        String label = getText().toString().replace("● ", "").replace("■ ", "");
        canvas.drawText(label, cx, getHeight() - dp(2), paint); paint.clearShadowLayer();
    }
}
