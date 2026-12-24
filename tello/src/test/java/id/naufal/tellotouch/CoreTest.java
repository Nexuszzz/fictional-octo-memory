package id.naufal.tellotouch;

import id.naufal.tellotouch.core.*;
import id.naufal.tellotouch.video.AnnexB;
import org.junit.Test;
import static org.junit.Assert.*;

public class CoreTest {
    @Test public void customSpeedAcceptsExactValuesAndClampsToSdkRange() {
        try (ControlSession session = new ControlSession(() -> 1000L)) {
            assertEquals(25, session.speed());
            for (int value : new int[]{1, 25, 40, 60, 73, 99, 100}) {
                session.speed(value); assertEquals(value, session.speed());
            }
            session.speed(Integer.MAX_VALUE); assertEquals(100, session.speed());
            session.speed(Integer.MIN_VALUE); assertEquals(1, session.speed());
            session.speed(0); assertEquals(1, session.speed());
        }
    }
    @Test public void customSpeedReachesEveryAxisAndNeutralizesOnRelease() {
        InputState input = new InputState();
        InputState.Key[] keys = InputState.Key.values();
        Rc[] expected = {new Rc(0,73,0,0), new Rc(-73,0,0,0), new Rc(0,-73,0,0), new Rc(73,0,0,0),
                new Rc(0,0,0,-73), new Rc(0,0,0,73), new Rc(0,0,73,0), new Rc(0,0,-73,0)};
        for (int n = 0; n < keys.length; n++) {
            input.set("touch", keys[n], true); assertEquals(expected[n], input.vector(73));
            input.set("touch", keys[n], false); assertEquals(Rc.ZERO, input.vector(73));
        }
        input.set("touch", InputState.Key.W, true); input.set("touch", InputState.Key.D, true);
        assertEquals(new Rc(71,71,0,0), input.vector(100));
        input.set("touch", InputState.Key.S, true); input.set("touch", InputState.Key.A, true);
        assertEquals(Rc.ZERO, input.vector(100));
    }
    @Test public void maximumCustomSpeedStillObeysTelemetryAndFocusGates() {
        FlightPolicy p = flying(1000); Rc max = new Rc(100,100,100,100);
        assertEquals(max, p.allowed(max, 1200));
        p.heartbeat(2700); assertEquals(Rc.ZERO, p.allowed(max, 2700));
        p.receive(new Telemetry(90,75,1,30,2800),2800); p.foreground(false,2800);
        assertEquals(Rc.ZERO, p.allowed(max,2800));
    }
    @Test public void simulatorCanDescendAfterItsInitialTakeoff() {
        SimTransport sim = new SimTransport(); java.util.concurrent.atomic.AtomicReference<Telemetry> t = new java.util.concurrent.atomic.AtomicReference<>();
        sim.connect(new Transport.Listener() { public void telemetry(Telemetry value) { t.set(value); } public void message(String value) { } });
        sim.send("takeoff"); for (int n = 0; n < 40; n++) sim.step(n * 50, .05);
        assertEquals(75, t.get().heightCm()); sim.send(new Rc(0,0,-25,0).command()); for (int n = 0; n < 20; n++) sim.step(2000 + n * 50, .05);
        assertTrue(t.get().heightCm() <= 51); assertTrue(t.get().heightCm() >= 49); sim.close();
    }
    private FlightPolicy flying(long now) {
        FlightPolicy p = new FlightPolicy(); p.ready(true); p.heartbeat(now);
        p.receive(new Telemetry(90, 0, 0, 30, now), now); assertTrue(p.arm(now)); assertTrue(p.takeoff(now));
        p.receive(new Telemetry(90, 75, 1, 30, now + 100), now + 100); return p;
    }
    @Test public void opposingKeysCancelAndDiagonalIsLimited() {
        InputState i = new InputState(); i.set("finger0", InputState.Key.W, true); i.set("finger1", InputState.Key.A, true);
        assertEquals(new Rc(-18, 18, 0, 0), i.vector(25)); i.set("finger2", InputState.Key.S, true);
        assertEquals(new Rc(-25, 0, 0, 0), i.vector(25)); i.set("finger1", InputState.Key.A, false); assertEquals(Rc.ZERO, i.vector(25));
    }
    @Test public void touchReleaseDoesNotCancelKeyboard() {
        InputState i = new InputState(); i.set("touch", InputState.Key.W, true); i.set("keyboard", InputState.Key.W, true); i.set("touch", InputState.Key.W, false);
        assertEquals(new Rc(0, 25, 0, 0), i.vector(25)); i.clear(); assertEquals(Rc.ZERO, i.vector(25));
    }
    @Test public void noTakeoffWithoutArmAndFreshBattery() {
        FlightPolicy p = new FlightPolicy(); p.ready(true); p.heartbeat(1000); p.receive(new Telemetry(29, 0, 0, 30, 1000), 1000);
        assertFalse(p.arm(1000)); assertFalse(p.takeoff(1000)); p.receive(new Telemetry(100, 0, 0, 30, 1000), 1000);
        assertFalse(p.arm(3000)); p.receive(new Telemetry(100, 0, 0, 30, 3000), 3000); assertTrue(p.arm(3000));
    }
    @Test public void heartbeatAndTelemetryLossNeutralizeMovement() {
        FlightPolicy p = flying(1000); Rc move = new Rc(0, 25, 0, 0); assertEquals(move, p.allowed(move, 1200));
        assertEquals(Rc.ZERO, p.allowed(move, 1501)); p.heartbeat(2700); assertEquals(Rc.ZERO, p.allowed(move, 2700));
    }
    @Test public void focusLossRequestsLandAndLocksMovement() {
        FlightPolicy p = flying(1000); p.foreground(false, 1200); assertEquals(Rc.ZERO, p.allowed(new Rc(0, 25, 0, 0), 1200)); assertNotNull(p.autoLandReason(1200));
    }
    @Test public void lowBatteryAndLostTelemetryTriggerLand() {
        FlightPolicy p = flying(1000); p.receive(new Telemetry(20, 75, 1, 30, 1300), 1300); p.heartbeat(1300); assertNotNull(p.autoLandReason(1300));
        p.receive(new Telemetry(90, 75, 1, 30, 1400), 1400); p.heartbeat(5000); assertNotNull(p.autoLandReason(5000));
    }
    @Test public void landingRequiresSustainedGroundTelemetry() {
        FlightPolicy p = flying(1000); assertTrue(p.land(1200, "land")); assertEquals(FlightPolicy.Phase.LANDING, p.phase());
        p.receive(new Telemetry(90, 0, 2, 30, 2300), 2300); assertEquals(FlightPolicy.Phase.LANDING, p.phase());
        p.receive(new Telemetry(90, 40, 2, 30, 2400), 2400); p.receive(new Telemetry(90, 0, 2, 30, 2500), 2500);
        p.receive(new Telemetry(90, 0, 2, 30, 3150), 3150); assertEquals(FlightPolicy.Phase.GROUNDED, p.phase()); assertFalse(p.armed());
    }
    @Test public void failedLandingDoesNotKeepSendingForever() {
        FlightPolicy p = flying(1000); p.land(1200, "land"); assertTrue(p.sendNeutralWhileLanding(2000));
        assertTrue(p.landingExpired(9300)); assertFalse(p.sendNeutralWhileLanding(9400)); assertNull(p.autoLandReason(9500));
        assertTrue(p.land(9600, "retry"));
    }
    @Test public void invalidTelemetryCannotManufactureGroundOrBattery() {
        assertNull(Telemetry.parse("pitch:0;h:0;", 1000)); assertNull(Telemetry.parse("bat:90;h:bad;", 1000)); assertNull(Telemetry.parse("bat:101;h:0;", 1000));
        assertEquals(40, Telemetry.parse("bat:40;h:80;time:15;", 1000).battery());
    }
    @Test public void reconnectDiscardsOldReadinessAndTelemetry() {
        FlightPolicy p = new FlightPolicy(); p.ready(true); p.receive(new Telemetry(100, 0, 0, 30, 1000), 1000); p.resetConnection(); assertFalse(p.arm(1000)); assertNull(p.telemetry());
    }
    @Test public void annexBHandlesMixedPrefixesAndFragmentBoundary() {
        byte[] nals = {0,0,0,1,0x67,3,0,0,1,0x68,4,0,0,0,1,0x65,6};
        var values = AnnexB.nals(nals); assertEquals(3, values.size()); assertEquals(7, AnnexB.type(values.get(0))); assertEquals(8, AnnexB.type(values.get(1))); assertEquals(5, AnnexB.type(values.get(2)));
        AnnexB assembler = new AnnexB(); byte[] first = new byte[1460]; assertNull(assembler.packet(first, 1460)); assertEquals(1464, assembler.packet(new byte[4], 4).length);
    }
    @Test public void annexBOverflowDropsWholeUnit() {
        AnnexB assembler = new AnnexB(); byte[] big = new byte[65507];
        for (int i = 0; i < 33; i++) assertNull(assembler.packet(big, big.length));
        assertNull(assembler.packet(new byte[100], 100)); assertArrayEquals(new byte[5], assembler.packet(new byte[5], 5));
    }
}
