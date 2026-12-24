package id.naufal.tellotouch.core;

/** Independent of Android, sockets, and UI. ACK alone never confirms a landing. */
public final class FlightPolicy {
    public enum Phase { GROUNDED, TAKING_OFF, FLYING, LANDING, UNCERTAIN, EMERGENCY }
    private Phase phase = Phase.GROUNDED;
    private boolean armed, sdkReady, foreground = true, landingFailed;
    private Telemetry telemetry;
    private long heartbeat, actionAt, groundedSince = -1;
    private String note = "Simulator siap. Aktifkan kontrol, lalu Take off.";

    public synchronized Phase phase() { return phase; }
    public synchronized boolean armed() { return armed; }
    public synchronized boolean foreground() { return foreground; }
    public synchronized boolean sdkReady() { return sdkReady; }
    public synchronized boolean flightIntent() { return phase != Phase.GROUNDED && phase != Phase.EMERGENCY; }
    public synchronized String note() { return note; }
    public synchronized Telemetry telemetry() { return telemetry; }
    public synchronized void ready(boolean value) { sdkReady = value; if (!value) armed = false; }
    public synchronized void resetConnection() {
        armed = false; sdkReady = false; telemetry = null; landingFailed = false; phase = Phase.GROUNDED; groundedSince = -1;
    }
    public synchronized void heartbeat(long now) { heartbeat = now; }
    public synchronized void foreground(boolean value, long now) { foreground = value; heartbeat = now; if (!value) armed = false; }
    public synchronized void message(String value) { note = value; }
    public synchronized void receive(Telemetry t, long now) {
        telemetry = t;
        if (t.heightCm() > 20 && phase == Phase.GROUNDED) {
            phase = Phase.UNCERTAIN; armed = false; note = "Drone terdeteksi di atas tanah. Gunakan Land.";
        }
        if (phase == Phase.TAKING_OFF && t.heightCm() >= 20) { phase = Phase.FLYING; note = "Terbang. Lepas tombol untuk hover."; }
        if ((phase == Phase.LANDING || phase == Phase.UNCERTAIN) && now - actionAt >= 1000 && t.heightCm() <= 5) {
            if (groundedSince < 0) groundedSince = now;
            if (now - groundedSince >= 600) {
                phase = Phase.GROUNDED; armed = false; groundedSince = -1; note = "Landing terdeteksi dari telemetri. Kontrol terkunci.";
            }
        } else groundedSince = -1;
    }
    public synchronized boolean arm(long now) {
        if (phase != Phase.GROUNDED) { note = "Gunakan Land sebelum mengaktifkan kontrol."; return false; }
        if (!sdkReady || telemetry == null || !telemetry.fresh(now)) { note = "Tunggu koneksi SDK dan telemetri terbaru."; return false; }
        if (telemetry.battery() < 30) { note = "Take off perlu baterai minimal 30%."; return false; }
        if (!foreground) return false;
        armed = !armed; note = armed ? "Kontrol aktif. Tekan Take off untuk mulai." : "Kontrol terkunci."; return armed;
    }
    public synchronized boolean takeoff(long now) {
        if (!armed || phase != Phase.GROUNDED || !sdkReady || telemetry == null || !telemetry.fresh(now) || telemetry.battery() < 30 || !foreground) {
            note = "Aktifkan kontrol; koneksi dan baterai harus siap."; return false;
        }
        phase = Phase.TAKING_OFF; actionAt = now; note = "Take off diminta. Menunggu telemetri."; return true;
    }
    public synchronized boolean land(long now, String reason) {
        if (phase == Phase.GROUNDED || phase == Phase.EMERGENCY || phase == Phase.LANDING) return false;
        phase = Phase.LANDING; armed = false; landingFailed = false; actionAt = now; groundedSince = -1; note = reason; return true;
    }
    public synchronized void emergency() { phase = Phase.EMERGENCY; armed = false; note = "Motor stop darurat dikirim. Periksa drone secara langsung."; }
    public synchronized Rc allowed(Rc requested, long now) {
        if (!foreground || now - heartbeat > 400 || !armed || !sdkReady || phase != Phase.FLYING || telemetry == null || !telemetry.fresh(now)) return Rc.ZERO;
        return requested;
    }
    public synchronized String autoLandReason(long now) {
        if (!flightIntent() || phase == Phase.LANDING || landingFailed) return null;
        if (!foreground || now - heartbeat > 1500) return "Kontrol tidak aktif. Landing diminta.";
        if (telemetry == null || now - telemetry.atMs() > 3000) return "Telemetri terputus. Landing diminta; belum terkonfirmasi.";
        if (telemetry.fresh(now) && telemetry.battery() <= 20) return "Baterai rendah. Landing otomatis diminta.";
        if (phase == Phase.TAKING_OFF && now - actionAt > 15000) return "Take off belum terkonfirmasi. Landing diminta.";
        return null;
    }
    public synchronized boolean sendNeutralWhileLanding(long now) { return phase == Phase.LANDING && now - actionAt < 8000; }
    public synchronized boolean landingExpired(long now) {
        if (phase == Phase.LANDING && now - actionAt > 8000) { phase = Phase.UNCERTAIN; landingFailed = true; note = "Landing belum terkonfirmasi. Periksa drone, lalu Land lagi."; return true; }
        return false;
    }
}
