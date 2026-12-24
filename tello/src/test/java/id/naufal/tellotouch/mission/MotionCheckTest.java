package id.naufal.tellotouch.mission;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** 1.8.4: a lost reply is judged from telemetry instead of aborting the mission. */
public final class MotionCheckTest {
    private static Telemetry t(long at, int vgx, int vgy, int yaw, int h) {
        return Telemetry.parse("pitch:0;roll:0;yaw:" + yaw + ";vgx:" + vgx + ";vgy:" + vgy + ";vgz:0;templ:80;temph:82;tof:140;h:" + h + ";bat:90;baro:10.0;time:5;agx:0;agy:0;agz:-1000;", at);
    }
    /** Replays the 29 Nov field session: forward 100 at 30 cm/s, vgx -1..-2 / vgy 2..3 dm/s for ~3 s, reply lost. */
    @Test public void fieldSessionForwardWithLostReplyIsDone() {
        Telemetry before = t(12400, 0, 1, 121, 120); List<Telemetry> after = new ArrayList<>();
        long at = 12600;
        for (int n = 0; n < 4; n++, at += 200) after.add(t(at, 0, 0, 121, 120));
        for (int n = 0; n < 14; n++, at += 200) after.add(t(at, n % 2 == 0 ? -1 : -2, n % 3 == 0 ? 2 : 3, 121, 120));
        for (int n = 0; n < 40; n++, at += 200) after.add(t(at, 0, 0, 121, 120));
        assertEquals(MotionCheck.Verdict.DONE, MotionCheck.verdict("forward 100", before, after));
        assertTrue(MotionCheck.settled(after, at - 200));
    }
    @Test public void forwardWithoutMovementIsNotStarted() {
        Telemetry before = t(0, 0, 0, 90, 120); List<Telemetry> after = new ArrayList<>();
        for (long at = 200; at <= 6000; at += 200) after.add(t(at, 0, at % 1000 == 0 ? 1 : 0, 90, 120));
        assertEquals(MotionCheck.Verdict.NOT_STARTED, MotionCheck.verdict("forward 100", before, after));
    }
    @Test public void partialMoveIsUnclear() {
        Telemetry before = t(0, 0, 0, 90, 120); List<Telemetry> after = new ArrayList<>();
        long at = 200; for (int n = 0; n < 5; n++, at += 200) after.add(t(at, 3, 0, 90, 120));
        for (int n = 0; n < 20; n++, at += 200) after.add(t(at, 0, 0, 90, 120));
        assertEquals(MotionCheck.Verdict.UNCLEAR, MotionCheck.verdict("forward 100", before, after));
    }
    @Test public void rotationAndHeightAreJudgedFromYawAndH() {
        Telemetry before = t(0, 0, 0, 350, 100);
        assertEquals(MotionCheck.Verdict.DONE, MotionCheck.verdict("cw 90", before, List.of(t(3000, 0, 0, 80, 100))));
        assertEquals(MotionCheck.Verdict.DONE, MotionCheck.verdict("ccw 90", before, List.of(t(3000, 0, 0, 260, 100))));
        assertEquals(MotionCheck.Verdict.NOT_STARTED, MotionCheck.verdict("cw 90", before, List.of(t(3000, 0, 0, 351, 100))));
        assertEquals(MotionCheck.Verdict.UNCLEAR, MotionCheck.verdict("cw 90", before, List.of(t(3000, 0, 0, 30, 100))));
        assertEquals(MotionCheck.Verdict.DONE, MotionCheck.verdict("up 70", before, List.of(t(3000, 0, 0, 350, 170))));
        assertEquals(MotionCheck.Verdict.NOT_STARTED, MotionCheck.verdict("down 50", before, List.of(t(3000, 0, 0, 350, 100))));
    }
    @Test public void noTelemetryIsNeverDone() {
        assertEquals(MotionCheck.Verdict.UNCLEAR, MotionCheck.verdict("forward 100", null, List.of()));
        assertEquals(MotionCheck.Verdict.UNCLEAR, MotionCheck.verdict("forward 100", t(0, 0, 0, 0, 100), List.of()));
        assertFalse(MotionCheck.isMotion("takeoff")); assertFalse(MotionCheck.isMotion("land")); assertFalse(MotionCheck.isMotion("forward 500"));
    }
    @Test public void settledNeedsRecentStillSamples() {
        List<Telemetry> moving = List.of(t(800, 0, 0, 90, 120), t(900, 3, 0, 90, 120), t(1000, 0, 0, 90, 120));
        assertFalse(MotionCheck.settled(moving, 1000));
        List<Telemetry> still = List.of(t(400, 0, 0, 90, 120), t(600, 0, 0, 91, 120), t(800, 0, 0, 90, 120), t(1000, 0, 0, 90, 120));
        assertTrue(MotionCheck.settled(still, 1000));
        assertFalse(MotionCheck.settled(still, 5000)); // old samples only
    }
    @Test public void timeoutFollowsDistanceAndStaysBelowTelloAutoLand() {
        assertEquals(8000, MotionCheck.timeoutMs("forward 100", 30));
        assertEquals(12000, MotionCheck.timeoutMs("forward 100", 10));
        assertEquals(5000, MotionCheck.timeoutMs("forward 20", 50));
        assertTrue(MotionCheck.timeoutMs("up 100", 30) <= 12000);
        assertTrue(MotionCheck.timeoutMs("cw 180", 30) >= 6000);
    }
    @Test public void telemetryAcceptsNegativeHeightAndEduFields() {
        Telemetry edu = Telemetry.parse("mid:-1;x:0;y:0;z:0;mpry:0,0,0;pitch:0;roll:0;yaw:0;vgx:0;vgy:0;vgz:0;templ:60;temph:63;tof:10;h:0;bat:90;baro:12.34;time:0;agx:-9.00;agy:3.00;agz:-1000.00;\r\n", 1);
        assertNotNull(edu); assertEquals(90, edu.battery);
        Telemetry low = Telemetry.parse("pitch:0;roll:0;yaw:29;vgx:0;vgy:0;vgz:0;templ:76;temph:78;tof:72;h:-10;bat:67;baro:235.23;time:38;", 1);
        assertNotNull(low); assertEquals(-10, low.heightCm);
        assertNull(Telemetry.parse("pitch:0;h:0;", 1)); assertNull(Telemetry.parse("bat:101;h:0;", 1)); assertNull(Telemetry.parse("bat:50;h:abc;", 1));
    }
}
