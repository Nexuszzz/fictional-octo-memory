package id.naufal.tellotouch.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import id.naufal.tellotouch.ai.BoxMath;
import id.naufal.tellotouch.ai.PersonBox;
import id.naufal.tellotouch.ai.PeopleResult;
import id.naufal.tellotouch.core.ControlSession;
import id.naufal.tellotouch.core.SimTransport;
import id.naufal.tellotouch.core.Telemetry;
import id.naufal.tellotouch.video.TelloVideo;
import id.naufal.tellotouch.video.PreviewLayout;
import android.os.SystemClock;
import java.util.Locale;

/** Vector training room and HUD. Real mode leaves the video surface visible. */
@android.annotation.SuppressLint("ViewConstructor") // UI is constructed with its session, without XML inflation.
public final class FlightView extends View {
    /** After this long without a new picture the frozen image is dimmed, but never hidden. */
    static final long STALE_DIM_MS = 6000;
    private final ControlSession session;
    private final Paint p = new Paint(3);
    private final Path wall = new Path(), floor = new Path();
    private final RectF rect = new RectF();
    private LinearGradient topGradient, bottomGradient, floorGradient;
    private final RectF hud = new RectF();
    private TelloVideo video;
    private PeopleResult people;
    private String aiStatus = "AI Orang: OFF";
    private int videoWidth = 960, videoHeight = 720;
    private PreviewLayout.Mode previewMode = PreviewLayout.Mode.FILL;
    private int controlsTop = -1;
    private long textAt=-1000;private String altTime="",battery="",aiText="",videoText="";
    private String[] personLabels=new String[0];private int captionFps=-1;private boolean captionLive,captionSim;
    public FlightView(Context c, ControlSession s) { super(c); session = s; setContentDescription("Pratinjau penerbangan dan telemetri"); }
    public void video(TelloVideo value) { video = value; people(null);captionFps=-1; }
    public void videoSize(int w, int h) { videoWidth = w; videoHeight = h; }
    public void previewMode(PreviewLayout.Mode value) { previewMode = value; postInvalidateOnAnimation(); }
    public void people(PeopleResult value) { people = value;personLabels=value==null?new String[0]:new String[value.boxes().size()];for(int i=0;i<personLabels.length;i++)personLabels[i]=String.format(Locale.US,"Orang %.0f%%",value.boxes().get(i).score()*100);textAt=-1000;postInvalidateOnAnimation(); }
    private java.util.List<PersonBox> simTruth; private String followText;
    /** Ground-truth simulated people to draw in the training room, or null. */
    public void simPeople(java.util.List<PersonBox> value) { simTruth = value; postInvalidateOnAnimation(); }
    /** Follow-me status badge, or null to hide. */
    public void follow(String value) { if (!java.util.Objects.equals(followText, value)) { followText = value; postInvalidateOnAnimation(); } }
    public void aiStatus(String value) { aiStatus = value;textAt=-1000;postInvalidateOnAnimation(); }
    public void hudBounds(int left, int top, int width, int height) { hud.set(left, top, left + width, top + height); invalidate(); }
    public void controlsTop(int top) { if (controlsTop != top) { controlsTop = top; invalidate(); } }
    private float phaseBottom(float bottom) { return (controlsTop > 0 ? Math.min(controlsTop, bottom) : bottom - dp(78)) - dp(10); }
    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        topGradient = new LinearGradient(0, 0, 0, dp(118), 0xb00a101a, 0x000a101a, Shader.TileMode.CLAMP);
        bottomGradient = new LinearGradient(0, h - dp(85), 0, h, 0x000a101a, 0xb00a101a, Shader.TileMode.CLAMP);
        floorGradient = new LinearGradient(0, h * .53f, 0, h, 0xff2c3d54, 0xff151f2e, Shader.TileMode.CLAMP);
    }
    private void line(Canvas c, float x, float y, float xx, float yy, int color, float width) { p.setColor(color); p.setStrokeWidth(dp(width)); c.drawLine(x, y, xx, yy, p); }
    private void text(Canvas c, String t, float x, float y, float size, int color, boolean mono) {
        p.setShader(null); p.setColor(color); p.setStyle(Paint.Style.FILL); p.setTextSize(dp(size)); p.setTypeface(mono ? Theme.MONO : id.skom.drone.share.HaloType.bold(getContext())); p.setTextAlign(Paint.Align.LEFT); c.drawText(t, x, y, p);
    }
    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(); if (w == 0 || h == 0) return;
        boolean sim = session.simulator(); Telemetry t = session.policy.telemetry(); long now = SystemClock.elapsedRealtime();
        if (sim) room(c, w, h);
        boolean live = !sim && video != null && video.lastFrame() > 0 && now - video.lastFrame() < 2000;
        if (!sim && !live) {
            long last = video == null ? 0 : video.lastFrame();
            if (last <= 0) {
                c.drawColor(Theme.PANEL);
                text(c, "KAMERA TELLO", dp(20), h * .43f, 18, Theme.TEXT, true);
                text(c, video == null ? "Hubungkan Wi-Fi TELLO untuk mulai." : video.status(), dp(20), h * .43f + dp(25), 11, Theme.MUTED, false);
            } else {
                // 1.8.5: keep the last camera picture visible instead of covering it with a dark panel.
                long age = now - last;
                if (age > STALE_DIM_MS) { p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(0x990a101a); c.drawRect(0, 0, w, h, p); }
                String badge = String.format(Locale.US, "SINYAL VIDEO LEMAH · gambar %.1f dtk lalu", age / 1000f);
                p.setTextSize(dp(10)); p.setTypeface(Theme.MONO); float bw = p.measureText(badge) + dp(20);
                p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(0xdd3a2a10);
                rect.set((w - bw) / 2, h * .30f - dp(14), (w + bw) / 2, h * .30f + dp(10)); c.drawRoundRect(rect, dp(8), dp(8), p);
                centered(c, badge, w / 2, h * .30f + dp(2), 10, Theme.AMBER);
            }
        }
        if (sim && simTruth != null) drawSimPeople(c, w, h);
        boolean freshPeople = (live || (sim && simTruth != null)) && people != null && people.fresh(now);
        if (freshPeople) drawPeople(c, w, h);
        if (followText != null) {
            p.setTextSize(dp(10)); p.setTypeface(Theme.MONO); float fw = p.measureText(followText) + dp(20);
            p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(0xdd111c2b);
            float fy = dp(132); // below the "AI: n orang" line (dp 108)
            rect.set((w - fw) / 2, fy - dp(14), (w + fw) / 2, fy + dp(10)); c.drawRoundRect(rect, dp(8), dp(8), p);
            centered(c, followText, w / 2, fy + dp(2), 10, Theme.LIME);
        }
        float cx = w / 2, cy = h / 2; int cross = 0xbbeaf1f8;
        float k = dp(26), l = dp(9); // corner brackets around the centre, as in the SKOM concept
        for (int sx = -1; sx <= 1; sx += 2) for (int sy = -1; sy <= 1; sy += 2) { line(c, cx + sx * k, cy + sy * k, cx + sx * (k - l), cy + sy * k, cross, 1.4f); line(c, cx + sx * k, cy + sy * k, cx + sx * k, cy + sy * (k - l), cross, 1.4f); }
        line(c, cx - dp(15), cy, cx - dp(5), cy, cross, 1); line(c, cx + dp(5), cy, cx + dp(15), cy, cross, 1);
        line(c, cx, cy - dp(15), cx, cy - dp(5), cross, 1); line(c, cx, cy + dp(5), cx, cy + dp(15), cross, 1);
        p.setColor(cross); c.drawCircle(cx, cy, dp(2), p);
        drawHud(c, w, h, sim, live, t, freshPeople);
    }
    private void drawHud(Canvas c, float viewWidth, float viewHeight, boolean sim, boolean live, Telemetry t, boolean freshPeople) {
        long now=SystemClock.elapsedRealtime();boolean valid=t!=null&&t.fresh(now);
        if(now-textAt>=100){
            textAt=now;battery=valid?t.battery()+"%":"—";
            altTime=valid?String.format(Locale.US,"↑ %.2f m   ·   %02d:%02d",t.heightCm()/100f,t.flightSeconds()/60,t.flightSeconds()%60):"↑ — m   ·   —:—";
            aiText=freshPeople?String.format(Locale.US,"AI: %d orang · %d ms",people.boxes().size(),people.elapsedMs()):"AI: aktif".equals(aiStatus)?"AI: menunggu frame baru":aiStatus;
        }
        int currentFps=video==null?0:video.fps();if(currentFps!=captionFps||captionLive!=live||captionSim!=sim){captionFps=currentFps;captionLive=live;captionSim=sim;videoText=sim?"SIMULATOR · RUANG LATIHAN":live?"KAMERA TELLO · "+currentFps+" FPS":"MENUNGGU KAMERA TELLO";}
        p.setShader(topGradient); c.drawRect(0, 0, viewWidth, dp(118), p);
        p.setShader(bottomGradient); c.drawRect(0, viewHeight - dp(85), viewWidth, viewHeight, p); p.setShader(null);
        float left = hud.isEmpty() ? dp(12) : hud.left, right = hud.isEmpty() ? viewWidth - dp(12) : hud.right;
        float bottom = hud.isEmpty() ? viewHeight : hud.bottom;
        centered(c,videoText,viewWidth / 2, dp(90), 8, Theme.TEXT); // below the SKOM tab bar and status pill
        if (freshPeople || !"AI Orang: OFF".equals(aiStatus)) {
            centered(c, aiText, viewWidth / 2, dp(108), 9, freshPeople ? Theme.LIME : Theme.MUTED);
        }
        String phase = switch (session.policy.phase()) { case GROUNDED -> "DI TANAH"; case TAKING_OFF -> "TAKE OFF…"; case FLYING -> session.output().moving() ? "BERGERAK" : "HOVER"; case LANDING -> "LANDING…"; case UNCERTAIN -> "BELUM PASTI"; case EMERGENCY -> "MOTOR STOP"; };
        // SKOM DRONE telemetry pill above the action bar: phase | battery | height | flight time.
        String[] labels = {phase, "Baterai " + battery, valid ? String.format(Locale.US, "Tinggi %.2f m", t.heightCm() / 100f).replace('.', ',') : "Tinggi —",
                valid ? String.format(Locale.US, "Waktu %02d:%02d", t.flightSeconds() / 60, t.flightSeconds() % 60) : "Waktu —:—"};
        int[] colors = {session.policy.phase() == id.naufal.tellotouch.core.FlightPolicy.Phase.EMERGENCY ? Theme.RED : Theme.ACCENT,
                !valid ? Theme.MUTED : t.battery() <= 25 ? Theme.AMBER : Theme.GREEN, Theme.TEXT, Theme.TEXT};
        p.setTextSize(dp(11)); p.setTypeface(id.skom.drone.share.HaloType.bold(getContext())); float gap = dp(14), total = 0; float[] widths = new float[labels.length];
        for (int i = 0; i < labels.length; i++) { widths[i] = p.measureText(labels[i]); total += widths[i]; }
        total += gap * 2 * labels.length; float pillBottom = phaseBottom(bottom), pillTop = pillBottom - dp(28), x = (viewWidth - total) / 2;
        p.setStyle(Paint.Style.FILL); p.setColor(0xd90d1624); rect.set(x, pillTop, x + total, pillBottom); c.drawRoundRect(rect, dp(14), dp(14), p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1)); p.setColor(Theme.LINE); c.drawRoundRect(rect, dp(14), dp(14), p); p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < labels.length; i++) {
            x += gap; p.setColor(colors[i]); p.setTextSize(dp(11)); p.setTypeface(i == 0 ? id.skom.drone.share.HaloType.black(getContext()) : id.skom.drone.share.HaloType.bold(getContext())); p.setTextAlign(Paint.Align.LEFT);
            c.drawText(labels[i], x, pillBottom - dp(10), p); x += widths[i] + gap;
            if (i < labels.length - 1) { p.setColor(Theme.LINE); c.drawRect(x - dp(.5f), pillTop + dp(7), x + dp(.5f), pillBottom - dp(7), p); }
        }
    }    private void centered(Canvas c, String message, float cx, float y, int size, int color) {
        p.setTextSize(dp(size)); p.setTypeface(Theme.MONO);
        float x = cx - p.measureText(message) / 2; text(c, message, x, y, size, color, true);
    }
    private void drawPeople(Canvas c, float w, float h) {
        BoxMath.Fit fit = PreviewLayout.transform(w, h, videoWidth, videoHeight, previewMode);
        int labelIndex=0;for (PersonBox person : people.boxes()) {
            rect.set(fit.left() + person.left() * fit.width(), fit.top() + person.top() * fit.height(),
                    fit.left() + person.right() * fit.width(), fit.top() + person.bottom() * fit.height());
            if (rect.right <= 0 || rect.bottom <= 0 || rect.left >= w || rect.top >= h) { labelIndex++; continue; }
            p.setShader(null); p.setColor(Theme.LIME); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2));
            c.drawRect(rect, p); p.setStyle(Paint.Style.FILL);
            String label=personLabels[labelIndex++];
            float x = Math.max(dp(3), Math.min(w - dp(90), rect.left));
            float y = Math.max(dp(3), Math.min(h - dp(25), rect.top));
            p.setColor(0xe6111c2b); c.drawRoundRect(x, y, x + dp(88), y + dp(22), dp(4), dp(4), p);
            text(c, label, x + dp(5), y + dp(15), 10, Theme.LIME, true);
        }
    }
    /** Simulated person seen through the virtual camera (same projection as its emulated AI boxes). */
    private void drawSimPeople(Canvas c, float w, float h) {
        BoxMath.Fit fit = PreviewLayout.transform(w, h, videoWidth, videoHeight, previewMode);
        for (PersonBox person : simTruth) {
            float l = fit.left() + person.left() * fit.width(), r = fit.left() + person.right() * fit.width();
            float t = fit.top() + person.top() * fit.height(), b = fit.top() + person.bottom() * fit.height();
            float bh = b - t, cx = (l + r) / 2, bw = r - l;
            p.setShader(null); p.setStyle(Paint.Style.FILL);
            p.setColor(0xffc98f5e); c.drawCircle(cx, t + bh * .07f, Math.max(dp(1), Math.min(bw * .3f, bh * .07f)), p);
            p.setColor(0xff3f6fa8); rect.set(cx - bw * .45f, t + bh * .15f, cx + bw * .45f, t + bh * .55f); c.drawRoundRect(rect, bw * .2f, bw * .2f, p);
            p.setColor(0xff2a3346); rect.set(cx - bw * .38f, t + bh * .53f, cx - bw * .04f, b); c.drawRect(rect, p);
            rect.set(cx + bw * .04f, t + bh * .53f, cx + bw * .38f, b); c.drawRect(rect, p);
        }
    }
    private void room(Canvas c, float w, float h) {
        SimTransport sim = session.transport() instanceof SimTransport s ? s : null;
        float offset = sim == null ? 0 : (float) sim.x() * w * .06f;
        float turn = sim == null ? 0 : (float) Math.sin(Math.toRadians(sim.heading())) * w * .2f;
        float depth = sim == null ? 0 : (float) sim.z();
        float cx = w * .5f - offset - turn, horizon = h * .53f;
        float left = cx - w * (.27f + depth * .025f), right = cx + w * (.27f + depth * .025f), top = h * .21f;
        c.drawColor(0xff1b2738);
        p.setColor(0xff131d2b); c.drawRect(0, 0, w, horizon, p);
        p.setColor(0xff26364a); c.drawRect(left, top, right, horizon, p);
        wall.reset(); wall.moveTo(0, 0); wall.lineTo(left, top); wall.lineTo(left, horizon); wall.lineTo(0, h); wall.close(); p.setColor(0xff1f2c3f); c.drawPath(wall, p);
        wall.reset(); wall.moveTo(w, 0); wall.lineTo(right, top); wall.lineTo(right, horizon); wall.lineTo(w, h); wall.close(); p.setColor(0xff182334); c.drawPath(wall, p);
        p.setShader(floorGradient);
        floor.reset(); floor.moveTo(0, h); floor.lineTo(left, horizon); floor.lineTo(right, horizon); floor.lineTo(w, h); floor.close(); c.drawPath(floor, p); p.setShader(null);
        for (int i = 0; i < 9; i++) line(c, left + (right - left) * i / 8, horizon, -w * .6f + w * 2.2f * i / 8, h, 0xff3d5370, .6f);
        for (int i = 1; i < 7; i++) { float k = i / 7f; float y = horizon + (h - horizon) * k * k; line(c, 0, y, w, y, 0xff3d5370, .6f); }
        // Window and door provide visible parallax without pretending to be recorded FPV.
        p.setColor(0xff8fb4c9); c.drawRect(left + dp(18), top + dp(22), cx - dp(15), horizon - dp(28), p);
        line(c, left + dp(18), top + dp(52), cx - dp(15), top + dp(52), 0xff4a6680, 3);
        line(c, (left + cx) / 2, top + dp(22), (left + cx) / 2, horizon - dp(28), 0xff4a6680, 3);
        p.setColor(0xff111b28); c.drawRect(right - dp(55), top + dp(15), right - dp(12), horizon, p);
        p.setColor(0xff7f97ad); c.drawCircle(right - dp(22), horizon - dp(35), dp(2), p);
    }
}
