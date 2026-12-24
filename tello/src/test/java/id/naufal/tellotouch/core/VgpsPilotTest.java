package id.naufal.tellotouch.core;

import id.naufal.tellotouch.fpv.FpvLog;
import id.naufal.tellotouch.mission.GeoReference;
import id.naufal.tellotouch.mission.Mission;
import id.naufal.tellotouch.mission.VgpsRoute;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Closed loop: VgpsPilot at 20 Hz against a drone model with momentum (first-order, tau), unknown speed per RC unit
 * (gain), VPS samples at 10 Hz arriving 150 ms late with noise, height in 10 cm steps, and wind drift.
 */
public final class VgpsPilotTest {
    static final class Plant implements Vps.Source {
        double n, e, vn, ve, yaw, h = 1.0, gain = 4, tau = .45, yawGain = 90, windN, windE, frameRot; boolean vpsOk = true; double jumpAt = -1;
        final Random rnd = new Random(3); final ArrayDeque<Vps> queue = new ArrayDeque<>(); Vps visible; long now;
        void step(Rc rc, double dt) {
            yaw = Vps.wrap(yaw + rc.yaw() / 100.0 * yawGain * dt);
            double a = Math.toRadians(yaw), fwd = rc.pitch() / 100.0 * gain, right = rc.roll() / 100.0 * gain;
            double cn = fwd * Math.cos(a) - right * Math.sin(a) + windN, ce = fwd * Math.sin(a) + right * Math.cos(a) + windE;
            vn += (cn - vn) * dt / tau; ve += (ce - ve) * dt / tau; n += vn * dt; e += ve * dt;
            h = Math.max(.2, h + rc.throttle() / 100.0 * dt); now += Math.round(dt * 1000);
            if (now % 100 == 0) { // VPS 10 Hz, as seen by the drone; frameRot simulates a VPS frame not aligned with IMU yaw
                double r = Math.toRadians(frameRot), mn = n * Math.cos(r) - e * Math.sin(r), me = n * Math.sin(r) + e * Math.cos(r);
                double mvn = vn * Math.cos(r) - ve * Math.sin(r), mve = vn * Math.sin(r) + ve * Math.cos(r);
                if (jumpAt >= 0 && now >= jumpAt) { mn += 3; jumpAt = -1; }
                queue.add(new Vps(mn + rnd.nextGaussian() * .02, me + rnd.nextGaussian() * .02, mvn, mve, yaw, (int) Math.round(h * 10) * 10, vpsOk, now));
            }
            while (!queue.isEmpty() && now - queue.peekFirst().atMs() >= 150) { Vps s = queue.pollFirst(); visible = new Vps(s.north(), s.east(), s.vNorth(), s.vEast(), s.yawDeg(), s.heightCm(), s.valid(), now); }
        }
        @Override public Vps vps() { return visible; }
    }
    static final class Run { double maxDist, finalDist; int maxRc, photos, landed; long ms; String outcome; List<double[]> photoAt = new ArrayList<>(); }
    static Run fly(Plant p, VgpsPilot pilot, double seconds) {
        Run r = new Run();
        for (int i = 0; i < 20; i++) p.step(Rc.ZERO, .05);
        long start = p.now;
        while (p.now - start < seconds * 1000) {
            Rc rc = pilot.command(p.now);
            r.maxRc = Math.max(r.maxRc, Math.max(Math.abs(rc.pitch()), Math.abs(rc.roll())));
            p.step(rc, .05);
            String photo = pilot.takePhoto(); if (photo != null) { r.photos++; r.photoAt.add(new double[]{p.n, p.e}); }
            if (pilot.takeLand()) r.landed++;
            r.maxDist = Math.max(r.maxDist, Math.hypot(p.n, p.e));
            if (pilot.finished()) break;
        }
        r.ms = p.now - start; r.outcome = pilot.takeOutcome(); r.finalDist = Math.hypot(p.n, p.e);
        return r;
    }
    @Test public void rthReturnsHomeForUnknownSpeedLagAndWind() {
        for (double gain : new double[]{1.5, 4, 8}) for (double[] start : new double[][]{{10, 0, 0}, {-6, 8, 135}, {3, -12, -60}, {25, 15, 170}}) {
            Plant p = new Plant(); p.gain = gain; p.n = start[0]; p.e = start[1]; p.yaw = start[2]; p.windN = .08; p.windE = -.05;
            VgpsPilot pilot = VgpsPilot.rth(p, 0, 0, 200, true, 40);
            Run r = fly(p, pilot, 180); String c = "gain " + gain + " from " + Arrays.toString(start) + ": " + r.outcome;
            assertEquals(c, VgpsPilot.Phase.DONE, pilot.phase());
            assertTrue(c + " final " + r.finalDist, r.finalDist < .35); assertEquals(c, 1, r.landed);
            assertTrue(c, r.maxRc <= 40); assertTrue(c + " overshoot past start " + r.maxDist, r.maxDist < Math.hypot(start[0], start[1]) + .8);
            assertTrue(c + " climbed", p.h >= 1.85);
            System.out.printf(Locale.US, "RTH gain %.1f from %.0f m: %.1f s, final %.2f m%n", gain, Math.hypot(start[0], start[1]), r.ms / 1000.0, r.finalDist);
        }
    }
    @Test public void squareMissionVisitsEveryPhotoPointAndReturnsHome() {
        Mission plan = Mission.square(4, 3, 150, 30, true, false, 1);
        for (double gain : new double[]{1.5, 4, 8}) for (double yaw0 : new double[]{0, 73, -140}) {
            Plant p = new Plant(); p.gain = gain; p.yaw = yaw0; p.n = 2; p.e = -1; p.h = 1.5;
            List<VgpsPilot.Target> route = VgpsRoute.relative(plan, 2, -1, yaw0);
            VgpsPilot pilot = VgpsPilot.mission(p, route, 2, -1, true, 35);
            Run r = fly(p, pilot, 400); String c = "gain " + gain + " yaw " + yaw0 + ": " + r.outcome;
            assertEquals(c, VgpsPilot.Phase.DONE, pilot.phase());
            assertEquals(c, plan.photos, r.photos);
            int k = 0;
            for (VgpsPilot.Target t : route) if (t.photo()) { double[] at = r.photoAt.get(k++); assertTrue(c + " photo " + t.label() + " off by " + Math.hypot(at[0] - t.north(), at[1] - t.east()), Math.hypot(at[0] - t.north(), at[1] - t.east()) < .4); }
            assertTrue(c, Math.hypot(p.n - 2, p.e + 1) < .4); assertEquals(1, r.landed);
            System.out.printf(Locale.US, "Persegi gain %.1f yaw %.0f: %.1f s, %d foto%n", gain, yaw0, r.ms / 1000.0, r.photos);
        }
    }
    @Test public void vpsLossHoversThenGivesUp() {
        Plant p = new Plant(); p.n = 8; VgpsPilot pilot = VgpsPilot.rth(p, 0, 0, 0, true, 40);
        for (int i = 0; i < 20; i++) p.step(Rc.ZERO, .05);
        for (int i = 0; i < 40; i++) p.step(pilot.command(p.now), .05);
        p.vpsOk = false; Rc last = null;
        // Valid samples already in flight still arrive for up to 250 ms (10 Hz, 150 ms late); after that: sticks centred.
        for (int i = 0; i < 70 && !pilot.finished(); i++) { last = pilot.command(p.now); p.step(last, .05); if (!pilot.finished()) assertTrue("tick " + i, i < 6 || !last.moving()); }
        assertTrue(pilot.finished()); assertEquals(VgpsPilot.Phase.ABORTED, pilot.phase()); assertFalse(pilot.takeLand());
        assertTrue(pilot.takeOutcome().contains("VPS hilang"));
    }
    /** Headwind stronger than the drone can fly at the RC limit: the pilot must give up and hover, not chase forever. */
    @Test public void strongWindStallAborts() {
        Plant p = new Plant(); p.gain = 1.5; p.n = 10; p.windN = .7; VgpsPilot pilot = VgpsPilot.rth(p, 0, 0, 0, true, 40);
        Run r = fly(p, pilot, 120);
        assertEquals(r.outcome, VgpsPilot.Phase.ABORTED, pilot.phase()); assertEquals(0, r.landed);
        assertTrue(r.outcome, r.outcome.contains("tidak tercapai") || r.outcome.contains("menjauh"));
        assertTrue("took " + r.ms, r.ms < 40000);
        System.out.printf(Locale.US, "Angin kuat: berhenti setelah %.1f s (%s)%n", r.ms / 1000.0, r.outcome);
    }
    @Test public void vpsJumpAborts() {
        Plant p = new Plant(); p.n = 8; p.jumpAt = 3000; VgpsPilot pilot = VgpsPilot.rth(p, 0, 0, 0, true, 40);
        Run r = fly(p, pilot, 30);
        assertEquals(VgpsPilot.Phase.ABORTED, pilot.phase()); assertTrue(r.outcome, r.outcome.contains("melompat")); assertEquals(0, r.landed);
    }
    /** If the VPS frame were not aligned with the IMU yaw (wrong assumption), the drone must stop, not fly away. */
    @Test public void misalignedFrameStopsWithinAFewMetres() {
        for (double rot : new double[]{180, 120, -120}) {
            Plant p = new Plant(); p.n = 6; p.frameRot = rot; p.gain = 4;
            VgpsPilot pilot = VgpsPilot.rth(p, 0, 0, 0, true, 40);
            Run r = fly(p, pilot, 60);
            assertEquals("rot " + rot + ": " + r.outcome, VgpsPilot.Phase.ABORTED, pilot.phase()); assertEquals(0, r.landed);
            assertTrue("rot " + rot + " excursion " + r.maxDist, r.maxDist < 6 + 3.5);
            System.out.printf(Locale.US, "Frame rot %.0f: stopped after %.1f s, max %.1f m from H (%s)%n", rot, r.ms / 1000.0, r.maxDist, r.outcome);
        }
    }
    @Test public void geofenceAndCancel() {
        Plant p = new Plant(); p.n = 70; VgpsPilot pilot = VgpsPilot.rth(p, 0, 0, 0, true, 40);
        Run r = fly(p, pilot, 5); assertEquals(VgpsPilot.Phase.ABORTED, pilot.phase()); assertTrue(r.outcome.contains("60 m"));
        Plant q = new Plant(); q.n = 5; VgpsPilot b = VgpsPilot.rth(q, 0, 0, 0, true, 40);
        for (int i = 0; i < 30; i++) q.step(b.command(q.now), .05);
        b.cancelled("Kontrol manual"); assertTrue(b.finished()); assertEquals(Rc.ZERO, b.command(q.now)); assertFalse(b.takeLand());
    }
    @Test public void vgpsSyncAndGeoRoute() {
        // VPS frame rotated 37 deg from true north; pilot stands at H with GPS (-6.2, 106.8).
        double off = 37, lat = -6.2, lon = 106.8;
        Vps drone = new Vps(10, 0, 0, 0, 0, 150, true, 0);
        Vgps g = Vgps.sync(lat, lon, 5, off, drone, 0, 0);
        assertEquals(off, g.offsetDeg, 1e-9);
        Vgps.LatLon at = g.toLatLon(10, 0); double[] back = g.toVps(at.lat(), at.lon());
        assertEquals(10, back[0], 1e-6); assertEquals(0, back[1], 1e-6);
        double north = Math.toRadians(at.lat() - lat) * Vgps.R, east = Math.toRadians(at.lon() - lon) * Vgps.R * Math.cos(Math.toRadians(lat));
        assertEquals(10 * Math.cos(Math.toRadians(off)), north, 1e-3); assertEquals(10 * Math.sin(Math.toRadians(off)), east, 1e-3);
        assertEquals(37, g.trueHeading(0), 1e-9); assertEquals(0, g.vpsYaw(37), 1e-9);
        for (double[] bad : new double[][]{{2, 5}, {25, 5}, {10, 40}}) {
            try { Vgps.sync(lat, lon, bad[1], off, new Vps(bad[0], 0, 0, 0, 0, 150, true, 0), 0, 0); fail(Arrays.toString(bad)); } catch (IllegalArgumentException expected) { }
        }
        // A satellite plan whose H is the pilot's spot, forward = 90 deg (east): first leg must head true east.
        Mission plan = Mission.straight(5, 150, 30, false);
        List<VgpsPilot.Target> route = VgpsRoute.geo(plan, new GeoReference(lat, lon, 90), g);
        VgpsPilot.Target far = route.stream().filter(t -> t.photo() && t.label().contains("ujung")).findFirst().orElseThrow();
        Vgps.LatLon fl = g.toLatLon(far.north(), far.east());
        assertEquals(5, Math.toRadians(fl.lon() - lon) * Vgps.R * Math.cos(Math.toRadians(lat)), .02);
        assertEquals(0, Math.toRadians(fl.lat() - lat) * Vgps.R, .02);
        assertEquals(90, g.trueHeading(far.yawDeg()), 1e-6);
    }
    @Test public void logParserReadsYawAndValidity() {
        for (double yawDeg : new double[]{0, 90, -45, 179}) {
            double h = Math.toRadians(yawDeg) / 2; FpvLog.Imu imu = FpvLog.imu(Math.cos(h), 0, 0, Math.sin(h));
            assertEquals(yawDeg, imu.yawDeg(), 1e-6);
        }
        assertNull(FpvLog.imu(0, 0, 0, 0));
        byte[] mvoPayload = new byte[80]; ByteBuffer b = ByteBuffer.wrap(mvoPayload).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(2, (short) 50); b.putFloat(8, 1.5f); b.putFloat(12, -2f); b.putFloat(16, .3f); mvoPayload[76] = 0x30;
        byte[] imuPayload = new byte[96]; ByteBuffer q = ByteBuffer.wrap(imuPayload).order(ByteOrder.LITTLE_ENDIAN);
        q.putFloat(48, (float) Math.cos(Math.toRadians(30))); q.putFloat(60, (float) Math.sin(Math.toRadians(30)));
        byte[] packet = concat(new byte[]{0}, record(29, mvoPayload, 0x5a), record(2048, imuPayload, 0x13));
        FpvLog.Records r = FpvLog.parseAll(packet);
        assertTrue(r.mvo().valid()); assertEquals(1.5, r.mvo().x(), 1e-6); assertEquals(-2, r.mvo().y(), 1e-6); assertEquals(60, r.imu().yawDeg(), 1e-4);
        mvoPayload[76] = 0x10; assertFalse(FpvLog.parseAll(concat(new byte[]{0}, record(29, mvoPayload, 0x5a))).mvo().valid());
    }
    private static byte[] record(int id, byte[] payload, int key) {
        byte[] out = new byte[payload.length + 12]; int length = out.length;
        out[0] = 0x55; out[1] = (byte) length; out[2] = (byte) (length >> 8); out[4] = (byte) id; out[5] = (byte) (id >> 8); out[6] = (byte) key;
        for (int i = 0; i < payload.length; i++) out[10 + i] = (byte) (payload[i] ^ key);
        return out;
    }
    private static byte[] concat(byte[]... parts) { int n = 0; for (byte[] p : parts) n += p.length; byte[] o = new byte[n + 2]; int at = 0; for (byte[] p : parts) { System.arraycopy(p, 0, o, at, p.length); at += p.length; } return o; }
}
