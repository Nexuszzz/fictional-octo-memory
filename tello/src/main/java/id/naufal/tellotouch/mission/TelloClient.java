package id.naufal.tellotouch.mission;

import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** Serialized SDK UDP commands. Motion is NEVER retried after a timeout:
 * Tello responses have no request ID, so execution/position is then uncertain. */
public final class TelloClient implements AutoCloseable {
    public interface Binder { void bind(DatagramSocket socket) throws IOException; }
    public interface Listener { void state(Telemetry state); void event(String message); }
    public interface Result { void done(boolean ok, String response); }
    /** Prefix of the response passed to {@link Result} when the drone did not reply in time. */
    public static final String NO_REPLY = "Balasan tidak pasti";
    /** A reply was lost: the next transaction first re-synchronises with a query whose answer cannot be "ok". */
    private volatile boolean uncertain;
    private final InetAddress host;
    private final int commandPort, localPort, statePort;
    private final Binder binder;
    private final Listener listener;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private DatagramSocket commands, states;
    private volatile boolean closed, ready, busy;
    private volatile int generation;
    public volatile long lastCommandAt;
    public TelloClient(String host, int port, int localPort, int statePort, Binder binder, Listener listener) throws UnknownHostException {
        this.host = InetAddress.getByName(host); this.commandPort = port; this.localPort = localPort; this.statePort = statePort;
        this.binder = binder; this.listener = listener;
    }
    public static long now() { return System.nanoTime() / 1_000_000; }
    public boolean ready() { return ready && !closed; }
    public boolean busy() { return busy; }
    public void connect(Result callback) {
        worker.execute(() -> {
            try {
                if (closed) return;
                commands = socket(localPort); commands.connect(host, commandPort); commands.setSoTimeout(250);
                states = socket(statePort); states.setSoTimeout(300);
                Thread reader = new Thread(this::readStates, "tello-state"); reader.setDaemon(true); reader.start();
                String response = exchange("command", 6000, generation);
                ready = response.equals("ok");
                callback.done(ready, ready ? "SDK tersambung" : response);
            } catch (Exception error) { ready = false; callback.done(false, error.getMessage()); }
        });
    }
    private DatagramSocket socket(int port) throws IOException {
        DatagramSocket result = new DatagramSocket(null);
        try { result.setReuseAddress(false); result.bind(new InetSocketAddress(port)); binder.bind(result); return result; }
        catch (IOException | RuntimeException error) { result.close(); throw error; }
    }
    public void send(String command, int timeoutMs, Result callback) {
        if (!valid(command)) { callback.done(false, "Perintah di luar batas aplikasi"); return; }
        final int token = generation;
        worker.execute(() -> {
            if (!ready() || token != generation) { callback.done(false, "Koneksi tidak siap; sambungkan ulang"); return; }
            busy = true;
            try {
                if (uncertain && !resync(token)) {
                    if (token == generation) { ready = false; callback.done(false, "Drone tidak menjawab setelah balasan hilang; sambungkan ulang"); }
                    return;
                }
                String response = exchange(command, timeoutMs, token);
                if (token == generation) callback.done(response.equals("ok"), response);
            } catch (Exception error) {
                if (token == generation) {
                    // Keep the session: the caller decides from telemetry. A late "ok" for this
                    // command can no longer acknowledge another one, because resync() runs first.
                    uncertain = true;
                    callback.done(false, NO_REPLY + ": " + error.getMessage() + ". Perintah tidak diulang otomatis.");
                }
            } finally { busy = false; }
        });
    }
    private String exchange(String command, int timeoutMs, int token) throws IOException {
        // Drain only before a new transaction. A timeout ends the session rather than
        // allowing a late response to acknowledge a different motion command.
        byte[] buffer = new byte[1024]; commands.setSoTimeout(1);
        try { while (true) commands.receive(new DatagramPacket(buffer, buffer.length)); }
        catch (SocketTimeoutException drained) { commands.setSoTimeout(250); }
        byte[] request = command.getBytes(StandardCharsets.US_ASCII);
        commands.send(new DatagramPacket(request, request.length)); lastCommandAt = now();
        long deadline = now() + timeoutMs;
        while (!closed && token == generation && now() < deadline) {
            DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
            try {
                commands.receive(reply);
                String answer = new String(reply.getData(), 0, reply.getLength(), StandardCharsets.US_ASCII).trim();
                if (!answer.isEmpty()) return answer;
            } catch (SocketTimeoutException wait) { /* bounded wait; cancellation checked every250 ms */ }
        }
        throw new SocketTimeoutException("timeout/cancel " + command);
    }
    /**
     * After a lost reply, ask "battery?" and read until a NUMERIC answer arrives. Any late "ok"/"error"
     * belonging to the earlier command is consumed here, so it cannot be mistaken for the next reply.
     */
    private boolean resync(int token) {
        for (int attempt = 0; attempt < 3 && !closed && token == generation; attempt++) {
            try {
                long deadline = now() + 1500;
                String answer = exchange("battery?", 1500, token);
                while (true) {
                    if (answer.matches("\\d{1,3}")) { uncertain = false; return true; }
                    if (now() >= deadline) break;
                    answer = await(deadline, token); // the late reply of the old command; keep reading
                }
            } catch (IOException retry) { /* next attempt */ }
        }
        return false;
    }
    private String await(long deadline, int token) throws IOException {
        byte[] buffer = new byte[1024];
        while (!closed && token == generation && now() < deadline) {
            DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
            try {
                commands.receive(reply);
                String answer = new String(reply.getData(), 0, reply.getLength(), StandardCharsets.US_ASCII).trim();
                if (!answer.isEmpty()) return answer;
            } catch (SocketTimeoutException wait) { }
        }
        throw new SocketTimeoutException("timeout/cancel resync");
    }
    public boolean uncertain() { return uncertain; }
    private void readStates() {
        byte[] buffer = new byte[2048];
        while (!closed && states != null && !states.isClosed()) {
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                states.receive(packet);
                if (!packet.getAddress().equals(host)) continue;
                Telemetry state = Telemetry.parse(new String(packet.getData(), 0, packet.getLength(), StandardCharsets.US_ASCII), now());
                if (state != null) listener.state(state);
            } catch (SocketTimeoutException wait) { }
            catch (IOException error) { if (!closed) listener.event("Telemetri berhenti: " + error.getMessage()); break; }
        }
    }
    /** Interrupt the current transaction and send a landing request, not an ACK claim. */
    public boolean landNow() {
        generation++; ready = false;
        if (commands == null || commands.isClosed()) return false;
        byte[] bytes = "land".getBytes(StandardCharsets.US_ASCII);
        try {
            commands.send(new DatagramPacket(bytes, bytes.length));
            Thread repeats = new Thread(() -> {
                for (int n = 0; n < 2 && !closed; n++) {
                    try { Thread.sleep(180); commands.send(new DatagramPacket(bytes, bytes.length)); }
                    catch (Exception stopped) { break; }
                }
            }, "tello-land"); repeats.setDaemon(true); repeats.start(); return true;
        } catch (IOException unavailable) { return false; }
    }
    public static boolean valid(String command) {
        if (command == null) return false;
        if (command.equals("command") || command.equals("takeoff") || command.equals("land") || command.equals("streamon") || command.equals("streamoff") || command.equals("battery?")) return true;
        String[] p = command.split(" "); if (p.length != 2) return false;
        try {
            int n = Integer.parseInt(p[1]);
            switch (p[0]) {
                case "forward": case "back": case "left": case "right": case "up": case "down": return n >= 20 && n <= 100;
                case "cw": case "ccw": return n >= 1 && n <= 180;
                case "speed": return n >= 10 && n <= 50;
                default: return false;
            }
        } catch (NumberFormatException invalid) { return false; }
    }
    @Override public void close() {
        closed = true; ready = false; generation++;
        if (commands != null) commands.close(); if (states != null) states.close(); worker.shutdownNow();
    }
}
