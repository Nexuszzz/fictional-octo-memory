package id.naufal.tellotouch.mission;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** Replays every SDK command with an independent kinematic model (x right, y forward, heading cw from +Y). */
public final class StraightScanTest {
    private static final class Drone {
        double x, y, heading, upCm, maxForward; int moves, turns;
        void run(String command) {
            String[] p = command.split(" "); int n = Integer.parseInt(p[1]);
            double h = Math.toRadians(heading), fx = Math.sin(h), fy = Math.cos(h), rx = Math.cos(h), ry = -Math.sin(h);
            switch (p[0]) {
                case "forward" -> { x += fx * n / 100.0; y += fy * n / 100.0; moves++; }
                case "back" -> { x -= fx * n / 100.0; y -= fy * n / 100.0; moves++; }
                case "right" -> { x += rx * n / 100.0; y += ry * n / 100.0; moves++; }
                case "left" -> { x -= rx * n / 100.0; y -= ry * n / 100.0; moves++; }
                case "cw" -> { heading = Mission.normalize(heading + n); turns++; }
                case "ccw" -> { heading = Mission.normalize(heading - n); turns++; }
                case "up" -> upCm += n;
                case "down" -> upCm -= n;
                default -> fail("unexpected " + command);
            }
            maxForward = Math.max(maxForward, y);
        }
    }
    private static Drone replay(Mission m, List<double[]> photoPoses) {
        Drone d = new Drone();
        for (Mission.Step s : m.steps) {
            if (s.capture()) { photoPoses.add(new double[]{d.x, d.y, d.heading, d.upCm}); continue; }
            assertTrue("invalid SDK command " + s.command, TelloClient.valid(s.command));
            d.run(s.command);
            assertEquals("pose bookkeeping x after " + s.label, d.x, s.x, 1e-6);
            assertEquals("pose bookkeeping y after " + s.label, d.y, s.y, 1e-6);
            assertEquals("pose bookkeeping heading after " + s.label, 0, Mission.shortTurn(d.heading, s.heading), 1e-6);
        }
        return d;
    }

    @Test public void straightOutAndBackReturnsHomeForEveryDistance() {
        for (double meters : new double[]{1, 1.5, 3.7, 10, 22.3, 30}) for (boolean face : new boolean[]{false, true}) {
            Mission m = Mission.straight(meters, 150, 30, face); List<double[]> photos = new ArrayList<>();
            Drone d = replay(m, photos);
            assertEquals(meters + "m return x", 0, d.x, .005); assertEquals(meters + "m return y", 0, d.y, .005);
            assertEquals("ends facing +Y", 0, Mission.shortTurn(d.heading, 0), 1e-9);
            assertEquals("reaches the far end", meters, d.maxForward, .005);
            assertEquals(3, photos.size()); assertEquals(meters, photos.get(1)[1], .005);
            assertEquals(face ? 2 : 0, d.turns); assertEquals(150, m.altitudeCm);
            assertEquals(2 * meters, m.distanceMeters, 1e-9); assertTrue(m.durationSeconds <= 480);
        }
    }
    @Test public void straightAltitudeAndLimitsAreEnforced() {
        for (int cm : new int[]{100, 250, 375, 500}) assertEquals(cm, Mission.straight(5, cm, 30, false).altitudeCm);
        for (double bad : new double[]{0.5, 30.5, Double.NaN}) try { Mission.straight(bad, 150, 30, false); fail("distance " + bad); } catch (IllegalArgumentException expected) { }
        for (int bad : new int[]{90, 510}) try { Mission.straight(5, bad, 30, false); fail("altitude " + bad); } catch (IllegalArgumentException expected) { }
        try { Mission.straight(30, 150, 10, false); fail("too slow for 60 m"); } catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("terlalu lama")); }
    }
    /** FlightService climbs to altitudeCm with "up" commands of at most 100 cm, starting from Tello's takeoff height. */
    @Test public void climbToFiveMetersUsesValidCommands() {
        int from = 80, target = Mission.straight(5, 500, 30, false).altitudeCm, delta = target - from, total = 0;
        while (Math.abs(delta) >= 20) { int amount = Math.min(100, Math.abs(delta)); assertTrue(TelloClient.valid("up " + amount)); total += amount; delta -= amount; }
        assertEquals(target - from, total);
    }

    @Test public void scanOrbitsAlwaysFacingTheObjectAndReturnsHome() {
        for (Mission.ScanMode mode : Mission.ScanMode.values()) for (double radius : new double[]{1.5, 2, 3}) {
            Mission m; try { m = Mission.scan(mode, radius, 120, 30); } catch (IllegalArgumentException tooLong) { assertTrue(mode + " r=" + radius, mode == Mission.ScanMode.ULTRA && radius > 2); continue; }
            List<double[]> photos = new ArrayList<>(); Drone d = replay(m, photos);
            assertEquals(mode + " photos", mode.rings * (mode.stops + 1), photos.size());
            for (double[] pose : photos) {
                double toCenter = Math.toDegrees(Math.atan2(0 - pose[0], radius - pose[1]));
                assertEquals(mode + " r=" + radius + " camera faces object", 0, Mission.shortTurn(pose[2], toCenter), 2.5);
                assertEquals(mode + " stays on the circle", radius, Math.hypot(pose[0], pose[1] - radius), .03);
            }
            assertEquals(mode + " returns to H x", 0, d.x, .05); assertEquals(mode + " returns to H y", 0, d.y, .05);
            assertEquals((mode.rings - 1) * Mission.SCAN_RING_STEP_CM, d.upCm, 1e-9);
            assertSame(mode, m.scanMode); assertTrue(m.durationSeconds <= 480);
        }
    }
    @Test public void scanRejectsTooCloseOrUnreachable() {
        try { Mission.scan(Mission.ScanMode.ULTRA, 0.5, 120, 30); fail("radius"); } catch (IllegalArgumentException expected) { }
        try { Mission.scan(Mission.ScanMode.SEIMBANG, 2, 300, 30); fail("altitude"); } catch (IllegalArgumentException expected) { }
        assertEquals(30, Mission.scan(Mission.ScanMode.CEPAT, 2, 120, 50).speed); // capped for sharp frames
    }
}
