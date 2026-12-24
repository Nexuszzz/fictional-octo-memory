import id.zekken.moontopia.core.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Dedicated Moontopia 1.0.0 verification suite covering every root cause diagnosed from Skysko 0.1.1:
 * 1. Fresh pending sticks are NOT clobbered at 80 ms; stale sticks (>=180 ms) ARE neutralized safely without killing UDP.
 * 2. Unacked discrete takeoff/land (>180 ms) repairs slot in-place with neutral instead of throwing mid-flight.
 * 3. Smooth slew-rate ramp on touch input (no bang-bang jerks) + instant zero on Neutral/TTL expiry + gamepad expo.
 * 4. Fragment #0 VPS/SPS/PPS sniffing salvages HEVC config even when a large 1080p IDR loses trailing packets.
 * 5. HEVC Continuity Mode keeps video alive across single-frame packet loss (no permanent black screen!) while triggering background IDR refresh.
 * 6. Reconnect with cached VPS/SPS/PPS on a P-frame-only stream (nals=[1,35,40]) bootstraps decoder after 1.5 s instead of staying black forever.
 * 7. Loopback NeoClient: 03/D7 transfer ACK, 51/17 dedup, multi-vector IDR (09/A8 + 09/FD + 02/B5 + 18/47 + 01/01), persistent config cache, airborne startReason protection.
 */
public final class MoontopiaFixTests {
    static int checks;
    static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + label);
    }

    static int channel(byte[] rawUdp, int k) {
        Duml.Packet p = Duml.parse(Arrays.copyOfRange(rawUdp, 20, rawUdp.length)).get(0);
        int out = 0;
        for (int bit = 0; bit < 11; bit++) {
            int at = 24 + k * 11 + bit;
            out |= ((p.payload[at / 8] >> (at % 8)) & 1) << bit;
        }
        return out;
    }

    static byte[] videoPkt(int session, int id, int part, int count, byte[] payload) {
        byte[] b = OpenLoopAndGamepadTests.header(20 + payload.length, session, 2);
        Duml.put16(b, 4, (id * 128 + part) * 8);
        b[7] = 0;
        for (int i = 0; i < 7; i++) b[7] ^= b[i];
        b[16] = (byte) id;
        b[17] = (byte) ((count & 127) | ((part & 1) << 7));
        Duml.put16(b, 18, part >> 1);
        System.arraycopy(payload, 0, b, 20, payload.length);
        return b;
    }

    static void testFreshSticksPreservedAndStaleNeutralized() {
        NeoWire wire = new NeoWire(0x4242, 0x1000);
        byte[] stick = NeoWire.stick(new double[]{0, 0.25, 0, 0}, 50, 1);
        wire.frame(stick, 1000, true);
        // At +80 ms (fresh!): neutralizeStalePendingSticks must NOT overwrite pilot pitch!
        wire.neutralizeStalePendingSticks(1080);
        List<byte[]> earlyRetry = wire.retry(1120);
        check(earlyRetry.size() == 1 && channel(earlyRetry.get(0), 1) > 1100,
                "fresh stick (<180ms) retains pilot pitch during 80ms tick & first retry");
        // At +220 ms (stale >=180ms!): MUST neutralize in-place without throwing!
        List<byte[]> staleRetry = wire.retry(1225);
        check(staleRetry.size() == 1 && channel(staleRetry.get(0), 1) == 1024,
                "stale stick (>=180ms) neutralized in-place without killing UDP session");
        // Only at >2000ms total stall should an exception terminate the dead link.
        boolean stalled = false;
        try { wire.retry(3005); } catch (IllegalStateException e) { stalled = true; }
        check(stalled, "total 2000ms stall still terminates dead link");
    }

    static void testSafeWindowHeadOfLineRetryAndFreshSendFloor() {
        check(NeoWire.MAX_PENDING <= 8 && NeoWire.MAX_PENDING < 20,
                "MAX_PENDING must stay strictly below Neo 1's 20-slot (0x0014) SYN window: " + NeoWire.MAX_PENDING);
        NeoWire wire = new NeoWire(0x5151, 0x3000);
        for (int i = 0; i < 6; i++) {
            wire.frame(NeoWire.stick(new double[4], 100 + i, i + 1), 1000, false);
        }
        // Advance floor past first two packets so remaining packets have stale h[8:10] == 0x3000.
        wire.ack(0x3010);
        // Head-of-line retry (maxBurst=1) MUST emit ONLY 1 packet AND refresh h[8:10] to current sendFloor (0x3010)!
        List<byte[]> hol = wire.retry(1120, 1);
        check(hol.size() == 1, "head-of-line retry sends strictly 1 packet when peer end26 > ack24");
        check(Duml.le16(hol.get(0), 4) == 0x3018 && Duml.le16(hol.get(0), 8) == 0x3010 && NeoWire.validDatagram(hol.get(0), 0x5151),
                "retransmitted packet refreshes stale sendFloor header [8:10] to 0x3010 with valid XOR checksum");
        // Default retry MUST cap burst at MAX_RETRY_BURST (2), never blasting 8 packets!
        List<byte[]> capped = wire.retry(1230);
        check(capped.size() == NeoWire.MAX_RETRY_BURST && capped.size() <= 2,
                "default retry caps burst at " + NeoWire.MAX_RETRY_BURST + " packets (no 8-packet storm)");

        // BackgroundProtocolQueue keeps all 3 distinct 09/FD subtypes while coalescing duplicates.
        BackgroundProtocolQueue bg = new BackgroundProtocolQueue();
        NeoWlm wlm = new NeoWlm("0123456789ABCDEF0123456789ABCDEF", () -> 1);
        int[] seq = {10};
        for (byte[] p : NeoWire.liveViewParams(() -> ++seq[0])) bg.offer(wlm.tunnel(p));
        for (byte[] p : NeoWire.liveViewParams(() -> ++seq[0])) bg.offer(wlm.tunnel(p));
        check(bg.size() == 3, "BackgroundProtocolQueue preserves all 3 distinct 09/FD subtypes without duplicates");

        // Neutral sticks while activeControl=true MUST NEVER enter deferred (criticalQueued=0) even when window is full!
        try {
            NeoClient nc = new NeoClient("0123456789ABCDEF0123456789ABCDEF", (k, m) -> {});
            NeoWire fullWire = new NeoWire(0x5252, 0x4000);
            for (int i = 0; i < NeoWire.MAX_PENDING; i++) {
                fullWire.frame(NeoWire.stick(new double[4], 200 + i, i + 1), 1000, false);
            }
            java.lang.reflect.Field wf = NeoClient.class.getDeclaredField("wire"); wf.setAccessible(true); wf.set(nc, fullWire);
            java.lang.reflect.Method fs = NeoClient.class.getDeclaredMethod("framedStick", byte[].class, boolean.class, boolean.class, long.class);
            fs.setAccessible(true);
            fs.invoke(nc, NeoWire.stick(new double[4], 300, 99), true, false, 1050L);
            check(nc.transportSummary().contains("criticalQueued=0"),
                    "neutral stick under full window must NEVER pollute critical deferred queue: " + nc.transportSummary());
            nc.stop();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static void testDiscreteFlightSlotRepairNoMidAirKill() {
        NeoWire wire = new NeoWire(0x4242, 0x2000);
        wire.frame(NeoWire.flight(1, 77), 1000, true, false);
        check(wire.retry(1150).isEmpty(), "discrete takeoff waits cleanly before repair window");
        List<byte[]> repaired = wire.retry(1190);
        check(repaired.size() == 1 && wire.repairedSlots() == 1, "lost discrete slot repaired instead of crashing session");
        Duml.Packet p = Duml.parse(Arrays.copyOfRange(repaired.get(0), 20, repaired.get(0).length)).get(0);
        check(p.set == 1 && p.id == 0x0a && channel(repaired.get(0), 0) == 1024 && channel(repaired.get(0), 2) == 1024,
                "repaired slot sends safe neutral stick, NEVER replays Takeoff");
    }

    static void testSmoothRampAndInstantNeutral() {
        FlightInput in = new FlightInput();
        in.foreground(true);
        in.enable();
        in.gain(0.4);
        in.update("W", 1000);
        double[] s1 = in.flightSample(1050);
        in.update("W", 1050);
        double[] s2 = in.flightSample(1100);
        in.update("W", 1100);
        double[] s3 = in.flightSample(1200);
        check(s1[1] > 0 && s1[1] < s2[1] && s2[1] < s3[1] && Math.abs(s3[1] - 0.4) < 1e-6,
                "touch W ramps smoothly (no bang-bang jump): " + s1[1] + " -> " + s2[1] + " -> " + s3[1]);
        // Instant neutral snaps to exact zero immediately.
        in.instantNeutral(1210);
        double[] z = in.flightSample(1215);
        check(z[0] == 0 && z[1] == 0 && z[2] == 0 && z[3] == 0, "instantNeutral zeroes ramped axes immediately");
        // Deadman TTL expiry (>250 ms) snaps straight to zero.
        in.update("D", 2000);
        in.flightSample(2050);
        double[] expired = in.flightSample(2260);
        check(expired[0] == 0, "TTL expiry snaps ramped stick to zero");
    }

    static void testHevcSniffContinuityAndBootstrap() {
        byte[] vpsSpsPps = Duml.hex("000000014001110000000142012200000001440133");
        byte[] idr = Duml.concat(vpsSpsPps, Duml.hex("00000001260155"));
        byte[] pFrame = Duml.hex("000000010201aa55");

        // A. Fragment #0 VPS/SPS/PPS sniffing + 450 ms startup IDR assembly window (saves out-of-order part 0!).
        List<HevcStream.Frame> out = new ArrayList<>();
        HevcStream stream = new HevcStream(out::add, true);
        NeoVideo video = new NeoVideo(stream);
        byte[] idrPart0 = Arrays.copyOf(idr, 18);
        byte[] idrPart1 = Arrays.copyOfRange(idr, 18, idr.length);
        // Simulate exact user log: part 1 arrives first, part 0 delayed 260 ms (previously dropped at 180 ms!).
        video.accept(videoPkt(1, 2, 1, 2, idrPart1), 1000);
        video.expire(1250);
        check(video.dropped == 0, "startup IDR waits 450 ms for delayed part 0 instead of dropping at 180 ms");
        video.accept(videoPkt(1, 2, 0, 2, idrPart0), 1260);
        check(out.size() == 1 && out.get(0).keyframe && stream.configured() && stream.hasReceivedKeyframe(),
                "delayed part 0 completes startup IDR cleanly with zero drops");

        // B. Continuity mode survives single-frame drop AFTER first real IDR without freezing screen!
        video.accept(videoPkt(1, 3, 0, 2, Arrays.copyOf(pFrame, 4)), 1533); // dropped partial P-frame!
        video.expire(1900);
        check(video.dropped >= 1 && !stream.waiting() && stream.needsKeyframeRefresh(),
                "single drop after IDR requests background refresh while keeping screen unlocked in continuity mode");
        video.accept(videoPkt(1, 4, 0, 1, pFrame), 1933);
        check(out.size() == 2 && !out.get(1).keyframe,
                "P-frames continue rendering cleanly after single drop instead of permanent black screen");

        // C. MediaTek protection: BEFORE first real IDR (keys==0), NEVER feed orphan P-frames (prevents c2.mtk IllegalStateException)!
        byte[] cached = stream.exportConfiguration();
        List<HevcStream.Frame> reOut = new ArrayList<>();
        HevcStream reStream = new HevcStream(reOut::add, true);
        reStream.seedConfiguration(cached);
        check(reStream.configured() && reStream.waiting() && !reStream.hasReceivedKeyframe(),
                "cached VPS/SPS/PPS seeded immediately on reconnect while strictly waiting for first real IDR");
        for (int i = 0; i < 60; i++) {
            reStream.accept(pFrame, 5000 + i * 33);
        }
        check(reOut.isEmpty() && reStream.waiting() && reStream.needsKeyframeRefresh(),
                "orphan P-frames are NOT fed before first real IDR (prevents MediaTek decoder stall/crash)");
        reStream.accept(Duml.hex("00000001260155"), 7200); // IDR without repeating VPS/SPS/PPS uses cached config!
        check(reOut.size() == 1 && reOut.get(0).keyframe && !reStream.waiting(),
                "real IDR immediately decodes using cached VPS/SPS/PPS");
    }

    static void testClientProtocolAndConfigPersistence() throws Exception {
        AtomicBoolean saw02B5 = new AtomicBoolean(), saw09FD = new AtomicBoolean(), saw02EB17 = new AtomicBoolean(), sawD7Ack = new AtomicBoolean();
        AtomicBoolean sawRejected09A8 = new AtomicBoolean(), sawRejected1847 = new AtomicBoolean(), sawRejectedEb13 = new AtomicBoolean();
        AtomicInteger frames = new AtomicInteger(), configCallbacks = new AtomicInteger(), reopenRequests = new AtomicInteger();
        AtomicReference<byte[]> savedCfg = new AtomicReference<>();

        try (DatagramSocket peer = new DatagramSocket(new InetSocketAddress("127.0.0.1", 0))) {
            peer.setSoTimeout(150);
            AtomicBoolean alive = new AtomicBoolean(true);
            AtomicBoolean airborne = new AtomicBoolean(false);
            AtomicInteger startReason = new AtomicInteger(0);
            Thread t = new Thread(() -> {
                byte[] buf = new byte[4096];
                boolean sentD7 = false;
                while (alive.get()) {
                    try {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        peer.receive(p);
                        byte[] rx = Arrays.copyOf(buf, p.getLength());
                        int session = Duml.le16(rx, 2);
                        if (rx[6] == 0) {
                            byte[] ack = OpenLoopAndGamepadTests.header(9, session, 1);
                            peer.send(new DatagramPacket(ack, ack.length, p.getSocketAddress()));
                        } else if (rx[6] == 4) {
                            byte[] osd = new byte[42];
                            Duml.put32(osd, 32, airborne.get() ? (8 | 4) : 2);
                            osd[38] = (byte) startReason.get();
                            byte[] f = new Duml.Packet(3, 2, 10, 0, 3, 0x43, osd).encode();
                            byte[] msg = OpenLoopAndGamepadTests.header(34 + f.length, session, 1);
                            System.arraycopy(f, 0, msg, 34, f.length);
                            peer.send(new DatagramPacket(msg, msg.length, p.getSocketAddress()));
                            if (!sentD7) {
                                sentD7 = true;
                                byte[] d7 = new Duml.Packet(3, 2, 99, 0x40, 3, 0xd7, new byte[]{1, 1, 1, 0x41}).encode();
                                byte[] d7msg = OpenLoopAndGamepadTests.header(34 + d7.length, session, 1);
                                System.arraycopy(d7, 0, d7msg, 34, d7.length);
                                peer.send(new DatagramPacket(d7msg, d7msg.length, p.getSocketAddress()));
                            }
                        } else if (rx[6] == 5) {
                            byte[] ack = OpenLoopAndGamepadTests.header(34, session, 1);
                            Duml.put16(ack, 24, Duml.le16(rx, 4));
                            peer.send(new DatagramPacket(ack, ack.length, p.getSocketAddress()));
                            for (Duml.Packet pkt : Duml.parse(Arrays.copyOfRange(rx, 20, rx.length))) {
                                if (pkt.set == 0x18 && pkt.id == 0x47) sawRejected1847.set(true);
                                if (pkt.set == 3 && pkt.id == 0xd7 && (pkt.type & 0x80) != 0) sawD7Ack.set(true);
                                if (pkt.set == 0x51 && pkt.id == 1) {
                                    for (Duml.Packet in : Duml.parse(pkt.payload)) {
                                        if (in.set == 0x02 && in.id == 0xb5) saw02B5.set(true);
                                        if (in.set == 0x02 && in.id == 0xeb) {
                                            if (in.payload.length == 17) saw02EB17.set(true);
                                            else sawRejectedEb13.set(true);
                                        }
                                        if (in.set == 0x09 && in.id == 0xfd) saw09FD.set(true);
                                        if (in.set == 0x09 && in.id == 0xa8) sawRejected09A8.set(true);
                                        if (in.set == 0x51 && in.id == 2) {
                                            byte[] ann = Duml.concat(Duml.hex("00001a"), "ABCDEFGHIJKLMNOPQRST".getBytes(), new byte[]{0});
                                            CoreTests.reply(peer, p, session, new Duml.Packet(0xe9, 0xee, 55, 0x40, 0x51, 8, ann));
                                        }
                                        if (in.set == 0x51 && in.id == 6 && (in.type & 0x80) == 0) {
                                            CoreTests.reply(peer, p, session, new Duml.Packet(0xe9, 0xee, in.seq, 0xc0, 0x51, 6, new byte[]{0}));
                                            CoreTests.reply(peer, p, session, new Duml.Packet(0xe9, 0xee, 77, 0x40, 0x51, 6, in.payload));
                                        }
                                    }
                                }
                            }
                        }
                    } catch (SocketTimeoutException ignored) {
                    } catch (Exception e) { if (alive.get()) throw new RuntimeException(e); }
                }
            }, "moontopia-test-peer");
            t.setDaemon(true);
            t.start();

            NeoClient client = new NeoClient("0123456789ABCDEF0123456789ABCDEF", new NeoClient.Listener() {
                public void event(String k, String m) {}
                public void video(HevcStream.Frame f) { frames.incrementAndGet(); }
                public void videoConfig(byte[] cfg) { savedCfg.set(cfg); configCallbacks.incrementAndGet(); }
                public void renegotiateVideoSession() { reopenRequests.incrementAndGet(); }
            });
            try {
                client.connect(DatagramSocket::new, "127.0.0.1", peer.getLocalPort());
                SessionStartupTests.await(client::controlReady, 3000, "client ready");
                SessionStartupTests.await(() -> saw02B5.get() && saw09FD.get() && saw02EB17.get(), 3000, "0x00-accepted 02/B5 + 09/FD + 17B 02/EB sent");
                check(!sawRejected09A8.get() && !sawRejected1847.get(), "0xE0-rejected commands 09/A8 & 18/47 are not sent");
                check(!sawRejectedEb13.get(), "0xD6-rejected 13-byte 02/EB init is not sent");
                Thread.sleep(150);
                check(!sawD7Ack.get(), "03/D7 flight-record download requests are NOT ACKed during live flight");
                check(!client.phase().contains("menunggu telemetri"), "phase label updates once telemetry arrives: " + client.phase());

                // Airborne non-zero startReason must NOT revoke active pilot sticks while motors are spinning!
                airborne.set(true);
                client.input.foreground(true);
                client.input.enable();
                Thread.sleep(100);
                startReason.set(0x05);
                Thread.sleep(150);
                check(client.input.enabled() && client.controlReady(),
                        "airborne transient startReason must NOT lock out pilot while motors are spinning");

                // Send IDR -> caches VPS/SPS/PPS -> toggle video off/on -> cached config stays alive!
                NeoWire wire = (NeoWire) VideoRecoveryLoopbackTests.field(client, "wire");
                DatagramSocket local = (DatagramSocket) VideoRecoveryLoopbackTests.field(client, "socket");
                byte[] idr = Duml.hex("00000001400111000000014201220000000144013300000001260155");
                byte[] pkt = videoPkt(wire.session, 1, 0, 1, idr);
                peer.send(new DatagramPacket(pkt, pkt.length, InetAddress.getByName("127.0.0.1"), local.getLocalPort()));
                SessionStartupTests.await(() -> configCallbacks.get() > 0 && frames.get() == 1, 1500, "video config cached");
                client.videoEnabled(false);
                Thread.sleep(60);
                client.videoEnabled(true);
                SessionStartupTests.await(client::hasVideoConfig, 1500, "cached VPS/SPS/PPS survives video toggle without waiting for new IDR");

                // Back-to-back UDP disconnect -> UDP reconnect (same Wi-Fi) MUST succeed cleanly with cached VPS/SPS/PPS!
                client.disconnect();
                SessionStartupTests.await(() -> !client.linked(), 1500, "UDP disconnected cleanly");
                client.connect(DatagramSocket::new, "127.0.0.1", peer.getLocalPort());
                SessionStartupTests.await(client::controlReady, 3000, "UDP reconnects cleanly right after disconnect");
                check(client.hasVideoConfig(), "cached VPS/SPS/PPS survives full UDP disconnect -> reconnect cycle");

                // Ground-only Stage 2 auto-reopen: when P-frames arrive with 0 IDRs on the ground, auto-reopen triggers cleanly!
                airborne.set(false);
                NeoWire wire2 = (NeoWire) VideoRecoveryLoopbackTests.field(client, "wire");
                DatagramSocket local2 = (DatagramSocket) VideoRecoveryLoopbackTests.field(client, "socket");
                byte[] pOnly = videoPkt(wire2.session, 1, 0, 1, Duml.hex("000000010201aabb"));
                peer.send(new DatagramPacket(pOnly, pOnly.length, InetAddress.getByName("127.0.0.1"), local2.getLocalPort()));
                SessionStartupTests.await(() -> reopenRequests.get() == 1, 6500, "ground auto-reopen triggers after 5s of 0-IDR P-frame stream");
            } finally {
                client.stop();
                alive.set(false);
                t.join(400);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        testFreshSticksPreservedAndStaleNeutralized();
        testSafeWindowHeadOfLineRetryAndFreshSendFloor();
        testDiscreteFlightSlotRepairNoMidAirKill();
        testSmoothRampAndInstantNeutral();
        testHevcSniffContinuityAndBootstrap();
        testClientProtocolAndConfigPersistence();
        // 1.0.5 Hybrid Landing test: Strict Mode Land sends 0x02, suppresses 03/F9 modeManual, sends full throttle-down (ch 364),
        // schedules 0x1E confirm land after 600 ms while airborne, and aborts immediately when pilot pushes R (throttle up) or lands!
        testStrictModeHybridLanding();
        // 1.0.7 Post-firmware video fix: packet[19] small flags (0x01..0x03), noHead0 hex forensics, >511-part mega-frame preservation, consecutiveDiscontinuities.
        testPostFirmwareByte19FlagsAndNoHeadForensics();
        // 1.0.14 Wi-Fi Auto-GDR: 08/72 AirLink IDR request + 1.5s Auto-GDR on continuous P-frame-only stream without UDP reopen + upgrade on real IDR!
        testWifiAutoGdrAnd0872();
        System.out.println("PASS: " + checks + " Moontopia Wi-Fi Auto-GDR, post-FW video, hybrid-landing, anti-deadlock & HEVC-continuity checks.");
    }

    static void testPostFirmwareByte19FlagsAndNoHeadForensics() {
        byte[] idr = Duml.hex("0000000140011100000001420122000000014401330000000126015566778899");
        byte[] pFrame = Duml.hex("000000010201aabbccddeeff11223344");
        List<HevcStream.Frame> out = new ArrayList<>();
        HevcStream stream = new HevcStream(out::add, true);
        NeoVideo video = new NeoVideo(stream);

        // 1. Startup IDR with packet[19] = 0x00, followed by flagged P-frames & IDR with packet[19] = 0x01, 0x02, 0x03
        // (Previously part = 512 / 1024 / 1536 < MAX_PARTS(2048), causing 41% partial/noHead drops!)
        video.accept(videoPkt(1, 1, 0, 1, idr), 1000);
        int[] flags = {0x01, 0x02, 0x03};
        for (int i = 0; i < flags.length; i++) {
            int fid = 2 + i;
            byte[] p0 = videoPkt(1, fid, 0, 2, Arrays.copyOf(pFrame, 8));
            byte[] p1 = videoPkt(1, fid, 1, 2, Arrays.copyOfRange(pFrame, 8, pFrame.length));
            p0[19] = (byte) flags[i];
            p1[19] = (byte) flags[i];
            video.accept(p0, 1033 + i * 33);
            video.accept(p1, 1034 + i * 33);
        }
        // 2. Flagged ONLY on fragment #0 (b19=0x02) while fragment #1 has b19=0x00 (e.g. slice-start/IDR flag)
        byte[] idr0 = videoPkt(1, 5, 0, 2, Arrays.copyOf(idr, 20));
        byte[] idr1 = videoPkt(1, 5, 1, 2, Arrays.copyOfRange(idr, 20, idr.length));
        idr0[19] = 0x02;
        video.accept(idr0, 1150);
        video.accept(idr1, 1151);

        check(video.dropped == 0 && out.size() == 5 && out.get(4).keyframe,
                "packet[19] flags 0x01/0x02/0x03 reassemble with 0 drops & 0 noHead: out=" + out.size() + " " + video.summary());
        String sum1 = video.summary();
        check(sum1.contains("noHead=0") && sum1.contains("flag19=7") && sum1.contains("b19Mask=0x03") && sum1.contains("b19_0=["),
                "summary reports exact flag19 count, mask, and header sample: " + sum1);

        // 3. Genuine missing part 0 triggers noHead=1 AND captures exact raw header hex (noHead0=[...])!
        byte[] miss1 = videoPkt(1, 6, 1, 3, Arrays.copyOfRange(pFrame, 4, 10));
        byte[] miss2 = videoPkt(1, 6, 2, 3, Arrays.copyOfRange(pFrame, 10, pFrame.length));
        video.accept(miss1, 1200);
        video.accept(miss2, 1201);
        video.expire(1600);
        String sum2 = video.summary();
        check(video.dropped == 1 && sum2.contains("noHead=1") && sum2.contains("noHead0=[id=6 n=2 range=1..2 exp=3")
                && sum2.contains("h16=06830000"),
                "genuine noHead captures exact raw h16 header and part range: " + sum2);
        check(stream.consecutiveDiscontinuities() == 1, "consecutiveDiscontinuities increments on drop");

        // Next IDR resets consecutiveDiscontinuities back to 0!
        video.accept(videoPkt(1, 7, 0, 1, idr), 1650);
        check(stream.consecutiveDiscontinuities() == 0, "fresh IDR clears consecutiveDiscontinuities streak");

        // 4. Genuine 520-part mega-frame (parts 512..519 legitimately have b19=1 AFTER 512 parts already assembled) still succeeds!
        List<HevcStream.Frame> megaOut = new ArrayList<>();
        NeoVideo megaVideo = new NeoVideo(new HevcStream(megaOut::add, true));
        int totalParts = 520;
        int wrappedCount = totalParts & 0x7f;
        for (int part = 0; part < totalParts; part++) {
            byte[] payload = (part == 0) ? idr : new byte[]{0x11, 0x22, 0x33, 0x44};
            byte[] pkt = videoPkt(1, 10, part, wrappedCount, payload);
            megaVideo.accept(pkt, 2000 + part);
        }
        megaVideo.accept(videoPkt(1, 11, 0, 1, pFrame), 2600);
        check(megaVideo.dropped == 0 && megaOut.size() == 2 && megaOut.get(0).keyframe,
                "legitimate 520-part mega-frame (>511 parts) still uses 17-bit part index cleanly: " + megaVideo.summary());
    }

    static void testStrictModeHybridLanding() throws Exception {
        AtomicBoolean alive = new AtomicBoolean(true);
        AtomicBoolean airborne = new AtomicBoolean(true);
        AtomicBoolean sawLand02 = new AtomicBoolean(false);
        AtomicBoolean sawForceLand1E = new AtomicBoolean(false);
        AtomicBoolean sawFullThrottleDown = new AtomicBoolean(false);
        AtomicInteger modeManualAfterLand = new AtomicInteger(0);
        AtomicBoolean landSentFlag = new AtomicBoolean(false);
        List<String> events = new CopyOnWriteArrayList<>();

        try (DatagramSocket peer = new DatagramSocket(new InetSocketAddress("127.0.0.1", 0))) {
            peer.setSoTimeout(100);
            Thread server = new Thread(() -> {
                byte[] buf = new byte[4096];
                while (alive.get()) {
                    try {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        peer.receive(p);
                        byte[] rx = Arrays.copyOf(buf, p.getLength());
                        int session = Duml.le16(rx, 2);
                        if (rx[6] == 0) {
                            byte[] ack = OpenLoopAndGamepadTests.header(9, session, 1);
                            peer.send(new DatagramPacket(ack, ack.length, p.getSocketAddress()));
                        } else if (rx[6] == 4) {
                            byte[] osd = new byte[42];
                            Duml.put32(osd, 32, airborne.get() ? (8 | 4) : 2);
                            byte[] f = new Duml.Packet(3, 2, 10, 0, 3, 0x43, osd).encode();
                            byte[] msg = OpenLoopAndGamepadTests.header(34 + f.length, session, 1);
                            System.arraycopy(f, 0, msg, 34, f.length);
                            peer.send(new DatagramPacket(msg, msg.length, p.getSocketAddress()));
                        } else if (rx[6] == 5) {
                            byte[] ack = OpenLoopAndGamepadTests.header(34, session, 1);
                            Duml.put16(ack, 24, Duml.le16(rx, 4));
                            peer.send(new DatagramPacket(ack, ack.length, p.getSocketAddress()));
                            for (Duml.Packet pkt : Duml.parse(Arrays.copyOfRange(rx, 20, rx.length))) {
                                if (pkt.set == 1 && pkt.id == 0x0a) {
                                    int throttle = OpenLoopAndGamepadTests.channel(pkt.payload, 2);
                                    if (throttle <= 370) sawFullThrottleDown.set(true);
                                }
                                if (pkt.set == 0x51 && pkt.id == 1) {
                                    for (Duml.Packet in : Duml.parse(pkt.payload)) {
                                        if (in.set == 3 && in.id == 0xf9 && landSentFlag.get()) {
                                            modeManualAfterLand.incrementAndGet();
                                        }
                                        if (in.set == 3 && in.id == 0x2a && in.payload.length == 1) {
                                            if (in.payload[0] == 2) {
                                                sawLand02.set(true);
                                                landSentFlag.set(true);
                                            }
                                            if (in.payload[0] == 0x1e) sawForceLand1E.set(true);
                                            CoreTests.reply(peer, p, session, new Duml.Packet(3, 2, in.seq, 0xc0, 3, 0x2a, new byte[]{0}));
                                        }
                                        if (in.set == 0x51 && in.id == 2) {
                                            byte[] ann = Duml.concat(Duml.hex("00001a"), "ABCDEFGHIJKLMNOPQRST".getBytes(), new byte[]{0});
                                            CoreTests.reply(peer, p, session, new Duml.Packet(0xe9, 0xee, 55, 0x40, 0x51, 8, ann));
                                        }
                                        if (in.set == 0x51 && in.id == 6 && (in.type & 0x80) == 0) {
                                            CoreTests.reply(peer, p, session, new Duml.Packet(0xe9, 0xee, in.seq, 0xc0, 0x51, 6, new byte[]{0}));
                                            CoreTests.reply(peer, p, session, new Duml.Packet(0xe9, 0xee, 77, 0x40, 0x51, 6, in.payload));
                                        }
                                    }
                                }
                            }
                        }
                    } catch (SocketTimeoutException ignored) {
                    } catch (Exception e) { if (alive.get()) throw new RuntimeException(e); }
                }
            }, "moontopia-land-peer");
            server.setDaemon(true);
            server.start();

            NeoClient client = new NeoClient("0123456789ABCDEF0123456789ABCDEF", (k, m) -> events.add(k + ":" + m));
            try {
                client.connect(DatagramSocket::new, "127.0.0.1", peer.getLocalPort());
                SessionStartupTests.await(client::controlReady, 3000, "strict client ready for landing test");
                client.input.foreground(true);
                client.input.enable();
                client.input.update("", NeoClient.now());
                Thread.sleep(100);
                client.flight(2); // 1-tap Land in Strict Mode!
                // Keep UI neutral heartbeat alive for 900 ms like real WebView 40 ms loop
                long end = NeoClient.now() + 900;
                while (NeoClient.now() < end) {
                    client.input.update("", NeoClient.now());
                    Thread.sleep(30);
                }
                check(sawLand02.get(), "Strict-mode Land sends 03/2A=0x02 (AUTO_LANDING)");
                check(sawForceLand1E.get(), "Strict-mode Land automatically sends 03/2A=0x1E (ForceLanding confirm) after 600 ms");
                check(sawFullThrottleDown.get(), "Strict-mode Land pulls throttle full-down (ch 364) for guaranteed descent & motor cut");
                check(modeManualAfterLand.get() == 0, "03/F9 modeManual is suppressed during landing (never cancels AUTO_LANDING!): got " + modeManualAfterLand.get());
                check(client.forceLanding(), "active landing descent stays live while airborne: linked=" + client.linked()
                        + " ready=" + client.controlReady() + " fresh=" + client.input.fresh(NeoClient.now()) + " events=" + events);

                // Pilot throttle-up override (R at lowest 10% gain!) MUST immediately abort landing!
                client.input.gain(0.10);
                client.input.update("R", NeoClient.now());
                SessionStartupTests.await(() -> !client.forceLanding(), 500, "holding R (throttle up) immediately aborts landing");

                // Start Land again and verify OSD touchdown (!motors && !inAir) auto-completes landing cleanly!
                client.input.update("", NeoClient.now());
                client.flight(2);
                SessionStartupTests.await(client::forceLanding, 500, "second Land starts active descent");
                long wait = NeoClient.now() + 900;
                while (NeoClient.now() < wait) {
                    client.input.update("", NeoClient.now());
                    Thread.sleep(30);
                }
                airborne.set(false);
                long landWaitEnd = NeoClient.now() + 1500;
                while (NeoClient.now() < landWaitEnd
                        && (client.forceLanding() || events.stream().noneMatch(e -> e.contains("Neo mendarat")))) {
                    client.input.update("", NeoClient.now());
                    Thread.sleep(20);
                }
                check(!client.forceLanding(), "touchdown OSD (!motors && !inAir) automatically finishes landing");
                check(events.stream().anyMatch(e -> e.contains("Neo mendarat")), "touchdown completion logged");
            } finally {
                client.stop();
                alive.set(false);
                server.join(400);
            }
        }
    }

    static void testWifiAutoGdrAnd0872() throws Exception {
        byte[] req0872 = NeoWire.requestLinkKeyframe(0x0e, 42);
        check(RcN3O4Protocol.isAllowlistedCameraCommand(req0872), "NeoWire 08/72 matches allowlisted AirLink IDR request");
        AtomicBoolean saw0872 = new AtomicBoolean(false);
        AtomicInteger bootstrapFrames = new AtomicInteger(0);
        AtomicInteger realIdrFrames = new AtomicInteger(0);
        AtomicInteger reopenRequests = new AtomicInteger(0);
        AtomicBoolean alive = new AtomicBoolean(true);
        try (DatagramSocket peer = new DatagramSocket(0)) {
            peer.setSoTimeout(40);
            Thread server = new Thread(() -> {
                byte[] buf = new byte[4096];
                while (alive.get()) {
                    try {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        peer.receive(p);
                        byte[] data = Arrays.copyOf(p.getData(), p.getLength());
                        int session = Duml.le16(data, 2);
                        int type = Duml.u(data[6]);
                        if (type == 0) {
                            byte[] ack = OpenLoopAndGamepadTests.header(9, session, 1);
                            peer.send(new DatagramPacket(ack, ack.length, p.getSocketAddress()));
                            continue;
                        }
                        if (type == 4) {
                            byte[] osd = new byte[42];
                            Duml.put32(osd, 32, 2);
                            byte[] f = new Duml.Packet(3, 2, 10, 0, 3, 0x43, osd).encode();
                            byte[] msg = OpenLoopAndGamepadTests.header(34 + f.length, session, 1);
                            System.arraycopy(f, 0, msg, 34, f.length);
                            peer.send(new DatagramPacket(msg, msg.length, p.getSocketAddress()));
                            continue;
                        }
                        if (type == 5) {
                            byte[] ack = OpenLoopAndGamepadTests.header(34, session, 1);
                            Duml.put16(ack, 24, Duml.le16(data, 4));
                            peer.send(new DatagramPacket(ack, ack.length, p.getSocketAddress()));
                            for (Duml.Packet pkt : Duml.parse(Arrays.copyOfRange(data, 20, data.length))) {
                                List<Duml.Packet> all = new ArrayList<>();
                                all.add(pkt);
                                if (pkt.set == 0x51 && pkt.id == 1) all.addAll(Duml.parse(pkt.payload));
                                for (Duml.Packet in : all) {
                                    if (in.set == 0x08 && in.id == 0x72) saw0872.set(true);
                                    if (in.set == 0x51 && in.id == 2) {
                                        byte[] ann = Duml.concat(Duml.hex("00001a"), "ABCDEFGHIJKLMNOPQRST".getBytes(), new byte[]{0});
                                        CoreTests.reply(peer, p, session, new Duml.Packet(0xe9, 0xee, 55, 0x40, 0x51, 8, ann));
                                    }
                                    if (in.set == 0x51 && in.id == 6 && (in.type & 0x80) == 0) {
                                        CoreTests.reply(peer, p, session, new Duml.Packet(0xe9, 0xee, in.seq, 0xc0, 0x51, 6, new byte[]{0}));
                                        CoreTests.reply(peer, p, session, new Duml.Packet(0xe9, 0xee, 77, 0x40, 0x51, 6, in.payload));
                                    }
                                }
                            }
                        }
                    } catch (SocketTimeoutException ignored) {
                    } catch (Exception e) { if (alive.get()) throw new RuntimeException(e); }
                }
            }, "moontopia-wifi-gdr-peer");
            server.setDaemon(true);
            server.start();

            NeoClient client = new NeoClient("0123456789ABCDEF0123456789ABCDEF", new NeoClient.Listener() {
                public void event(String k, String m) {}
                public void video(HevcStream.Frame f) {
                    if (f.bootstrap) bootstrapFrames.incrementAndGet();
                    if (f.keyframe && !f.bootstrap) realIdrFrames.incrementAndGet();
                }
                public void renegotiateVideoSession() { reopenRequests.incrementAndGet(); }
            });
            try {
                // Seed VPS/SPS/PPS (e.g. shared from prior O4/Wi-Fi session)
                client.seedVideoConfig(Duml.hex("000000014001110000000142012200000001440133"));
                client.connect(DatagramSocket::new, "127.0.0.1", peer.getLocalPort());
                SessionStartupTests.await(client::negotiated, 3000, "Wi-Fi WLM negotiated for Auto-GDR test");
                SessionStartupTests.await(saw0872::get, 2000, "Wi-Fi recovery sends 08/72 AirLink IDR request");

                // Continuously stream P-frames with 0 IDRs for ~2.2 s -> Wi-Fi Auto-GDR MUST trigger without UDP reopen!
                NeoWire wire = (NeoWire) VideoRecoveryLoopbackTests.field(client, "wire");
                DatagramSocket local = (DatagramSocket) VideoRecoveryLoopbackTests.field(client, "socket");
                InetAddress lo = InetAddress.getByName("127.0.0.1");
                int fid = 1;
                long end = NeoClient.now() + 2200;
                while (NeoClient.now() < end && bootstrapFrames.get() < 3) {
                    byte[] pOnly = videoPkt(wire.session, fid++ & 255, 0, 1, Duml.hex("000000010201aabb"));
                    peer.send(new DatagramPacket(pOnly, pOnly.length, lo, local.getLocalPort()));
                    Thread.sleep(60);
                }
                check(bootstrapFrames.get() >= 1 && client.videoBootstrapActive(),
                        "Wi-Fi Auto-GDR emits bootstrap frames on continuous P-frame stream: frames=" + bootstrapFrames.get());
                check(reopenRequests.get() == 0, "Wi-Fi Auto-GDR prevents unnecessary UDP reopen: reopens=" + reopenRequests.get());

                // When a real IDR arrives later, HevcStream clears bootstrap and upgrades cleanly!
                byte[] idrPkt = videoPkt(wire.session, fid++ & 255, 0, 1, Duml.hex("00000001260155"));
                peer.send(new DatagramPacket(idrPkt, idrPkt.length, lo, local.getLocalPort()));
                SessionStartupTests.await(() -> realIdrFrames.get() >= 1 && !client.videoBootstrapActive(), 1500,
                        "real IDR supersedes Wi-Fi Auto-GDR and upgrades cleanly");
            } finally {
                client.stop();
                alive.set(false);
                server.join(400);
            }
        }
    }
}
