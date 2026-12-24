package id.naufal.tellotouch.core;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** 20 Hz worker, independent of rendering. No queued movement commands. */
public final class ControlSession implements AutoCloseable {
    public static final int MIN_SPEED = 1, MAX_SPEED = 100;
    public final FlightPolicy policy = new FlightPolicy();
    public final InputState input = new InputState();
    private final ScheduledExecutorService loop = Executors.newSingleThreadScheduledExecutor();
    private final ScheduledExecutorService connector = Executors.newSingleThreadScheduledExecutor();
    private final LongSupplier clock;
    private volatile Transport transport;
    private volatile int speed = 25;
    private volatile Rc output = Rc.ZERO;
    private volatile boolean connecting, closed;
    private long lastTick;
    private volatile long lastLandSend;
    private volatile int landSends;
    private long lastVideoRefresh = -1_000_000;

    public ControlSession(LongSupplier clock) {
        this.clock = clock; policy.heartbeat(clock.getAsLong());
        // Do not catch up cached/background ticks as a burst of stale packets.
        loop.scheduleWithFixedDelay(this::tick, 0, 50, TimeUnit.MILLISECONDS);
    }
    public boolean simulator() { Transport t = transport; return t == null || t.simulator(); }
    public Transport transport() { return transport; }
    public Rc output() { return output; }
    public int speed() { return speed; }
    /** RC stick magnitude for all four axes, not physical speed in cm/s. */
    public void speed(int value) { speed = Math.max(MIN_SPEED, Math.min(MAX_SPEED, value)); }
    public boolean connecting() { return connecting; }
    public void heartbeat() { policy.heartbeat(clock.getAsLong()); }
    public void foreground(boolean active) {
        input.clear(); policy.foreground(active, clock.getAsLong());
        if (!active) land("Aplikasi kehilangan fokus. Landing diminta.");
    }
    public synchronized boolean connect(Transport next) {
        if (closed || policy.flightIntent() || connecting) { next.close(); policy.message("Landing dahulu sebelum mengganti koneksi."); return false; }
        input.clear(); policy.resetConnection(); policy.message("Menyiapkan koneksi...");
        Transport previous = transport; transport = next; if (previous != null) previous.close();
        connecting = true;
        connector.execute(() -> {
            try {
                next.connect(new Transport.Listener() {
                    public void telemetry(Telemetry t) {
                        if (transport != next) return;
                        policy.receive(t, clock.getAsLong());
                        java.util.function.Consumer<Telemetry> tap = telemetryTap; if (tap != null) tap.accept(t);
                    }
                    public void message(String value) { if (transport == next) policy.message(value); }
                });
                if (transport == next && !closed) {
                    policy.ready(true); policy.message(next.simulator() ? "Simulator siap. Aktifkan kontrol, lalu Take off." : "SDK tersambung. Tunggu telemetri, lalu aktifkan kontrol.");
                    if (!next.simulator() && !policy.foreground()) next.send("streamoff");
                }
            } catch (Exception e) { next.close(); policy.ready(false); policy.message("Koneksi gagal: " + e.getMessage()); }
            finally { connecting = false; }
        });
        return true;
    }
    /**
     * 1.15.2: a key that changes the stick vector is sent at once (one extra tick), not at the next 50 ms tick.
     * Measured on the POCO: touch -> RC went from 62 ms to the input pipeline alone (~25 ms).
     */
    public void key(String source, InputState.Key key, boolean down) {
        Rc before = input.vector(speed); input.set(source, key, down);
        if (!before.equals(input.vector(speed)) && !closed) {
            try { loop.execute(this::tick); } catch (java.util.concurrent.RejectedExecutionException ignored) { }
        }
    }
    public void video(boolean active) {
        Transport current = transport;
        if (closed || connecting || current == null || current.simulator() || !policy.sdkReady()) return;
        loop.execute(() -> { if (transport == current) send(active ? "streamon" : "streamoff"); });
    }
    /**
     * Ask the drone to (re)start its stream, serialized with RC packets, without a sleep on the 20 Hz worker.
     * 1.8.5: only "streamon". "streamoff" stopped a stream that was often still flowing and added a
     * multi-second black gap before the first new keyframe; "streamon" on a running stream is harmless.
     */
    public synchronized boolean refreshVideo() {
        Transport current = transport; long now = clock.getAsLong();
        if (closed || connecting || current == null || current.simulator() || !policy.sdkReady()
                || !policy.foreground() || now - lastVideoRefresh < 6000) return false;
        lastVideoRefresh = now;
        loop.execute(() -> {
            if (!closed && transport == current && policy.sdkReady() && policy.foreground()) send("streamon");
        });
        return true;
    }
    /**
     * Automatic RC source (follow-me, VGPS RTH / mission). It only ever replaces a neutral stick: FlightPolicy still gates every packet,
     * and a held movement key, Hover, Land, emergency or leaving flight cancels it at once.
     */
    public interface Autopilot { Rc command(long now); void cancelled(String reason); }
    /** Every telemetry sample is also passed here (follow-me uses the yaw history), even before it starts. */
    private volatile java.util.function.Consumer<Telemetry> telemetryTap;
    public void telemetryTap(java.util.function.Consumer<Telemetry> tap) { telemetryTap = tap; }
    private volatile Autopilot autopilot;
    public Autopilot autopilot() { return autopilot; }
    public void autopilot(Autopilot value) { Autopilot old = autopilot; autopilot = value; if (old != null && old != value) old.cancelled(null); }
    public void cancelAutopilot(String reason) { Autopilot a = autopilot; autopilot = null; if (a != null) a.cancelled(reason); }
    public void clearInput() { cancelAutopilot("Hover diminta; autopilot (ikuti / RTH / misi VGPS) dihentikan."); input.clear(); loop.execute(() -> send(Rc.ZERO.command())); }
    /** Mengaktifkan status kontrol (arming) agar tombol takeoff dan gerak bisa digunakan. */
    public void arm() { input.clear(); policy.arm(clock.getAsLong()); }
    /** Mengirim perintah lepas landas ("takeoff") ke DJI Tello bila kondisi pra-terbang terpenuhi. */
    public void takeoff() {
        input.clear();
        if (policy.takeoff(clock.getAsLong())) loop.execute(() -> {
            if (policy.phase() == FlightPolicy.Phase.TAKING_OFF) send("takeoff");
        });
    }
    /** Membatalkan autopilot, menetralkan stik (rc 0 0 0 0), lalu mengirim perintah mendarat ("land"). */
    public void land(String reason) {
        input.clear(); cancelAutopilot(null);
        if (policy.land(clock.getAsLong(), reason)) {
            lastLandSend = clock.getAsLong(); landSends = 1;
            loop.execute(() -> {
                if (policy.phase() == FlightPolicy.Phase.LANDING) { send(Rc.ZERO.command()); send("land"); }
            });
        }
    }
    /** Mematikan motor secara darurat ("emergency") sekaligus membatalkan seluruh input/autopilot. */
    public void emergency() {
        input.clear(); cancelAutopilot(null); policy.emergency(); loop.execute(() -> send("emergency"));
    }
    private void send(String command) {
        Transport t = transport;
        if (t != null) try { t.send(command); } catch (Exception e) { policy.message("Pengiriman gagal. Periksa koneksi: " + e.getMessage()); }
    }
    /**
     * Loop kendali utama 20 Hz (berjalan setiap 50 ms):
     * Membaca input sentuh manual (yang selalu mengalahkan autopilot bila digerakkan),
     * mengecek batas keamanan FlightPolicy, lalu mengirim vektor "rc a b c d" ke Tello.
     */
    private void tick() {
        if (closed) return;
        try {
            long now = clock.getAsLong(); double dt = lastTick == 0 ? .05 : Math.min(.2, (now - lastTick) / 1000.0); lastTick = now;
            Transport t = transport; if (t != null) t.step(now, dt);
            String reason = policy.autoLandReason(now); if (reason != null) land(reason);
            Rc manual = input.vector(speed), wanted = manual; Autopilot auto = autopilot;
            if (auto != null) {
                if (manual.moving()) cancelAutopilot("Kontrol manual mengambil alih; autopilot dihentikan.");
                else if (policy.phase() != FlightPolicy.Phase.FLYING || !policy.armed()) cancelAutopilot("Autopilot dihentikan: drone tidak dalam kondisi terbang.");
                else wanted = auto.command(now);
            }
            output = policy.allowed(wanted, now);
            FlightPolicy.Phase p = policy.phase();
            if (p == FlightPolicy.Phase.FLYING || p == FlightPolicy.Phase.TAKING_OFF || policy.sendNeutralWhileLanding(now)) send(output.command());
            if (p == FlightPolicy.Phase.LANDING && landSends < 3 && now - lastLandSend > 1500) { send("land"); lastLandSend = now; landSends++; }
            policy.landingExpired(now);
        } catch (Exception e) { input.clear(); policy.message("Kontrol dihentikan: " + e.getMessage()); land("Gangguan kontrol. Landing diminta."); }
    }
    public synchronized void close() {
        closed = true; input.clear(); cancelAutopilot(null); Transport t = transport; if (t != null) t.close();
        loop.shutdownNow(); connector.shutdownNow();
    }
}
