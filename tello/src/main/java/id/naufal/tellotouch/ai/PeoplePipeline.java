package id.naufal.tellotouch.ai;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.Surface;
import id.naufal.tellotouch.video.SurfaceFrames;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Asynchronous Surface readback and background inference. Never performs a UI-thread bitmap read. */
public final class PeoplePipeline implements AutoCloseable {
    public interface Listener {
        void state(String message);
        void result(PeopleResult result);
    }
    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final FrameGate gate = new FrameGate();
    private final SurfaceFrames copies = new SurfaceFrames();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run();
    }, "tello-person-ai"));
    // These flags are confined to the main thread; the interpreter is confined to the worker.
    private boolean enabled, active, loading, ready, failed, closed;
    private PersonDetector detector;
    private String lastState="";
    private volatile long inferenceMs;
    private long intervalMs = FrameGate.INTERVAL_MS;
    public void intervalMs(long value) { intervalMs = Math.max(200, Math.min(1000, value)); }
    public long copyMs() { return copies.lastCopyMs(); }
    public long inferenceMs() { return inferenceMs; }
    public PeoplePipeline(Context c, Listener l) { context = c.getApplicationContext(); listener = l; }
    public boolean enabled() { return enabled; }
    public boolean failed() { return failed; }
    public void enable(boolean value) {
        if (closed || enabled == value) return;
        enabled = value; reset();
        if (enabled && !ready && !loading) {
            loading = true; failed = false; describe();
            worker.execute(() -> {
                Throwable failure = null;
                try { if (detector == null) detector = new PersonDetector(context); } catch (Exception | LinkageError e) { failure = e; }
                final Throwable error = failure;
                main.post(() -> {
                    if (closed) return;
                    loading = false; ready = error == null; failed = error != null;
                    if (error != null) android.util.Log.e("TelloPerson", "Model initialization failed", error);
                    describe();
                });
            });
        } else describe();
    }
    public void active(boolean value) {
        if (closed || active == value) return;
        active = value; reset(); describe();
    }
    public void reset() { gate.invalidate(); copies.invalidate(); listener.result(null); }
    private void describe() {
        state(!enabled ? "AI Orang: OFF" : loading ? "AI: memuat model..." : failed ? "AI gagal · matikan lalu aktifkan lagi"
                : !active ? "AI siap · menunggu video Tello" : "AI: menunggu frame kamera");
    }
    private void state(String text){if(!lastState.equals(text)){lastState=text;listener.state(text);}}
    /** Called only after a newly presented frame. PixelCopy allocation/readback run on a dedicated worker. */
    public void frame(Surface surface, int width, int height, long frameAt) {
        if (closed || !enabled || !active || !ready) return;
        FrameGate.Ticket ticket = gate.acquire(frameAt, intervalMs); if (ticket == null) return;
        float scale = Math.min(1, (float) PersonDetector.SIZE / Math.max(width, height));
        boolean accepted = copies.request(surface, Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)), (image, error) -> {
            if (image == null) { gate.complete(ticket, SystemClock.elapsedRealtime()); return; }
            if (closed || !enabled || !active) { copies.release(image); gate.complete(ticket, SystemClock.elapsedRealtime()); return; }
            infer(image, frameAt, ticket, () -> copies.release(image));
        });
        if (!accepted) gate.complete(ticket, SystemClock.elapsedRealtime());
    }
    /** Borrows a recording snapshot read-only. The owner must wait for consumed before drawing/reusing it. */
    public boolean sharedFrame(Bitmap image,long frameAt,Runnable consumed){
        if(closed||!enabled||!active||!ready)return false;
        FrameGate.Ticket ticket=gate.acquire(frameAt,intervalMs);if(ticket==null)return false;
        infer(image,frameAt,ticket,consumed);return true;
    }
    private void infer(Bitmap image, long frameAt, FrameGate.Ticket ticket,Runnable consumed) {
        long began = SystemClock.elapsedRealtime();
        worker.execute(() -> {
            PeopleResult result = null; Throwable failure = null;
            try {
                List<PersonBox> boxes = detector.detect(image);
                inferenceMs=SystemClock.elapsedRealtime()-began;
                result = new PeopleResult(boxes, frameAt, inferenceMs);
            } catch (Exception | LinkageError e) { failure = e; }
            final PeopleResult value = result; final Throwable error = failure;
            main.post(() -> {
                try{
                    boolean valid = gate.complete(ticket, SystemClock.elapsedRealtime());
                    if (closed || !enabled || !active || !valid) return;
                    if (error != null) {
                        android.util.Log.e("TelloPerson", "Inference failed", error);
                        enable(false); state("AI dihentikan · gagal membaca model");
                    } else { listener.result(value); state("AI: aktif"); }
                }finally{consumed.run();}
            });
        });
    }
    public interface PhotoCallback { void done(PeopleResult result, String error); }
    /** Uses the same worker/interpreter for exact-photo inference, including when live preview AI is off. */
    public void analyzePhoto(Bitmap image, long atMs, PhotoCallback callback) {
        if (closed) { callback.done(null, "AI sudah ditutup"); return; }
        worker.execute(() -> {
            PeopleResult result = null; String error = null; long began = SystemClock.elapsedRealtime();
            try {
                if (detector == null) detector = new PersonDetector(context);
                result = new PeopleResult(detector.detect(image), atMs, SystemClock.elapsedRealtime() - began);
            } catch (Exception | LinkageError e) { error = "Deteksi foto gagal: " + e.getClass().getSimpleName(); android.util.Log.e("TelloPerson", error, e); }
            PeopleResult value = result; String failure = error;
            main.post(() -> { if (!closed && failure == null) ready = true; callback.done(value, failure); });
        });
    }
    @Override public void close() {
        if (closed) return;
        closed = true; gate.invalidate(); copies.close(); listener.result(null);
        worker.execute(() -> { if (detector != null) { detector.close(); detector = null; } });
        worker.shutdown(); // Do not join an inference thread on the UI/control thread.
    }
}
