package id.naufal.tellotouch.media;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import id.naufal.tellotouch.ai.PeopleResult;
import id.naufal.tellotouch.ai.PersonBox;
import java.util.Locale;

/** Annotates a camera bitmap, never a screenshot containing flight buttons or telemetry. */
public final class MediaOverlay {
    private MediaOverlay() { }
    public static void draw(Bitmap bitmap, PeopleResult result) {
        Canvas canvas = new Canvas(bitmap); Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float scale = Math.max(.65f, bitmap.getWidth() / 640f), margin = 10 * scale;
        if (result != null) for (PersonBox person : result.boxes()) {
            RectF box = new RectF(person.left() * bitmap.getWidth(), person.top() * bitmap.getHeight(), person.right() * bitmap.getWidth(), person.bottom() * bitmap.getHeight());
            p.setColor(0xffb3ff69); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * scale); canvas.drawRect(box, p);
            p.setStyle(Paint.Style.FILL); p.setTextSize(15 * scale);
            canvas.drawText(String.format(Locale.US, "Orang %.0f%%", person.score() * 100), Math.max(margin, box.left), Math.max(42 * scale, box.top - 5 * scale), p);
        }
        p.setStyle(Paint.Style.FILL); p.setColor(0xd0101512); p.setTextSize(15 * scale);
        String badge = result == null ? "AI · menunggu deteksi" : "AI · " + result.boxes().size() + " orang";
        canvas.drawRoundRect(margin, margin, margin * 3 + p.measureText(badge), margin + 26 * scale, 5 * scale, 5 * scale, p);
        p.setColor(0xffb3ff69); canvas.drawText(badge, margin * 2, margin + 18 * scale, p);
    }
}
