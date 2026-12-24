package id.naufal.tellotouch.mission;

import java.util.List;

/**
 * Pure decision logic for SDK motion commands whose text reply was lost.
 * The Tello reply carries no request id, so the only independent evidence is telemetry:
 * horizontal speed (vgx/vgy, dm/s), yaw (degrees, clockwise positive) and height h (cm).
 * The caller never repeats a motion unless telemetry shows the drone did not move.
 */
public final class MotionCheck {
    public enum Kind { MOVE, ROTATE, VERTICAL }
    public enum Verdict { DONE, NOT_STARTED, UNCLEAR }
    private MotionCheck() { }

    public static Kind kind(String command) {
        if (command == null) return null;
        String name = command.split(" ")[0];
        switch (name) {
            case "forward": case "back": case "left": case "right": return Kind.MOVE;
            case "cw": case "ccw": return Kind.ROTATE;
            case "up": case "down": return Kind.VERTICAL;
            default: return null;
        }
    }
    public static boolean isMotion(String command) { return kind(command) != null && TelloClient.valid(command); }
    private static int amount(String command) { return Integer.parseInt(command.split(" ")[1]); }

    /** Tello refused a move without starting it (seen 2 Dec right after takeoff): safe to send again once. */
    public static boolean refusedNotStarted(String response) {
        return response != null && response.toLowerCase(java.util.Locale.ROOT).contains("no valid imu");
    }
    public enum Takeoff { AIRBORNE, GROUNDED, UNCLEAR }
    /**
     * Takeoff whose "ok" was lost. Tello hovers ~70-90 cm after takeoff; tof reads ~10 cm on the ground.
     * AIRBORNE needs the last second of samples to be hovering (settled) clearly above the ground.
     */
    public static Takeoff takeoff(List<Telemetry> after, long now) {
        if (after == null || after.isEmpty()) return Takeoff.UNCLEAR;
        Telemetry last = after.get(after.size() - 1);
        boolean up = last.tofCm >= 40 || last.heightCm >= 40;
        if (up && settled(after, now)) return Takeoff.AIRBORNE;
        boolean everUp = false; for (Telemetry t : after) everUp |= t.tofCm >= 30 || t.heightCm >= 30;
        if (!everUp && last.tofCm <= 20 && last.heightCm <= 10) return Takeoff.GROUNDED;
        return Takeoff.UNCLEAR;
    }
    /**
     * 1.14.0 terrain guard. Between commands the Tello should hover still. When its downward vision positioning
     * cannot read the ground (water, glossy or single-colour floor, repeated tiles, tree tops, dark, above ~6 m)
     * or the wind is stronger than it can hold, it slides away instead. True when every sample of the last
     * {@link #DRIFT_WINDOW_MS} reports >= {@link #DRIFT_CM_S} horizontal speed (at least 4 samples).
     */
    public static boolean drifting(List<Telemetry> recent, long now) {
        int n = 0;
        for (Telemetry t : recent) {
            if (now - t.receivedAt > DRIFT_WINDOW_MS) continue;
            if (horizontalCmS(t) < DRIFT_CM_S) return false;
            n++;
        }
        return n >= 4;
    }
    public static final long DRIFT_WINDOW_MS = 1500, DRIFT_IDLE_MS = 1200;
    public static final double DRIFT_CM_S = 30;
    /** Seconds the drone must hover after takeoff before the first move: Tello rejects moves sent at once. */
    public static final long AFTER_TAKEOFF_MIN_MS = 1500, AFTER_TAKEOFF_MAX_MS = 4000;

    /**
     * Expected duration x1.5 plus 3 s, at least expected + 2 s, bounded to 5-12 s.
     * The upper bound stays below Tello's 15 s no-command auto-land, leaving time for the telemetry check.
     */
    public static int timeoutMs(String command, int speedCmS) {
        int n = amount(command); double expected;
        switch (kind(command)) {
            case MOVE: expected = n * 1000.0 / Math.max(10, speedCmS); break;
            case VERTICAL: expected = n * 1000.0 / 20; break;
            default: expected = n * 1000.0 / 45; break;
        }
        long value = Math.max(Math.round(expected + 2000), Math.round(expected * 1.5 + 3000));
        return (int) Math.max(5000, Math.min(12000, value));
    }

    private static double horizontalCmS(Telemetry t) { return Math.hypot(t.vx, t.vy) * 10; }

    /** True when the last second of telemetry shows a hovering, non-rotating drone. */
    public static boolean settled(List<Telemetry> after, long now) {
        int recent = 0, minYaw = Integer.MAX_VALUE, maxYaw = Integer.MIN_VALUE;
        for (Telemetry t : after) {
            if (now - t.receivedAt > 1000) continue;
            recent++;
            if (horizontalCmS(t) > 10 || Math.abs(t.vz) > 1) return false;
            minYaw = Math.min(minYaw, t.yaw); maxYaw = Math.max(maxYaw, t.yaw);
        }
        return recent >= 3 && maxYaw - minYaw <= 3;
    }

    /** @param before last telemetry received before the command was sent; @param after telemetry received since. */
    public static Verdict verdict(String command, Telemetry before, List<Telemetry> after) {
        if (before == null || after == null || after.isEmpty() || !isMotion(command)) return Verdict.UNCLEAR;
        int n = amount(command); Telemetry last = after.get(after.size() - 1);
        switch (kind(command)) {
            case MOVE: {
                double travelled = 0, movingMs = 0; Telemetry previous = before;
                for (Telemetry t : after) {
                    double dt = Math.max(0, Math.min(1000, t.receivedAt - previous.receivedAt)) / 1000.0;
                    double speed = horizontalCmS(previous);
                    travelled += speed * dt; if (speed >= 15) movingMs += dt * 1000;
                    previous = t;
                }
                if (travelled >= .5 * n && movingMs >= 500) return Verdict.DONE;
                if (travelled < .2 * n && movingMs < 300) return Verdict.NOT_STARTED;
                return Verdict.UNCLEAR;
            }
            case ROTATE: {
                double expected = command.startsWith("cw ") ? n : -n;
                double turned = Mission.shortTurn(Mission.normalize(before.yaw), Mission.normalize(last.yaw));
                if (Math.abs(turned - expected) <= Math.max(15, .25 * n)) return Verdict.DONE;
                if (Math.abs(turned) < Math.max(5, .15 * n)) return Verdict.NOT_STARTED;
                return Verdict.UNCLEAR;
            }
            default: {
                double expected = command.startsWith("up ") ? n : -n, climbed = last.heightCm - before.heightCm;
                if (Math.abs(climbed - expected) <= Math.max(15, .4 * n)) return Verdict.DONE;
                if (Math.abs(climbed) < 10) return Verdict.NOT_STARTED;
                return Verdict.UNCLEAR;
            }
        }
    }
}
