import id.zekken.moontopia.core.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Host tests for 0.4.0: Open-Loop flight without WLM/OSD, Force Land throttle-down, 4-axis analog gamepad, and 07/46 timeout. */
public final class OpenLoopAndGamepadTests {
    static int checks;
    static void check(boolean ok, String msg) { checks++; if (!ok) throw new AssertionError(msg); }
    static byte[] header(int n, int session, int type) {
        byte[] b = new byte[n];
        Duml.put16(b, 0, n | 0x8000);
        Duml.put16(b, 2, session);
        b[6] = (byte) type;
        for (int i = 0; i < 7; i++) b[7] ^= b[i];
        return b;
    }
    static int channel(byte[] payload, int k) {
        int out = 0;
        for (int bit = 0; bit < 11; bit++) {
            int at = 24 + k * 11 + bit;
            out |= ((payload[at / 8] >> (at % 8)) & 1) << bit;
        }
        return out;
    }
    public static void main(String[] args) throws Exception {
        // 1. BleRegistration 07/46 payload 02 timeout detection & lowercase UUID support
        Duml.Packet reqLower = BleRegistration.request("284ae5b8d76b3375a04a6417ad71bea3", 0xc010);
        check(reqLower.id == 0x45 && reqLower.set == 7, "lowercase 32-hex UUID accepted");
        BleRegistration reg = new BleRegistration(0xc010);
        reg.receive(new Duml.Packet(7, 2, 0xc010, 0xc0, 7, 0x45, new byte[]{0, 2}), 1000);
        Duml.Packet timeoutNotif = new Duml.Packet(7, 2, 0x0001, 0x40, 7, 0x46, new byte[]{2});
        check(reg.isApprovalTimeout(timeoutNotif, 21024), "07/46 payload 02 detected as 20s pairing timeout");
        check(!reg.isApprovalTimeout(new Duml.Packet(7, 2, 0x0001, 0x40, 7, 0x46, new byte[]{1}), 21024), "07/46 payload 01 is not timeout");

        // 2. FlightInput 4-axis analog gamepad (including yaw + deadzone)
        FlightInput in = new FlightInput();
        in.foreground(true);
        in.enable();
        in.gain(0.4);
        in.updateAnalog(0.05, -0.04, 0.02, 0.07, 1000);
        double[] dz = in.sample(1010);
        check(dz[0] == 0 && dz[1] == 0 && dz[2] == 0 && dz[3] == 0, "small stick jitter filtered by deadzone");
        in.updateAnalog(0, 1.0, 0.5, -1.0, 2000);
        double[] liveAxes = in.sample(2020);
        check(liveAxes[1] > 0.39 && liveAxes[2] > 0.15 && liveAxes[3] < -0.39, "analog pitch, throttle, and yaw scale with gain");

        // 3. NeoClient Open-Loop mode: takeoff, 20 Hz sticks (with yaw), and Force Land throttle-down WITHOUT WLM or OSD
        AtomicBoolean alive = new AtomicBoolean(true), sawBootstrap = new AtomicBoolean(false), sawTakeoff = new AtomicBoolean(false), sawYaw = new AtomicBoolean(false), sawThrottleDown = new AtomicBoolean(false);
        List<String> events = new CopyOnWriteArrayList<>();
        DatagramSocket peer = new DatagramSocket(new InetSocketAddress("127.0.0.1", 0));
        peer.setSoTimeout(150);
        Thread server = new Thread(() -> {
            byte[] buf = new byte[4096];
            int acknowledged = 0;
            while (alive.get()) {
                try {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    peer.receive(p);
                    byte[] rx = Arrays.copyOf(buf, p.getLength());
                    int session = Duml.le16(rx, 2);
                    if (rx[6] == 0) {
                        acknowledged = Duml.le16(rx, 8);
                        byte[] ack = header(9, session, 1);
                        peer.send(new DatagramPacket(ack, ack.length, p.getSocketAddress()));
                    } else if (rx[6] == 4) {
                        // Reply with bare STAT packet: NO WLM, NO OSD telemetry!
                        byte[] stat = header(34, session, 1);
                        Duml.put16(stat, 24, acknowledged);
                        peer.send(new DatagramPacket(stat, stat.length, p.getSocketAddress()));
                    } else if (rx[6] == 5) {
                        byte[] ack = header(34, session, 1);
                        acknowledged = Duml.le16(rx, 4);
                        Duml.put16(ack, 24, acknowledged);
                        peer.send(new DatagramPacket(ack, ack.length, p.getSocketAddress()));
                        for (Duml.Packet frame : Duml.parse(Arrays.copyOfRange(rx, 20, rx.length))) {
                            if (frame.set == 1 && frame.id == 10) {
                                int throttle = channel(frame.payload, 2);
                                int yaw = channel(frame.payload, 3);
                                if (yaw > 1100) sawYaw.set(true);
                                if (throttle < 600) sawThrottleDown.set(true);
                            }
                            if (frame.set == 0x51 && frame.id == 1) {
                                for (Duml.Packet inner : Duml.parse(frame.payload)) {
                                    if (inner.set == 0x51 && inner.id == 2) sawBootstrap.set(true);
                                    if (inner.set == 3 && inner.id == 0x2a && inner.payload.length == 1 && inner.payload[0] == 1) sawTakeoff.set(true);
                                }
                            }
                        }
                    }
                } catch (SocketTimeoutException ignored) {
                } catch (Exception e) {
                    if (alive.get()) throw new RuntimeException(e);
                }
            }
        }, "fake-neo-openloop");
        server.setDaemon(true);
        server.start();

        NeoClient client = new NeoClient("0123456789ABCDEF0123456789ABCDEF", (k, m) -> events.add(k + ":" + m));
        try {
            client.openLoop(true);
            client.connect(DatagramSocket::new, "127.0.0.1", peer.getLocalPort());
            long deadline = System.currentTimeMillis() + 2000;
            while (!client.controlReady() && System.currentTimeMillis() < deadline) Thread.sleep(20);
            check(client.linked() && !client.negotiated() && client.telemetry() == null && client.controlReady(), "open-loop ready immediately after UDP link without WLM/OSD");
            // flight() deliberately rejects a busy send window; wait for the peer's
            // bootstrap ACK to be applied rather than racing the transport worker.
            deadline = System.currentTimeMillis() + 2000;
            boolean drained = false;
            while (System.currentTimeMillis() < deadline) {
                if (sawBootstrap.get() && client.transportSummary().contains("pending=0 ")) { drained = true; break; }
                Thread.sleep(5);
            }
            check(sawBootstrap.get() && client.linked() && drained, "bootstrap acknowledged before flight request: " + events);
            client.input.foreground(true);
            client.input.enable();
            client.flight(1);
            for (int i = 0; i < 6; i++) {
                client.input.updateAnalog(0, 0, 0, 1.0, NeoClient.now());
                Thread.sleep(45);
            }
            check(sawTakeoff.get(), "open-loop takeoff sent without OSD/WLM: " + events);
            check(sawYaw.get(), "open-loop analog yaw stick reaches peer");
            client.forceLand();
            Thread.sleep(250);
            check(sawThrottleDown.get(), "forceLand sends manual throttle-down descent stick");
        } finally {
            client.stop();
            alive.set(false);
            peer.close();
            server.join(300);
        }
        System.out.println("PASS: " + checks + " Open-Loop, Force Land, Gamepad 4-axis, and BLE 07/46 timeout checks.");
    }
}
