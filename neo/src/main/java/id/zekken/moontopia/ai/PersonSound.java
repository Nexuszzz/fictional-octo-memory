package id.zekken.moontopia.ai;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import id.zekken.moontopia.R;
import java.util.function.Consumer;

/** One looping player, confined to its own thread. Frame updates never re-prepare/restart playing audio. */
public final class PersonSound implements AutoCloseable {
    public record State(boolean ready, boolean playing, boolean looping, int durationMs, int positionMs) { }
    /** Pilihan suara peringatan deteksi orang (res/raw). Default: HARI_IBU untuk kejutan Hari Ibu. */
    public enum Voice {
        HARI_IBU(R.raw.person_detected_hari_ibu, "Hari Ibu: \"Selamat Hari Ibu!\""),
        KAKASHI(R.raw.person_detected_kakashi, "Kakashi: \"Tolong, itu ada orang woi!\""),
        ORIGINAL(R.raw.person_detected, "Suara asli");
        public final int raw; public final String label;
        Voice(int raw, String label) { this.raw = raw; this.label = label; }
        /** Berpindah ke pilihan suara berikutnya secara berurutan (Hari Ibu -> Kakashi -> Asli). */
        public Voice next() { return values()[(ordinal() + 1) % values().length]; }
        /** Membaca pilihan suara dari preferensi tersimpan; kembali ke HARI_IBU bila belum diatur. */
        public static Voice read(String name) { try { return valueOf(name); } catch (RuntimeException e) { return HARI_IBU; } }
    }
    private volatile Voice voice = Voice.HARI_IBU;
    private final Context context;
    private final Consumer<String> errors;
    private final AudioManager audio;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("moontopia-person-sound");
    private final Handler worker;
    private final AudioFocusRequest focus;
    private volatile boolean wanted, closed;
    private boolean ready, hasFocus, requestedFocus, failed, focusInterrupted;
    private MediaPlayer player;

    public PersonSound(Context context, Consumer<String> errors) {
        this.context = context.getApplicationContext(); this.errors = errors;
        audio = (AudioManager) this.context.getSystemService(Context.AUDIO_SERVICE);
        thread.start(); worker = new Handler(thread.getLooper());
        AudioAttributes attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attributes).setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(change -> {
                    hasFocus = change == AudioManager.AUDIOFOCUS_GAIN;
                    if (hasFocus) reconcile();
                    else {
                        pause(false);
                        if (change == AudioManager.AUDIOFOCUS_LOSS) { abandonFocus(); focusInterrupted = true; }
                    }
                }, worker).build();
    }

    public Voice voice() { return voice; }
    /** Mengganti suara peringatan AI secara langsung; bila sedang berbunyi langsung beralih ke suara baru. */
    public void voice(Voice value) {
        if (closed || value == null || value == voice) return;
        voice = value;
        worker.post(() -> { if (closed) return; release(); failed = false; reconcile(); });
    }

    /** Menyalakan atau menghentikan pemutaran suara peringatan saat AI mendeteksi orang di kamera. */
    public void audible(boolean value) {
        if (closed || wanted == value) return;
        wanted = value; worker.post(this::reconcile);
    }

    private void reconcile() {
        if (closed) return;
        if (!wanted) {
            pause(true); abandonFocus(); failed = false; focusInterrupted = false; return;
        }
        if (failed || focusInterrupted) return;
        if (player == null) { prepare(); return; }
        if (!ready) return;
        try {
            if (!requestedFocus) {
                requestedFocus = true;
                hasFocus = audio != null && audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            }
            if (!hasFocus) { pause(false); return; }
            if (wanted && !closed && !player.isPlaying()) player.start();
        } catch (RuntimeException e) { fail(e); }
    }

    private void prepare() {
        try {
            MediaPlayer created = new MediaPlayer(); player = created;
            created.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            created.setOnPreparedListener(p -> {
                if (closed || p != player) return;
                ready = true; p.setLooping(true); reconcile();
            });
            created.setOnErrorListener((p, what, extra) -> { if (!closed && p == player) fail(new IllegalStateException("MediaPlayer " + what + "/" + extra)); return true; });
            try (AssetFileDescriptor resource = context.getResources().openRawResourceFd(voice.raw)) {
                created.setDataSource(resource.getFileDescriptor(), resource.getStartOffset(), resource.getDeclaredLength());
            }
            created.prepareAsync();
        } catch (Exception e) { fail(e); }
    }

    private void pause(boolean rewind) {
        if (!ready || player == null) return;
        try {
            if (player.isPlaying()) player.pause();
            if (rewind) player.seekTo(0);
        } catch (RuntimeException e) { fail(e); }
    }

    private void abandonFocus() {
        if (requestedFocus && audio != null) audio.abandonAudioFocusRequest(focus);
        requestedFocus = false; hasFocus = false;
    }
    private void fail(Exception error) {
        android.util.Log.e("MoontopiaPersonSound", "Playback unavailable", error);
        failed = true; release(); abandonFocus();
        main.post(() -> { if (!closed) errors.accept("Suara deteksi gagal; matikan lalu aktifkan Suara untuk mencoba lagi"); });
    }
    private void release() {
        MediaPlayer old = player; player = null; ready = false;
        if (old != null) { old.setOnPreparedListener(null); old.setOnErrorListener(null); old.release(); }
    }
    /** Reads actual player state on its owner thread; useful for playback diagnostics/instrumentation. */
    public void snapshot(Consumer<State> callback) {
        if (closed) { callback.accept(new State(false, false, false, 0, 0)); return; }
        worker.post(() -> {
            State state;
            try { state = ready && player != null ? new State(true, player.isPlaying(), player.isLooping(), player.getDuration(), player.getCurrentPosition()) : new State(false, false, false, 0, 0); }
            catch (RuntimeException e) { state = new State(false, false, false, 0, 0); }
            State result = state; main.post(() -> callback.accept(result));
        });
    }
    @Override public void close() {
        if (closed) return;
        closed = true; wanted = false;
        worker.post(() -> { release(); abandonFocus(); thread.quitSafely(); });
    }
}
