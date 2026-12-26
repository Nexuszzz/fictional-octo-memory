package id.skom.drone.share;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.Surface;
import java.io.ByteArrayOutputStream;

/** Copies the newest video picture, already scaled down, and packs it as a JPEG. Nothing of this runs on the UI thread. */
final class FrameGrab {
    static final int WIDE = 640;
    private final Handler main = new Handler(Looper.getMainLooper()), work;
    private Bitmap image; // work thread only
    FrameGrab() {
        HandlerThread thread = new HandlerThread("share-camera", android.os.Process.THREAD_PRIORITY_BACKGROUND); thread.start();
        work = new Handler(thread.getLooper());
    }
    void take(Surface surface, int width, int height, int quality, CameraShare.Picture result) {
        if (surface == null || width < 1 || height < 1) { result.done(null); return; }
        float k = Math.min(1f, (float) WIDE / Math.max(width, height));
        int w = Math.max(2, Math.round(width * k)), h = Math.max(2, Math.round(height * k));
        work.post(() -> {
            try {
                if (!surface.isValid()) { give(result, null); return; }
                // a new bitmap for a new size only; an older copy may still be running after a timeout, so its bitmap is left to the collector
                final Bitmap target = image != null && image.getWidth() == w && image.getHeight() == h ? image : Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                image = null;
                PixelCopy.request(surface, target, error -> {
                    byte[] jpeg = null;
                    if (error == PixelCopy.SUCCESS) {
                        ByteArrayOutputStream out = new ByteArrayOutputStream(60_000);
                        if (target.compress(Bitmap.CompressFormat.JPEG, quality, out)) jpeg = out.toByteArray();
                    }
                    image = target; give(result, jpeg);
                }, work);
            } catch (RuntimeException | OutOfMemoryError gone) { give(result, null); }
        });
    }
    private void give(CameraShare.Picture result, byte[] jpeg) { main.post(() -> result.done(jpeg)); }
}
