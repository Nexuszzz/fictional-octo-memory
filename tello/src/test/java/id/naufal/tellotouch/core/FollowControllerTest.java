package id.naufal.tellotouch.core;

import id.naufal.tellotouch.ai.PersonBox;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** Closed loop: SimTransport physics + emulated laggy, noisy detector + FollowController, at the app's 20 Hz. */
public final class FollowControllerTest {
    static final class Run {
        double distRms, distMax, distMin = 99, bearingRms, bearingMax, trackedFrac, yawFlipsPerS; int maxRc; String ended; long switches;
        @Override public String toString() { return String.format(Locale.US, "dist rms %.2f m [%.2f..%.2f], bearing rms %.1f° max %.1f°, tracked %.0f%%, yaw flips %.2f/s, max rc %d, ended=%s",
                distRms, distMin, distMax, bearingRms, bearingMax, trackedFrac * 100, yawFlipsPerS, maxRc, ended); }
    }
    /** @param plant multiplies every RC value (real Tello speed per RC unit is not known exactly). */
    static Run fly(double target, long lagMs, double dropout, double plant, boolean distractor, double seconds, long seed) {
        return fly(target, lagMs, dropout, plant, distractor, seconds, seed, true);
    }
    /** @param yawTelemetry Tello SDK state at 10 Hz, 80 ms old on arrival; false = FPV protocol (no yaw used). */
    static Run fly(double target, long lagMs, double dropout, double plant, boolean distractor, double seconds, long seed, boolean yawTelemetry) {
        ArrayDeque<double[]> headings = new ArrayDeque<>();
        SimTransport sim = new SimTransport(); sim.bounds(12);
        sim.connect(new Transport.Listener() { public void telemetry(Telemetry t) { } public void message(String m) { } });
        sim.send("takeoff");
        long now = 0; for (int i = 0; i < 40; i++) { now += 50; sim.step(now, .05); }
        SimPeople people = new SimPeople(seed, .008, dropout, lagMs); if (distractor) people.distractor(2.2, 3.0);
        FollowController follow = new FollowController(); follow.targetM(target);
        people.start(now); long startedAt = now; boolean started = false;
        Run run = new Run(); double sumD = 0, sumB = 0; int n = 0, tracked = 0, flips = 0, lastYawSign = 0; long counted = 0;
        while (now - startedAt < seconds * 1000) {
            now += 50; sim.step(now, .05);
            SimPeople.Pose pose = new SimPeople.Pose(sim.x(), sim.z(), sim.heading(), sim.height()); people.record(now, pose);
            headings.addLast(new double[]{now, sim.heading()}); while (headings.size() > 40) headings.removeFirst();
            if (yawTelemetry && now % 100 == 0) {
                double old = sim.heading(); for (double[] h : headings) if (h[0] <= now - 80) old = h[1];
                follow.yaw(now, (int) Math.round(((old % 360) + 540) % 360 - 180));
            }
            if (!started && now - startedAt >= 500) { follow.start(now); started = true; }
            List<PersonBox> seen = people.detect(now); if (seen != null) follow.observe(seen, now, now);
            Rc rc = follow.command(now);
            run.maxRc = Math.max(run.maxRc, Math.max(Math.abs(rc.pitch()), Math.abs(rc.yaw())));
            assertEquals("no roll", 0, rc.roll()); assertEquals("no throttle", 0, rc.throttle());
            sim.send(new Rc((int) Math.round(rc.roll() * plant), (int) Math.round(rc.pitch() * plant), 0, (int) Math.round(rc.yaw() * plant)).command());
            if (started && !follow.active()) { run.ended = follow.status(); break; }
            if (now - startedAt < 9000) continue; // after the 6 s wait + first acquisition
            double[] p = people.person(now); double dx = p[0] - sim.x(), dz = p[1] - sim.z();
            double d = Math.hypot(dx, dz), bearing = Math.abs(Mission_shortTurn(sim.heading(), Math.toDegrees(Math.atan2(dx, dz))));
            sumD += (d - target) * (d - target); sumB += bearing * bearing; n++;
            run.distMax = Math.max(run.distMax, d); run.distMin = Math.min(run.distMin, d); run.bearingMax = Math.max(run.bearingMax, bearing);
            if (follow.state() == FollowController.State.TRACKING) tracked++;
            if (TRACE && (now / 50) % 5 == 0) System.out.printf(Locale.US, "t=%5.1f drone(%.2f,%.2f,%5.1f°) person(%.2f,%.2f) d=%.2f bearing=%.1f %s rc=%s%n",
                    (now - startedAt) / 1000.0, sim.x(), sim.z(), sim.heading(), p[0], p[1], d, bearing, follow.state(), rc.command());
            int sign = Integer.signum(rc.yaw()); if (sign != 0) { if (lastYawSign != 0 && sign != lastYawSign) flips++; lastYawSign = sign; }
            counted += 50;
        }
        run.distRms = Math.sqrt(sumD / Math.max(1, n)); run.bearingRms = Math.sqrt(sumB / Math.max(1, n));
        run.trackedFrac = tracked / (double) Math.max(1, n); run.yawFlipsPerS = flips / Math.max(1.0, counted / 1000.0);
        return run;
    }
    static boolean TRACE;
    static double Mission_shortTurn(double from, double to) { double d = ((to - from) % 360 + 540) % 360 - 180; return d; }

    @Test public void followsWalkingPersonAtEveryDistance() {
        for (double target : FollowController.DISTANCES_M) {
            Run r = fly(target, SimPeople.LAG_MS, .08, 1, false, 150, 7);
            System.out.println("target " + target + " m: " + r);
            assertNull("kept following: " + r, r.ended);
            assertTrue("keeps the person near the image centre: " + r, r.bearingRms < 8 && r.bearingMax < 30);
            assertTrue("holds the distance: " + r, r.distRms < .3 * target + .3);
            // The path includes legs where the person walks straight at the drone; it backs off but slower than walking.
            assertTrue("never closer than 1.2 m: " + r, r.distMin > 1.2);
            assertTrue("tracked most of the time: " + r, r.trackedFrac > .9);
            assertTrue("does not oscillate: " + r, r.yawFlipsPerS < .6);
        }
    }
    /** Robustness: unknown real speed per RC unit (x0.5..x2), Wi-Fi lag 150..450 ms, 30% missed detections. */
    @Test public void staysStableWhenPlantAndLagAreWrong() {
        for (double plant : new double[]{.5, 2}) for (long lag : new long[]{150, 450}) {
            TRACE = false; Run r; try { r = fly(3.5, lag, .08, plant, false, 120, 11); } finally { TRACE = false; }
            System.out.println("plant x" + plant + " lag " + lag + " ms: " + r);
            assertNull(r.toString(), r.ended);
            assertTrue("stable at plant " + plant + " lag " + lag + ": " + r, r.bearingRms < 15 && r.yawFlipsPerS < 1.2);
            // At x0.5 the drone backs off at only ~0.2 m/s, so a person walking straight at it gets closer.
            assertTrue("distance bounded: " + r, r.distMin > (plant < 1 ? .8 : 1.3) && r.distRms < 1.8);
        }
        Run r = fly(3.5, 250, .30, 1, false, 120, 3);
        System.out.println("30% dropouts: " + r);
        assertNull(r.toString(), r.ended); assertTrue(r.toString(), r.bearingRms < 10 && r.distRms < 1.4);
        r = fly(3.5, 250, .08, 1, false, 30, 13, false);
        System.out.println("no yaw telemetry (FPV protocol): " + r);
        assertEquals("never steers without yaw; gives up while still hovering", 0, r.maxRc); assertNotNull(r.ended);
    }
    @Test public void aStandingBystanderDoesNotTakeOver() {
        Run r = fly(3.5, 250, .08, 1, true, 150, 5);
        System.out.println("with bystander: " + r);
        assertNull(r.toString(), r.ended);
        assertTrue("still follows the walker, not the bystander: " + r, r.bearingRms < 10 && r.distRms < 1.4);
    }
    @Test public void limitsAndSafeFallbacks() {
        FollowController f = new FollowController(); long now = 10_000;
        assertEquals(Rc.ZERO, f.command(now));
        f.start(now);
        // nobody in view -> hover, then give up
        for (long t = now; t < now + FollowController.SEARCH_MS + 100; t += 50) assertFalse(f.command(t).moving());
        assertFalse(f.active()); assertNotNull(f.takeEnded());

        // person far away and dead ahead: forward, capped; never roll/throttle
        f.start(now); PersonBox far = box(.5, FollowController.boxHeight(8));
        Rc rc = Rc.ZERO; for (long t = now; t < now + 3000; t += 50) { f.yaw(t, 0); if (t % 200 == 0) f.observe(List.of(far), t, t); rc = f.command(t); }
        assertEquals(FollowController.FORWARD_MAX, rc.pitch()); assertEquals(0, rc.roll()); assertEquals(0, rc.throttle());
        // person to the side: turn first, forward is held back until facing
        f.start(now); PersonBox side = box(.85, FollowController.boxHeight(8));
        for (long t = now; t < now + 3000; t += 50) { f.yaw(t, 0); if (t % 200 == 0) f.observe(List.of(side), t, t); rc = f.command(t); }
        assertTrue("turns right toward the person: " + rc, rc.yaw() > 40); assertEquals(0, rc.pitch());
        // box cut at top and bottom: far too close -> back off slowly
        f.start(now); PersonBox close = new PersonBox(.3f, 0f, .7f, 1f, .9f);
        for (long t = now; t < now + 3000; t += 50) { f.yaw(t, 0); if (t % 200 == 0) f.observe(List.of(close), t, t); rc = f.command(t); }
        assertEquals(-FollowController.BACK_MAX, rc.pitch());
        // cut only at the bottom, looks "far" by height: never forward
        f.start(now); PersonBox cut = new PersonBox(.45f, .6f, .55f, 1f, .9f);
        for (long t = now; t < now + 3000; t += 50) { f.yaw(t, 0); if (t % 200 == 0) f.observe(List.of(cut), t, t); rc = f.command(t); }
        assertTrue(rc.pitch() <= 0);
        // slew limit
        f.start(now); Rc prev = Rc.ZERO;
        for (long t = now; t < now + 2000; t += 50) { f.yaw(t, 0); if (t % 200 == 0) f.observe(List.of(far), t, t); Rc c = f.command(t);
            assertTrue(Math.abs(c.pitch() - prev.pitch()) <= FollowController.SLEW_PER_TICK && Math.abs(c.yaw() - prev.yaw()) <= FollowController.SLEW_PER_TICK); prev = c; }
        // target disappears: forward stops at once after the predict window, hover when lost, give up later
        long last = now + 2000;
        long t = last + FollowController.PREDICT_MS + 400; for (long k = last; k <= t; k += 50) rc = f.command(k);
        assertTrue("no forward while predicting", rc.pitch() <= 0);
        for (long k = t; k <= last + FollowController.LOST_MS + 500; k += 50) rc = f.command(k);
        assertEquals(FollowController.State.LOST, f.state());
        assertEquals("lost: no translation, only a slow look-around", 0, rc.pitch()); assertTrue(Math.abs(rc.yaw()) <= FollowController.SEARCH_YAW);
        for (long k = last + FollowController.LOST_MS + 500; k <= last + FollowController.GIVE_UP_MS + 100; k += 50) rc = f.command(k);
        assertFalse(f.active()); assertFalse(rc.moving());
        // stale result (older than 1 s) is ignored
        f.start(now); f.observe(List.of(far), now - 1500, now); assertEquals(FollowController.State.SEARCHING, f.state());
    }
    @Test public void controlSessionGivesManualKeysPriority() throws Exception {
        long[] clock = {1_000};
        ControlSession s = new ControlSession(() -> clock[0]);
        try {
            SimTransport sim = new SimTransport(); s.connect(sim);
            for (int i = 0; i < 40 && !s.policy.sdkReady(); i++) { Thread.sleep(20); }
            String[] cancelled = {null};
            ControlSession.Autopilot pilot = new ControlSession.Autopilot() {
                public Rc command(long now) { return new Rc(0, 20, 0, 0); }
                public void cancelled(String reason) { cancelled[0] = reason == null ? "" : reason; }
            };
            s.autopilot(pilot); Thread.sleep(150);
            assertNotNull("not flying -> cancelled", cancelled[0]); assertNull(s.autopilot());
            cancelled[0] = null; s.autopilot(pilot); s.land("x"); assertNotNull("land cancels", cancelled[0]);
            cancelled[0] = null; s.autopilot(pilot); s.clearInput(); assertNotNull("hover cancels", cancelled[0]);
        } finally { s.close(); }
    }
    private static PersonBox box(double cx, double h) { float half = .05f; return new PersonBox((float) cx - half, (float) (.5 - h / 2), (float) cx + half, (float) (.5 + h / 2), .8f); }
}
