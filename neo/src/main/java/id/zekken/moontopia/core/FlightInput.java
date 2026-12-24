package id.zekken.moontopia.core;

/**
 * Fresh flight input with lock-free safety, 250 ms deadman TTL, smooth touch ramp/slew-rate filter
 * (eliminating bang-bang jerks on WASDRF/Yaw), and gentle cubic expo on analog gamepad sticks.
 */
public final class FlightInput {
    public static final long INPUT_TTL_MS = 250;
    /** Tolerates a concurrent Binder-thread heartbeat timestamped slightly after worker tick() sampled now(). */
    private static final long CROSS_THREAD_SKEW_MS = 50;
    private static final double ANALOG_DEADZONE = 0.08;
    private static final double RAMP_UP_PER_SEC = 7.5;    // ~133 ms smooth ramp-up from 0 -> 1.0 of gain
    private static final double RAMP_DOWN_PER_SEC = 28.0; // ~35 ms crisp stop when key released

    private boolean enabled, foreground;
    private long touchedAt, analogAt, yawAt;
    private String keys = "";
    private double touchYaw = 0;
    private double[] analog = new double[4];
    private double[] smoothed = new double[4];
    private long lastSmoothAt = 0;
    private double gain = .25;

    public synchronized void foreground(boolean yes) {
        foreground = yes;
        if (!yes) lock();
    }

    public synchronized void enable() {
        if (foreground) {
            enabled = true;
            keys = "";
            touchYaw = 0;
            analog = new double[4];
            smoothed = new double[4];
            touchedAt = 0;
            analogAt = 0;
            yawAt = 0;
            lastSmoothAt = 0;
        }
    }

    public synchronized void lock() {
        enabled = false;
        keys = "";
        touchYaw = 0;
        analog = new double[4];
        smoothed = new double[4];
        touchedAt = 0;
        analogAt = 0;
        yawAt = 0;
        lastSmoothAt = 0;
    }

    /** Instant zero without disabling armed control (used for Neutral button & transient focus pause). */
    public synchronized void instantNeutral(long now) {
        keys = "";
        touchYaw = 0;
        analog = new double[4];
        smoothed = new double[4];
        lastSmoothAt = now;
        if (enabled()) {
            touchedAt = now;
            yawAt = now;
        }
    }

    public synchronized boolean enabled() {
        return enabled && foreground;
    }

    private static boolean withinTtl(long at, long now) {
        return at > 0 && (at - now) <= CROSS_THREAD_SKEW_MS && (now - at) <= INPUT_TTL_MS;
    }

    /** Includes neutral UI heartbeats; freshness never enables disabled input. */
    public synchronized boolean fresh(long now) {
        long latest = Math.max(touchedAt, Math.max(analogAt, yawAt));
        return enabled() && withinTtl(latest, now);
    }

    public synchronized void update(String pressed, long now) {
        if (!enabled()) return;
        keys = pressed == null ? "" : pressed.toUpperCase(java.util.Locale.ROOT).replaceAll("[^WASDRF]", "");
        touchedAt = now;
    }

    /** Updates screen/keyboard yaw (-1 left, 0 neutral, +1 right) independently of WASDRF. */
    public synchronized void updateTouchYaw(double yaw, long now) {
        if (!enabled()) return;
        touchYaw = Double.isFinite(yaw) ? Math.max(-1, Math.min(1, yaw)) : 0;
        yawAt = now;
    }

    /** Updates analog gamepad axes: [roll, pitch, throttle, yaw] in [-1, 1] with deadzone + cubic expo. */
    public synchronized void updateAnalog(double roll, double pitch, double throttle, double yaw, long now) {
        if (!enabled()) return;
        analog = new double[]{deadzone(roll), deadzone(pitch), deadzone(throttle), deadzone(yaw)};
        analogAt = now;
    }

    public synchronized void gain(double v) {
        if (Double.isFinite(v)) gain = Math.max(.1, Math.min(.6, v));
    }

    public synchronized double currentGain() {
        return gain;
    }

    /** Instantaneous raw normalized axes (used by UI meter & deterministic tests). */
    public synchronized double[] sample(long now) {
        if (!enabled()) return new double[4];
        boolean analogFresh = withinTtl(analogAt, now);
        if (analogFresh && (Math.abs(analog[0]) > 0 || Math.abs(analog[1]) > 0 || Math.abs(analog[2]) > 0 || Math.abs(analog[3]) > 0)) {
            double norm = Math.max(1, Math.hypot(analog[0], analog[1]));
            return new double[]{
                    analog[0] / norm * gain,
                    analog[1] / norm * gain,
                    analog[2] * gain,
                    analog[3] * gain
            };
        }
        boolean keyFresh = withinTtl(touchedAt, now) && !keys.isEmpty();
        boolean yawFresh = withinTtl(yawAt, now) && Math.abs(touchYaw) > 0;
        if (!keyFresh && !yawFresh) return new double[4];
        double roll = keyFresh ? axis('D', 'A') : 0, pitch = keyFresh ? axis('W', 'S') : 0, thr = keyFresh ? axis('R', 'F') : 0;
        double norm = Math.max(1, Math.hypot(roll, pitch));
        return new double[]{roll / norm * gain, pitch / norm * gain, thr * gain, yawFresh ? touchYaw * gain : 0};
    }

    /**
     * Smoothly ramped stick vector for the 20 Hz flight uplink:
     * - Analog gamepad sticks pass directly with precision expo (zero artificial lag)
     * - Digital touch buttons ramp smoothly upward (~133 ms) and drop crisply (~35 ms) to prevent jerky flight
     * - Expired TTL or disabled input snaps cleanly toward zero (instant zero when disabled)
     */
    public synchronized double[] flightSample(long now) {
        if (!enabled()) {
            smoothed = new double[4];
            lastSmoothAt = 0;
            return new double[4];
        }
        boolean analogFresh = withinTtl(analogAt, now);
        if (analogFresh && (Math.abs(analog[0]) > 0 || Math.abs(analog[1]) > 0 || Math.abs(analog[2]) > 0 || Math.abs(analog[3]) > 0)) {
            double r = expo(analog[0]), p = expo(analog[1]), thr = expo(analog[2]), y = expo(analog[3]);
            double norm = Math.max(1, Math.hypot(r, p));
            smoothed = new double[]{r / norm * gain, p / norm * gain, thr * gain, y * gain};
            lastSmoothAt = now;
            return smoothed.clone();
        }
        double[] target = sample(now);
        // If TTL expired (no fresh heartbeat), snap immediately to zero for strict deadman failsafe.
        if (!fresh(now)) {
            smoothed = new double[4];
            lastSmoothAt = now;
            return new double[4];
        }
        double dt = lastSmoothAt == 0 || now <= lastSmoothAt ? 0.05 : Math.min(0.15, (now - lastSmoothAt) / 1000.0);
        lastSmoothAt = now;
        for (int i = 0; i < 4; i++) {
            double cur = smoothed[i], dst = target[i];
            boolean decelerating = Math.abs(dst) < Math.abs(cur) || (dst * cur < 0);
            double maxStep = (decelerating ? RAMP_DOWN_PER_SEC : RAMP_UP_PER_SEC) * gain * dt;
            if (Math.abs(dst - cur) <= maxStep) {
                smoothed[i] = dst;
            } else {
                smoothed[i] = cur + Math.signum(dst - cur) * maxStep;
            }
            if (Math.abs(smoothed[i]) < 1e-4 && dst == 0) smoothed[i] = 0;
        }
        return smoothed.clone();
    }

    private static double expo(double v) {
        return 0.72 * v + 0.28 * v * v * v;
    }

    private static double deadzone(double v) {
        if (!Double.isFinite(v)) return 0;
        double clamped = Math.max(-1, Math.min(1, v));
        if (Math.abs(clamped) < ANALOG_DEADZONE) return 0;
        return Math.signum(clamped) * (Math.abs(clamped) - ANALOG_DEADZONE) / (1.0 - ANALOG_DEADZONE);
    }

    private int axis(char positive, char negative) {
        return (keys.indexOf(positive) >= 0 ? 1 : 0) - (keys.indexOf(negative) >= 0 ? 1 : 0);
    }
}
