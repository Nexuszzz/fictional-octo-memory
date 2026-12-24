package id.naufal.tellotouch.core;

import id.naufal.tellotouch.mission.GeoReference;
import id.naufal.tellotouch.mission.Mission;
import org.junit.Test;
import static org.junit.Assert.*;

public final class VgpsSessionTest {
    static Vps at(double n, double e, double yaw, boolean valid, long t) { return new Vps(n, e, 0, 0, yaw, 120, valid, t); }

    @Test public void homeIsTakenAtTakeoffAndResetOnTheNextFlight() {
        VgpsSession g = new VgpsSession();
        assertNull(g.tick(at(1, 2, 0, true, 0), false, 0)); assertFalse(g.hasHome());
        assertNull(g.tick(at(1, 2, 0, false, 1000), true, 1000)); assertFalse(g.hasHome()); // VPS not valid yet
        assertNotNull(g.tick(at(1.1, 2.1, 0, true, 1500), true, 1500)); assertTrue(g.hasHome()); assertEquals(1.1, g.homeN(), 1e-9);
        g.tick(at(5, 5, 0, true, 3000), true, 3000); assertEquals(1.1, g.homeN(), 1e-9); // stays
        g.tick(null, false, 4000); assertTrue(g.hasHome()); // kept after landing for display
        g.tick(at(9, 9, 0, false, 5000), true, 5000); assertFalse(g.hasHome()); // new flight: cleared
        g.tick(at(9, 9, 0, true, 5000 + VgpsSession.AUTO_HOME_MS + 1), true, 5000 + VgpsSession.AUTO_HOME_MS + 1);
        assertFalse("too late for an automatic H", g.hasHome());
        assertTrue(g.setHomeHere(at(9, 9, 0, true, 30000), 30000).startsWith("H baru")); assertTrue(g.hasHome());
        assertTrue(g.setHomeHere(at(9, 9, 0, false, 30000), 30000).startsWith("VPS belum valid"));
    }
    @Test public void rthAndMissionGuards() {
        VgpsSession g = new VgpsSession(); long now = 1000;
        Vps[] cur = {at(3, 4, 30, true, now)}; Vps.Source src = () -> cur[0];
        try { g.startRth(src, 0, true, 30, now); fail(); } catch (IllegalStateException expected) { assertTrue(expected.getMessage().contains("H belum")); }
        g.tick(at(0, 0, 0, true, now), true, now);
        cur[0] = at(3, 4, 30, false, now);
        try { g.startRth(src, 0, true, 30, now); fail(); } catch (IllegalStateException expected) { assertTrue(expected.getMessage().contains("VPS tidak valid")); }
        cur[0] = at(70, 0, 30, true, now);
        try { g.startRth(src, 0, true, 30, now); fail(); } catch (IllegalStateException expected) { assertTrue(expected.getMessage().contains("batas")); }
        cur[0] = at(3, 4, 30, true, now);
        VgpsPilot rth = g.startRth(src, 200, true, 30, now); assertTrue(rth.isRth()); assertTrue(g.active());
        try { g.startMission(src, null, null, true, 30, now); fail(); } catch (IllegalStateException expected) { assertTrue(expected.getMessage().contains("rencana")); }
        Mission square = Mission.square(4, 3, 150, 30, true, false, 1);
        VgpsPilot m = g.startMission(src, square, null, true, 30, now); assertFalse(m.isRth()); assertTrue(m.size() > 4);
        try { g.startMission(src, square, new GeoReference(-6.2, 106.8, 0), true, 30, now); fail(); } catch (IllegalStateException expected) { assertTrue(expected.getMessage().contains("Sinkron")); }
        // Synced, but the satellite H is far from the drone: refused.
        cur[0] = at(10, 0, 0, true, now); g.sync(-6.2, 106.8, 5, 0, cur[0], now);
        try { g.startMission(src, square, new GeoReference(-6.2005, 106.8, 0), true, 30, now); fail(); } catch (IllegalStateException expected) { assertTrue(expected.getMessage().contains("15 m")); }
        VgpsPilot geo = g.startMission(src, square, new GeoReference(-6.2, 106.8, 0), true, 30, now); assertTrue(geo.size() > 4);
        assertTrue(g.status(cur[0], now).contains("sinkron"));
    }
}
