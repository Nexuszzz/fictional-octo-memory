package id.naufal.tellotouch.media;

import android.content.Context;
import android.graphics.Bitmap;
import id.naufal.tellotouch.ai.PeopleResult;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** At most one bitmap in flight. Skips capture when busy, so there is no screenshot backlog. */
public final class AiClip {
    private record Frame(Bitmap image, PeopleResult result, long atMs, Consumer<Bitmap> release) { }
    private final ArrayBlockingQueue<Frame> queue = new ArrayBlockingQueue<>(1);
    private boolean busy;
    private long lastCapture = -1;
    private volatile boolean accepting = true, ready;
    public AiClip(Context c, String group, int w, int h, RawClip.Listener listener) {
        Context context = c.getApplicationContext(); new Thread(() -> record(context, group, w, h, listener), "tello-record-ai").start();
    }
    public synchronized boolean reserve(long now) {
        return reserve(now, 100);
    }
    public synchronized boolean reserve(long now, long interval) {
        if (!accepting || !ready || busy || (lastCapture >= 0 && now - lastCapture < Math.max(100, interval))) return false;
        busy = true; lastCapture = now; return true;
    }
    public synchronized void cancelCapture() { busy = false; }
    /** Takes ownership, including recycling if the recording stopped during capture. */
    public synchronized void submit(Bitmap bitmap, PeopleResult result, long atMs) {
        submit(bitmap, result, atMs, Bitmap::recycle);
    }
    public synchronized void submit(Bitmap bitmap, PeopleResult result, long atMs, Consumer<Bitmap> release) {
        if (!accepting || !queue.offer(new Frame(bitmap, result, atMs, release))) { release.accept(bitmap); busy = false; }
    }
    public synchronized void stop() { accepting = false; }
    public boolean accepting() { return accepting; }
    private void record(Context context, String group, int w, int h, RawClip.Listener listener) {
        GalleryFile.Saved saved = null; String error = null; Mp4File file = null; BitmapEncoder encoder = null; long first = -1;
        try {
            file = new Mp4File(context, group, true); encoder = new BitmapEncoder(w, h); ready = true;
            while (accepting || !queue.isEmpty()) {
                Frame frame = queue.poll(100, TimeUnit.MILLISECONDS); if (frame == null) continue;
                try {
                    if (first < 0) first = frame.atMs;
                    MediaOverlay.draw(frame.image, frame.result != null && frame.result.fresh(frame.atMs) ? frame.result : null);
                    encoder.frame(frame.image, Math.max(0, frame.atMs - first) * 1000, file);
                } finally { frame.release.accept(frame.image); synchronized (this) { busy = false; } }
            }
            encoder.finish(file); saved = file.finish();
        } catch (Exception | LinkageError e) { error = "Video AI gagal: " + e.getClass().getSimpleName(); android.util.Log.e("TelloMedia", error, e); }
        finally {
            synchronized (this) {
                accepting = false; ready = false; Frame remaining;
                while ((remaining = queue.poll()) != null) remaining.release.accept(remaining.image); busy = false;
            }
            if (encoder != null) encoder.close(); if (file != null) file.close();
        }
        listener.done(saved, error);
    }
}
