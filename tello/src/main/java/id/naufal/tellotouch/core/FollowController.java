package id.naufal.tellotouch.core;

import id.naufal.tellotouch.ai.PersonBox;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;

/**
 * Follow-me: turns person boxes from the camera into RC yaw (face the person) and pitch (keep distance).
 * No roll, and no throttle: the Tello holds its own height, and closing a height loop over ~250 ms of Wi-Fi lag
 * oscillates. Independent of Android so it can be tested in a closed loop.
 *
 * Latency: a box shows the scene ~{@link #CAMERA_DELAY_MS} before {@code frameAt}. While the drone turns, the old
 * picture is wrong by exactly the turn made since. The person is therefore tracked as a direction in the world
 * (drone yaw from telemetry at that moment + angle in the picture), so the drone's own turning does not feed back
 * through the delay. Without recent yaw telemetry (FPV protocol) it does not steer at all.
 * An alpha-beta filter predicts direction and log box height (distance) to the present. A short gap holds a reduced
 * command; a longer gap hovers and only turns slowly toward the last side; then following ends.
 * The target is the person picked at start; later boxes must fall inside a gate around the prediction.
 * ControlSession runs this only while armed and flying; any manual key cancels it.
 */
public final class FollowController {
    public enum State { OFF, SEARCHING, TRACKING, PREDICTING, LOST }
    /** Tello: 82.6° diagonal FOV, 4:3 picture -> 70.1° x 55.6°. */
    public static final double HFOV_DEG = 70.1, VFOV_DEG = 55.6, PERSON_HEIGHT_M = 1.7;
    public static final double[] DISTANCES_M = {2.5, 3.5, 5.0};
    public static final long CAMERA_DELAY_MS = 200, PREDICT_MS = 450, LOST_MS = 1500, GIVE_UP_MS = 6000, SEARCH_MS = 5000;
    public static final int YAW_MAX = 60, FORWARD_MAX = 45, BACK_MAX = 25, SLEW_PER_TICK = 8, SEARCH_YAW = 20;
    static final double KP_YAW = 2.0, KF_YAW = .6, KP_DIST = 100, KD_DIST = 60, YAW_DEADBAND_DEG = 2, DIST_DEADBAND = .07, FACE_FOR_FORWARD_DEG = 14;
    static final double GATE_DEG = 13, GATE_GROW_DEG = 18, REACQUIRE_GATE_DEG = 30, GATE_LOG_H = .45, ALPHA = .55, BETA = .2, VB_MAX = 60, VS_MAX = .8;
    static final long LEAD_MS = 300, YAW_MAX_AGE_MS = 1000;
    private static final double TAN_HALF_H = Math.tan(Math.toRadians(HFOV_DEG / 2)), TAN_HALF_V = Math.tan(Math.toRadians(VFOV_DEG / 2));

    private State state = State.OFF;
    private double targetM = DISTANCES_M[1];
    // b = person direction (deg, world if yaw known, else picture), s = ln(box height); both at scene time tAt
    private double b, vb, s, vs; private long tAt, seenAt, startedAt;
    private boolean clippedTop, clippedBottom; private double lastSide;
    private int lastYaw, lastPitch;
    private String status = "Ikuti orang: OFF", ended;
    private final ArrayDeque<double[]> yaws = new ArrayDeque<>(); private double unwrapped;

    public synchronized State state() { return state; }
    public synchronized boolean active() { return state != State.OFF; }
    public synchronized String status() { return status; }
    /** Follow-me needs recent yaw telemetry (SDK mode and simulator report it; the FPV protocol does not). */
    public synchronized boolean hasYaw(long now) { return !yaws.isEmpty() && now - (long) yaws.peekLast()[0] <= YAW_MAX_AGE_MS; }
    /** Set when following stopped on its own (target gone); read once by the UI. */
    public synchronized String takeEnded() { String e = ended; ended = null; return e; }
    public synchronized double targetM() { return targetM; }
    public synchronized void targetM(double meters) { targetM = Math.max(DISTANCES_M[0], Math.min(DISTANCES_M[DISTANCES_M.length - 1], meters)); }
    /** Estimated distance to the followed person from the filtered box height (NaN if not tracking). */
    public synchronized double distanceM() { return state == State.TRACKING || state == State.PREDICTING ? distance(Math.exp(s)) : Double.NaN; }
    public static double distance(double boxHeight) { return PERSON_HEIGHT_M / (Math.max(.01, boxHeight) * 2 * TAN_HALF_V); }
    public static double boxHeight(double meters) { return PERSON_HEIGHT_M / (meters * 2 * TAN_HALF_V); }
    /** Picture x (0..1) -> angle from the camera axis, degrees, positive right. */
    public static double angle(double x) { return Math.toDegrees(Math.atan((x - .5) * 2 * TAN_HALF_H)); }

    /** Drone yaw from telemetry (clockwise degrees, any wrap). Keeps ~1.5 s of history. */
    public synchronized void yaw(long at, int degrees) {
        double[] last = yaws.peekLast();
        if (last == null) unwrapped = degrees; else unwrapped += ((degrees - wrap(last[2])) % 360 + 540) % 360 - 180;
        yaws.addLast(new double[]{at, unwrapped, degrees});
        while (yaws.size() > 2 && at - yaws.peekFirst()[0] > 1500) yaws.removeFirst();
    }
    private static double wrap(double d) { return ((d % 360) + 540) % 360 - 180; }
    /** Unwrapped yaw at {@code at} (interpolated; extrapolated up to 300 ms), or NaN without recent telemetry. */
    private double yawAt(long at) {
        if (yaws.isEmpty() || at - yaws.peekLast()[0] > YAW_MAX_AGE_MS) return Double.NaN;
        double[] prev = null;
        for (double[] y : yaws) {
            if (y[0] >= at) {
                if (prev == null) return y[1];
                double k = (at - prev[0]) / Math.max(1, y[0] - prev[0]); return prev[1] + (y[1] - prev[1]) * k;
            }
            prev = y;
        }
        double[] last = yaws.peekLast(), before = null;
        for (double[] y : yaws) { if (y == last) break; before = y; }
        if (before == null || last[0] - before[0] < 1) return last[1];
        double rate = (last[1] - before[1]) / (last[0] - before[0]);
        return last[1] + rate * Math.min(300, at - last[0]);
    }

    public synchronized void start(long now) {
        state = State.SEARCHING; startedAt = now; seenAt = now; lastYaw = lastPitch = 0; ended = null; lastSide = 0;
        status = "Ikuti: mencari orang di tengah kamera…";
    }
    public synchronized void stop(String reason) {
        if (state == State.OFF) return;
        state = State.OFF; lastYaw = lastPitch = 0; status = reason == null ? "Ikuti orang: OFF" : reason;
    }

    /** New detector result. {@code frameAt} is when the frame was shown on the phone. */
    public synchronized void observe(List<PersonBox> boxes, long frameAt, long now) {
        if (state == State.OFF || boxes == null || now - frameAt > 1000 || now < frameAt) return;
        long scene = frameAt - CAMERA_DELAY_MS;
        if (scene <= tAt && state != State.SEARCHING) return;
        double heading = yawAt(scene);
        if (Double.isNaN(heading)) return; // no recent yaw telemetry: do not steer from a picture we cannot place
        PersonBox best = null; double bestCost = Double.MAX_VALUE;
        if (state == State.SEARCHING) {
            for (PersonBox p : boxes) { // the person the user is looking at: central and large
                double h = p.bottom() - p.top(), cost = Math.abs(cx(p) - .5) - h * .5;
                if (h > .08 && cost < bestCost) { bestCost = cost; best = p; }
            }
            if (best == null) return;
            b = heading + angle(cx(best)); s = Math.log(height(best)); vb = vs = 0; tAt = scene;
        } else {
            double dt = Math.max(0, Math.min(LEAD_MS, scene - tAt)) / 1000.0, pb = b + vb * dt, ps = s + vs * dt;
            double unseen = Math.min(1, (now - seenAt) / 1000.0);
            double gate = state == State.LOST ? REACQUIRE_GATE_DEG : GATE_DEG + GATE_GROW_DEG * unseen;
            for (PersonBox p : boxes) {
                double db = Math.abs(heading + angle(cx(p)) - pb), ds = Math.abs(Math.log(height(p)) - ps);
                if (db > gate || ds > GATE_LOG_H) continue;
                double cost = db / gate + ds / GATE_LOG_H;
                if (cost < bestCost) { bestCost = cost; best = p; }
            }
            if (best == null) return;
            double dtReal = Math.max(.05, (scene - tAt) / 1000.0);
            double rb = heading + angle(cx(best)) - pb, rs = Math.log(height(best)) - ps;
            b = pb + ALPHA * rb; s = ps + ALPHA * rs;
            vb = clamp(vb + BETA * rb / dtReal, -VB_MAX, VB_MAX); vs = clamp(vs + BETA * rs / dtReal, -VS_MAX, VS_MAX);
            if (state == State.LOST) vb = vs = 0;
            tAt = scene;
        }
        clippedTop = best.top() < .02; clippedBottom = best.bottom() > .98;
        lastSide = Math.signum(cx(best) - .5);
        seenAt = now; state = State.TRACKING;
    }

    /** RC to send now (called by the 20 Hz control loop). ZERO unless tracking. */
    public synchronized Rc command(long now) {
        if (state == State.OFF) return Rc.ZERO;
        long gap = now - seenAt;
        if (state == State.SEARCHING) {
            if (now - startedAt > SEARCH_MS) end("Ikuti berhenti: tidak ada orang di kamera. Drone hover.");
            return slew(0, 0);
        }
        if (gap > GIVE_UP_MS) { end("Ikuti berhenti: orang tidak terlihat " + GIVE_UP_MS / 1000 + " detik. Drone hover."); return slew(0, 0); }
        if (gap > LOST_MS) {
            // Hover in place and turn slowly toward the side where the person was last seen (rotation only).
            state = State.LOST; status = "Ikuti: orang hilang · drone diam di tempat, menoleh mencari";
            return slew((int) Math.round(lastSide * SEARCH_YAW), 0);
        }
        if (gap > PREDICT_MS) state = State.PREDICTING;
        double heading = yawAt(now);
        if (Double.isNaN(heading)) { status = "Ikuti: telemetri arah (yaw) terputus · hover"; return slew(0, 0); }
        double ahead = Math.max(0, Math.min(LEAD_MS, now - tAt)) / 1000.0;
        double ex = wrap(b + vb * ahead - heading), h = Math.exp(s + vs * ahead), d = distance(h);
        lastSide = Math.signum(ex);
        double yaw = Math.abs(ex) < YAW_DEADBAND_DEG ? 0 : KP_YAW * ex + KF_YAW * vb;
        double ed = Math.log(d / targetM);
        // d(ln d)/dt = -vs: the damping/lead term reacts to the person walking away or closer.
        double pitch = Math.abs(ed) < DIST_DEADBAND && Math.abs(vs) < .15 ? 0 : KP_DIST * ed - KD_DIST * vs;
        if (pitch > 0) pitch *= clamp(1 - Math.abs(ex) / FACE_FOR_FORWARD_DEG, 0, 1); // forward only while facing the person
        if (clippedTop || clippedBottom) pitch = Math.min(pitch, 0);                  // a cut box understates closeness
        if (clippedTop && clippedBottom) pitch = -BACK_MAX;                           // far too close
        if (state == State.PREDICTING) { yaw *= .6; pitch = Math.min(pitch, 0) * .5; }
        status = String.format(Locale.US, "Ikuti: %s · jarak ~%.1f m (target %.1f m)", state == State.PREDICTING ? "memprediksi" : "mengunci orang", d, targetM);
        return slew((int) Math.round(clamp(yaw, -YAW_MAX, YAW_MAX)), (int) Math.round(clamp(pitch, -BACK_MAX, FORWARD_MAX)));
    }
    private void end(String why) { state = State.OFF; status = why; ended = why; lastYaw = lastPitch = 0; }
    private Rc slew(int yaw, int pitch) {
        if (state == State.OFF) { lastYaw = lastPitch = 0; return Rc.ZERO; }
        lastYaw += clamp(yaw - lastYaw, -SLEW_PER_TICK, SLEW_PER_TICK);
        lastPitch += clamp(pitch - lastPitch, -SLEW_PER_TICK, SLEW_PER_TICK);
        return new Rc(0, lastPitch, 0, lastYaw);
    }
    private static double cx(PersonBox p) { return (p.left() + p.right()) / 2; }
    private static double height(PersonBox p) { return Math.max(.01, p.bottom() - p.top()); }
    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
