package id.naufal.tellotouch.fpv;

import id.naufal.tellotouch.core.Telemetry;
import id.naufal.tellotouch.core.Transport;
import java.io.ByteArrayOutputStream;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.Test;
import static org.junit.Assert.*;

public final class FpvProtocolTest {
    private static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format("%02x", x)); return s.toString(); }

    @Test public void crcTablesMatchThePublishedTelloTables() {
        // Initial values of the published TelloPy (Apache-2.0) CRCs.
        assertEquals(0x77, FpvPacket.crc8(new byte[0], 0, 0));
        assertEquals(0x3692, FpvPacket.crc16(new byte[0], 0, 0));
        // Well-known header of every 11-byte packet: cc 58 00 7c.
        byte[] p = FpvPacket.takeoff(0x01e4);
        assertEquals("cc58007c685400e401", hex(Arrays.copyOf(p, 9)));
        assertEquals(11, p.length);
    }
    private static int crc8Of(int index) { return FpvPacket.crc8(new byte[]{(byte) (index ^ 0x77)}, 0, 1); }
    @Test public void crc8AndCrc16LookupValues() {
        // crc8table[1] = 0x5e, [255] = 0x35; crc16table[1] = 0x1189, [255] = 0x0f78 (TelloPy crc.py).
        assertEquals(0x5e, crc8Of(1)); assertEquals(0x35, crc8Of(255)); assertEquals(0x00, crc8Of(0));
        assertEquals(0x1189 ^ (0x3692 >>> 8), FpvPacket.crc16(new byte[]{(byte) (1 ^ 0x92)}, 0, 1));
        assertEquals(0x0f78 ^ (0x3692 >>> 8), FpvPacket.crc16(new byte[]{(byte) (255 ^ 0x92)}, 0, 1));
    }
    @Test public void packetsRoundTripAndCorruptionIsRejected() {
        byte[] land = FpvPacket.land(7);
        FpvPacket.Frame f = FpvPacket.parse(land, land.length);
        assertNotNull(f); assertEquals(FpvPacket.LAND, f.command()); assertEquals(0x68, f.type()); assertEquals(7, f.sequence()); assertArrayEquals(new byte[]{0}, f.payload());
        for (int i = 0; i < land.length; i++) { byte[] bad = land.clone(); bad[i] ^= 0x10; assertNull("byte " + i, FpvPacket.parse(bad, bad.length)); }
        assertNull(FpvPacket.parse(land, land.length - 1));
        byte[] conn = FpvPacket.connRequest(6038);
        assertEquals("conn_req:", new String(conn, 0, 9, StandardCharsets.US_ASCII)); assertEquals((byte) 0x96, conn[9]); assertEquals((byte) 0x17, conn[10]);
        assertTrue(FpvPacket.isConnAck("conn_ack:\u0096\u0017".getBytes(StandardCharsets.ISO_8859_1), 11));
    }
    @Test public void stickPacketPacksFourElevenBitAxes() {
        Calendar t = Calendar.getInstance(); t.set(2026, 10, 29, 13, 5, 9); t.set(Calendar.MILLISECOND, 300);
        byte[] p = FpvPacket.stick(5, 1, -1, 0, .5, t);
        FpvPacket.Frame f = FpvPacket.parse(p, p.length); assertNotNull(f); assertEquals(FpvPacket.STICK, f.command()); assertEquals(0x60, f.type());
        assertEquals(22, p.length);
        long packed = 0; for (int i = 0; i < 6; i++) packed |= (f.payload()[i] & 0xffL) << (8 * i);
        assertEquals(1684, packed & 0x7ff); assertEquals(364, (packed >> 11) & 0x7ff); assertEquals(1024, (packed >> 22) & 0x7ff); assertEquals(1354, (packed >> 33) & 0x7ff);
        assertEquals(0, (packed >> 44) & 1);
        assertEquals(13, f.payload()[6]); assertEquals(5, f.payload()[7]); assertEquals(9, f.payload()[8]); assertEquals(300, (f.payload()[9] & 0xff) | (f.payload()[10] & 0xff) << 8);
        byte[] over = FpvPacket.stick(6, 5, -5, 0, 0, t); long q = 0; FpvPacket.Frame g = FpvPacket.parse(over, over.length);
        for (int i = 0; i < 6; i++) q |= (g.payload()[i] & 0xffL) << (8 * i);
        assertEquals(1684, q & 0x7ff); assertEquals(364, (q >> 11) & 0x7ff); // clamped to +-1
    }
    @Test public void flightDataFields() {
        byte[] d = new byte[24]; d[0] = 12; d[2] = (byte) 0xf6; d[3] = (byte) 0xff; d[8] = (byte) 200; d[10] = 0x04; d[12] = 87; d[17] = 0x01 | 0x08;
        FlightData f = FlightData.parse(d);
        assertEquals(120, f.heightCm()); assertEquals(-10, f.northSpeed()); assertEquals(20, f.flightSeconds()); assertTrue(f.visionOk()); assertFalse(f.windWarning());
        assertEquals(87, f.battery()); assertTrue(f.flying()); assertTrue(f.hovering()); assertFalse(f.onGround());
        assertNull(FlightData.parse(new byte[10]));
    }
    @Test public void logDataDecodesVisualOdometry() {
        byte[] data = new byte[24]; ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(2, (short) 35); b.putShort(4, (short) -12); b.putShort(6, (short) 0); b.putFloat(8, 1.25f); b.putFloat(12, -0.5f); b.putFloat(16, -1.2f);
        int key = 0x5a; ByteArrayOutputStream payload = new ByteArrayOutputStream(); payload.write(0);
        int length = 12 + data.length; payload.write(0x55); payload.write(length); payload.write(length >> 8); payload.write(0); payload.write(29); payload.write(0);
        payload.write(key); payload.write(1); payload.write(2); payload.write(3);
        for (byte x : data) payload.write(x ^ key); payload.write(0); payload.write(0);
        FpvLog.Mvo m = FpvLog.parse(payload.toByteArray());
        assertNotNull(m); assertEquals(.35, m.vx(), 1e-9); assertEquals(-.12, m.vy(), 1e-9); assertEquals(1.25, m.x(), 1e-6); assertEquals(-.5, m.y(), 1e-6);
        byte[] corrupt = payload.toByteArray(); corrupt[1] = 0x54; assertNull(FpvLog.parse(corrupt));
        assertNull(FpvLog.parse(new byte[]{0, 0x55, 5, 0}));
    }

    // ---------- video assembler ----------
    private static List<byte[]> fragments(int nalNumber, byte[] nal, int mtu) {
        List<byte[]> out = new ArrayList<>(); int n = (nal.length + mtu - 1) / mtu;
        for (int i = 0; i < n; i++) {
            int from = i * mtu, to = Math.min(nal.length, from + mtu); byte[] p = new byte[2 + to - from];
            p[0] = (byte) nalNumber; p[1] = (byte) (i | (i == n - 1 ? 0x80 : 0)); System.arraycopy(nal, from, p, 2, to - from); out.add(p);
        }
        return out;
    }
    /** Single-slice pictures like Tello's: byte after the NAL header starts with first_mb_in_slice = 0 (bit '1'). */
    private static byte[] nal(int type, int size) { byte[] b = new byte[size]; Arrays.fill(b, (byte) 0x2a); b[0] = 0; b[1] = 0; b[2] = 0; b[3] = 1; b[4] = (byte) type; b[5] = (byte) 0x88; return b; }
    private static byte[] slice(int type, int size, boolean first) { byte[] b = nal(type, size); if (!first) b[5] = 0x2a; return b; }
    /** One GOP: SPS, PPS, IDR, then P slices. Returns datagrams; nal numbers continue from 'start'. */
    private static List<byte[]> stream(int start, int pFrames) {
        List<byte[]> out = new ArrayList<>(); int n = start;
        out.addAll(fragments(n++ & 0xff, nal(0x67, 14), 1000)); out.addAll(fragments(n++ & 0xff, nal(0x68, 8), 1000));
        out.addAll(fragments(n++ & 0xff, nal(0x65, 4000), 1000));
        for (int i = 0; i < pFrames; i++) out.addAll(fragments(n++ & 0xff, nal(0x41, 1500), 1000));
        return out;
    }
    private static List<byte[]> feed(FpvAssembler a, List<byte[]> packets) {
        List<byte[]> units = new ArrayList<>(); for (byte[] p : packets) { byte[] u = a.packet(p, p.length); if (u != null) units.add(u); } return units;
    }
    @Test public void cleanStreamGivesKeyframeWithConfigThenPFrames() {
        FpvAssembler a = new FpvAssembler(); List<byte[]> units = feed(a, stream(250, 10)); // crosses the 255 -> 0 wrap
        assertEquals(11, units.size()); assertEquals(14 + 8 + 4000, units.get(0).length); assertEquals(1500, units.get(1).length);
        assertEquals(0, a.losses()); assertFalse(a.consumeLoss()); assertFalse(a.waitingKey()); assertEquals(1, a.keyframes());
    }
    @Test public void everyLostDatagramIsDetectedAndPFramesWaitForNextKeyframe() {
        List<byte[]> s = stream(0, 10); s.remove(9); // a middle fragment of P frame #3 (IDR has 4 fragments: indices 2..5)
        FpvAssembler a = new FpvAssembler(); List<byte[]> units = feed(a, s);
        assertEquals(1, a.losses()); assertTrue(a.consumeLoss()); assertFalse(a.consumeLoss()); assertTrue(a.waitingKey());
        int before = units.size(); assertTrue(before >= 1 && before <= 4);
        List<byte[]> next = feed(a, stream(13, 2)); assertEquals(3, next.size()); assertFalse(a.waitingKey());
        assertEquals(1, a.losses());
    }
    @Test public void lostLastFragmentAndLostWholeNalAreDetected() {
        for (int drop : new int[]{5, 6, 7}) { // last IDR fragment, first P fragment, second P fragment
            List<byte[]> s = stream(0, 4); s.remove(drop); FpvAssembler a = new FpvAssembler(); feed(a, s);
            assertTrue("drop " + drop, a.losses() >= 1); assertTrue(a.consumeLoss());
        }
        List<byte[]> s = stream(0, 4); s.remove(7); s.remove(6); // the entire first P NAL
        FpvAssembler a = new FpvAssembler(); List<byte[]> units = feed(a, s); assertEquals(1, a.losses()); assertEquals(1, units.size());
    }
    @Test public void duplicatesAreIgnoredWithoutLoss() {
        List<byte[]> s = stream(0, 3); s.add(4, s.get(3)); FpvAssembler a = new FpvAssembler(); assertEquals(4, feed(a, s).size()); assertEquals(0, a.losses());
    }
    @Test public void multiSliceStreamIsGroupedPerPicture() {
        List<byte[]> s = new ArrayList<>(); int n = 0;
        s.addAll(fragments(n++, nal(0x67, 14), 1000)); s.addAll(fragments(n++, nal(0x68, 8), 1000));
        for (int pic = 0; pic < 3; pic++) for (int k = 0; k < 3; k++) s.addAll(fragments(n++, slice(pic == 1 ? 0x65 : 0x41, 600, k == 0), 1000));
        s.addAll(fragments(n++, nal(0x09, 6), 1000)); // AUD closes the last picture
        FpvAssembler a = new FpvAssembler(); List<byte[]> units = new ArrayList<>();
        for (byte[] p : s) for (byte[] u = a.packet(p, p.length); u != null; u = a.poll()) units.add(u);
        assertTrue(a.consumeLoss()); // first multi-slice picture: resync request once
        assertEquals(2, units.size()); assertEquals(14 + 8 + 3 * 600, units.get(0).length); assertEquals(3 * 600, units.get(1).length);
    }
    @Test public void startsOnlyAtAKeyframe() {
        List<byte[]> s = stream(0, 3); FpvAssembler a = new FpvAssembler(); List<byte[]> units = feed(a, s.subList(6, s.size()));
        assertTrue(units.isEmpty()); assertTrue(a.waitingKey());
        assertEquals(3, feed(a, stream(6, 2)).size());
    }

    // ---------- transport against a fake drone on localhost ----------
    private static final class FakeDrone implements AutoCloseable {
        final DatagramSocket socket; final List<FpvPacket.Frame> received = new CopyOnWriteArrayList<>(); final List<String> text = new CopyOnWriteArrayList<>();
        volatile SocketAddress client; volatile boolean running = true; final Thread thread;
        FakeDrone() throws Exception {
            socket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1")); socket.setSoTimeout(50);
            thread = new Thread(() -> { byte[] b = new byte[2048]; while (running) try {
                DatagramPacket p = new DatagramPacket(b, b.length); socket.receive(p); client = p.getSocketAddress();
                if (new String(b, 0, Math.min(9, p.getLength()), StandardCharsets.ISO_8859_1).equals("conn_req:")) { byte[] ack = "conn_ack:\u0096\u0017".getBytes(StandardCharsets.ISO_8859_1); socket.send(new DatagramPacket(ack, ack.length, client)); continue; }
                FpvPacket.Frame f = FpvPacket.parse(Arrays.copyOf(b, p.getLength()), p.getLength());
                if (f != null) received.add(f); else text.add(new String(b, 0, p.getLength(), StandardCharsets.ISO_8859_1));
            } catch (SocketTimeoutException idle) { } catch (Exception stop) { } }); thread.start();
        }
        void send(byte[] packet) throws Exception { socket.send(new DatagramPacket(packet, packet.length, client)); }
        List<FpvPacket.Frame> of(int command) { List<FpvPacket.Frame> r = new ArrayList<>(); for (FpvPacket.Frame f : received) if (f.command() == command) r.add(f); return r; }
        @Override public void close() throws Exception { running = false; socket.close(); thread.join(500); }
    }
    private static void await(java.util.function.BooleanSupplier ok) throws Exception { long end = System.nanoTime() + 3_000_000_000L; while (!ok.getAsBoolean() && System.nanoTime() < end) Thread.sleep(10); assertTrue(ok.getAsBoolean()); }
    private static long axes(FpvPacket.Frame f) { long q = 0; for (int i = 0; i < 6; i++) q |= (f.payload()[i] & 0xffL) << (8 * i); return q; }

    @Test public void transportHandshakeTranslatesControlAndReportsTelemetry() throws Exception {
        try (FakeDrone drone = new FakeDrone()) {
            FpvTransport t = new FpvTransport(null, "127.0.0.1", drone.socket.getLocalPort(), 6038);
            AtomicReference<Telemetry> seen = new AtomicReference<>();
            t.bitrate(2);
            t.connect(new Transport.Listener() { public void telemetry(Telemetry v) { seen.set(v); } public void message(String m) { } });
            try {
                assertTrue(t.connected());
                await(() -> !drone.of(FpvPacket.TIME).isEmpty() && !drone.of(FpvPacket.VIDEO_START).isEmpty() && !drone.of(FpvPacket.VIDEO_ENCODER_RATE).isEmpty());
                assertArrayEquals(new byte[]{2}, drone.of(FpvPacket.VIDEO_ENCODER_RATE).get(0).payload());
                await(() -> drone.of(FpvPacket.STICK).size() >= 3); // 20 Hz neutral sticks while idle
                assertEquals(1024, axes(drone.of(FpvPacket.STICK).get(0)) & 0x7ff);
                t.send("rc 0 40 0 0"); int from = drone.received.size();
                await(() -> drone.received.subList(from, drone.received.size()).stream().anyMatch(f -> f.command() == FpvPacket.STICK && ((axes(f) >> 11) & 0x7ff) == 1288));
                Thread.sleep(450); int later = drone.received.size(); // stick older than 300 ms falls back to hover
                await(() -> drone.received.subList(later, drone.received.size()).stream().anyMatch(f -> f.command() == FpvPacket.STICK && ((axes(f) >> 11) & 0x7ff) == 1024));
                t.send("takeoff"); t.send("land"); t.send("streamon"); t.send("command"); t.send("streamoff");
                await(() -> !drone.of(FpvPacket.TAKEOFF).isEmpty() && !drone.of(FpvPacket.LAND).isEmpty());
                try { t.send("forward 100"); fail("SDK motion must be refused"); } catch (IllegalArgumentException expected) { }
                t.send("emergency"); await(() -> drone.text.contains("emergency"));
                byte[] fd = new byte[24]; fd[0] = 7; fd[12] = 64; fd[10] = 4; drone.send(FpvPacket.build(FpvPacket.FLIGHT_MSG, 0x48, 1, fd));
                await(() -> seen.get() != null); assertEquals(64, seen.get().battery()); assertEquals(70, seen.get().heightCm()); assertTrue(t.flight().visionOk());
                drone.send(FpvPacket.build(FpvPacket.LOG_HEADER, 0x50, 2, new byte[]{0x34, 0x12, 0, 0}));
                await(() -> drone.of(FpvPacket.LOG_HEADER).stream().anyMatch(f -> f.payload().length == 3 && (f.payload()[1] & 0xff) == 0x34 && (f.payload()[2] & 0xff) == 0x12));
                assertTrue(t.diagnostics().contains("bitrate=1,5 Mbps"));
            } finally { t.close(); }
        }
    }
    @Test public void transportRefusesWhenDroneNeverAcknowledges() throws Exception {
        try (DatagramSocket silent = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            FpvTransport t = new FpvTransport(null, "127.0.0.1", silent.getLocalPort(), 6038);
            try { t.connect(new Transport.Listener() { public void telemetry(Telemetry v) { } public void message(String m) { } }); fail("must not connect"); }
            catch (IllegalStateException expected) { assertTrue(expected.getMessage().contains("nyalakan")); }
            assertFalse(t.connected());
            try { t.send("takeoff"); fail("no takeoff without a connection"); } catch (IllegalStateException expected) { }
        }
    }
}
