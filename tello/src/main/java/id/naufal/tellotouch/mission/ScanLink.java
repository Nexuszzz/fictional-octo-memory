package id.naufal.tellotouch.mission;

import android.graphics.Bitmap;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;
import org.json.JSONObject;

/**
 * Live 3D scan link: Tello camera frames -> laptop (Photo3D live engine) over USB (adb reverse tcp:8765).
 * No lag by construction: one frame in flight (next frame only after the laptop's ack), a per-mode fps cap,
 * JPEG encoding on its own thread, and frames that cannot be sent are dropped, never queued.
 * Never touches flight control: a broken link only stops streaming.
 */
public final class ScanLink implements AutoCloseable {
    public static final String HOST = "127.0.0.1:8765";
    private static final long ACK_TIMEOUT_MS = 3000;
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private final OkHttpClient http = new OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS).pingInterval(5, TimeUnit.SECONDS).build();
    private final ExecutorService encoder = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "scan-jpeg"); t.setPriority(Thread.NORM_PRIORITY - 1); return t; });
    private final ExecutorService control = Executors.newSingleThreadExecutor(r -> new Thread(r, "scan-http"));
    private final String host;
    private volatile WebSocket socket;
    private volatile Mission.ScanMode mode = Mission.ScanMode.SEIMBANG;
    private volatile boolean connected, connecting, sending, inFlight, encoding;
    private volatile long sentAt, lastSendStart;
    public volatile int sent, acked, ackTimeouts, keyframes, points;
    public volatile long ackMs, encodeMs;
    public volatile double laptopFps;
    public volatile String state = "idle", status = "Laptop belum tersambung", lastJob;

    public ScanLink() { this(HOST); }
    public ScanLink(String host) { this.host = host; }
    public boolean connected() { return connected; }
    public boolean connecting() { return connecting; }
    public boolean sending() { return sending; }
    public Mission.ScanMode mode() { return mode; }
    public void sending(boolean value) { sending = value && connected; }

    /** Tell the laptop which profile to use, then open the frame socket. Runs off the UI thread. */
    public void connect(Mission.ScanMode value, Runnable changed) {
        if (connected || connecting) return;
        mode = value; connecting = true; status = "Menghubungi laptop…"; changed.run();
        control.execute(() -> {
            try {
                JSONObject body = new JSONObject().put("mode", value.id);
                try (Response r = http.newCall(new Request.Builder().url("http://" + host + "/api/scan/profile")
                        .post(RequestBody.create(body.toString(), JSON)).build()).execute()) {
                    if (!r.isSuccessful()) throw new IllegalStateException("HTTP " + r.code() + " (jalankan scan3d.ps1 di laptop)");
                }
                Request ws = new Request.Builder().url("ws://" + host + "/api/live/ws?role=source&name=tello-" + value.id).build();
                socket = http.newWebSocket(ws, new WebSocketListener() {
                    @Override public void onOpen(WebSocket w, Response response) {
                        connected = true; connecting = false; inFlight = false; status = "Laptop tersambung · mode " + value.label;
                        w.send("{\"cmd\":\"resume\"}"); changed.run();
                    }
                    @Override public void onMessage(WebSocket w, String text) {
                        try {
                            JSONObject m = new JSONObject(text);
                            String type = m.optString("type");
                            if (type.equals("ack")) { ackMs = SystemClock.elapsedRealtime() - sentAt; acked++; inFlight = false; }
                            else if (type.equals("status")) {
                                keyframes = m.optInt("keyframes", keyframes); points = m.optInt("points", points);
                                laptopFps = m.optDouble("fps", laptopFps); state = m.optString("state", state);
                                String message = m.optString("message", "");
                                if (!message.isEmpty()) status = message;
                            } else if (type.equals("kicked")) { status = "Laptop: sumber lain tersambung"; }
                        } catch (Exception ignored) { }
                    }
                    @Override public void onClosed(WebSocket w, int code, String reason) { down("Laptop memutus koneksi", changed); }
                    @Override public void onFailure(WebSocket w, Throwable t, Response r) { down("Koneksi laptop putus: " + t.getMessage(), changed); }
                });
            } catch (Exception e) { connecting = false; connected = false; status = "Laptop tidak terjangkau: " + e.getMessage(); changed.run(); }
        });
    }
    private void down(String why, Runnable changed) { connected = false; connecting = false; sending = false; inFlight = false; status = why; changed.run(); }

    /** True when a new frame may be captured now. Cheap; call from the UI pump. */
    public boolean wantsFrame() {
        if (!connected || !sending || encoding) return false;
        long now = SystemClock.elapsedRealtime();
        if (inFlight) {
            if (now - sentAt < ACK_TIMEOUT_MS) return false;
            inFlight = false; ackTimeouts++; // laptop missed an ack: never stall the stream
        }
        return now - lastSendStart >= 1000L / mode.fps;
    }
    /** Takes ownership of {@code bitmap}; {@code release} is called after encoding on the encoder thread. */
    public void submit(Bitmap bitmap, Consumer<Bitmap> release) {
        if (!wantsFrame()) { release.accept(bitmap); return; }
        encoding = true; lastSendStart = SystemClock.elapsedRealtime();
        encoder.execute(() -> {
            byte[] jpeg = null; long t0 = SystemClock.elapsedRealtime();
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream(200_000);
                if (bitmap.compress(Bitmap.CompressFormat.JPEG, mode.jpegQuality, out)) jpeg = out.toByteArray();
            } finally { release.accept(bitmap); }
            encodeMs = SystemClock.elapsedRealtime() - t0;
            WebSocket w = socket;
            if (jpeg != null && w != null && connected && sending) {
                inFlight = true; sentAt = SystemClock.elapsedRealtime();
                if (w.send(ByteString.of(jpeg))) sent++; else inFlight = false;
            }
            encoding = false;
        });
    }
    /** Discard the laptop's current map and start a new session (keyframe 0 = the next frame sent). */
    public void restartSession() {
        WebSocket w = socket; if (w == null) return;
        w.send("{\"cmd\":\"reset\"}"); w.send("{\"cmd\":\"resume\"}");
        keyframes = 0; points = 0; inFlight = false; state = "init";
    }
    /** Ask the laptop to build the final textured model from this session's keyframes. */
    public void finish(Runnable changed) {
        String preset = mode == Mission.ScanMode.CEPAT ? "fast" : mode == Mission.ScanMode.ULTRA ? "detail" : "balanced";
        sending = false; status = "Meminta laptop membuat model akhir…"; changed.run();
        control.execute(() -> {
            try (Response r = http.newCall(new Request.Builder().url("http://" + host + "/api/live/finalize")
                    .post(RequestBody.create(new JSONObject().put("preset", preset).toString(), JSON)).build()).execute()) {
                String text = r.body() == null ? "" : r.body().string();
                if (!r.isSuccessful()) throw new IllegalStateException(new JSONObject(text).optString("detail", "HTTP " + r.code()));
                JSONObject m = new JSONObject(text); lastJob = m.optString("job_id");
                status = "Laptop memproses model akhir (" + m.optInt("images") + " keyframe, preset " + preset + "). Lihat di laptop.";
            } catch (Exception e) { status = "Model akhir gagal dimulai: " + e.getMessage(); }
            changed.run();
        });
    }
    public String summary() {
        return String.format(java.util.Locale.US, "%s · %s · kirim %d/%d · ack %d ms · laptop %s %.1f fps · %d keyframe · %,d titik",
                connected ? "TERSAMBUNG" : connecting ? "MENYAMBUNG" : "PUTUS", mode.label, acked, sent, ackMs, state, laptopFps, keyframes, points);
    }
    public void disconnect() { sending = false; WebSocket w = socket; socket = null; if (w != null) w.close(1000, "selesai"); connected = false; connecting = false; status = "Laptop diputus"; }
    @Override public void close() { disconnect(); encoder.shutdown(); control.shutdown(); http.dispatcher().executorService().shutdown(); }
}
