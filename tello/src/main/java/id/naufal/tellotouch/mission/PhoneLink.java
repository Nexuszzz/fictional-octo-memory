package id.naufal.tellotouch.mission;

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
 * Link between the Halo Drone server (a phone call) and this app, over mobile data.
 *
 * Server to app: {"type":"beat"} every second and {"type":"do","id":7,"cmd":"forward 100","say":3}
 *   ("say" counts spoken sentences, for the three-meter limit).
 * App to server: {"type":"state",...}, {"type":"done","id":7,"ok":true,"why":""} and, after a "look", one JPEG frame.
 *
 * Nothing is flown before the operator on site has pressed Izinkan, and that permission ends at every landing.
 * When the beat stops for four seconds the drone lands, whatever the reason.
 * No Android classes here, so the whole behaviour is tested on a computer. Every method runs on {@code thread}.
 */
public final class PhoneLink implements AutoCloseable {
    public static final long SILENCE_MS = 4000, STATE_MS = 500, MAX_FRAME_AGE_MS = 1000;
    /** A normal Tello landing answers within about five seconds. */
    private static final long LAND_AGAIN_MS = 8000, LAND_WAIT_MS = 25000;

    /** What the flight service offers. All calls and callbacks happen on the same thread. */
    public interface Flight {
        State state();
        void run(String command, Result result);
        /** Land now, also in the middle of a step. */
        void land(String why);
        void picture(Picture result);
        void changed();
    }
    public interface Result { void done(boolean ok, String why); }
    public interface Picture { void done(byte[] jpeg, long ageMs, String why); }
    public static final class State {
        public boolean sim, connected, airborne;
        public int height, battery;
        public String status = "";
    }

    private final Flight flight;
    private final Executor thread;
    private final LongSupplier clock;
    private OkHttpClient http;
    private Request request;
    private WebSocket socket;
    private boolean wanted, open, armed, mine, busy, landing;
    private long lastBeat, lastState, nextTry, landSince, landAsked;
    private int lastId, sentence, used, landId;
    private double x, y;
    private int heading;
    private String sent = "";
    public String status = "Belum tersambung ke server";

    public PhoneLink(Flight flight, Executor thread, LongSupplier clock) { this.flight = flight; this.thread = thread; this.clock = clock; }

    public boolean wanted() { return wanted; }
    public boolean online() { return open && clock.getAsLong() - lastBeat < SILENCE_MS; }
    public boolean armed() { return armed; }
    /** True from a takeoff by phone until the drone is on the ground again. */
    public boolean flying() { return mine; }

    /** The address must be encrypted; only this phone itself may be reached without TLS. */
    public static String address(String text) {
        String s = text == null ? "" : text.trim().replaceFirst("^(https|wss)://", "").replaceFirst("/.*$", "");
        return s.matches("[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(:\\d+)?") ? "https://" + s + "/drone" : null;
    }

    public void connect(OkHttpClient client, String url, String token) {
        disconnect();
        http = client; wanted = true; nextTry = 0; status = "Menghubungi server…";
        request = new Request.Builder().url(url).header("Authorization", "Bearer " + token).build();
        dial();
    }
    /** Mobile data moved to another network: dial again there. The four-second watch keeps running meanwhile. */
    public void network(OkHttpClient client) {
        http = client; if (!wanted) return;
        WebSocket old = socket; socket = null; open = false; if (old != null) old.cancel();
        dial();
    }
    private void dial() {
        nextTry = clock.getAsLong() + 2000;
        socket = http.newWebSocket(request, new WebSocketListener() {
            @Override public void onOpen(WebSocket w, Response r) { on(w, () -> {
                open = true; lastBeat = clock.getAsLong(); lastId = 0; sent = ""; status = "Tersambung ke server"; report(); flight.changed();
            }); }
            @Override public void onMessage(WebSocket w, String text) { on(w, () -> heard(text)); }
            @Override public void onClosing(WebSocket w, int code, String reason) { w.close(1000, null); on(w, () -> lost(code == 1008 ? "Server menolak token" : "Server menutup koneksi")); }
            @Override public void onFailure(WebSocket w, Throwable t, Response r) { on(w, () -> lost(r != null && (r.code() == 401 || r.code() == 403) ? "Server menolak token" : "Server tidak terjangkau")); }
        });
    }
    /** Run on our thread, and only for the socket in use. */
    private void on(WebSocket from, Runnable action) { thread.execute(() -> { if (from == socket) action.run(); }); }
    private void lost(String why) {
        open = false; socket = null; status = why; nextTry = clock.getAsLong() + 2000;
        flight.changed();
    }
    public void disconnect() {
        if (mine && flight.state().airborne) land("Tautan telepon diputus operator");
        wanted = false; open = false; armed = false; status = "Belum terhubung ke server";
        WebSocket w = socket; socket = null; if (w != null) w.close(1000, null);
    }
    @Override public void close() { disconnect(); }

    // ---- permission ------------------------------------------------------------------------------------------

    /** The operator on site presses Izinkan. @return null, or why it is not possible now. */
    public String allow() {
        State s = flight.state();
        if (!online()) return "Server belum tersambung.";
        if (!s.connected) return "Sambungkan Tello dulu.";
        if (s.airborne) return "Drone masih di udara.";
        if (s.battery < PhoneGuard.MIN_TAKEOFF_BATTERY) return "Baterai minimal " + PhoneGuard.MIN_TAKEOFF_BATTERY + "%.";
        armed = true; report(); return null;
    }
    public void revoke() {
        armed = false;
        if (mine && flight.state().airborne) land("Izin dicabut operator");
        report();
    }

    // ---- the watch: call this a few times per second -----------------------------------------------------------

    public void tick() {
        long now = clock.getAsLong(); State s = flight.state();
        boolean silent = now - lastBeat > SILENCE_MS;
        if (mine && !s.airborne && !busy) { mine = false; armed = false; landing = false; } // permission ends at every landing
        if (!mine && (s.airborne || !s.connected)) armed = false; // flown by hand, or no drone: ask the operator again
        if (landId != 0 && (!s.airborne || now - landAsked > LAND_WAIT_MS)) { int id = landId; landId = 0; done(id, !s.airborne, s.airborne ? "no_answer" : "", -1); }
        if (silent && mine && !landing) land("Server diam lebih dari 4 detik; drone mendarat");
        if (silent && !mine) armed = false;
        if (landing && s.airborne && now - landSince > LAND_AGAIN_MS) land("Mendarat diminta ulang");
        if (wanted && open && silent) { WebSocket w = socket; lost("Server diam"); if (w != null) w.cancel(); }
        if (wanted && socket == null && now >= nextTry) dial();
        if (open && (now - lastState >= STATE_MS)) report();
    }
    private void land(String why) {
        landing = true; armed = false; landSince = clock.getAsLong();
        flight.land(why);
    }
    private void report() {
        if (!open || socket == null) return;
        State s = flight.state(); lastState = clock.getAsLong();
        try {
            socket.send(new JSONObject().put("type", "state").put("sim", s.sim).put("connected", s.connected).put("armed", armed)
                    .put("airborne", s.airborne).put("height", s.height).put("battery", s.battery).put("status", s.status).toString());
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    // ---- commands ----------------------------------------------------------------------------------------------

    private void heard(String text) {
        JSONObject m;
        try { m = new JSONObject(text); } catch (JSONException broken) { return; }
        lastBeat = clock.getAsLong();
        if (!"do".equals(m.optString("type"))) return;
        int id = m.optInt("id");
        if (id <= lastId) return; // never fly the same request twice
        lastId = id;
        String command = m.optString("cmd");
        if (command.equals("land")) { landCommand(id); return; }
        int say = m.optInt("say");
        if (say != sentence) { sentence = say; used = 0; }
        if (busy || landing) { done(id, false, "busy", -1); return; }
        State s = flight.state();
        String verdict = PhoneGuard.check(command, new PhoneGuard.Pose(s.airborne, s.battery, s.height, x, y, heading), used);
        if (!verdict.equals(PhoneGuard.OK)) { done(id, false, verdict, -1); return; }
        if (command.equals("look")) { look(id); return; }
        if (!armed || s.airborne && !mine) { done(id, false, "not_armed", -1); return; }
        if (!s.connected) { done(id, false, "drone_off", -1); return; }
        if (command.equals("takeoff")) { mine = true; x = y = 0; heading = 0; }
        if (PhoneGuard.isMove(PhoneGuard.name(command))) used += PhoneGuard.amount(command);
        busy = true;
        flight.run(command, (ok, why) -> {
            busy = false;
            if (ok && !command.equals("takeoff")) {
                PhoneGuard.Pose p = PhoneGuard.move(command, new PhoneGuard.Pose(true, 0, 0, x, y, heading));
                x = p.x; y = p.y; heading = p.heading;
            }
            report(); done(id, ok, why, -1);
        });
    }
    private void landCommand(int id) {
        State s = flight.state();
        if (!s.airborne && !busy) { done(id, true, "", -1); return; }
        if (!mine) { done(id, false, "not_armed", -1); return; } // the operator is flying by hand
        landId = id; landAsked = clock.getAsLong(); land("Mendarat diminta lewat telepon"); report();
    }
    private void look(int id) {
        busy = true; WebSocket asked = socket;
        flight.picture((jpeg, age, why) -> {
            busy = false;
            if (asked != socket) return;
            boolean fresh = jpeg != null && age >= 0 && age <= MAX_FRAME_AGE_MS;
            done(id, fresh, fresh ? "" : jpeg == null ? why : "old_frame", fresh ? age : -1);
            if (fresh) socket.send(ByteString.of(jpeg));
        });
    }
    private void done(int id, boolean ok, String why, long age) {
        if (socket == null) return;
        try {
            JSONObject m = new JSONObject().put("type", "done").put("id", id).put("ok", ok).put("why", why == null ? "" : why);
            if (age >= 0) m.put("age", age);
            socket.send(m.toString());
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }
}
