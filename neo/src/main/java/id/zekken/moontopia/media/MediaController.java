package id.zekken.moontopia.media;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Surface;
import id.zekken.moontopia.ai.PeoplePipeline;
import id.zekken.moontopia.ai.PeopleResult;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Main-thread coordination only. Disk, inference, muxing and encoding never run on the control worker. */
public final class MediaController implements AutoCloseable {
    public interface Listener { void update(String status); }
    private final Context context;
    private final PeoplePipeline people;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SurfaceFrames stills = new SurfaceFrames();
    private final SurfaceFrames copies = new SurfaceFrames();
    private long lastPresented,sharedCopies,sharedInferences;private volatile RawClip rawSink;
    private final ExecutorService photos = Executors.newSingleThreadExecutor(r -> new Thread(r, "moontopia-photo-save"));
    private CaptureMode mode = CaptureMode.AI;
    private AnnotatedProfile profile = AnnotatedProfile.SMOOTH;
    private PeopleResult latest;
    private GalleryFile.Saved lastSaved;
    private Recording recording;
    private boolean photoBusy, closed;
    private String status = "Foto JPG / Video MP4 · simpan ke Galeri";
    private static final class Recording {
        RawClip raw; AiClip ai;  boolean stopping;
        int left, saved,sourceWidth,sourceHeight,aiSide; long aiInterval; long began = SystemClock.elapsedRealtime(); String reason; long lastSubmitted=began;
    }
    public MediaController(Context c, PeoplePipeline p, Listener l) {
        context = c.getApplicationContext(); people = p; listener = l;
        android.content.SharedPreferences prefs=context.getSharedPreferences("moontopia_media",Context.MODE_PRIVATE);
        try { mode=CaptureMode.valueOf(prefs.getString("capture_mode","AI")); } catch(IllegalArgumentException | NullPointerException ignored) { mode=CaptureMode.AI; }
        profile=AnnotatedProfile.read(prefs.getString("annotated_profile","SMOOTH"));
    }
    public void encoded(id.zekken.moontopia.core.HevcStream.Frame frame){
        RawClip sink=rawSink;if(sink!=null)sink.accept(frame);
    }
    public long duration(){return recording==null?0:SystemClock.elapsedRealtime()-recording.began;}
    public String status(){return status;}
    public long sharedCopies(){return sharedCopies;}
    public long sharedInferences(){return sharedInferences;}
    public CaptureMode mode() { return mode; }
    public AnnotatedProfile profile() { return profile; }
    public void cycleProfile() {
        if(recording!=null){message("Selesaikan rekaman sebelum mengganti profil AI");return;}
        profile=profile.next();context.getSharedPreferences("moontopia_media",Context.MODE_PRIVATE).edit().putString("annotated_profile",profile.name()).apply();message("Video AI: "+profile.label+" · video Asli tetap mengikuti kamera");
    }
    public boolean recording() { return recording != null && !recording.stopping; }
    public boolean preparing(){return recording()&&recording.ai!=null&&!recording.ai.ready();}
    public boolean finishing() { return recording != null && recording.stopping; }
    public boolean needsAi() { return recording != null && recording.ai != null; }
    public boolean photoBusy() { return photoBusy; }
    public GalleryFile.Saved lastSaved() { return lastSaved; }
    public void people(PeopleResult result) { latest = result; }
    public void cycle() {
        if (recording != null) { message("Selesaikan rekaman sebelum mengganti format"); return; }
        selectMode(mode.next());
    }
    public void selectMode(CaptureMode value) {
        if(recording!=null){message("Selesaikan rekaman sebelum mengganti format");return;}
        mode=java.util.Objects.requireNonNull(value);context.getSharedPreferences("moontopia_media",Context.MODE_PRIVATE).edit().putString("capture_mode",mode.name()).apply();
        message("Format " + mode.label + (mode.annotated?" · rekaman AI mengaktifkan deteksi":" · rekaman langsung dari kamera"));
    }
    public void message(String text) { status = text; if (!closed) listener.update(text); }
    public void photo(Surface surface, int w, int h, long frameAt) {
        if (closed || photoBusy) return;
        photoBusy = true; CaptureMode format = mode; String group = GalleryFile.groupName(); message("Menyiapkan foto " + format.label + "...");
        boolean accepted = stills.request(surface, w, h, (image, error) -> {
            if (image == null || closed) {
                if (image != null) stills.release(image); photoBusy = false;
                if (!closed) message("Frame foto belum tersedia; coba lagi"); else photos.shutdown();
                return;
            }
            if (format.annotated) people.analyzePhoto(image, frameAt, (result, failure) -> savePhoto(image, group, format, result, failure));
            else savePhoto(image, group, format, null, null);
        });
        if (!accepted) { photoBusy = false; message("Pengambilan gambar sibuk; coba Foto lagi"); }
    }
    private void savePhoto(Bitmap image, String group, CaptureMode format, PeopleResult result, String aiError) {
        photos.execute(() -> {
            List<GalleryFile.Saved> saved = new ArrayList<>(); String error = aiError;
            try {
                if (format.original) saved.add(jpeg(image, group, false));
                if (format.annotated && aiError == null) {
                    MediaOverlay.draw(image, result); saved.add(jpeg(image, group, true));
                }
            } catch (Exception | OutOfMemoryError e) { error = "Foto gagal disimpan: " + e.getClass().getSimpleName(); android.util.Log.e("MoontopiaMedia", error, e); }
            finally { stills.release(image); }
            String failure = error;
            main.post(() -> {
                photoBusy = false; if (!saved.isEmpty()) lastSaved = saved.get(saved.size() - 1);
                message((saved.isEmpty() ? "" : saved.size() + " foto tersimpan di Galeri") + (failure == null ? "" : " · " + failure));
                if (closed) photos.shutdown();
            });
        });
    }
    public static GalleryFile.Saved jpeg(Bitmap image, String group, boolean ai, Context context) throws IOException {
        GalleryFile file = new GalleryFile(context, group, ai, false);
        try {
            try (OutputStream out = file.output()) { if (!image.compress(Bitmap.CompressFormat.JPEG, 95, out)) throw new IOException("JPEG encode gagal"); }
            return file.publish();
        } finally { file.discard(); }
    }
    private GalleryFile.Saved jpeg(Bitmap image, String group, boolean ai) throws IOException { return jpeg(image, group, ai, context); }
    public void start(int w, int h) {
        if (closed || recording != null) return;
        Recording r = new Recording(); recording = r; r.sourceWidth=w;r.sourceHeight=h; r.left = (mode.original ? 1 : 0) + (mode.annotated ? 1 : 0);
        String group = GalleryFile.groupName();
        if (mode.original) { r.raw = new RawClip(context, group, (saved, error) -> main.post(() -> done(r, saved, error))); rawSink=r.raw; }
        if (mode.annotated) {
            people.enable(true); r.aiSide=profile.side;r.aiInterval=profile.intervalMs;float scale = Math.min(1, r.aiSide / (float)Math.max(w, h));
            int width = Math.max(2, Math.round(w * scale) / 2 * 2), height = Math.max(2, Math.round(h * scale) / 2 * 2);
            r.ai = new AiClip(context, group, width, height, (saved, error) -> main.post(() -> done(r, saved, error)));
        }
        message("● Rekam " + mode.label + " · tekan tombol merah untuk menyimpan");
    }
    private void done(Recording r, GalleryFile.Saved saved, String error) {
        if (recording != r) return;
        if (saved != null) { lastSaved = saved; r.saved++; }
        if (error != null) { if (r.reason == null) r.reason = error; stop(error); }
        if (--r.left == 0) {
            rawSink=null; recording = null;
            message((r.saved == 0 ? "Tidak ada video tersimpan" : r.saved + " video tersimpan di Galeri") + (r.reason == null ? "" : " · " + r.reason));
        }
    }
    public void stop(String reason) {
        Recording r = recording; if (r == null || r.stopping) return;
        r.stopping = true; if (reason != null && r.reason == null) r.reason = reason;
        rawSink=null; if (r.raw != null) r.raw.stop(null); if (r.ai != null) r.ai.stop(); message("Menyelesaikan video...");
    }
    /** UI only dispatches async requests; preview never waits for a bitmap, inference or encoder. */
    public void frame(Surface surface, int w, int h, long now) {
        frame(surface, w, h, now, 0, 0);
    }
    public void frame(Surface surface, int w, int h, long now, int fps, long queueMs) {
        if (closed) return;
        long gap=lastPresented==0?0:Math.max(0,now-lastPresented);
        lastPresented=now;
        Recording r = recording;
        if(r==null||r.stopping||r.ai==null){people.frame(surface,w,h,now);return;}
        long interval=gap>120||queueMs>=6||copies.lastCopyMs()>45||people.overloaded()?120:55;
        if(w!=r.sourceWidth||h!=r.sourceHeight){stop("Format kamera berubah; rekaman diselesaikan");return;}
        // Decoupled HD recording: capture at ~15-18 fps and encode immediately with latest AI overlay,
        // while dispatching a lightweight 320 px copy to TFLite in parallel so video FPS never stalls at 6 fps!
        if (!r.ai.reserve(now, Math.max(r.aiInterval,interval))) return;
        float scale = Math.min(1, r.aiSide / (float)Math.max(w, h));
        boolean accepted = copies.request(surface, Math.max(2, Math.round(w * scale) / 2 * 2), Math.max(2, Math.round(h * scale) / 2 * 2), (image, error) -> {
            if (image == null) { r.ai.cancelCapture(); return; }
            if (closed || recording != r || r.stopping || SystemClock.elapsedRealtime() - now > 500) {
                copies.release(image); r.ai.cancelCapture(); return;
            }
            sharedCopies++;
            if (people.sharedFrameAsync(image, now)) sharedInferences++;
            r.lastSubmitted = SystemClock.elapsedRealtime();
            r.ai.submit(image, latest, now, copies::release);
        });
        if (!accepted) r.ai.cancelCapture();
    }
    public void tick(long lastFrame) {
        if(recording()&&recording.ai!=null&&SystemClock.elapsedRealtime()-recording.lastSubmitted>(recording.lastSubmitted==recording.began?18000:6000))stop("Salinan video AI tidak tersedia");
        if (recording() && SystemClock.elapsedRealtime() - Math.max(recording.began,lastFrame) > 2000) stop("Video kamera terputus; rekaman diselesaikan");
    }
    public void invalidateFrames() { stills.invalidate(); copies.invalidate(); people.reset();lastPresented=0; }
    @Override public void close() { if (closed) return; stop("Aplikasi ditutup"); closed = true; stills.close(); copies.close(); if (!photoBusy) photos.shutdown(); }
}