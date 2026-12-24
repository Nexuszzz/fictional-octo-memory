package id.naufal.tellotouch.voice;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;
import org.vosk.android.SpeechStreamService;

/**
 * Offline voice commands with Vosk (no internet: the phone is on the Tello Wi-Fi).
 * Listens only while the user turned the mic on and the control screen is in the foreground.
 * It only reports recognised commands; the caller sends them through the same flight policy as the buttons.
 * All callbacks arrive on the main thread.
 */
public final class VoiceControl implements AutoCloseable {
    public interface Listener {
        void command(VoiceCommand.Action action, String heard);
        void status(String message);
    }
    public static final float RATE = 16000f;
    private static final String ASSET = "vosk-en", INSTALLED = "vosk-en-us-small-0.15";

    private final Context context; private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "voice-model"));
    private final VoiceCommand gate = new VoiceCommand();
    private Model model; private Recognizer recognizer;
    private SpeechService mic; private SpeechStreamService replay;
    private boolean wanted, loading, closed; private int session;
    private volatile String heard = ""; private volatile long heardAt;
    private volatile long loadMs;

    public VoiceControl(Context context, Listener listener) { this.context = context.getApplicationContext(); this.listener = listener; }
    public boolean listening() { return mic != null || replay != null; }
    public boolean loading() { return loading; }
    /** Last recognised utterance (command or not) and when, for on-screen feedback. */
    public String heard() { return heard; }
    public long heardAt() { return heardAt; }
    public long loadMs() { return loadMs; }

    /** Start the microphone (RECORD_AUDIO must be granted). Loads the model on first use. */
    public void start() { open(null); }
    /** Feed 16 kHz mono 16-bit PCM instead of the microphone; same recognition and command path. */
    public void replay(InputStream pcm) { open(pcm); }
    private void open(InputStream pcm) {
        if (closed) return;
        wanted = true;
        if (listening()) { if (pcm == null) return; stopListening(); }
        if (recognizer != null) { listen(pcm); return; }
        if (loading) return;
        loading = true; listener.status("Menyiapkan pengenal suara offline…");
        worker.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            try {
                Model m = new Model(install().getAbsolutePath());
                Recognizer r = new Recognizer(m, RATE, VoiceCommand.grammar()); r.setWords(true);
                loadMs = SystemClock.elapsedRealtime() - t0;
                main.post(() -> {
                    loading = false;
                    if (closed) { r.close(); m.close(); return; }
                    model = m; recognizer = r;
                    if (wanted) listen(pcm);
                });
            } catch (Exception | UnsatisfiedLinkError e) {
                main.post(() -> { loading = false; wanted = false; listener.status("Pengenal suara gagal dimuat: " + e.getMessage()); });
            }
        });
    }
    private void listen(InputStream pcm) {
        final int token = ++session; recognizer.reset();
        RecognitionListener l = new RecognitionListener() {
            public void onPartialResult(String json) { }
            public void onResult(String json) { if (token == session) result(json); }
            public void onFinalResult(String json) { if (token == session) result(json); if (token == session && replay != null) replay = null; }
            public void onError(Exception e) { if (token == session) { stopListening(); wanted = false; listener.status("Mikrofon berhenti: " + e.getMessage()); } }
            public void onTimeout() { }
        };
        try {
            if (pcm != null) { replay = new SpeechStreamService(recognizer, pcm, RATE); replay.start(l); }
            else { mic = new SpeechService(recognizer, RATE); mic.startListening(l); }
            listener.status("Mic ON · ucapkan \"take off\" atau \"landing\"");
        } catch (IOException | RuntimeException e) {
            mic = null; replay = null; wanted = false; listener.status("Mikrofon tidak bisa dibuka: " + e.getMessage());
        }
    }
    private void result(String json) {
        String text = VoiceCommand.text(json);
        if (text.isEmpty() || text.equals("[unk]")) return;
        heard = text; heardAt = SystemClock.elapsedRealtime();
        VoiceCommand.Action action = gate.accept(json, heardAt);
        if (action != null) listener.command(action, text);
    }
    /** Stop listening (foreground lost or mic turned off). The model stays loaded for a quick restart. */
    public void stop() { wanted = false; stopListening(); }
    private void stopListening() {
        session++;
        if (mic != null) { mic.stop(); mic.shutdown(); mic = null; }
        if (replay != null) { replay.stop(); replay = null; }
    }
    @Override public void close() {
        closed = true; stop();
        if (recognizer != null) { recognizer.close(); recognizer = null; }
        if (model != null) { model.close(); model = null; }
        worker.shutdown();
    }

    /** Copies the model out of the APK once (Vosk needs real files). A marker makes a half copy retry. */
    private File install() throws IOException {
        File dir = new File(context.getNoBackupFilesDir(), INSTALLED), done = new File(dir, ".complete");
        if (done.exists()) return dir;
        delete(dir);
        copy(context.getAssets(), ASSET, dir);
        if (!done.createNewFile()) throw new IOException("marker");
        return dir;
    }
    private static void copy(AssetManager assets, String path, File target) throws IOException {
        String[] children = assets.list(path);
        if (children != null && children.length > 0) {
            if (!target.isDirectory() && !target.mkdirs()) throw new IOException("mkdir " + target);
            for (String child : children) copy(assets, path + "/" + child, new File(target, child));
            return;
        }
        try (InputStream in = assets.open(path); OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024]; int n; while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        }
    }
    private static void delete(File f) {
        File[] children = f.listFiles(); if (children != null) for (File c : children) delete(c);
        if (f.exists() && !f.delete()) f.deleteOnExit();
    }
}
