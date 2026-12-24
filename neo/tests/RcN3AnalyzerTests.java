import id.zekken.moontopia.core.*;
import java.nio.file.*;
import java.util.*;

/** Offline unit tests for DJI RC-N3 USB-C AOA passive protocol analyzer (Phase 1). */
public final class RcN3AnalyzerTests {
    static int checks;
    static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + label);
    }

    static byte[] logicFrame(int channel, byte[] payload) {
        byte[] h = new byte[8];
        h[0] = 0x55;
        h[1] = (byte) 0xCC;
        Duml.put16(h, 2, channel);
        Duml.put32(h, 4, payload.length);
        return Duml.concat(h, payload);
    }

    public static void main(String[] args) throws Exception {
        // 1. LogicLink 55 CC demux (0x5749 DUML + 0x574A H.264 video) split across USB chunks
        RcN3Analyzer a = new RcN3Analyzer();
        byte[] osd = new byte[42];
        Duml.put16(osd, 16, 35); // 3.5 m
        Duml.put32(osd, 32, 8 | 4); // motors + inAir
        osd[30] = 0x06;
        byte[] osdPkt = new Duml.Packet(3, 2, 10, 0, 3, 0x43, osd).encode();
        byte[] bat = new byte[21];
        bat[20] = 82;
        byte[] batPkt = new Duml.Packet(0x0b, 2, 11, 0, 0x0d, 2, bat).encode();

        byte[] ctrlFrame = logicFrame(0x5749, Duml.concat(osdPkt, batPkt));
        byte[] h264Payload = Duml.hex("000000016742c01f0000000168ce3c800000000165888400");
        byte[] vidFrame = logicFrame(0x574A, h264Payload);
        byte[] combined = Duml.concat(ctrlFrame, vidFrame);

        // Feed split across arbitrary chunk boundary
        a.feed(Arrays.copyOfRange(combined, 0, 17), 17, 1000);
        byte[] rest = Arrays.copyOfRange(combined, 17, combined.length);
        a.feed(rest, rest.length, 1500);

        check(a.chunks() == 2 && a.totalBytes() == combined.length, "counts chunks and total bytes");
        check(a.logicFrames() == 2, "reassembles split LogicLink 55 CC frames: got " + a.logicFrames());
        check(a.dumlFrames() == 2, "extracts both DUML frames from 0x5749 without double counting: got " + a.dumlFrames());
        check(a.lastTelemetry() != null && Math.abs(a.lastTelemetry().height - 3.5) < 0.01 && a.lastTelemetry().motors,
                "parses live OSD altitude and motors from 0x5749");
        check(a.lastBattery() != null && a.lastBattery().percent == 82, "parses live battery % from 0x5749");
        check("AVC/H.264".equals(a.detectedCodecHint()), "identifies H.264 SPS/PPS/IDR on 0x574A: " + a.detectedCodecHint());
        String rep = a.report();
        check(rep.contains("0x5749") && rep.contains("0x574A") && rep.contains("03/43(03->02):1") && rep.contains("0D/02(0B->02):1"),
                "report lists 55CC channels and DUML census: " + rep);

        // 2. HEVC/H.265 stream detection + 26-byte RC-N3 stick chunks + 55AA/44BB markers
        RcN3Analyzer b = new RcN3Analyzer();
        byte[] stick26 = new byte[26];
        stick26[0] = 0x55; stick26[1] = (byte) 0xAA;
        b.feed(stick26, stick26.length, 2000);
        byte[] hevc = Duml.hex("0000000140010c010000000142010101000000014401c172000000012601af00");
        b.feed(hevc, hevc.length, 2100);
        check(b.len26Chunks() == 1, "counts 26-byte stick records");
        check("HEVC/H.265".equals(b.detectedCodecHint()), "identifies HEVC VPS/SPS/PPS/IDR cleanly: " + b.detectedCodecHint());
        check(b.report().contains("55AA=1") && b.report().contains("hevc(vps=1,sps=1,pps=1,idr=1"),
                "report records 55AA and HEVC NAL breakdown: " + b.report());

        // 3. Raw DUML stream without 55 CC envelope still parses cleanly
        RcN3Analyzer c = new RcN3Analyzer();
        c.feed(osdPkt, osdPkt.length, 3000);
        check(c.dumlFrames() == 1 && c.lastTelemetry() != null && Math.abs(c.lastTelemetry().height - 3.5) < 0.01,
                "parses raw un-enveloped DUML frames directly");

        // 4. DJI RC-N3 06/05 (DataRcGetPushParams) stick decoding, deadzone, bounds rejection & FlightInput -> NeoWire integration!
        RcN3Analyzer rc = new RcN3Analyzer();
        List<RcN3Sticks.Sample> received = new ArrayList<>();
        rc.onSticks(received::add);
        // 4a. Neutral + slight jitter within 20-count deadzone -> exact 0.0
        byte[] pNeutral = rc0605Payload(1035, 1010, 1024, 1020, 1024, 0x00);
        byte[] neutralFrame = logicFrame(0x5749, new Duml.Packet(0x06, 0x02, 1, 0, 0x06, 0x05, pNeutral).encode());
        rc.feed(neutralFrame, neutralFrame.length, 4000);
        check(received.size() == 1 && !received.get(0).active()
                && received.get(0).roll == 0 && received.get(0).pitch == 0 && received.get(0).throttle == 0 && received.get(0).yaw == 0,
                "RC-N3 06/05 deadzone (+/-20 counts around 1024) stays exact neutral");

        // 4b. Deflected sticks: Roll Right (+1.0), Pitch Forward (+0.5), Throttle Up (+1.0), Yaw Left (-1.0)
        byte[] pMove = rc0605Payload(1684, 1354, 1684, 364, 1400, 0x10);
        byte[] moveFrame = logicFrame(0x5749, new Duml.Packet(0x06, 0x02, 2, 0, 0x06, 0x05, pMove).encode());
        rc.feed(moveFrame, moveFrame.length, 4100);
        check(received.size() == 2 && received.get(1).active()
                && Math.abs(received.get(1).roll - 1.0) < 0.01
                && received.get(1).pitch > 0.45 && received.get(1).pitch < 0.55
                && Math.abs(received.get(1).throttle - 1.0) < 0.01
                && Math.abs(received.get(1).yaw + 1.0) < 0.01
                && received.get(1).rawWheel == 1400 && received.get(1).buttons == 0x10,
                "RC-N3 06/05 decodes all 4 sticks, gimbal wheel & buttons accurately: " + received.get(1).compactLabel());

        // 4c. Corrupted out-of-bounds 06/05 payload (raw=0 or 65535) MUST be rejected safely (never emitted!)
        byte[] pBad = rc0605Payload(0, 65535, 1024, 1024, 1024, 0x00);
        byte[] badFrame = logicFrame(0x5749, new Duml.Packet(0x06, 0x02, 3, 0, 0x06, 0x05, pBad).encode());
        rc.feed(badFrame, badFrame.length, 4200);
        check(received.size() == 2 && rc.stickFrames() == 2 && rc.stickRejected() == 1,
                "out-of-bounds 06/05 payload rejected cleanly without emitting garbage sticks");

        // 4d. End-to-end safety: disarmed FlightInput ignores RC-N3; armed FlightInput translates into exact NeoWire stick channels!
        FlightInput fi = new FlightInput();
        fi.foreground(true);
        RcN3Sticks.Sample move = received.get(1);
        fi.updateAnalog(move.roll, move.pitch, move.throttle, move.yaw, 4100);
        double[] disarmed = fi.flightSample(4110);
        check(disarmed[0] == 0 && disarmed[1] == 0 && disarmed[2] == 0 && disarmed[3] == 0,
                "disarmed FlightInput blocks RC-N3 stick movement");
        fi.enable();
        fi.gain(0.4);
        fi.updateAnalog(move.roll, move.pitch, move.throttle, move.yaw, 4120);
        double[] armed = fi.flightSample(4130);
        byte[] neoWireStick = NeoWire.stick(armed, 55, 1);
        Duml.Packet stickDuml = Duml.parse(neoWireStick).get(0);
        int chRoll = OpenLoopAndGamepadTests.channel(stickDuml.payload, 0);
        int chPitch = OpenLoopAndGamepadTests.channel(stickDuml.payload, 1);
        int chThr = OpenLoopAndGamepadTests.channel(stickDuml.payload, 2);
        int chYaw = OpenLoopAndGamepadTests.channel(stickDuml.payload, 3);
        check(chRoll > 1200 && chPitch > 1080 && chThr > 1250 && chYaw < 800,
                "armed RC-N3 sticks drive exact DJI Neo 1 stick polarities: R=" + chRoll + " P=" + chPitch + " T=" + chThr + " Y=" + chYaw);

        // 4e. Returning RC-N3 to neutral zeroes out cleanly and allows touchscreen WASD immediately!
        fi.updateAnalog(0, 0, 0, 0, 4150);
        fi.update("W", 4160);
        double[] afterTouch = fi.flightSample(4220);
        check(afterTouch[1] > 0 && afterTouch[0] == 0, "centered RC-N3 yields cleanly to touchscreen WASD");

        // 4f. Report includes rc0605 forensic samples & 0x574A video NAL samples
        String rcRep = rc.report();
        check(rcRep.contains("rc0605[ok=2,rej=1") && rcRep.contains("first=(len=13") && rcRep.contains("moved=(len=13") && rcRep.contains("rej0=("),
                "report logs rc0605 neutral/moved/rejected hex forensics: " + rcRep);
        check(rep.contains("RC-N3 0x574A Video NAL Samples:") && rep.contains("4B@0:6742="),
                "report logs isolated 0x574A video NAL samples: " + rep);

        // 5. Option A O4 FPV tests: OSD 0x0E vs strict Wi-Fi, allowlist, real 1080p HEVC AU reassembly, Log 2 codec fix & bootstrap!
        verifyO4TelemetryStrictness();
        verifyO4ProtocolAndStrictAllowlist();
        verifyO4Requests();
        verifyO4AutoGdr();
        verifySplitKeyHeaders();
        verifyO4HevcAssemblerWithRealFixtureAndLog2Pattern();

        System.out.println("PASS: " + checks + " RC-N3 USB-C AOA, O4 FPV video/OSD/allowlist & 06/05 stick checks.");
    }

    static void verifyO4TelemetryStrictness() {
        byte[] osd = new byte[44];
        Duml.put16(osd, 16, 125); // 12.5 m
        Duml.put32(osd, 32, 8 | 4); // motors + inAir
        osd[30] = 0x06;
        Duml.Packet from0E = new Duml.Packet(0x0e, 0x02, 5, 0, 0x03, 0x43, osd);
        Duml.Packet from07 = new Duml.Packet(0x07, 0x02, 6, 0, 0x03, 0x43, osd);
        check(NeoTelemetry.parse(from0E, 1000) == null, "Wi-Fi strict NeoTelemetry.parse still rejects sender 0x0E");
        NeoTelemetry o4 = NeoTelemetry.parseO4(from0E, 1000);
        check(o4 != null && Math.abs(o4.height - 12.5) < 0.01 && o4.motors && o4.inAir,
                "NeoTelemetry.parseO4 parses live altitude/motors from sender 0x0E");
        check(NeoTelemetry.parseO4(from07, 1000) == null, "NeoTelemetry.parseO4 rejects unrelated sender 0x07");

        // Verify RcN3Analyzer records osd0E forensic sample AND classifies real Log 2 0x574A HEVC bytes accurately!
        RcN3Analyzer log2 = new RcN3Analyzer();
        byte[] log2Vid = Duml.concat(
                Duml.hex("000000010201d2c45ce89bd8"),
                Duml.hex("000000015001ff013e81baca"),
                Duml.hex("00000001460130"),
                Duml.hex("000000010201d3447cc79cd1")
        );
        byte[] stream = Duml.concat(logicFrame(0x5749, from0E.encode()), logicFrame(0x574A, log2Vid));
        log2.feed(stream, stream.length, 5000);
        check("HEVC/H.265".equals(log2.detectedCodecHint()),
                "Log 2 0x574A (TRAIL_R+SEI+AUD) classified as HEVC/H.265 (not AVC!): " + log2.detectedCodecHint());
        check(log2.report().contains("osd0E=(len=44 hex="), "report records first 0x0E OSD hex sample: " + log2.report());
    }

    static void verifyO4ProtocolAndStrictAllowlist() {
        // Allowed: official camera RequestIFrame (02/B3, empty 0B payload) + camera liveview commands to 0x01
        byte[] camB3 = NeoWire.requestIFrame(99);
        Duml.Packet b3Pkt = Duml.parse(camB3).get(0);
        check(camB3.length == 13 && b3Pkt.sender == 2 && b3Pkt.receiver == 1 && b3Pkt.seq == 99
                && b3Pkt.type == 0x40 && b3Pkt.set == 2 && b3Pkt.id == 0xB3 && b3Pkt.payload.length == 0,
                "NeoWire.requestIFrame matches DJI DataCameraRequestForIFrame (02/B3, 0B payload)");
        byte[] envB3 = RcN3O4Protocol.encodeControlEnvelope(camB3);
        check(envB3.length == 21 && envB3[0] == 0x55 && (envB3[1] & 0xff) == 0xCC && Duml.le16(envB3, 2) == 0x5749,
                "02/B3 wrapped cleanly in 21-byte 55 CC 49 57 envelope");

        byte[] camB5 = NeoWire.cameraStart(100);
        byte[] camA8 = NeoWire.liveViewEnable(101);
        byte[] camEb = NeoWire.cameraFeedEb(102);
        byte[] env = RcN3O4Protocol.encodeControlEnvelope(camB5);
        check(env.length == 8 + camB5.length && env[0] == 0x55 && (env[1] & 0xff) == 0xCC && Duml.le16(env, 2) == 0x5749,
                "02/B5 wrapped cleanly in 55 CC 49 57 envelope");
        check(RcN3O4Protocol.isAllowlistedCameraCommand(camB3), "02/B3 RequestIFrame allowlisted");
        check(RcN3O4Protocol.isAllowlistedCameraCommand(camA8), "09/A8 allowlisted");
        check(RcN3O4Protocol.isAllowlistedCameraCommand(camEb), "02/EB allowlisted");

        // Strictly BLOCKED: every flight-control command, wrong receiver, or smuggled 2-packet buffer!
        byte[][] forbidden = {
                NeoWire.stick(new double[]{0.5, 0, 0, 0}, 1, 1),
                NeoWire.flight(1, 2),
                NeoWire.flight(2, 3),
                NeoWire.flight(0x1e, 4),
                NeoWire.modeManual(5),
                NeoWire.flycAuthority(6, 1700000000L),
                new Duml.Packet(2, 3, 7, 0x40, 2, 0xB3, new byte[0]).encode(), // wrong receiver (FC 0x03)
                new Duml.Packet(2, 3, 8, 0x40, 2, 0xB5, new byte[4]).encode(), // wrong receiver (FC 0x03)
                new Duml.Packet(6, 1, 9, 0x40, 2, 0xB3, new byte[0]).encode(), // wrong sender (RC 0x06)
                Duml.concat(camB3, NeoWire.flight(1, 10)) // smuggled takeoff after RequestIFrame
        };
        for (int i = 0; i < forbidden.length; i++) {
            boolean threw = false;
            try { RcN3O4Protocol.encodeControlEnvelope(forbidden[i]); }
            catch (IllegalArgumentException expected) { threw = true; }
            check(threw, "forbidden DUML #" + i + " blocked from RC-N3 USB-C TX");
        }

        // Demux with padding + bogus 55 CC bytes inside video payload + split frame boundary
        RcN3O4Protocol proto = new RcN3O4Protocol();
        List<byte[]> gotCtrl = new ArrayList<>();
        List<byte[]> gotVid = new ArrayList<>();
        RcN3O4Protocol.Sink sink = new RcN3O4Protocol.Sink() {
            public void control(byte[] d, long t) { gotCtrl.add(d); }
            public void video(byte[] v, long t) { gotVid.add(v); }
        };
        byte[] vidPayload = Duml.hex("00000001020155cce0cc11223344");
        byte[] pad = new byte[12];
        byte[] wire = Duml.concat(pad, env, pad, logicFrame(0x574A, vidPayload));
        proto.feed(Arrays.copyOfRange(wire, 0, 21), 21, 1000, sink);
        proto.feed(Arrays.copyOfRange(wire, 21, wire.length), wire.length - 21, 1005, sink);
        check(gotCtrl.size() == 1 && Arrays.equals(gotCtrl.get(0), camB5), "0x5749 control recovered across padding/split");
        check(gotVid.size() == 1 && Arrays.equals(gotVid.get(0), vidPayload), "0x574A video survives embedded bogus 55 CC");
    }

    static void verifyO4Requests() {
        O4KeyframeRequests requests = new O4KeyframeRequests();
        byte[] state = new byte[40];
        state[33] = (byte) 153;
        requests.observeCamera(new Duml.Packet(1, 2, 1, 0, 2, 0x80, state));
        check(requests.automatic(1000, 0, 0, () -> 10) == null, "no auto request before O4 video");
        check(requests.automatic(2199, 1000, 2199, () -> 10) == null, "startup delay");
        int[] targets = {14, 9, 8, 14, 9, 8};
        for (int i = 0; i < targets.length; i++) {
            int seq = i + 100;
            long now = 2200 + 2800L * i;
            byte[] packet = requests.automatic(now, 1000, now, () -> seq);
            Duml.Packet sent = Duml.parse(packet).get(0);
            check(sent.set == 8 && sent.id == 0x72 && sent.sender == 2 && sent.receiver == targets[i]
                    && sent.seq == seq && sent.type == 0x40, "08/72 address, type and sequence " + i);
            check(Duml.hex(sent.payload).equals(i < 3 ? "01010099000002" : "01010099000001"), "08/72 stream and demand " + i);
            byte[] frame = RcN3O4Protocol.encodeControlEnvelope(packet);
            check(Duml.le16(frame, 2) == 0x5749 && Duml.le32(frame, 4) == 20, "frame for live-view requests");
            requests.sending(sent, now);
            Duml.Packet reply = new Duml.Packet(targets[i], 2, seq, 0xc0, 8, 0x72, new byte[]{(byte) 0xe0});
            check(requests.reply(reply, now + 12).contains("0xE0 seq=" + seq + " 12ms"), "match rejection " + i);
            check(requests.automatic(now + 100, 1000, now + 100, () -> 3) == null, "throttled");
        }
        check(requests.summary().contains("0xE0=2"), "both replies per target counted");
        check(requests.automatic(25000, 1000, 25000, () -> 50) == null, "six automatic attempts maximum");
        requests.display(true, 26000);
        check(requests.automatic(27000, 1000, 27000, () -> 51) == null, "no auto request while live");
        requests.display(false, 28000);
        check(requests.automatic(28000, 1000, 28000, () -> 52) != null, "can recover after a display stall");
        requests.reset();
        check(requests.automatic(10000, 1000, 2000, () -> 55) == null, "no requests for stale video");
        check(requests.summary().contains("replies={}"), "per-session reply history");
        check(Duml.hex(Duml.parse(requests.manual(2000, 5)).get(0).payload).equals("01010000000002"), "new session clears stream type");

        // Auto 09/FD camera parameter fallback: triggers fast (900ms) when fresh install lacks CSD cache,
        // or after 08/72 #1 (3200ms) when CSD exists but no real IDR arrived; at most once per session.
        O4KeyframeRequests fresh = new O4KeyframeRequests();
        check(!fresh.shouldAutoSendParams(1800, 1000, 1800, false, false), "auto 09/FD waits 900ms when CSD missing");
        check(fresh.shouldAutoSendParams(1900, 1000, 1900, false, false), "auto 09/FD fires at 900ms on fresh install without CSD");
        check(!fresh.shouldAutoSendParams(5000, 1000, 5000, false, false), "auto 09/FD fires at most once per O4 session");
        fresh.reset();
        check(!fresh.shouldAutoSendParams(3500, 1000, 3500, true, false), "with cached CSD, waits 3200ms before 09/FD");
        check(fresh.shouldAutoSendParams(4200, 1000, 4200, true, false), "with cached CSD, fires 09/FD at 3200ms if still no IDR");
        fresh.reset();
        check(!fresh.shouldAutoSendParams(5000, 1000, 5000, false, true), "never fires 09/FD when real keyframe already received");
        fresh.display(true, 1500);
        check(!fresh.shouldAutoSendParams(5000, 1000, 5000, false, false), "never fires 09/FD while display is already live");

        for (byte[] params : NeoWire.liveViewParams(() -> 99)) {
            check(RcN3O4Protocol.isAllowlistedCameraCommand(params), "known 09/FD parameters");
        }
        byte[] valid = Duml.hex("01010099000002");
        byte[][] bad = {
            new Duml.Packet(2, 3, 5, 0x40, 8, 0x72, valid).encode(),
            new Duml.Packet(2, 9, 5, 0xc0, 8, 0x72, valid).encode(),
            new Duml.Packet(2, 9, 5, 0x40, 8, 0x72, new byte[7]).encode(),
            new Duml.Packet(2, 9, 5, 0x40, 8, 0x72, Duml.hex("01010099000003")).encode(),
            new Duml.Packet(2, 1, 5, 0x40, 9, 0xfd, new byte[26]).encode(),
            new Duml.Packet(2, 1, 5, 0x40, 2, 0xeb, new byte[17]).encode()
        };
        for (byte[] candidate : bad) check(!RcN3O4Protocol.isAllowlistedCameraCommand(candidate), "reject unknown video command");
    }

    static void verifySplitKeyHeaders() {
        for (int type = 16; type <= 21; type++) {
            HevcStream stream = new HevcStream(frame -> {}, true);
            HevcAccessUnitAssembler assembler = new HevcAccessUnitAssembler(stream);
            RcN3O4Protocol protocol = new RcN3O4Protocol();
            RcN3O4Protocol.Sink sink = new RcN3O4Protocol.Sink() {
                public void control(byte[] bytes, long t) {}
                public void video(byte[] bytes, long t) { assembler.feed(bytes, t); }
            };
            byte[] sample = Duml.hex("000000012601aabb000001460130");
            sample[4] = (byte)(type << 1);
            for (byte value : sample) {
                byte[] packet = logicFrame(0x574a, new byte[]{value});
                protocol.feed(packet, packet.length, 1, sink);
            }
            check(protocol.rawKeyHeaders == 1 && assembler.keyNals == 1 && stream.hasReceivedKeyframe(),
                    "IRAP " + type + " across every byte boundary, no idle flush");
            check(assembler.accessUnits == 1 && stream.frames == 0, "IRAP without parameter sets cannot start the decoder");
        }
    }

    static void verifyO4HevcAssemblerWithRealFixtureAndLog2Pattern() throws Exception {
        // 1. Feed real 1.6 MB DJI Neo 1 1080p HEVC fixture through 4080-byte LogicLink chunks (exact RC-N3 chunk size!)
        byte[] fixture = Files.readAllBytes(Paths.get("src/androidTest/assets/decoder-fixture-1080.hevc"));
        List<HevcStream.Frame> frames = new ArrayList<>();
        HevcStream stream = new HevcStream(frames::add, true);
        HevcAccessUnitAssembler assembler = new HevcAccessUnitAssembler(stream);
        List<byte[]> configurations = new ArrayList<>();
        assembler.onLiveConfiguration(configurations::add);
        RcN3O4Protocol proto = new RcN3O4Protocol();
        RcN3O4Protocol.Sink sink = new RcN3O4Protocol.Sink() {
            public void control(byte[] d, long t) {}
            public void video(byte[] v, long t) { assembler.feed(v, t); }
        };
        int off = 0, idx = 0;
        while (off < fixture.length) {
            int n = Math.min(idx % 7 == 0 ? 633 : 4080, fixture.length - off);
            byte[] framed = logicFrame(0x574A, Arrays.copyOfRange(fixture, off, off + n));
            // Split right across an arbitrary byte inside the start code/header too!
            int split = Math.min(framed.length, 13);
            proto.feed(Arrays.copyOfRange(framed, 0, split), split, 1000 + idx, sink);
            if (split < framed.length) {
                proto.feed(Arrays.copyOfRange(framed, split, framed.length), framed.length - split, 1000 + idx, sink);
            }
            off += n;
            idx++;
        }
        assembler.flushIfIdle(2500, 80);
        int[] dim = HevcStream.dimensions(stream.exportConfiguration());
        check(frames.size() == 90 && frames.get(0).keyframe && dim != null && dim[0] == 1920 && dim[1] == 1080,
                "real 1080p Neo 1 HEVC fixture reassembled over 55CC 0x574A chunks: frames=" + frames.size()
                        + " drops=" + assembler.droppedOversize);
        check(assembler.droppedOversize == 0 && stream.hasReceivedKeyframe(), "zero drops & live IDR decoded on real fixture");
        check(proto.rawKeyHeaders > 0 && proto.rawKeyHeaders == assembler.keyNals, "no missing key headers in 1080p fixture");
        check(!configurations.isEmpty() && Arrays.equals(configurations.get(0), frames.get(0).configuration),
                "O4 cache comes from complete live VPS/SPS/PPS");

        // 2. Infinite-GOP P-frame-only stream with cached VPS/SPS/PPS: default gated; explicit opt-in emits bootstrap=true, keyframe=false!
        byte[] cachedCsd = stream.exportConfiguration();
        byte[] pAu1 = Duml.hex("00000001460130000000010201d2c4aabbcc000000015001ff01");
        byte[] pAu2 = Duml.hex("00000001460130000000010201d344ddeeff");
        byte[] idrAu = Duml.hex("00000001460110000000012601aabbccdd");

        List<HevcStream.Frame> gatedOut = new ArrayList<>();
        HevcStream gated = new HevcStream(gatedOut::add, true);
        gated.seedConfiguration(cachedCsd);
        HevcAccessUnitAssembler ga = new HevcAccessUnitAssembler(gated);
        ga.feed(pAu1, 3000);
        ga.feed(pAu2, 3033);
        ga.flushIfIdle(3200, 80);
        check(gatedOut.isEmpty() && gated.waiting() && !gated.bootstrapActive(),
                "default bootstrap=false strictly gates orphan P-frames");

        gated.setBootstrapEnabled(true);
        ga.feed(pAu1, 3300);
        ga.feed(pAu2, 3333);
        check(gatedOut.size() == 1 && gatedOut.get(0).bootstrap && !gatedOut.get(0).keyframe && gated.bootstrapActive(),
                "opt-in bootstrap emits P-frame with bootstrap=true & keyframe=false (safe for RawClip & MediaCodec flags)");

        // Subsequent P-frames while keys == 0 remain bootstrap=true so late Surface attachment never stalls!
        ga.feed(pAu1, 3366);
        check(gatedOut.size() == 2 && gatedOut.get(1).bootstrap && !gatedOut.get(1).keyframe && gated.bootstrapActive(),
                "subsequent GDR P-frames before first IDR stay self-starting (bootstrap=true)");

        // Once a real IDR arrives, bootstrapActive clears automatically and frame.keyframe == true!
        ga.feed(idrAu, 3399);
        ga.flushIfIdle(3600, 80);
        check(gatedOut.size() == 4 && gatedOut.get(3).keyframe && !gatedOut.get(3).bootstrap && !gated.bootstrapActive(),
                "real IDR clears bootstrapActive cleanly");
    }

    static void verifyO4AutoGdr() {
        O4AutoGdr auto = new O4AutoGdr();
        check(auto.isEnabled(), "Auto-GDR defaults to ON for instant <1s O4 startup");
        // Grace period (<350 ms) waits for an instant real IDR
        check(!auto.shouldTrigger(1000, 1000, 1000, true, false, false), "does not trigger at t=0ms");
        check(!auto.shouldTrigger(1349, 1000, 1349, true, false, false), "does not trigger before 350ms grace window");
        // Missing config, existing keyframe, active bootstrap, or stale video all block trigger
        check(!auto.shouldTrigger(1500, 1000, 1500, false, false, false), "blocked without VPS/SPS/PPS config");
        check(!auto.shouldTrigger(1500, 1000, 1500, true, true, false), "blocked when real IDR already arrived");
        check(!auto.shouldTrigger(1500, 1000, 1500, true, false, true), "blocked when bootstrap already active");
        check(!auto.shouldTrigger(3000, 1000, 1500, true, false, false), "blocked on stale video (>1000ms old)");
        // Triggers cleanly once at >=350ms when live stream lacks IDR
        check(auto.shouldTrigger(1350, 1000, 1350, true, false, false), "triggers cleanly at 350ms");
        check(!auto.shouldTrigger(1400, 1000, 1400, true, false, false), "triggers at most once per USB session");
        check(auto.summary().contains("autoGdr=on/triggered"), "summary reflects triggered state: " + auto.summary());

        // Reset session (USB unplug/replug) allows Auto-GDR again while keeping user preference
        auto.resetSession();
        check(auto.isEnabled() && auto.shouldTrigger(2350, 2000, 2350, true, false, false),
                "resetSession re-arms Auto-GDR for next plug-in");

        // Manual OFF suppresses Auto-GDR for current session; failure prevents retry loop
        auto.resetSession();
        auto.onManualBootstrap(false);
        check(!auto.shouldTrigger(3500, 3000, 3500, true, false, false), "respects manual GDR disable in same session");
        auto.resetSession();
        auto.onBootstrapFailed();
        check(!auto.shouldTrigger(4500, 4000, 4500, true, false, false), "never retry-loops after decoder failure");
        check(auto.summary().contains("/failed"), "summary records failure guard: " + auto.summary());

        // User toggle OFF persists across resetSession until toggled back ON
        auto.setEnabled(false);
        auto.resetSession();
        check(!auto.isEnabled() && !auto.shouldTrigger(5500, 5000, 5500, true, false, false),
                "user toggle OFF stays off across session resets");
        auto.setEnabled(true);
        check(auto.shouldTrigger(5500, 5000, 5500, true, false, false),
                "user toggle back ON can engage immediately on active stream");
    }

    static byte[] rc0605Payload(int ail, int ele, int thr, int rud, int wheel, int buttons) {
        byte[] p = new byte[13];
        Duml.put16(p, 0, ail);
        Duml.put16(p, 2, ele);
        Duml.put16(p, 4, thr);
        Duml.put16(p, 6, rud);
        Duml.put16(p, 8, wheel);
        p[12] = (byte) buttons;
        return p;
    }
}
