package id.skom.drone.share;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Sends what the operator sees to the control room, so that people far away can watch.
 *
 * App to server: hello, then {"type":"state",...} twice per second and, while somebody watches, JPEG pictures.
 * Server to app: {"type":"room","code":..}, {"type":"viewers","n":..}, "got" for every picture, "beat" every second and
 * {"type":"ask","what":"left"}: a wish of a viewer, shown to the operator.
 *
 * This link has no way to fly: it knows nothing about flight commands. No Android classes here, so it is tested on a
 * computer. Every method runs on {@code thread}.
 */
final class CameraShare {
    static final long GAP_MS = 120, STATE_MS = 500, SILENCE_MS = 6000, RETRY_MS = 2000, OLD_MS = 1000, GRAB_MS = 1500, NO_CAMERA_MS = 120_000;
    /** At most this many pictures are under way. On a weak network pictures are skipped instead of arriving late. */
    static final int UNDER_WAY = 2, BEST = 70, WORST = 30;
    private static final Map<String, String> ASKS = Map.ofEntries(Map.entry("left", "geser kiri"), Map.entry("right", "geser kanan"), Map.entry("forward", "maju"), Map.entry("back", "mundur"),
            Map.entry("up", "naik"), Map.entry("down", "turun"), Map.entry("turn_left", "putar kiri"), Map.entry("turn_right", "putar kanan"), Map.entry("hold", "tahan di sini"),
            Map.entry("land", "mendarat"), Map.entry("photo", "ambil foto"), Map.entry("point", "lihat titik ini"));

    /** The video of the flight screen in front. */
    interface Camera {
        /** A number that changes with every new video picture; 0 before the first one. */
        long frame();
        /** Milliseconds since that picture. */
        long age();
        void picture(int quality, Picture result);
        JSONObject state();
    }
    interface Picture { void done(byte[] jpeg); }
    interface Screen {
        /** @param x,y the spot in the picture from 0 to 1, or -1 without one */
        void asked(String text, float x, float y);
        void changed();
    }

    private final Screen screen;
    private final Executor thread;
    private final LongSupplier clock;
    private OkHttpClient http;
    private Request request;
    private WebSocket socket;
    private Camera camera;
    private String drone = "", secret = "";
    private boolean wanted, open, grabbing;
    private long heardAt, stateAt, sentAt, nextTry, cameraAt, grabAt, lastFrame, lag = -1;
    private int ticket;
    private final ArrayDeque<Long> underWay = new ArrayDeque<>();
    String status = "Kamera tidak dibagikan", code = "";
    int viewers, quality = 55;
    long bytes;

    CameraShare(Screen screen, Executor thread, LongSupplier clock) { this.screen = screen; this.thread = thread; this.clock = clock; }

    boolean wanted() { return wanted; }
    boolean live() { return wanted && open && !code.isEmpty(); }

    /** The address must be encrypted. @return null when it is not an address */
    static String address(String text) {
        String s = text == null ? "" : text.trim().replaceFirst("^(https|wss)://", "").replaceFirst("/.*$", "");
        return s.matches("[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(:\\d+)?") ? "https://" + s + "/share" : null;
    }

    void start(OkHttpClient client, String url, String token, String kind) {
        stop("");
        http = client; wanted = true; drone = kind; secret = code = ""; bytes = 0; quality = 55; cameraAt = clock.getAsLong();
        request = new Request.Builder().url(url).header("Authorization", "Bearer " + token).build();
        status = "Menghubungi server…"; dial();
    }
    /** Mobile data moved to another network: the same room again over the new one. */
    void network(OkHttpClient client) {
        http = client; if (!wanted) return;
        WebSocket old = socket; lost(status); if (old != null) old.cancel();
        dial();
    }
    void stop(String why) {
        WebSocket w = socket; socket = null; wanted = open = false; viewers = 0; code = ""; underWay.clear(); status = why;
        if (w != null) { w.send("{\"type\":\"stop\"}"); w.close(1000, null); }
        screen.changed();
    }
    void camera(Camera value) { camera = value; lastFrame = 0; grabbing = false; ticket++; }

    private void dial() {
        nextTry = clock.getAsLong() + RETRY_MS;
        socket = http.newWebSocket(request, new WebSocketListener() {
            @Override public void onOpen(WebSocket w, Response r) { on(w, () -> {
                open = true; heardAt = clock.getAsLong(); underWay.clear();
                w.send(json("type", "hello", "drone", drone, "code", code, "secret", secret));
            }); }
            @Override public void onMessage(WebSocket w, String text) { on(w, () -> heard(text)); }
            @Override public void onClosing(WebSocket w, int why, String reason) { w.close(1000, null); on(w, () -> {
                if (why == 1008) stop("Server menolak token"); else lost("Server menutup koneksi, mencoba lagi…");
            }); }
            @Override public void onFailure(WebSocket w, Throwable t, Response r) { on(w, () -> {
                if (r != null && (r.code() == 401 || r.code() == 403)) stop("Server menolak token"); else lost("Server tidak terjangkau, mencoba lagi…");
            }); }
        });
    }
    private void on(WebSocket from, Runnable action) { thread.execute(() -> { if (from == socket) action.run(); }); }
    private void lost(String why) { open = false; socket = null; viewers = 0; underWay.clear(); status = why; nextTry = clock.getAsLong() + RETRY_MS; screen.changed(); }

    private void heard(String text) {
        JSONObject m;
        try { m = new JSONObject(text); } catch (JSONException broken) { return; }
        heardAt = clock.getAsLong();
        switch (m.optString("type")) {
            case "room": code = m.optString("code"); secret = m.optString("secret"); status = "Kamera dibagikan"; screen.changed(); break;
            case "viewers": viewers = m.optInt("n"); screen.changed(); break;
            case "got":
                if (underWay.isEmpty()) break;
                lag = heardAt - underWay.poll();
                quality = Math.max(WORST, Math.min(BEST, quality + (lag > 700 ? -8 : lag < 350 ? 2 : 0)));
                break;
            case "ask": {
                String wish = ASKS.get(m.optString("what"));
                if (wish == null) break;
                boolean spot = m.optString("what").equals("point");
                screen.asked("Penonton minta: " + wish, spot ? (float) m.optDouble("x", -1) : -1, spot ? (float) m.optDouble("y", -1) : -1);
                break;
            }
            default: break;
        }
    }

    /** Call this about 25 times per second while sharing. */
    void tick() {
        if (!wanted) return;
        long now = clock.getAsLong();
        boolean fresh = camera != null && camera.frame() != 0 && camera.age() < OLD_MS;
        if (fresh) cameraAt = now;
        else if (now - cameraAt > NO_CAMERA_MS) { stop("Berhenti dibagikan: kamera mati 2 menit"); return; }
        if (open && now - heardAt > SILENCE_MS) { WebSocket w = socket; lost("Server diam, mencoba lagi…"); if (w != null) w.cancel(); }
        if (socket == null && now >= nextTry) dial();
        if (!live()) return;
        if (now - stateAt >= STATE_MS) {
            stateAt = now;
            JSONObject s = camera == null ? new JSONObject() : camera.state();
            try { s.put("type", "state"); if (lag >= 0) s.put("lag", lag); } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
            socket.send(s.toString());
        }
        if (grabbing && now - grabAt > GRAB_MS) { grabbing = false; ticket++; } // the screen went away in the middle of a copy
        if (viewers == 0 || !fresh || grabbing || camera.frame() == lastFrame || now - sentAt < GAP_MS || underWay.size() >= UNDER_WAY) return;
        grabbing = true; grabAt = sentAt = now; lastFrame = camera.frame();
        final int mine = ++ticket; final WebSocket to = socket;
        camera.picture(quality, jpeg -> {
            if (mine != ticket) return;
            grabbing = false;
            if (jpeg == null || to != socket || !open) return;
            underWay.add(now); bytes += jpeg.length;
            to.send(ByteString.of(jpeg));
        });
    }
    private static String json(Object... pairs) {
        JSONObject m = new JSONObject();
        try { for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], pairs[i + 1]); } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        return m.toString();
    }
}
