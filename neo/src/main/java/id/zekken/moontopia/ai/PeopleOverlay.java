package id.zekken.moontopia.ai;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;
import id.zekken.moontopia.core.PersonBox;
import id.zekken.moontopia.core.PersonGeometry;
import java.util.Locale;

/**
 * Lapisan tampilan native transparan untuk menggambar kotak hijau hasil deteksi orang AI LiteRT
 * tepat di atas video kamera DJI Neo 1 (diselaraskan dengan rasio letterbox video).
 */
public final class PeopleOverlay extends View {
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint background = new Paint();
    private PeopleResult result;
    private int videoWidth = 1920, videoHeight = 1080;

    /** Konstruktor pemanggilan langsung dari kode Java. */
    public PeopleOverlay(Context context) {
        super(context);
        init();
    }

    /** Konstruktor standar Android XML agar PeopleOverlay bisa dipasang langsung di activity_neo_main.xml. */
    public PeopleOverlay(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    /** Konstruktor standar Android XML dengan atribut style bawaan. */
    public PeopleOverlay(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    /** Menyiapkan kuas garis hijau neon, teks label, dan menonaktifkan interaksi sentuh agar tombol tetap lancar. */
    private void init() {
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2 * getResources().getDisplayMetrics().density);
        stroke.setColor(0xffc7f783);
        label.setColor(0xff10191f);
        label.setTextSize(13 * getResources().getDisplayMetrics().scaledDensity);
        background.setColor(0xe6c7f783);
    }

    /** Memperbarui resolusi asli video kamera (mis. 1920x1080) supaya posisi kotak AI presisi. */
    public void videoSize(int width, int height) {
        if (width > 0 && height > 0) {
            videoWidth = width;
            videoHeight = height;
            invalidate();
        }
    }

    /** Menerima hasil deteksi terbaru dari PeoplePipeline lalu meminta layar menggambar ulang. */
    public void result(PeopleResult value) {
        result = value;
        invalidate();
    }

    /** Menghapus semua kotak deteksi dari layar (mis. saat AI dimatikan atau video dijeda). */
    public void clear() {
        result = null;
        invalidate();
    }

    /** Menggambar setiap kotak "ORANG XX%" di atas Canvas bila data deteksi masih segar. */
    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        PeopleResult value = result;
        if (value == null || !value.fresh(SystemClock.elapsedRealtime()) || getWidth() < 1 || getHeight() < 1) return;
        PersonGeometry.Fit fit = PersonGeometry.fit(getWidth(), getHeight(), videoWidth, videoHeight);
        for (PersonBox p : value.boxes) {
            float l = fit.left + p.left * fit.width, t = fit.top + p.top * fit.height;
            float r = fit.left + p.right * fit.width, b = fit.top + p.bottom * fit.height;
            canvas.drawRect(l, t, r, b, stroke);
            String text = String.format(Locale.ROOT, "ORANG %d%%", Math.round(p.score * 100));
            float h = label.getTextSize() + 8, w = label.measureText(text) + 12, y = Math.max(h, t);
            canvas.drawRect(l, y - h, Math.min(getWidth(), l + w), y, background);
            canvas.drawText(text, l + 6, y - 5, label);
        }
        // Jadwalkan refresh ringan untuk membersihkan kotak lama bila aliran video berhenti.
        postInvalidateDelayed(150);
    }
}
