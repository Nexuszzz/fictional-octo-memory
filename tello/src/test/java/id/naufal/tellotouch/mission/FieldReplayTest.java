package id.naufal.tellotouch.mission;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;
import static org.junit.Assert.*;

/** Replays the POCO field sessions of 2 Dec 2026 (TelloTouch 1.12.0, real Tello) against the 1.12.1 decisions. */
public final class FieldReplayTest {
    private static final Pattern LINE = Pattern.compile("\"monotonic_ms\":(\\d+).*\"state\":\"([^\"]*)\"");
    private static List<Telemetry> load(String name) throws Exception {
        List<Telemetry> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(FieldReplayTest.class.getResourceAsStream("/field_20261202/" + name), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                Matcher m = LINE.matcher(line); if (!m.find()) continue;
                Telemetry t = Telemetry.parse(m.group(2).replace("\\r\\n", ""), Long.parseLong(m.group(1))); if (t != null) out.add(t);
            }
        }
        return out;
    }
    private static List<Telemetry> between(List<Telemetry> all, long from, long to) {
        List<Telemetry> out = new ArrayList<>(); for (Telemetry t : all) if (t.receivedAt > from && t.receivedAt <= to) out.add(t); return out;
    }

    /** Sisir area: takeoff sent at 5139952, the drone hovered at tof 70-98 cm, "ok" never came, the app landed at 5160043. */
    @Test public void sisirTakeoffWasAirborneAlthoughTheReplyWasLost() throws Exception {
        List<Telemetry> all = load("sisir_takeoff_no_reply.jsonl"); long sent = 5139952;
        assertTrue("field data present", all.size() > 50);
        assertEquals("on the ground before takeoff", MotionCheck.Takeoff.GROUNDED, MotionCheck.takeoff(between(all, sent - 1500, sent), sent));
        // 1.12.1 judges after the 8 s reply wait (+ up to 4 s): the field telemetry says airborne -> continue instead of landing.
        long decide = -1;
        for (long now = sent + 8000; now <= sent + 12000; now += 250) if (MotionCheck.takeoff(between(all, sent, now), now) == MotionCheck.Takeoff.AIRBORNE) { decide = now; break; }
        assertTrue("airborne verdict within the judging window", decide > 0);
        for (long now = sent + 250; now < sent + 2000; now += 250)
            assertNotEquals("not airborne while still climbing", MotionCheck.Takeoff.AIRBORNE, MotionCheck.takeoff(between(all, sent, now), now));
        // the board was hot during this session
        assertTrue(all.get(0).tempHigh >= 90);
    }
    /** Orbit: takeoff ok at 5285809, "up 40" sent at once was refused with "error No valid imu", drone hovered. */
    @Test public void orbitWouldHaveWaitedForAStableHoverAndRetried() throws Exception {
        List<Telemetry> all = load("orbit_no_valid_imu.jsonl"); long ok = 5285809;
        assertTrue(MotionCheck.refusedNotStarted("error No valid imu")); assertFalse(MotionCheck.refusedNotStarted("error")); assertFalse(MotionCheck.refusedNotStarted(null));
        // 1.12.1 waits at least 1.5 s and until settled (max 4 s): the first move goes out >= 1.5 s after takeoff, not 0.3 s.
        long first = -1;
        for (long now = ok; now <= ok + MotionCheck.AFTER_TAKEOFF_MAX_MS; now += 250) {
            if (now - ok >= MotionCheck.AFTER_TAKEOFF_MIN_MS && MotionCheck.settled(between(all, ok, now), now)) { first = now; break; }
        }
        if (first < 0) first = ok + MotionCheck.AFTER_TAKEOFF_MAX_MS;
        assertTrue("first move delayed", first - ok >= MotionCheck.AFTER_TAKEOFF_MIN_MS);
        // The drone kept hovering (no motion) in the 45 s that followed, so a retry was safe.
        assertEquals(MotionCheck.Verdict.NOT_STARTED, MotionCheck.verdict("up 40", between(all, ok - 1000, ok).get(0), between(all, ok + 300, ok + 4000)));
    }
    @Test public void takeoffVerdictBasics() {
        List<Telemetry> ground = new ArrayList<>(), flying = new ArrayList<>(), climbing = new ArrayList<>();
        for (long t = 0; t <= 3000; t += 100) {
            ground.add(Telemetry.parse("vgx:0;vgy:0;vgz:0;yaw:0;tof:10;h:0;bat:80;", t));
            flying.add(Telemetry.parse("vgx:0;vgy:0;vgz:0;yaw:0;tof:80;h:70;bat:80;", t));
            climbing.add(Telemetry.parse("vgx:0;vgy:0;vgz:-5;yaw:0;tof:" + (10 + t / 50) + ";h:" + (t / 50) + ";bat:80;", t));
        }
        assertEquals(MotionCheck.Takeoff.GROUNDED, MotionCheck.takeoff(ground, 3000));
        assertEquals(MotionCheck.Takeoff.AIRBORNE, MotionCheck.takeoff(flying, 3000));
        assertEquals(MotionCheck.Takeoff.UNCLEAR, MotionCheck.takeoff(climbing, 3000));
        assertEquals(MotionCheck.Takeoff.UNCLEAR, MotionCheck.takeoff(List.of(), 3000));
    }
}
