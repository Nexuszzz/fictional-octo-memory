import id.zekken.moontopia.core.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

/**
 * Verifies the 0.5.8 Neo 1 wire-format and video reassembly fixes against synthetic and
 * independent public Neo 1 vectors plus a loopback peer (without third-party identities in APK).
 */
public final class WireProtocolFixTests {
    private static int checks;
    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError(label);
    }
    private static void await(BooleanSupplier cond, long timeoutMs, String label) throws Exception {
        long end = NeoClient.now() + timeoutMs;
        while (!cond.getAsBoolean() && NeoClient.now() < end) Thread.sleep(10);
        check(cond.getAsBoolean(), label);
    }
    private static byte[] udpHeader(int len, int session, int seq, int type) {
        byte[] b = new byte[len];
        Duml.put16(b, 0, len | 0x8000);
        Duml.put16(b, 2, session);
        Duml.put16(b, 4, seq);
        b[6] = (byte) type;
        for (int i = 0; i < 7; i++) b[7] ^= b[i];
        return b;
    }

    public static void main(String[] args) throws Exception {
        verifyWlmHashesAndTrailerAgainstIndependentVectors();
        verify34ByteType04AckAndCursorSync();
        verify0793And5134And5106And5113Layouts();
        verifyWlm5108ChallengeAnd5106EchoAnd5113Mirror();
        verify5113Then5108Resends5106Once();
        verifyWrappedKeyframeReassembly();
        verifySizedMarkerAnd8BitPartAndFullMtuFallback();
        verifyLoopbackEngageVideoAndFlightControl();
        System.out.println("PASS: " + checks + " wire-protocol fix checks (0.5.8: post-51/08 51/06, 24B 51/06 peer reply, 51/08 24B, 51/13 mirror, DJI sized/8-bit HEVC, NAL census, loopback).");
    }

    private static void verifyWlmHashesAndTrailerAgainstIndependentVectors() {
        // Cross-check C-string hash against independent public Neo 1 capture vectors:
        //   19-char app ID + "_0" -> LE bytes [0..3], followed by 0x02 at byte [4].
        //   20-char aircraft serial + "_0" -> LE bytes [9..12].
        byte[] appVecA = Duml.concat("2020ee4d-6aca-466f-".getBytes(StandardCharsets.US_ASCII), new byte[]{0});
        check(NeoWlm.hash(appVecA) == 0xacd49900L, "C-string hash matches vector A (LE 0099d4ac)");
        byte[] appVecB = Duml.concat("23123CB6427D4D09AF9".getBytes(StandardCharsets.US_ASCII), new byte[]{0});
        check(NeoWlm.hash(appVecB) == 0x550291feL, "C-string hash matches vector B (LE fe910255)");
        byte[] airVec = "1581F87LW25C1002CU0R".getBytes(StandardCharsets.US_ASCII);
        check(NeoWlm.hash(airVec) == 0x87c92ef6L, "20-char aircraft hash matches vector (LE f62ec987)");

        // Verify NeoWlm.tunnel() places srcHash at [0..3], 0x02 at [4], and 0xffffffff at [9..12].
        NeoWlm wlm = new NeoWlm("0123456789ABCDEF0123456789ABCDEF", () -> 1);
        byte[] inner = NeoWire.flight(1, 77);
        Duml.Packet outer = Duml.parse(wlm.tunnel(inner)).get(0);
        check(outer.sender == 0x3b && outer.receiver == 0xe9 && outer.set == 0x51 && outer.id == 1, "51/01 outer header");
        byte[] tail = Arrays.copyOfRange(outer.payload, outer.payload.length - 22, outer.payload.length);
        long expectedSrc = NeoWlm.hash("0123456789ABCDEF012".getBytes(StandardCharsets.US_ASCII));
        check(Duml.le32(tail, 0) == expectedSrc, "51/01 trailer bytes 0..3 hold LE src hash");
        check(tail[4] == 2, "51/01 trailer byte 4 is 0x02 (app node type)");
        check(Duml.le32(tail, 5) == 1, "51/01 trailer bytes 5..8 hold route seq");
        check(Duml.le32(tail, 9) == 0xffffffffL, "general 51/01 tunnel uses 0xffffffff bus dst hash");
        check(tail[13] == 1 && Duml.u(tail[14]) == 0x82, "51/01 trailer bytes 13..14 are 01 82");
        for (int i = 15; i < 22; i++) check(tail[i] == 0, "51/01 trailer bytes 15..21 are zero");
    }

    private static void verify34ByteType04AckAndCursorSync() {
        NeoWire wire = new NeoWire(0x4d6e, 0x7268);
        ReceiveWindow vid = new ReceiveWindow(0x7268);
        ReceiveWindow dat = new ReceiveWindow(0x7268);
        byte[] ack = wire.ackFrame(vid, dat);
        check(ack.length == 34, "empty type-0x04 ACK must be exact 34 bytes (was 30 in 0.5.4)");
        check(NeoWire.validDatagram(ack, 0x4d6e) && ack[6] == 4, "34B ACK passes header length/session/XOR check");
        check(Duml.le16(ack, 8) == 0x7268 && Duml.le16(ack, 10) == 0x7268, "ACK group 0 tracks video window");
        check(Duml.le16(ack, 12) == 0 && Duml.le16(ack, 14) == 0, "ACK group 0 empty resend trailer is 4 zero bytes");
        check(Duml.le16(ack, 16) == 0x7268 && Duml.le16(ack, 18) == 0x7268, "ACK group 1 tracks data window");
        check(Duml.le16(ack, 20) == 0 && Duml.le16(ack, 22) == 0, "ACK group 1 empty resend trailer is 4 zero bytes");
        check(Duml.le16(ack, 24) == 0x7268 && Duml.le16(ack, 26) == 0x7268, "ACK group 2 tracks send window");
        check(ack[32] == 0 && ack[33] == 0, "ACK trailing mb_len is 00 00");

        // Cursor sync from type=0x01 works before first video packet and never rewinds once video arrives.
        vid.syncCursor(0x8800);
        check(vid.floor() == 0x8800 && vid.highest() == 0x8800, "syncCursor seeds empty window from type-0x01");
        vid.accept(0x8808, 0x8800);
        vid.syncCursor(0x1000);
        check(vid.floor() == 0x8808 && vid.highest() == 0x8808, "syncCursor never rewinds active video stream");
    }

    private static void verify0793And5134And5106And5113Layouts() {
        String own = "0123456789ABCDEF0123456789ABCDEF";
        Duml.Packet reg = Duml.parse(NeoWire.registration(own, 0x1234)).get(0);
        check(reg.set == 7 && reg.id == 0x93 && reg.payload.length == 24, "07/93 payload is 24 bytes");
        check(new String(reg.payload, 4, 19, StandardCharsets.US_ASCII).equals(own.substring(0, 19)) && reg.payload[23] == 0,
                "07/93 carries 19 ASCII chars + NUL");

        AtomicInteger seq = new AtomicInteger(10);
        NeoWlm wlm = new NeoWlm(own, seq::incrementAndGet);
        Duml.Packet p34 = Duml.parse(wlm.nodeRegistration()).get(0);
        check(p34.sender == 0xee && p34.receiver == 0xe9 && p34.set == 0x51 && p34.id == 0x34 && p34.payload.length == 38,
                "51/34 WLM node registration is 38 bytes");
        check(p34.payload[0] == 0 && p34.payload[1] == 4 && p34.payload[2] == 2 && p34.payload[24] == 0,
                "51/34 header and NUL terminator match DJI wire format");
        check(new String(p34.payload, 5, 19, StandardCharsets.US_ASCII).equals(own.substring(0, 19)),
                "51/34 uses own installation identity");

        // Init frames must match the non-identity DJI Fly Neo 1 capture payloads byte-for-byte.
        List<byte[]> init = NeoWire.initFrames(() -> 0);
        Duml.Packet b7 = Duml.parse(init.get(0)).get(0);
        check(b7.receiver == 0x28 && b7.id == 0xb7 && Arrays.equals(b7.payload, Duml.hex("0101000c00")), "00/b7 payload matches capture");
        Duml.Packet p51 = Duml.parse(init.get(1)).get(0);
        check(p51.receiver == 0x28 && p51.id == 0x51 && Arrays.equals(p51.payload, new byte[]{6}), "00/51 payload matches capture");
        byte[] cap37 = Duml.hex("55430474cec80000001837010200000000000000000000000000010000000000000000000000000000000000000000000000000000000000000000000000000000b506");
        byte[] cap3c = Duml.hex("553d041ecec8000040183c0d000400010500000000000000000102000000000000000000000000010100000000000000000000000000000000000033a4");
        check(Arrays.equals(init.get(3), cap37), "18/37 frame identical to Neo 1 capture (incl. CRC)");
        check(Arrays.equals(init.get(4), cap3c), "18/3c frame identical to Neo 1 capture (incl. CRC)");

        Duml.Packet mode = Duml.parse(NeoWire.modeManual(0xd2e4)).get(0);
        check(Arrays.equals(NeoWire.modeManual(0xd2e4), Duml.hex("551504a90217e4d24003f9878867a3090000003d10")), "03/f9 MODE_MANUAL identical to Neo 1 capture (incl. CRC)");
        Duml.Packet camB5 = Duml.parse(NeoWire.cameraStart(0xca0e)).get(0);
        check(Arrays.equals(NeoWire.cameraStart(0xca0e), Duml.hex("5511049202010eca4002b500000000bf4d")) && camB5.id == 0xb5, "02/b5 identical to Neo 1 capture (incl. CRC)");
        check(Arrays.equals(NeoWire.cameraPollD8(0xc6ef), Duml.hex("551604fc0201efc64002d801000000000000000009fb")), "02/d8 identical to Neo 1 capture (incl. CRC)");
        check(mode.sender == 2 && mode.receiver == 0x17 && mode.set == 3 && mode.id == 0xf9
                && Arrays.equals(mode.payload, Duml.hex("878867a309000000")), "03/f9 MODE_MANUAL matches verified Neo bytes");

        Duml.Packet auth = Duml.parse(NeoWire.flycAuthority(0x0102, 1_700_000_000L)).get(0);
        check(auth.sender == 2 && auth.receiver == 3 && auth.set == 3 && auth.id == 0x20 && auth.payload.length == 13
                && auth.payload[0] == 2 && Duml.le32(auth.payload, 9) == 1_700_000_000L, "03/20 authority var-02 carries zero coords + Unix timestamp");
    }

    private static void verifyWlm5108ChallengeAnd5106EchoAnd5113Mirror() {
        String app = "0123456789ABCDEFGHIJ0123456789AB";
        String serial = "ABCDEFGHIJKLMNOPQRST";
        AtomicInteger seq = new AtomicInteger(200);
        NeoWlm wlm = new NeoWlm(app, seq::incrementAndGet);

        // Before grant: status uses 01 01 01, keeps byte 51 == 0x54, and leaves 52..53 clear.
        Duml.Packet initialStatus = Duml.parse(Duml.parse(wlm.status(7, 0x1234)).get(0).payload).get(0);
        check(initialStatus.payload[24] == 1 && initialStatus.payload[25] == 1 && initialStatus.payload[26] == 1, "pre-grant status triplet stays 01 01 01");
        check(Duml.u(initialStatus.payload[51]) == 0x54 && initialStatus.payload[52] == 0 && initialStatus.payload[53] == 0, "status preserves byte 51=0x54");

        // Real Neo 1 sends a 49-byte 51/08 request (24B aircraft record + 25B app/tail); reply must be exact 24B.
        byte[] ch49 = new byte[49];
        System.arraycopy(Duml.hex("00001a"), 0, ch49, 0, 3);
        System.arraycopy(serial.getBytes(StandardCharsets.US_ASCII), 0, ch49, 3, 20);
        ch49[24] = 4; ch49[25] = 2; ch49[26] = 0;
        List<byte[]> replies = wlm.receive(new Duml.Packet(0xe9, 0xee, 42, 0x40, 0x51, 8, ch49));
        check(replies.size() == 2, "49B 51/08 request produces announce reply + 51/06 request");
        Duml.Packet echo08 = Duml.parse(Duml.parse(replies.get(0)).get(0).payload).get(0);
        Duml.Packet req06 = Duml.parse(Duml.parse(replies.get(1)).get(0).payload).get(0);
        check(echo08.id == 8 && echo08.type == 0xc0 && echo08.seq == 42 && echo08.payload.length == 24, "51/08 reply normalized to 24 bytes");
        check(new String(echo08.payload, 3, 20, StandardCharsets.US_ASCII).equals(serial), "51/08 24B reply carries aircraft serial");

        // Wrong 24-byte 51/06 identity echo (04 02 00 <wrong app>) must be rejected.
        byte[] wrongEcho = new byte[24];
        wrongEcho[0] = 4; wrongEcho[1] = 2;
        System.arraycopy("WRONG00000000000000".getBytes(StandardCharsets.US_ASCII), 0, wrongEcho, 3, 19);
        wlm.receive(new Duml.Packet(0xe9, 0xee, req06.seq, 0xc0, 0x51, 6, wrongEcho));
        check(!wlm.ready() && wlm.diagnostic().contains("result ditolak Neo"), "mismatched 24B 51/06 identity echo rejected");

        // Matching 24-byte 51/06 identity echo (04 02 00 <app19> 00 00) must be accepted without exposing app string.
        byte[] goodEcho = new byte[24];
        goodEcho[0] = 4; goodEcho[1] = 2;
        System.arraycopy(app.substring(0, 19).getBytes(StandardCharsets.US_ASCII), 0, goodEcho, 3, 19);
        wlm.receive(new Duml.Packet(0xe9, 0xee, req06.seq, 0xc0, 0x51, 6, goodEcho));
        check(wlm.diagnostic().contains("echo identitas") && !wlm.diagnostic().contains(app.substring(0, 10)), "matching 24B 51/06 echo accepted safely");
        check(!wlm.ready(), "one-way echo still awaits peer 51/06 request");

        // Peer 51/13 with 040404 before peer 51/06 still cannot forge 040404 in outgoing status().
        byte[] peerStatus = new byte[55];
        System.arraycopy(Duml.hex("0500001a"), 0, peerStatus, 0, 4);
        System.arraycopy(serial.getBytes(StandardCharsets.US_ASCII), 0, peerStatus, 4, 20);
        peerStatus[24] = peerStatus[25] = peerStatus[26] = 4;
        wlm.receive(new Duml.Packet(0xe9, 0xee, 90, 0, 0x51, 0x13, peerStatus));
        Duml.Packet stillNotReady = Duml.parse(Duml.parse(wlm.status(8, 1500)).get(0).payload).get(0);
        check(stillNotReady.payload[24] == 1 && stillNotReady.payload[52] == 0, "status stays 010101 until bidirectional WLM is ready");

        // Complete peer 51/06 (47B request: 00 00 1a <serial:20> 00 + 04 02 00 <app19> 00) -> answer must be exact 24B!
        byte[] peerReq06 = Duml.concat(Duml.hex("00001a"), serial.getBytes(StandardCharsets.US_ASCII), new byte[]{0},
                Duml.hex("040200"), app.substring(0, 19).getBytes(StandardCharsets.US_ASCII), new byte[]{0});
        check(peerReq06.length == 47, "synthetic peer 51/06 challenge matches observed 47-byte length");
        List<byte[]> peerReplies = wlm.receive(new Duml.Packet(0xe9, 0xee, 91, 0x40, 0x51, 6, peerReq06));
        check(peerReplies.size() == 1, "47B peer 51/06 request produces 1 reply");
        Duml.Packet peerEcho06 = Duml.parse(Duml.parse(peerReplies.get(0)).get(0).payload).get(0);
        check(peerEcho06.sender == 0xee && peerEcho06.receiver == 0xe9 && peerEcho06.seq == 91 && peerEcho06.type == 0xc0
                && peerEcho06.set == 0x51 && peerEcho06.id == 6 && peerEcho06.payload.length == 24,
                "peer 51/06 reply must be exact 24 bytes (not 1 byte): len=" + peerEcho06.payload.length);
        check(peerEcho06.payload[0] == 0 && peerEcho06.payload[1] == 0 && peerEcho06.payload[2] == 0x1a
                && new String(peerEcho06.payload, 3, 20, StandardCharsets.US_ASCII).equals(serial) && peerEcho06.payload[23] == 0,
                "peer 51/06 reply carries 00 00 1a <serial:20> 00");
        check(wlm.diagnostic().contains("echo 24B") && wlm.diagnostic().contains("prefix3=00001a")
                && !wlm.diagnostic().contains(app.substring(0, 10)) && !wlm.diagnostic().contains(serial.substring(0, 10)),
                "peer 51/06 diagnostic records safe 3B prefix without leaking identities");
        check(wlm.ready() && "040404".equals(wlm.peerTriplet()), "WLM ready with peerTriplet 040404");
        Duml.Packet grantedStatus = Duml.parse(Duml.parse(wlm.status(9, 2000)).get(0).payload).get(0);
        check(grantedStatus.payload[24] == 4 && grantedStatus.payload[25] == 4 && grantedStatus.payload[26] == 4, "post-grant status mirrors 04 04 04");
        check(Duml.u(grantedStatus.payload[51]) == 0x54 && grantedStatus.payload[52] == 2 && grantedStatus.payload[53] == 1, "post-grant status carries 0x54 + 02 01");
    }

    private static void verify5113Then5108Resends5106Once() {
        // Real Neo 1 0.5.7 log order: targeted 51/13 arrives 2s BEFORE 51/08 len=49.
        String app = "0123456789ABCDEFGHIJ0123456789AB";
        String serial = "ABCDEFGHIJKLMNOPQRST";
        AtomicInteger seq = new AtomicInteger(300);
        NeoWlm wlm = new NeoWlm(app, seq::incrementAndGet);

        byte[] peerStatus = new byte[55];
        System.arraycopy(Duml.hex("0500001a"), 0, peerStatus, 0, 4);
        System.arraycopy(serial.getBytes(StandardCharsets.US_ASCII), 0, peerStatus, 4, 20);
        peerStatus[24] = peerStatus[25] = peerStatus[26] = 1;
        List<byte[]> s1 = wlm.receive(new Duml.Packet(0xe9, 0xee, 10, 0, 0x51, 0x13, peerStatus));
        check(s1.size() == 3, "51/13 bootstrap emits 51/02 + 51/06(seq1) + 51/08");
        int seq1 = Duml.parse(Duml.parse(s1.get(1)).get(0).payload).get(0).seq;

        byte[] ch49 = new byte[49];
        System.arraycopy(Duml.hex("00001a"), 0, ch49, 0, 3);
        System.arraycopy(serial.getBytes(StandardCharsets.US_ASCII), 0, ch49, 3, 20);
        ch49[24] = 4; ch49[25] = 2;
        List<byte[]> s2 = wlm.receive(new Duml.Packet(0xe9, 0xee, 11, 0x40, 0x51, 8, ch49));
        check(s2.size() == 2, "first 51/08 after 51/13 must emit 24B 51/08 AND fresh 51/06(seq2)");
        int seq2 = Duml.parse(Duml.parse(s2.get(1)).get(0).payload).get(0).seq;
        check(seq2 != seq1, "post-51/08 51/06 gets fresh sequence");

        // Repeated 51/08 must NOT emit a third 51/06!
        List<byte[]> s3 = wlm.receive(new Duml.Packet(0xe9, 0xee, 12, 0x40, 0x51, 8, ch49));
        check(s3.size() == 1 && !wlm.diagnostic().contains("result diminta"), "repeated 51/08 sends only 51/08 echo");

        // Wrong sequence stays rejected.
        byte[] goodEcho = new byte[24];
        goodEcho[0] = 4; goodEcho[1] = 2;
        System.arraycopy(app.substring(0, 19).getBytes(StandardCharsets.US_ASCII), 0, goodEcho, 3, 19);
        wlm.receive(new Duml.Packet(0xe9, 0xee, seq2 + 1, 0xc0, 0x51, 6, goodEcho));
        check(!wlm.ready() && wlm.diagnostic().contains("sequence result tidak cocok"), "unmatched 51/06 response sequence still rejected");

        // Response to seq2 completes ownResult; peer 47B 51/06 finishes WLM.
        wlm.receive(new Duml.Packet(0xe9, 0xee, seq2, 0xc0, 0x51, 6, goodEcho));
        byte[] peerReq06 = Duml.concat(Duml.hex("00001a"), serial.getBytes(StandardCharsets.US_ASCII), new byte[]{0},
                Duml.hex("040200"), app.substring(0, 19).getBytes(StandardCharsets.US_ASCII), new byte[]{0});
        wlm.receive(new Duml.Packet(0xe9, 0xee, 13, 0x40, 0x51, 6, peerReq06));
        check(wlm.ready(), "post-51/08 51/06 response + 47B peer request finishes WLM");

        // Also verify earlier seq1 response is accepted if Neo answered seq1 first.
        NeoWlm wlmPrev = new NeoWlm(app, new AtomicInteger(400)::incrementAndGet);
        List<byte[]> p1 = wlmPrev.receive(new Duml.Packet(0xe9, 0xee, 20, 0, 0x51, 0x13, peerStatus));
        int pSeq1 = Duml.parse(Duml.parse(p1.get(1)).get(0).payload).get(0).seq;
        wlmPrev.receive(new Duml.Packet(0xe9, 0xee, 21, 0x40, 0x51, 8, ch49));
        wlmPrev.receive(new Duml.Packet(0xe9, 0xee, pSeq1, 0xc0, 0x51, 6, goodEcho));
        wlmPrev.receive(new Duml.Packet(0xe9, 0xee, 22, 0x40, 0x51, 6, peerReq06));
        check(wlmPrev.ready(), "late response to earlier pre-51/08 51/06 sequence also accepted");
    }

    private static void verifyWrappedKeyframeReassembly() {
        List<HevcStream.Frame> emitted = new ArrayList<>();
        HevcStream hevc = new HevcStream(emitted::add);
        NeoVideo video = new NeoVideo(hevc);
        // Simulate a 130-packet 1080p keyframe where 7-bit count wraps: 130 & 0x7f == 2!
        int totalParts = 130;
        int wrappedCount = totalParts & 0x7f; // 2
        byte[] headerNals = Duml.hex("000000014001aa000000014201bb000000014401cc000000012601dd");
        for (int part = 0; part < totalParts; part++) {
            int fragLen = (part == totalParts - 1) ? 400 : 1452;
            byte[] frag = new byte[fragLen];
            if (part == 0) System.arraycopy(headerNals, 0, frag, 0, headerNals.length);
            byte[] pkt = udpHeader(20 + fragLen, 0x2345, (part + 1) * 8, 2);
            pkt[16] = 10; // frame id 10
            pkt[17] = (byte) (wrappedCount | ((part & 1) << 7));
            Duml.put16(pkt, 18, part >>> 1);
            System.arraycopy(frag, 0, pkt, 20, fragLen);
            video.accept(pkt, 1000 + part);
            if (part < totalParts - 1) {
                check(emitted.isEmpty(), "wrapped-count keyframe must NOT prematurely truncate at part " + part);
            }
        }
        // Arrival of frame 11 confirms frame 10 is complete immediately (no 180ms stall).
        byte[] pFrame = Duml.hex("000000010201ee");
        byte[] pktNext = udpHeader(20 + pFrame.length, 0x2345, 1050 * 8, 2);
        pktNext[16] = 11;
        pktNext[17] = 1;
        System.arraycopy(pFrame, 0, pktNext, 20, pFrame.length);
        video.accept(pktNext, 1140);
        check(emitted.size() == 2, "130-packet wrapped-count keyframe and subsequent P-frame both delivered intact");
        check(emitted.get(0).keyframe && emitted.get(0).data.length == 129 * 1452 + 400, "full 130-packet keyframe size preserved");
    }

    private static void verifySizedMarkerAnd8BitPartAndFullMtuFallback() {
        // 1. DJI 00 00 01 FF <u32 LE size> sized multi-group (>63 fragments) keyframe reassembly.
        List<HevcStream.Frame> sizedFrames = new ArrayList<>();
        HevcStream sizedHevc = new HevcStream(sizedFrames::add);
        NeoVideo sizedVideo = new NeoVideo(sizedHevc);
        byte[] nals = Duml.hex("000000014001aa000000014201bb000000014401cc000000012601dd");
        int rawSize = 100_000; // spans 69 chunks across multiple packet[16] frame groups
        byte[] full = new byte[16 + rawSize];
        full[2] = 1; full[3] = (byte) 0xff;
        Duml.put32(full, 4, rawSize);
        System.arraycopy(nals, 0, full, 16, nals.length);
        int seq = 0x3000;
        int off = 0;
        int idx = 0;
        while (off < full.length) {
            int n = Math.min(1452, full.length - off);
            byte[] pkt = udpHeader(20 + n, 0x1111, seq, 2);
            pkt[16] = (byte) (5 + (idx / 63)); // group rolls across multiple byte-16 values
            pkt[17] = (byte) ((idx & 1) << 7);
            Duml.put16(pkt, 18, (idx & 63) >>> 1);
            System.arraycopy(full, off, pkt, 20, n);
            sizedVideo.accept(pkt, 1000 + idx);
            if (idx == 0) {
                // UDP duplicate packet must not corrupt sized reassembly
                sizedVideo.accept(pkt, 1000);
            }
            seq = (seq + 8) & 0xffff;
            off += n;
            idx++;
        }
        check(sizedFrames.size() == 1 && sizedFrames.get(0).keyframe && sizedFrames.get(0).data.length == rawSize,
                "DJI 00 00 01 FF multi-group keyframe reassembled with 16B marker stripped");
        check(sizedVideo.delivered == 1 && sizedVideo.summary().contains("sized=true") && sizedHevc.summary().contains("cfg=VSP"),
                "sized video summary & HEVC NAL census populated");
        check(sizedHevc.summary().contains("nals=[") && sizedHevc.summary().contains("32,33,34"),
                "HevcStream summary records observed NAL types: " + sizedHevc.summary());

        // 2. Unsized 16B marker strip + byte[19] flags fallback (8-bit part index) + full-MTU flag-byte completion.
        List<HevcStream.Frame> altFrames = new ArrayList<>();
        HevcStream altHevc = new HevcStream(altFrames::add);
        NeoVideo altVideo = new NeoVideo(altHevc);
        byte[] part0 = new byte[1452];
        part0[2] = 1; part0[3] = (byte) 0xff; // unsized 16B DJI marker
        System.arraycopy(nals, 0, part0, 16, nals.length);
        byte[] pkt0 = udpHeader(20 + part0.length, 0x2222, 0x100, 2);
        pkt0[16] = 20; pkt0[17] = 0x7f; pkt0[18] = 0; pkt0[19] = 0x55; // non-zero flags in byte 19 + mismatched count=127
        System.arraycopy(part0, 0, pkt0, 20, part0.length);
        byte[] pkt1 = udpHeader(20 + 200, 0x2222, 0x108, 2);
        pkt1[16] = 20; pkt1[17] = (byte) (0x7f | 0x80); pkt1[18] = 0; pkt1[19] = 0x55; // part 1 via 8-bit fallback!
        byte[] nextPkt = udpHeader(20 + 24, 0x2222, 0x110, 2);
        nextPkt[16] = 21; nextPkt[17] = 1;
        System.arraycopy(Duml.hex("000000010201aa"), 0, nextPkt, 20, 7);

        altVideo.accept(pkt0, 2000);
        altVideo.accept(pkt1, 2005);
        altVideo.accept(nextPkt, 2010);
        check(altFrames.size() == 2 && altFrames.get(0).keyframe && altFrames.get(0).data.length == 1452 + 200 - 16,
                "8-bit part fallback + unsized 16B marker strip + full-MTU completion delivered both frames");
    }

    private static void verifyLoopbackEngageVideoAndFlightControl() throws Exception {
        AtomicBoolean alive = new AtomicBoolean(true);
        AtomicBoolean saw34Ack = new AtomicBoolean(false);
        AtomicBoolean saw5134 = new AtomicBoolean(false);
        AtomicBoolean saw5106_51B = new AtomicBoolean(false);
        AtomicBoolean saw5108 = new AtomicBoolean(false);
        AtomicBoolean sawCamStart = new AtomicBoolean(false);
        AtomicBoolean sawModeManual = new AtomicBoolean(false);
        AtomicBoolean sawAuthority = new AtomicBoolean(false);
        AtomicBoolean sawTakeoff = new AtomicBoolean(false);
        AtomicBoolean sentStatus = new AtomicBoolean(false);
        AtomicInteger videoFrames = new AtomicInteger(0);
        AtomicReference<Throwable> peerErr = new AtomicReference<>();

        DatagramSocket peer = new DatagramSocket(new InetSocketAddress("127.0.0.1", 0));
        peer.setSoTimeout(50);
        Thread server = new Thread(() -> {
            byte[] buf = new byte[8192];
            int vidSeq = 0x4000;
            try {
                while (alive.get()) {
                    try {
                        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                        peer.receive(pkt);
                        byte[] rx = Arrays.copyOf(buf, pkt.getLength());
                        int session = Duml.le16(rx, 2);
                        int type = Duml.u(rx[6]);
                        if (type == 0) {
                            // 15-byte Neo 1 session ACK
                            byte[] ack15 = udpHeader(15, session, 0, 0);
                            ack15[8] = 1;
                            peer.send(new DatagramPacket(ack15, ack15.length, pkt.getSocketAddress()));
                        } else if (type == 4) {
                            if (rx.length == 34) saw34Ack.set(true);
                            // Push 51/13 status announcement once, then push OSD + Battery once engaged
                            if (!sentStatus.getAndSet(true)) {
                                byte[] st = WlmStatusStartTests.status();
                                byte[] inner = new Duml.Packet(0xe9, 0xee, 1, 0, 0x51, 0x13, st).encode();
                                byte[] msg = udpHeader(34 + inner.length, session, 0, 1);
                                System.arraycopy(inner, 0, msg, 34, inner.length);
                                peer.send(new DatagramPacket(msg, msg.length, pkt.getSocketAddress()));
                            } else if (saw5106_51B.get() && saw5108.get()) {
                                byte[] osd = new byte[42];
                                Duml.put32(osd, 32, 2); // on_ground, startReason=0
                                byte[] osdFrame = new Duml.Packet(3, 2, 10, 0, 3, 0x43, osd).encode();
                                byte[] bat = new byte[21];
                                bat[20] = 88;
                                byte[] batFrame = new Duml.Packet(0x0b, 2, 11, 0, 0x0d, 2, bat).encode();
                                byte[] both = Duml.concat(osdFrame, batFrame);
                                byte[] msg = udpHeader(34 + both.length, session, 0, 1);
                                System.arraycopy(both, 0, msg, 34, both.length);
                                peer.send(new DatagramPacket(msg, msg.length, pkt.getSocketAddress()));
                            }
                            if (sawCamStart.get() && videoFrames.get() < 2) {
                                int fid = videoFrames.incrementAndGet();
                                byte[] hevc = Duml.hex("000000014001aa000000014201bb000000014401cc000000012601dd");
                                vidSeq = (vidSeq + 8) & 0xffff;
                                byte[] vp = udpHeader(20 + hevc.length, session, vidSeq, 2);
                                Duml.put16(vp, 8, vidSeq);
                                vp[16] = (byte) fid;
                                vp[17] = 1;
                                System.arraycopy(hevc, 0, vp, 20, hevc.length);
                                peer.send(new DatagramPacket(vp, vp.length, pkt.getSocketAddress()));
                            }
                        } else if (type == 5) {
                            byte[] ack = udpHeader(34, session, 0, 1);
                            Duml.put16(ack, 24, Duml.le16(rx, 4));
                            peer.send(new DatagramPacket(ack, ack.length, pkt.getSocketAddress()));
                            for (Duml.Packet p : Duml.parse(Arrays.copyOfRange(rx, 20, rx.length))) {
                                if (p.set == 0x51 && p.id == 0x34 && p.payload.length == 38) saw5134.set(true);
                                if (p.set == 3 && p.id == 0x20 && p.payload.length == 13 && p.payload[0] == 2) sawAuthority.set(true);
                                if (p.set == 0x51 && p.id == 1 && p.payload.length >= 22) {
                                    // Verify fixed 51/01 trailer byte[4] == 0x02 on EVERY tunneled packet!
                                    int tailOff = p.payload.length - 22;
                                    check(p.payload[tailOff + 4] == 2, "every 51/01 trailer must carry 0x02 at offset 4");
                                    for (Duml.Packet in : Duml.parse(p.payload)) {
                                        if (in.set == 0x51 && in.id == 6 && in.payload.length == 51) saw5106_51B.set(true);
                                        if (in.set == 0x51 && in.id == 8 && in.type == 0xc0 && in.payload.length == 24) saw5108.set(true);
                                        if (in.set == 2 && in.id == 0xb5) sawCamStart.set(true);
                                        if (in.set == 3 && in.id == 0xf9) sawModeManual.set(true);
                                        if (in.set == 3 && in.id == 0x2a && in.payload.length == 1 && in.payload[0] == 1) {
                                            sawTakeoff.set(true);
                                            byte[] rep = new Duml.Packet(3, 2, in.seq, 0xc0, 3, 0x2a, new byte[]{0}).encode();
                                            byte[] msg = udpHeader(34 + rep.length, session, 0, 1);
                                            System.arraycopy(rep, 0, msg, 34, rep.length);
                                            peer.send(new DatagramPacket(msg, msg.length, pkt.getSocketAddress()));
                                        }
                                    }
                                }
                            }
                        }
                    } catch (SocketTimeoutException ignored) {}
                }
            } catch (Throwable t) {
                if (alive.get()) peerErr.set(t);
            }
        }, "wire-fix-peer");
        server.setDaemon(true);
        server.start();

        List<String> events = new CopyOnWriteArrayList<>();
        AtomicInteger decodedFrames = new AtomicInteger(0);
        NeoClient client = new NeoClient("0123456789ABCDEF0123456789ABCDEF", new NeoClient.Listener() {
            public void event(String k, String m) { events.add(k + ":" + m); }
            public void video(HevcStream.Frame f) { decodedFrames.incrementAndGet(); }
        });
        try {
            client.openLoop(true);
            client.connect(DatagramSocket::new, "127.0.0.1", peer.getLocalPort());
            await(saw34Ack::get, 2000, "peer receives 34-byte type-0x04 ACK");
            await(saw5134::get, 2000, "peer receives 38-byte 51/34 WLM registration");
            await(() -> saw5106_51B.get() && saw5108.get(), 2000, "peer receives 51-byte 51/06 and 24-byte 51/08 engage after 51/13");
            await(sawCamStart::get, 2500, "Open-Loop sends 02/b5 camera stream startup after engage");
            await(() -> client.telemetry() != null && client.battery() != null && client.battery().percent == 88, 2500, "real OSD and Battery parsed after engage");
            await(() -> client.videoPackets() >= 1 && decodedFrames.get() >= 1, 2500, "synthetic type-0x02 HEVC frame reaches video listener");
            await(sawAuthority::get, 2500, "peer receives bare 03/20 authority heartbeat");

            client.input.foreground(true);
            client.input.enable();
            await(sawModeManual::get, 2000, "peer receives tunneled 03/f9 MODE_MANUAL");
            client.flight(1);
            await(sawTakeoff::get, 2000, "peer receives tunneled 03/2a takeoff with valid 51/01 trailer");
            await(() -> events.stream().anyMatch(e -> e.contains("respons FC 0x00")), 2000, "client correlates FC 03/2a=0x00 reply");

            String census = client.rxSummary();
            check(census.contains("t0=") && census.contains("t1=") && census.contains("t2="), "RX census tracks UDP packet types: " + census);
            check(census.contains("03/43(03->02)") && census.contains("0D/02(0B->02)") && census.contains("51/13(E9->EE)"), "RX census tracks DUML commands: " + census);
            check(!census.contains("0123456789") && !census.contains("ABCDEFGHIJ"), "RX census never leaks identities");
            String vidSum = client.videoSummary();
            check(vidSum.contains("aus=") && vidSum.contains("frames="), "videoSummary tracks pipeline/HEVC counts: " + vidSum);
            check(!vidSum.contains("0123456789") && !vidSum.contains("ABCDEFGHIJ"), "videoSummary never leaks identities");
            check(peerErr.get() == null, "loopback peer had no assertion failure: " + peerErr.get());
        } finally {
            client.stop();
            alive.set(false);
            peer.close();
            server.join(500);
        }
    }
}
