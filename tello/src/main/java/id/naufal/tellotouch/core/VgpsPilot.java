package id.naufal.tellotouch.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * VGPS autopilot: flies to positions measured by the drone's own vision positioning (VPS) through RC sticks.
 * Return to home (RTH) and waypoint missions, in the style of the Tello FPV app: climb to a minimum height,
 * turn toward the target, fly there, then land or hover.
 *
 * Control (per 20 Hz tick): position error and VPS velocity are rotated into the body frame with the IMU yaw;
 * pitch/roll = PD on position (velocity damping), limited; yaw = P on heading; throttle = P on height.
 * Safety: no fresh valid VPS -> hover, abort after 2.5 s; a VPS jump, moving away from the target, leaving the
 * geofence or a per-target timeout -> abort and hover. Manual input, Hover, Land and leaving flight cancel it
 * (ControlSession). Independent of Android so it can be tested in a closed loop.
 */
public final class VgpsPilot implements ControlSession.Autopilot {
    /** @param yawDeg heading to hold at this target in the VPS frame, or NaN = face the target while travelling. */
    public record Target(double north, double east, double yawDeg, int heightCm, boolean stop, boolean photo, String label) { }
    public enum Phase { CLIMB, TURN, GO, HOLD, DONE, ABORTED }
    public static final int MAX_RC = 40, YAW_MAX = 50, THROTTLE_MAX = 40;
    public static final double KP = 28, KD = 30, KYAW = 1.2, KZ = .5, STOP_RADIUS = .30, PASS_RADIUS = .60, STOP_SPEED = .25;
    public static final long VPS_STALE_MS = 800, VPS_LOST_MS = 2500, HOLD_MS = 1500, STALL_MS = 15000, CLIMB_MS = 20000, TURN_MS = 15000;
    /** Slowest expected ground speed (m/s) for the travel budget; the stall check catches a drone that stops making progress. */
    public static final double MIN_SPEED = .15;
    public static final double GEOFENCE_M = 60, AWAY_M = 2.0;

    private final Vps.Source source; private final List<Target> targets; private final boolean landAtEnd, rth;
    private final double homeN, homeE; private final int maxRc;
    private Phase phase; private int index; private long phaseAt, lostSince = -1, goStart = -1, progressAt; private double minDist, startDist, progressDist, prevN = Double.NaN, prevE; private long prevAt;
    private int climbCm; private String status = "", outcome; private boolean landRequested, finished;
    private final ArrayDeque<String> photos = new ArrayDeque<>(); private double frozenYaw = Double.NaN;

    private VgpsPilot(Vps.Source source, List<Target> targets, double homeN, double homeE, int climbCm, boolean landAtEnd, boolean rth, int maxRc) {
        this.source = source; this.targets = new ArrayList<>(targets); this.homeN = homeN; this.homeE = homeE; this.climbCm = climbCm;
        this.landAtEnd = landAtEnd; this.rth = rth; this.maxRc = Math.max(10, Math.min(MAX_RC, maxRc));
    }
    /** Return to (homeN, homeE). {@code minHeightCm}: climb to at least this first (0 = keep the current height). */
    public static VgpsPilot rth(Vps.Source source, double homeN, double homeE, int minHeightCm, boolean land, int maxRc) {
        return new VgpsPilot(source, List.of(new Target(homeN, homeE, Double.NaN, -1, true, false, "H")), homeN, homeE, minHeightCm, land, true, maxRc);
    }
    public static VgpsPilot mission(Vps.Source source, List<Target> route, double homeN, double homeE, boolean land, int maxRc) {
        if (route.isEmpty()) throw new IllegalArgumentException("Rute kosong");
        return new VgpsPilot(source, route, homeN, homeE, 0, land, false, maxRc);
    }

    public synchronized Phase phase() { return phase; }
    public synchronized boolean finished() { return finished; }
    public synchronized String status() { return status; }
    public synchronized int index() { return index; }
    public synchronized int size() { return targets.size(); }
    public boolean isRth() { return rth; }
    /** Final message once finished (success or abort); read once. */
    public synchronized String takeOutcome() { String o = outcome; outcome = null; return o; }
    public synchronized boolean takeLand() { boolean l = landRequested; landRequested = false; return l; }
    public synchronized String takePhoto() { return photos.pollFirst(); }
    @Override public synchronized void cancelled(String reason) { if (!finished) end(Phase.ABORTED, reason == null ? (rth ? "RTH dihentikan." : "Misi VGPS dihentikan.") : reason, false); }

    @Override public synchronized Rc command(long now) {
        if (finished) return Rc.ZERO;
        Vps v = source.vps();
        boolean fresh = v != null && v.valid() && now - v.atMs() <= VPS_STALE_MS;
        if (!fresh) {
            if (lostSince < 0) lostSince = now;
            status = "VPS hilang · drone ditahan diam";
            if (now - lostSince > VPS_LOST_MS) end(Phase.ABORTED, "VPS hilang lebih dari " + VPS_LOST_MS / 1000.0 + " detik: permukaan tidak terbaca. Autopilot berhenti, drone hover. Kendalikan manual.", false);
            return Rc.ZERO;
        }
        lostSince = -1;
        if (!Double.isNaN(prevN) && v.atMs() != prevAt) {
            double dt = Math.max(.02, (v.atMs() - prevAt) / 1000.0), jump = Math.hypot(v.north() - prevN, v.east() - prevE);
            if (jump > Math.hypot(v.vNorth(), v.vEast()) * dt * 2 + 1.0) { end(Phase.ABORTED, String.format(Locale.US, "Posisi VPS melompat %.1f m: data tidak bisa dipercaya. Autopilot berhenti, drone hover.", jump), false); return Rc.ZERO; }
        }
        prevN = v.north(); prevE = v.east(); prevAt = v.atMs();
        if (v.distanceTo(homeN, homeE) > GEOFENCE_M) { end(Phase.ABORTED, "Drone lebih dari " + (int) GEOFENCE_M + " m dari H. Autopilot berhenti.", false); return Rc.ZERO; }
        if (phase == null) start(v, now);

        if (phase == Phase.CLIMB) {
            int throttle = throttle(climbCm, v.heightCm());
            status = String.format(Locale.US, "%s · naik ke %.1f m", rth ? "RTH" : "Misi VGPS", climbCm / 100.0);
            if (Math.abs(climbCm - v.heightCm()) <= 15) next(Phase.TURN, now);
            else if (now - phaseAt > CLIMB_MS) { end(Phase.ABORTED, String.format(Locale.US, "Tidak bisa naik ke %.1f m (tinggi %.1f m). Autopilot berhenti, drone hover.", climbCm / 100.0, v.heightCm() / 100.0), false); return Rc.ZERO; }
            return new Rc(0, 0, throttle, 0);
        }
        Target t = targets.get(index);
        double dist = v.distanceTo(t.north(), t.east());
        int holdHeight = t.heightCm() < 0 ? Math.max(climbCm, 0) : t.heightCm();
        int throttle = holdHeight > 0 ? throttle(holdHeight, v.heightCm()) : 0;
        if (phase == Phase.HOLD) {
            status = "Foto · " + t.label();
            if (now - phaseAt >= HOLD_MS) advance(now);
            return new Rc(0, 0, throttle, yawRc(t, v, dist));
        }
        double desiredYaw = desiredYaw(t, v, dist), yawErr = Vps.wrap(desiredYaw - v.yawDeg());
        int yaw = Math.abs(yawErr) < 2 ? 0 : (int) Math.round(clamp(KYAW * yawErr, YAW_MAX));
        if (phase == Phase.TURN) {
            status = String.format(Locale.US, "%s · menghadap tujuan (%.0f°)", label(), yawErr);
            if (Math.abs(yawErr) < 12) next(Phase.GO, now);
            else if (now - phaseAt > TURN_MS) { end(Phase.ABORTED, "Drone tidak berputar menghadap tujuan. Autopilot berhenti, drone hover.", false); return Rc.ZERO; }
            return new Rc(0, 0, throttle, yaw);
        }
        // GO
        minDist = Math.min(minDist, dist);
        if (dist > minDist + AWAY_M) { end(Phase.ABORTED, String.format(Locale.US, "Drone menjauh dari tujuan (%.1f m): angin terlalu kuat atau arah VPS tidak cocok. Autopilot berhenti, drone hover.", dist), false); return Rc.ZERO; }
        if (goStart < 0) { goStart = now; startDist = dist; progressAt = now; progressDist = dist; }
        if (dist < progressDist - .2) { progressDist = dist; progressAt = now; }
        double speed = Math.hypot(v.vNorth(), v.vEast());
        boolean late = now - goStart > 20000 + (long) (startDist / MIN_SPEED * 1000), stalled = now - progressAt > STALL_MS && dist >= STOP_RADIUS;
        if (late || stalled) { end(Phase.ABORTED, String.format(Locale.US, "Tujuan %s tidak tercapai tepat waktu (sisa %.1f m, %.2f m/s; angin atau VPS). Autopilot berhenti, drone hover.", t.label(), dist, speed), false); return Rc.ZERO; }
        boolean arrived = t.stop() ? dist < STOP_RADIUS && speed < STOP_SPEED : dist < PASS_RADIUS;
        if (arrived && (holdHeight <= 0 || Math.abs(holdHeight - v.heightCm()) <= 20)) {
            if (t.photo()) { photos.addLast(t.label()); next(Phase.HOLD, now); return new Rc(0, 0, throttle, 0); }
            advance(now); return Rc.ZERO;
        }
        double h = Math.toRadians(v.yawDeg()), fN = Math.cos(h), fE = Math.sin(h), rN = -Math.sin(h), rE = Math.cos(h);
        double eN = t.north() - v.north(), eE = t.east() - v.east();
        double eF = eN * fN + eE * fE, eR = eN * rN + eE * rE, vF = v.vNorth() * fN + v.vEast() * fE, vR = v.vNorth() * rN + v.vEast() * rE;
        double pitch = KP * eF - KD * vF, roll = KP * eR - KD * vR, mag = Math.hypot(pitch, roll);
        if (mag > maxRc) { pitch *= maxRc / mag; roll *= maxRc / mag; }
        double turnScale = Math.max(0, 1 - Math.abs(yawErr) / 35);
        if (holdHeight > 0 && Math.abs(holdHeight - v.heightCm()) > 60) turnScale = 0; // large height change first
        status = String.format(Locale.US, "%s · %.1f m ke %s", label(), dist, t.label());
        return new Rc((int) Math.round(roll * turnScale), (int) Math.round(pitch * turnScale), throttle, yaw);
    }
    private String label() { return rth ? "RTH" : String.format(Locale.US, "Misi VGPS %d/%d", index + 1, targets.size()); }
    private void start(Vps v, long now) {
        if (rth && climbCm > v.heightCm() + 15) next(Phase.CLIMB, now);
        else { if (rth) climbCm = Math.max(climbCm, v.heightCm()); next(Phase.TURN, now); }
        goStart = -1; minDist = Double.MAX_VALUE;
    }
    private double desiredYaw(Target t, Vps v, double dist) {
        if (!Double.isNaN(t.yawDeg())) return t.yawDeg();
        if (dist > 1.5) { frozenYaw = Double.NaN; return v.bearingTo(t.north(), t.east()); }
        if (Double.isNaN(frozenYaw)) frozenYaw = v.yawDeg();
        return frozenYaw; // close to the target: stop turning, slide the last metre
    }
    private int yawRc(Target t, Vps v, double dist) {
        double err = Vps.wrap(desiredYaw(t, v, dist) - v.yawDeg());
        return Math.abs(err) < 2 ? 0 : (int) Math.round(clamp(KYAW * err, YAW_MAX));
    }
    private int throttle(int targetCm, int heightCm) {
        double dh = targetCm - heightCm;
        return Math.abs(dh) < 10 ? 0 : (int) Math.round(clamp(KZ * dh, THROTTLE_MAX));
    }
    private void advance(long now) {
        index++; frozenYaw = Double.NaN;
        if (index >= targets.size()) {
            if (landAtEnd) { landRequested = true; end(Phase.DONE, rth ? "RTH tiba di H. Mendarat." : "Misi VGPS selesai. Mendarat.", false); }
            else end(Phase.DONE, rth ? "RTH tiba di H. Drone hover." : "Misi VGPS selesai. Drone hover.", false);
            return;
        }
        goStart = -1; minDist = Double.MAX_VALUE; next(Phase.TURN, now);
    }
    private void next(Phase p, long now) { phase = p; phaseAt = now; }
    private void end(Phase p, String why, boolean ignored) { phase = p; finished = true; status = why; outcome = why; }
    private static double clamp(double v, double max) { return Math.max(-max, Math.min(max, v)); }
}
