package id.naufal.tellotouch.mission;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;
import static org.junit.Assert.*;

/** Replays the square mapping mission with an independent kinematic model, plus the drift guard on field data. */
public final class SquareMissionTest {
    private static final class Drone {
        double x, y, heading, minX, maxX, maxY; int turns; final List<double[]> photos = new ArrayList<>();
        void run(String command) {
            String[] p = command.split(" "); int n = Integer.parseInt(p[1]);
            double h = Math.toRadians(heading), fx = Math.sin(h), fy = Math.cos(h), rx = Math.cos(h), ry = -Math.sin(h);
            switch (p[0]) {
                case "forward" -> { x += fx * n / 100.0; y += fy * n / 100.0; }
                case "back" -> { x -= fx * n / 100.0; y -= fy * n / 100.0; }
                case "right" -> { x += rx * n / 100.0; y += ry * n / 100.0; }
                case "left" -> { x -= rx * n / 100.0; y -= ry * n / 100.0; }
                case "cw" -> { heading = Mission.normalize(heading + n); turns++; }
                case "ccw" -> { heading = Mission.normalize(heading - n); turns++; }
                default -> fail("unexpected " + command);
            }
            minX = Math.min(minX, x); maxX = Math.max(maxX, x); maxY = Math.max(maxY, y);
        }
    }
    private static Drone replay(Mission m) {
        Drone d = new Drone();
        for (Mission.Step s : m.steps) {
            if (s.capture()) { d.photos.add(new double[]{d.x, d.y}); continue; }
            assertTrue("valid SDK command " + s.command, TelloClient.valid(s.command));
            d.run(s.command);
            assertEquals("pose x after " + s.label, d.x, s.x, 1e-6); assertEquals("pose y after " + s.label, d.y, s.y, 1e-6);
            assertEquals("heading after " + s.label, 0, Mission.shortTurn(d.heading, s.heading), 1e-6);
        }
        return d;
    }
    @Test public void everySizeAndModeReturnsToHAfterVisitingAllCorners() {
        for (double[] size : new double[][]{{1, 1}, {3, 3}, {5, 2.5}, {10, 10}, {20, 20}, {7.3, 12.6}})
            for (boolean right : new boolean[]{true, false}) for (boolean turns : new boolean[]{false, true}) {
                double every = 1; Mission m = Mission.square(size[0], size[1], 200, 50, right, turns, every);
                Drone d = replay(m); String c = Arrays.toString(size) + " right=" + right + " turns=" + turns;
                assertEquals(c + " back at H x", 0, d.x, .01); assertEquals(c + " back at H y", 0, d.y, .01);
                assertEquals(c + " ends facing +Y", 0, Mission.shortTurn(d.heading, 0), 1e-9);
                assertEquals(c + " reaches far side", size[0], d.maxY, .01);
                assertEquals(c + " reaches the side", size[1], right ? d.maxX : -d.minX, .01);
                assertEquals(c + " no yaw in slide mode", turns ? 4 : 0, d.turns);
                for (double[] corner : new double[][]{{0, 0}, {0, size[0]}, {(right ? 1 : -1) * size[1], size[0]}, {(right ? 1 : -1) * size[1], 0}})
                    assertTrue(c + " photo at corner " + Arrays.toString(corner), d.photos.stream().anyMatch(p -> Math.hypot(p[0] - corner[0], p[1] - corner[1]) < .01));
                for (int i = 1; i < d.photos.size(); i++) {
                    double gap = Math.hypot(d.photos.get(i)[0] - d.photos.get(i - 1)[0], d.photos.get(i)[1] - d.photos.get(i - 1)[1]);
                    assertTrue(c + " photo spacing " + gap, gap <= every + .011);
                }
                assertEquals(2 * (size[0] + size[1]), m.distanceMeters, 1e-9); assertTrue(m.durationSeconds <= 480);
            }
    }
    @Test public void limitsAreEnforced() {
        for (int bad : new int[]{90, 510}) try { Mission.square(5, 5, bad, 30, true, false, 1); fail("altitude " + bad); } catch (IllegalArgumentException expected) { }
        for (double bad : new double[]{.5, 20.5, Double.NaN}) try { Mission.square(bad, 5, 150, 30, true, false, 1); fail("side " + bad); } catch (IllegalArgumentException expected) { }
        try { Mission.square(20, 20.1, 150, 30, true, false, 1); fail("width"); } catch (IllegalArgumentException expected) { }
        try { Mission.square(20, 20, 150, 10, true, false, 1); fail("80 m at 10 cm/s exceeds 8 min"); } catch (IllegalArgumentException expected) { assertTrue(expected.getMessage(), expected.getMessage().contains("terlalu")); }
        try { Mission.square(20, 25, 150, 50, true, false, 1); fail("side > 20 m"); } catch (IllegalArgumentException expected) { }
        try { Mission.square(5, 5, 150, 30, true, false, .2); fail("photo spacing"); } catch (IllegalArgumentException expected) { }
        assertEquals(500, Mission.square(3, 3, 500, 30, true, false, 1).altitudeCm);
    }

    private static final Pattern LINE = Pattern.compile("\"monotonic_ms\":(\\d+).*\"state\":\"([^\"]*)\"");
    /** The orbit session of 2 Dec hovered ~45 s after "No valid imu": a real still hover must never count as drift. */
    @Test public void driftGuardIgnoresARealHoverAndCatchesASlide() throws Exception {
        List<Telemetry> all = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(getClass().getResourceAsStream("/field_20261202/orbit_no_valid_imu.jsonl"), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) { Matcher m = LINE.matcher(line); if (m.find()) { Telemetry t = Telemetry.parse(m.group(2).replace("\\r\\n", ""), Long.parseLong(m.group(1))); if (t != null) all.add(t); } }
        }
        long from = 5287000, to = 5330000; int windows = 0;
        for (long now = from; now <= to; now += 250) {
            List<Telemetry> recent = new ArrayList<>(); for (Telemetry t : all) if (t.receivedAt > now - 2000 && t.receivedAt <= now) recent.add(t);
            assertFalse("real hover at " + now, MotionCheck.drifting(recent, now)); windows++;
        }
        assertTrue(windows > 100);
        List<Telemetry> slide = new ArrayList<>(), gust = new ArrayList<>();
        for (long t = 0; t <= 2000; t += 100) {
            slide.add(Telemetry.parse("vgx:4;vgy:-1;vgz:0;yaw:0;tof:120;h:120;bat:80;", t));
            gust.add(Telemetry.parse("vgx:" + (t >= 1200 && t <= 1500 ? 5 : 0) + ";vgy:0;vgz:0;yaw:0;tof:120;h:120;bat:80;", t));
        }
        assertTrue("steady 40 cm/s slide is drift", MotionCheck.drifting(slide, 2000));
        assertFalse("a short gust is not", MotionCheck.drifting(gust, 2000));
        assertFalse("no samples is not", MotionCheck.drifting(List.of(), 2000));
    }
}
