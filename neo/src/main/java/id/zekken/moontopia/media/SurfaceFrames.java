package id.zekken.moontopia.media;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.Surface;

/** One asynchronous readback. Allocation/copy happens off UI; cancellation never recycles an in-use bitmap. */
public final class SurfaceFrames implements AutoCloseable {
    public interface Callback { void done(Bitmap owned, int error); }
    public static final int CANCELLED = -1;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("moontopia-frame-copy", android.os.Process.THREAD_PRIORITY_BACKGROUND);
    private final Handler copies;
    private boolean busy, closed;
    private int epoch;
    private volatile long lastCopyMs;
    private volatile long copiedAt;
    private Bitmap spare;
    public SurfaceFrames() { thread.start(); copies = new Handler(thread.getLooper()); }
    public long lastCopyMs() { return SystemClock.elapsedRealtime() - copiedAt <= 1000 ? lastCopyMs : 0; }
    public synchronized boolean request(Surface surface, int width, int height, Callback callback) {
        if (closed || busy || surface == null || !surface.isValid() || width < 1 || height < 1) return false;
        busy = true; int token = epoch;
        copies.post(() -> {
            Bitmap image = null;
            try {
                synchronized (this) {
                    if (spare != null && spare.getWidth() == width && spare.getHeight() == height) { image = spare; spare = null; }
                }
                if (image == null) image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                Bitmap target = image; long began = SystemClock.elapsedRealtime();
                PixelCopy.request(surface, target, error -> {
                    lastCopyMs = SystemClock.elapsedRealtime() - began;
                    copiedAt = SystemClock.elapsedRealtime();
                    deliver(target, error, token, callback);
                }, copies);
            } catch (RuntimeException | OutOfMemoryError e) {
                if (image != null) release(image); deliver(null, PixelCopy.ERROR_SOURCE_INVALID, token, callback);
            }
        });
        return true;
    }
    private void deliver(Bitmap image, int error, int token, Callback callback) {
        main.post(() -> {
            Bitmap value = image;
            boolean cancelled;
            synchronized (this) { busy = false; cancelled = closed || token != epoch; }
            if (cancelled || error != PixelCopy.SUCCESS) { if (value != null) release(value); value = null; }
            try { callback.done(value, cancelled ? CANCELLED : error); }
            finally { synchronized (this) { if (closed && !busy) thread.quitSafely(); } }
        });
    }
    public synchronized void invalidate() { epoch++; }
    /** Return after the consumer finishes. Keep at most one reusable bitmap, never one still in use. */
    public synchronized void release(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) return;
        if (bitmap == spare) return;
        if (closed) { bitmap.recycle(); return; }
        if (spare != null) spare.recycle(); spare = bitmap;
    }
    @Override public synchronized void close() {
        closed = true; epoch++; if (spare != null) { spare.recycle(); spare = null; }
        if (!busy) thread.quitSafely();
    }
}
