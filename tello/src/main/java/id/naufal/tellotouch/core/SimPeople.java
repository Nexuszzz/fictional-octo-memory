package id.naufal.tellotouch.core;

import id.naufal.tellotouch.ai.PersonBox;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Simulated person for the training room, seen through a virtual Tello camera (same FOV as {@link FollowController}).
 * Detection is emulated like the real pipeline: one result every {@link #INTERVAL_MS}, describing the scene
 * {@link #LAG_MS} in the past (camera + Wi-Fi + decode + inference), with box jitter, dropped detections and an
 * optional standing distractor. World frame = SimTransport: x right, z forward at start, heading clockwise.
 */
public final class SimPeople {
    public static final long INTERVAL_MS = 200, LAG_MS = 250;
    public static final double WIDTH_M = .45;
    public record Pose(double x, double z, double heading, double height) { }
    /** Walk: start 3.5 m in front of the drone, wait, then a loop with pauses; ~0.7 m/s. */
    private static final double[][] PATH = {{0, 3.5}, {2.5, 5.5}, {3, 8.5}, {0, 9.5}, {-3, 7.5}, {-2.5, 4.5}, {0, 3.5}};
    private static final double WALK_MS = .7, PAUSE_S = 2, START_WAIT_S = 6;

    private final Random random; private final double jitter, dropout;
    private final long lagMs;
    private double[] distractor;
    private long startedAt = -1, lastDetect = Long.MIN_VALUE / 2;
    private final ArrayDeque<long[]> times = new ArrayDeque<>(); private final ArrayDeque<Pose> poses = new ArrayDeque<>();

    public SimPeople() { this(7, .008, .08, LAG_MS); }
    public SimPeople(long seed, double jitter, double dropout, long lagMs) { random = new Random(seed); this.jitter = jitter; this.dropout = dropout; this.lagMs = lagMs; }
    public void distractor(double x, double z) { distractor = new double[]{x, z}; }
    public void start(long now) { startedAt = now; times.clear(); poses.clear(); lastDetect = Long.MIN_VALUE / 2; }
    public boolean started() { return startedAt >= 0; }

    /** Person ground position at {@code now}. */
    public double[] person(long now) {
        double t = Math.max(0, (now - startedAt) / 1000.0) - START_WAIT_S;
        if (t <= 0) return PATH[0].clone();
        double lap = 0; double[] legs = new double[PATH.length - 1];
        for (int i = 0; i < legs.length; i++) { legs[i] = Math.hypot(PATH[i + 1][0] - PATH[i][0], PATH[i + 1][1] - PATH[i][1]) / WALK_MS + PAUSE_S; lap += legs[i]; }
        t %= lap;
        for (int i = 0; i < legs.length; i++) {
            if (t < legs[i]) {
                double walk = legs[i] - PAUSE_S, k = Math.min(1, t / walk);
                return new double[]{PATH[i][0] + (PATH[i + 1][0] - PATH[i][0]) * k, PATH[i][1] + (PATH[i + 1][1] - PATH[i][1]) * k};
            }
            t -= legs[i];
        }
        return PATH[0].clone();
    }
    /** Keep a short pose history so detections can describe the past. Call at >= 20 Hz. */
    public void record(long now, Pose drone) {
        times.addLast(new long[]{now}); poses.addLast(drone);
        while (times.size() > 2 && now - times.peekFirst()[0] > lagMs + 500) { times.removeFirst(); poses.removeFirst(); }
    }
    private Pose poseAt(long at) {
        Pose best = poses.peekLast(); long bestGap = Long.MAX_VALUE;
        java.util.Iterator<long[]> t = times.iterator(); java.util.Iterator<Pose> p = poses.iterator();
        while (t.hasNext()) { long when = t.next()[0]; Pose pose = p.next(); long gap = Math.abs(when - at); if (gap < bestGap) { bestGap = gap; best = pose; } }
        return best;
    }

    /** Exact box of a person at (px, pz) seen from {@code drone}, or null when out of view. */
    public static PersonBox project(Pose drone, double px, double pz, float score) {
        double a = Math.toRadians(drone.heading()), dx = px - drone.x(), dz = pz - drone.z();
        double depth = dx * Math.sin(a) + dz * Math.cos(a), lateral = dx * Math.cos(a) - dz * Math.sin(a);
        if (depth < .4) return null;
        double kx = 2 * depth * Math.tan(Math.toRadians(FollowController.HFOV_DEG / 2)), ky = 2 * depth * Math.tan(Math.toRadians(FollowController.VFOV_DEG / 2));
        double u = .5 + lateral / kx, half = WIDTH_M / 2 / kx;
        double top = .5 - (FollowController.PERSON_HEIGHT_M - drone.height()) / ky, bottom = .5 + drone.height() / ky;
        float l = (float) Math.max(0, u - half), r = (float) Math.min(1, u + half), t = (float) Math.max(0, top), b = (float) Math.min(1, bottom);
        return r - l > .005 && b - t > .02 ? new PersonBox(l, t, r, b, score) : null;
    }

    /** True ground-truth boxes now (for drawing the silhouette). */
    public List<PersonBox> visible(long now, Pose drone) {
        List<PersonBox> out = new ArrayList<>(); double[] p = person(now);
        PersonBox main = project(drone, p[0], p[1], 1); if (main != null) out.add(main);
        if (distractor != null) { PersonBox d = project(drone, distractor[0], distractor[1], 1); if (d != null) out.add(d); }
        return out;
    }
    /** Emulated detector output, or null when it is not time for a new result. frameAt = now (frame on screen). */
    public List<PersonBox> detect(long now) {
        if (startedAt < 0 || poses.isEmpty() || now - lastDetect < INTERVAL_MS) return null;
        lastDetect = now;
        long scene = now - lagMs; Pose drone = poseAt(scene); List<PersonBox> out = new ArrayList<>();
        for (PersonBox b : visible(scene, drone)) {
            if (random.nextDouble() < dropout) continue;
            float j = (float) jitter;
            float l = clamp(b.left() + (float) random.nextGaussian() * j), r = clamp(b.right() + (float) random.nextGaussian() * j);
            float t = clamp(b.top() + (float) random.nextGaussian() * j), bb = clamp(b.bottom() + (float) random.nextGaussian() * j);
            if (r > l && bb > t) out.add(new PersonBox(l, t, r, bb, .55f + .35f * random.nextFloat()));
        }
        return out;
    }
    private static float clamp(float v) { return Math.max(0, Math.min(1, v)); }
}
