package id.zekken.moontopia.core;

import java.net.*;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Moontopia native DJI Neo 1 transport engine (v1.0.3).
 * Key architecture upgrades:
 * 1. Safe 8-slot reliable window (strictly well under DJI Neo 1's 20-slot 0x0014 SYN receive window; 12-slot safety margin)
 *    with background capped at 2 slots so 6 slots are ALWAYS free for active pilot sticks & WLM handshakes.
 * 2. Paced head-of-line retry (1 packet when peer end26 confirms later packets arrived; max 2 otherwise) every 50 ms
 *    with refreshed sendFloor header -> zero retransmit storms & zero window overflow deadlocks.
 * 3. Only stale sticks (>=180 ms) are neutralized; fresh pilot input is never clobbered; sticks NEVER enter deferred WLM queue.
 * 4. Unacked discrete commands (>180 ms) are repaired in-place with neutral instead of throwing & killing the UDP socket mid-air.
 * 5. No reactive 03/D7 flight-record download flood and no 0xD6-rejected 13-byte 02/EB command; rate-limited 51/17 dedup.
 * 6. Hardware-verified Neo 1 IDR commands (02/B5 + 17B 02/EB + 09/FD) + cached VPS/SPS/PPS + ground-only auto UDP reopen.
 */
public final class NeoClient {
    public interface SocketFactory { DatagramSocket create() throws Exception; }

    public interface Listener {
        void event(String kind, String message);
        default void video(HevcStream.Frame frame) {}
        default void videoReset() {}
        default void videoConfig(byte[] configuration) {}
        default void renegotiateVideoSession() {}
    }

    public final FlightInput input = new FlightInput();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "moontopia-udp-worker"));
    private final AtomicInteger queued = new AtomicInteger();
    private final AtomicLong actionEpoch = new AtomicLong();
    private volatile long forceLandEpoch, takeoffEpoch;
    private final Listener listener;
    private final String identity;
    private volatile DatagramSocket socket;
    private volatile boolean linked, negotiated, openLoop;
    private volatile long generation, lastRx, forceLandUntil;
    private volatile int tx, rx;
    private volatile NeoTelemetry telemetry;
    private volatile NeoBattery battery;
    private final ArrayDeque<byte[]> deferred = new ArrayDeque<>();
    private final BackgroundProtocolQueue background = new BackgroundProtocolQueue();
    private volatile String lastTransportFailure = "";
    private final LinkedHashSet<String> wlmDiagnostics = new LinkedHashSet<>();
    private final LinkedHashSet<String> flightDiagnostics = new LinkedHashSet<>();
    private final LinkedHashSet<String> cameraDiagnostics = new LinkedHashSet<>();
    private final long[] udpTypeCounts = new long[8];
    private final LinkedHashMap<Integer, Integer> rxCensus = new LinkedHashMap<>();

    private static final long WLM_TIMEOUT_MS = 15_000;
    private static final long RX_TIMEOUT_MS = 2_500;
    private static final long LINK_DEGRADED_NEUTRAL_MS = 800;
    private static final long FORCE_LAND_DURATION_MS = 10_000;
    private static final long LAND_MODE_PAUSE_MS = 12_000;
    private static final long LAND_CONFIRM_DELAY_MS = 600;
    private static final long TAKEOFF_RETRY_INTERVAL_MS = 450;
    private static final int TAKEOFF_MAX_ATTEMPTS = 3;
    private static final int WLM_DIAGNOSTIC_LIMIT = 24;
    private static final int RX_CENSUS_LIMIT = 64;
    private static final int BACKGROUND_WINDOW_CAP = 2;
    private static final int IDLE_STICK_WINDOW_CAP = 4;
    private static final int DEFERRED_FLUSH_BURST = 4;
    private static final long RETRY_CHECK_INTERVAL_MS = 50;
    private static final long WLM_RECONNECT_REPLY_GAP_MS = 500;
    private static final long KEYFRAME_MIN_INTERVAL_MS = 2_500;
    private static final long CAMERA_RESTART_MIN_MS = 3_500;
    private static final long GROUND_VIDEO_REOPEN_WAIT_MS = 5_000;
    private static final long WIFI_AUTO_GDR_DELAY_MS = 1_500;
    private static final long WIFI_AUTO_GDR_STALE_MS = 1_000;
    private static final int MAX_AUTO_VIDEO_REOPENS = 3;

    private volatile String phase = "Belum tersambung";
    private volatile long videoPackets, videoBytes, videoDrops, sticksDroppedWindow, d7AcksSent, reconnect5117Deduped;
    private volatile boolean videoEnabled = true;
    private volatile byte[] cachedVideoConfig;
    private NeoWire wire;
    private volatile NeoWlm wlm;
    private ReceiveWindow videoWindow, dataWindow;
    private volatile NeoVideo video;
    private volatile HevcStream hevc;
    private volatile VideoPump pump;

    private record EarlyVideo(byte[] data, long at) {}
    private final ArrayDeque<EarlyVideo> earlyVideo = new ArrayDeque<>();
    private int preAckPackets;

    private volatile long firstVideoAt, lastVideoAt, peerAckAt, rxOverflow, rxLagMax, lastCameraInit;
    private volatile int peerAck = -1, peerEnd, rxPeak;
    private long lastGapWarning;
    private volatile long lastTickAt, worstTick;
    private ScheduledFuture<?> loop;
    private long openedAt, negotiationAt, lastRetry, lastPing, lastStatus, lastStick, lastAck, lastRecovery, commandAt, lastTakeoffAttemptAt, lastCamKeepAlive, lastMode, lastAuthority, lastReconnectReplyAt, noKeyframeSince, landingStartedAt, landingModeUntil, confirmLandAt;
    private int dumlSequence, counter, statusCounter, camKeepAliveStep, flightSequence = -1, takeoffAttemptsRemaining = 0, cameraStartAttempts = 0;
    private volatile int autoVideoReopens = 0;
    private volatile boolean wifiGdrTriggered, wifiGdrFailed;
    private boolean uplinkAcked, cameraStarted, firstVideoLogged, firstBatteryLogged, keyframeRequestLogged, reopenRequestedThisSession;
    private String command = "";

    public NeoClient(String identity, Listener listener) {
        this.identity = identity;
        this.listener = listener;
    }

    public static long now() { return System.nanoTime() / 1_000_000L; }
    public boolean linked() { return linked; }
    public boolean negotiated() { return negotiated; }
    public boolean openLoop() { return openLoop; }

    /** Supplies previously captured VPS/SPS/PPS (from same Neo 1) so reconnects never get stuck at cfg=---. */
    public void seedVideoConfig(byte[] configuration) {
        if (configuration == null || configuration.length < 12) return;
        cachedVideoConfig = configuration.clone();
        HevcStream h = hevc;
        if (h != null) h.seedConfiguration(cachedVideoConfig);
    }

    public byte[] cachedVideoConfig() {
        byte[] c = cachedVideoConfig;
        return c == null ? null : c.clone();
    }

    private void acceptVideo(byte[] data, long received) {
        videoWindow.accept(Duml.le16(data, 4), Duml.le16(data, 8));
        if (firstVideoAt == 0) firstVideoAt = received;
        lastVideoAt = received;
        VideoPump pipe = pump;
        if (videoEnabled && pipe != null) pipe.offer(data, received);
        videoPackets++;
        videoBytes += data.length - 20;
        if (video != null) videoDrops = video.dropped;
        if (!firstVideoLogged) {
            firstVideoLogged = true;
            emit("video", "Paket video UDP type=0x02 mulai masuk");
            refreshPhase();
        }
    }

    private void closeVideo() {
        VideoPump previous = pump;
        pump = null;
        if (previous != null) previous.close();
    }

    private void startVideo() {
        closeVideo();
        VideoPump nextPump = new VideoPump(
                f -> {
                    if (f.keyframe) autoVideoReopens = 0;
                    if (videoEnabled) listener.video(f);
                },
                cachedVideoConfig,
                cfg -> {
                    cachedVideoConfig = cfg;
                    listener.videoConfig(cfg);
                });
        hevc = nextPump.stream;
        video = nextPump.assembly;
        pump = nextPump;
    }

    private void refreshPhase() {
        if (!linked) return;
        if (openLoop && !negotiated) {
            phase = "Open-Loop aktif · " + (firstVideoLogged ? "kamera mengalir" : "menunggu kamera");
            return;
        }
        if (!negotiated) return;
        boolean hasTel = telemetry != null;
        if (hasTel && firstVideoLogged) phase = "Terhubung · telemetri & kamera aktif";
        else if (hasTel) phase = "Terhubung · telemetri siap · menunggu kamera";
        else phase = "WLM selesai · menunggu telemetri/kamera";
    }

    public long ackAge() { long at = peerAckAt; return at == 0 ? -1 : now() - at; }
    public long videoAge() { long at = lastVideoAt; return at == 0 ? -1 : now() - at; }
    public boolean awaitingKeyframe() { HevcStream h = hevc; return h == null || h.waiting(); }
    public boolean hasVideoConfig() { HevcStream h = hevc; return h != null && h.configured(); }
    public boolean hasReceivedKeyframe() { HevcStream h = hevc; return h != null && h.hasReceivedKeyframe(); }
    public boolean videoBootstrapActive() { HevcStream h = hevc; return h != null && h.bootstrapActive(); }
    public void resetAutoVideoReopens() { autoVideoReopens = 0; }
    public int autoVideoReopens() { return autoVideoReopens; }
    /** Mencatat percobaan buka-ulang UDP dari ControlService agar batas maksimum tetap konsisten. */
    public void recordAutoVideoReopen() { autoVideoReopens++; }

    /** Mematikan Auto-GDR Wi-Fi untuk sisa sesi ini bila decoder software gagal pada perangkat tertentu. */
    public void wifiBootstrapFailed(String reason) {
        worker.execute(() -> {
            wifiGdrFailed = true;
            HevcStream h = hevc;
            if (h != null && h.bootstrapEnabled()) {
                h.setBootstrapEnabled(false);
                listener.videoReset();
            }
            emit("video", "Auto-GDR Wi-Fi dinonaktifkan (" + reason + ") · kembali menunggu IDR asli");
        });
    }

    public void openLoop(boolean enabled) {
        worker.execute(() -> {
            if (openLoop == enabled) return;
            openLoop = enabled;
            forceLandUntil = 0;
            takeoffAttemptsRemaining = 0;
            if (!enabled && linked && !negotiated) negotiationAt = now();
            if (!enabled && !controlReady()) input.lock();
            emit("state", enabled ? "Open-Loop eksperimental · izin terbang belum terkonfirmasi" : "Mode ketat aktif · memerlukan WLM dan telemetri OSD");
        });
    }

    public boolean forceLanding() { return forceLandUntil > now() && forceLandEpoch == actionEpoch.get() && input.fresh(now()); }

    public boolean controlReady() {
        NeoTelemetry t = telemetry;
        // Block ground start if FC reports non-zero startReason, but NEVER revoke in-air control when motors are spinning.
        if (t != null && t.startReason != 0 && !t.motors && !t.inAir) return false;
        if (openLoop) return linked;
        return linked && negotiated && t != null && t.freshForControl(now());
    }

    public NeoTelemetry telemetry() { return telemetry; }
    public NeoBattery battery() { return battery; }
    public String phase() { return phase; }
    public int tx() { return tx; }
    public int rx() { return rx; }
    public long age() { return lastRx == 0 ? -1 : now() - lastRx; }
    public long videoPackets() { return videoPackets; }
    public long videoBytes() { return videoBytes; }
    public long videoDrops() { NeoVideo v = video; return v == null ? videoDrops : v.dropped; }
    public boolean videoEnabled() { return videoEnabled; }

    public String transportSummary() {
        return !linked && !lastTransportFailure.isEmpty()
                ? "snapshotBeforeStop=true · " + lastTransportFailure
                : liveTransportSummary();
    }

    private String liveTransportSummary() {
        return (wire == null ? "window=none" : wire.summary(now()))
                + " · peer=" + (peerAck < 0 ? "none" : String.format(Locale.ROOT, "ack24=%04X end26=%04X", peerAck, peerEnd))
                + " · backgroundQueued=" + background.size()
                + " · criticalQueued=" + deferred.size()
                + " · stickDrops=" + sticksDroppedWindow
                + " · d7Acks=" + d7AcksSent
                + " · dedup5117=" + reconnect5117Deduped;
    }

    public boolean wlmIdentityKnown() { NeoWlm w = wlm; return w != null && w.identityKnown(); }
    public String wlmPeerTriplet() { NeoWlm w = wlm; return w == null ? "" : w.peerTriplet(); }

    public String rxSummary() {
        StringBuilder b = new StringBuilder("udp[");
        boolean anyUdp = false;
        synchronized (rxCensus) {
            for (int i = 0; i < udpTypeCounts.length; i++) if (udpTypeCounts[i] > 0) {
                if (anyUdp) b.append(',');
                b.append('t').append(i).append('=').append(udpTypeCounts[i]);
                anyUdp = true;
            }
            b.append("] duml[");
            boolean anyDuml = false;
            for (Map.Entry<Integer, Integer> e : rxCensus.entrySet()) {
                if (anyDuml) b.append(", ");
                int k = e.getKey();
                b.append(String.format(Locale.ROOT, "%02X/%02X(%02X->%02X)", k >>> 24, (k >>> 16) & 255, (k >>> 8) & 255, k & 255))
                        .append(':').append(e.getValue());
                anyDuml = true;
            }
            b.append(']');
        }
        return b.toString();
    }

    public String videoSummary() {
        VideoPump pipe = pump;
        return (video == null || hevc == null) ? "belum aktif"
                : (video.summary() + " · " + hevc.summary())
                + " preAck=" + preAckPackets + " videoAgeMs=" + videoAge()
                + " cachedCfg=" + (cachedVideoConfig != null) + " "
                + (pipe == null ? "idle" : pipe.summary())
                + " rxPeak=" + rxPeak + " rxOverflow=" + rxOverflow
                + " rxLagMaxMs=" + rxLagMax + " tickGapMaxMs=" + worstTick;
    }

    public static String flightReplyDiagnostic(Duml.Packet p, int expectedSequence) {
        if (p.set != 3 || p.id != 0x2a || (p.type & 0x80) == 0) return "";
        boolean endpoint = p.sender == 3 && p.receiver == 2;
        boolean matched = endpoint && p.payload.length > 0 && expectedSequence >= 0 && p.seq == (expectedSequence & 65535);
        String result = endpoint && p.payload.length > 0 ? String.format(Locale.ROOT, "0x%02X", Duml.u(p.payload[0])) : "tidak tersedia";
        String expected = expectedSequence < 0 ? "tidak ada" : String.format(Locale.ROOT, "0x%04X", expectedSequence & 65535);
        return String.format(Locale.ROOT,
                "03/2A response · sumber=0x%02X · tujuan=0x%02X · seq=0x%04X · expected=%s · flags=0x%02X · panjang=%d · hasil=%s · matched=%s",
                p.sender, p.receiver, p.seq & 65535, expected, p.type, p.payload.length, result, matched);
    }

    public void connect(SocketFactory factory, String host, int port) {
        worker.execute(() -> {
            closeInternal();
            long own = ++generation;
            lastTransportFailure = "";
            try {
                SecureRandom r = new SecureRandom();
                wire = new NeoWire(0x1000 + r.nextInt(0xeffe), (0x1000 + r.nextInt(0xd000)) & 0xfff8);
                wlm = new NeoWlm(identity, this::next);
                videoWindow = new ReceiveWindow(wire.base);
                dataWindow = new ReceiveWindow(wire.base);
                lastVideoAt = lastCameraInit = peerAckAt = lastTickAt = worstTick = rxOverflow = rxLagMax = lastGapWarning = 0;
                sticksDroppedWindow = d7AcksSent = reconnect5117Deduped = lastReconnectReplyAt = 0;
                peerAck = -1;
                rxPeak = preAckPackets = 0;
                earlyVideo.clear();
                startVideo();
                dumlSequence = r.nextInt(65536);
                counter = statusCounter = camKeepAliveStep = cameraStartAttempts = tx = rx = 0;
                telemetry = null;
                battery = null;
                negotiated = false;
                forceLandUntil = 0;
                takeoffAttemptsRemaining = 0;
                wlmDiagnostics.clear();
                cameraDiagnostics.clear();
                negotiationAt = 0;
                uplinkAcked = cameraStarted = firstVideoLogged = firstBatteryLogged = keyframeRequestLogged = reopenRequestedThisSession = false;
                wifiGdrTriggered = wifiGdrFailed = false;
                firstVideoAt = lastVideoAt = noKeyframeSince = 0;
                synchronized (rxCensus) { Arrays.fill(udpTypeCounts, 0); rxCensus.clear(); }
                videoPackets = videoBytes = videoDrops = 0;
                listener.videoReset();
                flightDiagnostics.clear();
                DatagramSocket s = factory.create();
                s.setReceiveBufferSize(8 * 1024 * 1024);
                s.connect(new InetSocketAddress(host, port));
                s.setSoTimeout(300);
                socket = s;
                openedAt = now();
                lastRx = 0;
                lastRetry = lastPing = lastStatus = lastStick = lastAck = lastRecovery = lastTakeoffAttemptAt = lastCamKeepAlive = lastMode = lastAuthority = landingStartedAt = landingModeUntil = confirmLandAt = 0;
                command = "";
                flightSequence = -1;
                state("Menunggu balasan Neo");
                send(wire.open());
                Thread receive = new Thread(() -> receive(s, own), "moontopia-rx");
                receive.setDaemon(true);
                receive.start();
                loop = worker.scheduleWithFixedDelay(() -> tick(own), 10, 10, TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                fail(e.getMessage());
            }
        });
    }

    public void disconnect() {
        actionEpoch.incrementAndGet();
        input.lock();
        forceLandUntil = 0;
        landingModeUntil = 0;
        confirmLandAt = 0;
        takeoffAttemptsRemaining = 0;
        worker.execute(() -> { neutral(); closeInternal(); state("Terputus"); });
    }

    public void stop() {
        actionEpoch.incrementAndGet();
        input.lock();
        forceLandUntil = 0;
        landingModeUntil = 0;
        confirmLandAt = 0;
        takeoffAttemptsRemaining = 0;
        worker.execute(() -> { neutral(); closeInternal(); worker.shutdown(); });
    }

    public void release() {
        actionEpoch.incrementAndGet();
        input.lock();
        forceLandUntil = 0;
        landingModeUntil = 0;
        confirmLandAt = 0;
        takeoffAttemptsRemaining = 0;
        worker.execute(this::neutral);
    }

    public void cancelForceLand() {
        actionEpoch.incrementAndGet();
        forceLandUntil = 0;
        landingModeUntil = 0;
        confirmLandAt = 0;
        takeoffAttemptsRemaining = 0;
    }

    public void videoEnabled(boolean enabled) {
        worker.execute(() -> {
            if (videoEnabled == enabled) return;
            videoEnabled = enabled;
            closeVideo();
            listener.videoReset();
            firstVideoAt = lastVideoAt = 0;
            wifiGdrTriggered = wifiGdrFailed = false;
            if (enabled && linked) {
                startVideo();
                recover(true);
            }
        });
    }

    private boolean safeForGroundVideoReopen() {
        NeoTelemetry tel = telemetry;
        return !input.enabled() && (tel == null || (!tel.motors && !tel.inAir));
    }

    /** Soft video recovery: always re-sends 0x00-accepted Neo camera commands (02/B5 + 09/FD + 02/EB); escalates to ground UDP reopen if still 0 IDRs. */
    public void recoverVideo() {
        worker.execute(() -> {
            if (!linked || !videoEnabled) return;
            long t = now();
            boolean silent = lastVideoAt == 0 || t - lastVideoAt > 2000;
            boolean noKeyYet = hevc == null || !hevc.hasReceivedKeyframe();
            // Manual tap on "Pulihkan video" while safely on ground after soft retries already failed:
            // immediately trigger fast UDP session reopen on existing Wi-Fi (<1 s) to force a brand-new IDR!
            if (noKeyYet && cameraStartAttempts >= 2 && safeForGroundVideoReopen() && !reopenRequestedThisSession && t - lastCameraInit >= 2500) {
                reopenRequestedThisSession = true;
                emit("video", "Belum ada IDR · membuka ulang sesi UDP pada Wi-Fi aktif untuk memicu keyframe baru");
                listener.renegotiateVideoSession();
                return;
            }
            boolean restart = (silent || noKeyYet) && t - lastCameraInit >= (silent ? 2500 : CAMERA_RESTART_MIN_MS);
            if (restart || t - lastRecovery >= KEYFRAME_MIN_INTERVAL_MS || (!negotiated && !openLoop)) {
                recover(restart || noKeyYet);
            }
        });
    }

    public void requestVideoKeyframe() {
        worker.execute(() -> {
            if (now() - lastRecovery >= KEYFRAME_MIN_INTERVAL_MS) recover(false);
        });
    }

    public void forceLand() {
        long epoch = actionEpoch.get(), requestedAt = now();
        worker.execute(() -> {
            if (epoch != actionEpoch.get() || now() - requestedAt > FlightInput.INPUT_TTL_MS) return;
            if (!linked) { emit("command", "UDP Neo belum tersambung"); return; }
            if (!negotiated && !openLoop) { emit("command", "Aktifkan Mode Open-Loop atau tunggu WLM untuk Force Land"); return; }
            if (!input.enabled() || !controlReady()) { emit("command", "Kontrol harus aktif untuk penurunan throttle manual"); return; }
            takeoffAttemptsRemaining = 0;
            long t = now();
            landingStartedAt = t;
            landingModeUntil = t + LAND_MODE_PAUSE_MS;
            confirmLandAt = 0;
            if (wire.canSend() && deferred.isEmpty()) {
                try { sendFlightCommand(0x1e); } catch (Exception ignored) {}
            }
            startManualDescent(epoch);
            emit("command", "Force Land aktif (0x1E + throttle penuh turun) · tekan Netral/R untuk batal");
        });
    }

    private void refreshNeutralInput() {
        input.instantNeutral(now());
    }

    private void startManualDescent(long epoch) {
        refreshNeutralInput();
        forceLandEpoch = epoch;
        forceLandUntil = now() + FORCE_LAND_DURATION_MS;
    }

    public void flight(int action) {
        long epoch = actionEpoch.get(), requestedAt = now();
        worker.execute(() -> {
            if (epoch != actionEpoch.get() || now() - requestedAt > FlightInput.INPUT_TTL_MS) return;
            if (action != 1 && action != 2 && action != 0x1e) return;
            if (!linked) { emit("command", "UDP Neo belum tersambung"); return; }
            if (!negotiated && !openLoop) { emit("command", "Negosiasi sesi Neo belum selesai"); return; }
            NeoTelemetry t = telemetry;
            boolean freshTelemetry = t != null && t.freshForControl(now());
            if (action == 1 && (!input.enabled() || !controlReady())) {
                emit("command", openLoop ? "Aktifkan kontrol terlebih dahulu" : "Aktifkan kontrol setelah telemetri asli tersedia");
                return;
            }
            if (action == 1 && freshTelemetry && t.startReason != 0) {
                emit("command", "FC menolak start · alasan 0x" + String.format("%02X", t.startReason));
                input.lock();
                return;
            }
            if (action == 1 && freshTelemetry && t.motors) {
                emit("command", "Motor dilaporkan sudah aktif; takeoff tidak dikirim ulang");
                return;
            }
            if (action == 2 && openLoop && !negotiated) {
                if (!input.enabled() || !controlReady()) { emit("command", "Kontrol harus aktif untuk penurunan throttle manual"); return; }
                takeoffAttemptsRemaining = 0;
                long nowMs = now();
                landingStartedAt = nowMs;
                landingModeUntil = nowMs + LAND_MODE_PAUSE_MS;
                startManualDescent(epoch);
                emit("command", "Open-Loop Land: penurunan throttle penuh diminta · tekan Netral/R untuk batal");
                return;
            }
            if (!wire.canSend() || !deferred.isEmpty()) {
                try { flushDeferred(); } catch (Exception e) { fail(e.getMessage()); return; }
                if (!wire.canSend()) { emit("command", "Menunggu ACK sesi; perintah penerbangan belum dikirim"); return; }
            }
            forceLandUntil = 0;
            takeoffAttemptsRemaining = 0;
            refreshNeutralInput();
            try {
                long nowMs = now();
                if (action == 1) {
                    landingModeUntil = 0;
                    confirmLandAt = 0;
                    sendFlightCommand(1);
                    if (openLoop) {
                        takeoffAttemptsRemaining = TAKEOFF_MAX_ATTEMPTS - 1;
                        takeoffEpoch = epoch;
                        lastTakeoffAttemptAt = nowMs;
                        emit("command", "Takeoff Open-Loop dikirim (auto-retry aktif) · pantau gerak fisik Neo");
                    } else {
                        emit("command", command + " diminta; menunggu respons FC dan gerak fisik");
                    }
                } else {
                    // Hybrid DJI Neo 1 Landing (fixes FC 0x00 without landing):
                    // 1. Pause 03/F9 modeManual so Neo's AUTO_LANDING is NOT cancelled 250 ms later.
                    // 2. Send 03/2A=0x02 (AUTO_LANDING) now + schedule 03/2A=0x1E (ForceLanding confirm) at +600 ms.
                    // 3. When control is active, also pull throttle full-down (-1.0 = ch 364) so Neo descends smoothly
                    //    and cuts motors automatically upon touchdown (pilot can abort anytime with Neutral or R/throttle up!).
                    boolean secondTap = landingModeUntil > nowMs;
                    int wireAction = (action == 0x1e || secondTap) ? 0x1e : 2;
                    landingStartedAt = nowMs;
                    landingModeUntil = nowMs + LAND_MODE_PAUSE_MS;
                    confirmLandAt = (wireAction == 2) ? (nowMs + LAND_CONFIRM_DELAY_MS) : 0;
                    sendFlightCommand(wireAction);
                    if (input.enabled() && controlReady()) {
                        startManualDescent(epoch);
                        emit("command", wireAction == 0x1e
                                ? "Konfirmasi Land (0x1E + throttle penuh turun) · tekan Netral/R untuk batal"
                                : "Mendarat (0x02 + 0x1E + throttle turun) · tekan Netral/R untuk batal");
                    } else {
                        emit("command", wireAction == 0x1e
                                ? "Konfirmasi Land (0x1E) dikirim · jeda mode manual aktif"
                                : "Land (0x02) dikirim · jeda mode manual aktif (konfirmasi 0x1E menyusul)");
                    }
                }
            } catch (Exception e) {
                fail(e.getMessage());
            }
        });
    }

    private void sendFlightCommand(int action) throws Exception {
        flightSequence = next();
        command = action == 1 ? "Takeoff" : (action == 0x1e ? "Force Land" : "Land");
        commandAt = now();
        byte[] inner = NeoWire.flight(action, flightSequence);
        send(wire.frame(wlm.tunnel(inner), now(), true, false));
    }

    private int next() { return dumlSequence = (dumlSequence + 1) & 65535; }

    private void receive(DatagramSocket s, long own) {
        byte[] buffer = new byte[65535];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        while (!s.isClosed() && generation == own) {
            try {
                packet.setLength(buffer.length);
                s.receive(packet);
                int depth = queued.incrementAndGet();
                rxPeak = Math.max(rxPeak, depth);
                if (depth > 1024) { rxOverflow++; queued.decrementAndGet(); continue; }
                long received = now();
                byte[] bytes = Arrays.copyOf(buffer, packet.getLength());
                if (worker.isShutdown()) return;
                try {
                    worker.execute(() -> {
                        queued.decrementAndGet();
                        if (generation == own) {
                            rxLagMax = Math.max(rxLagMax, now() - received);
                            process(bytes, received);
                        }
                    });
                } catch (java.util.concurrent.RejectedExecutionException ignored) {
                    queued.decrementAndGet();
                    return;
                }
            } catch (SocketTimeoutException ignored) {
            } catch (Exception e) {
                if (!s.isClosed() && !worker.isShutdown()) {
                    try { worker.execute(() -> { if (generation == own) fail(e.getMessage()); }); }
                    catch (java.util.concurrent.RejectedExecutionException ignored) {}
                }
                return;
            }
        }
    }

    private void process(byte[] b, long received) {
        if (!NeoWire.validDatagram(b, wire.session)) return;
        lastRx = received;
        rx++;
        try {
            int type = Duml.u(b[6]);
            synchronized (rxCensus) { if (type < udpTypeCounts.length) udpTypeCounts[type]++; }
            if (!linked && NeoWire.sessionAcknowledgement(b, wire.session)) {
                if (b.length == 15) emit("transport", "Respons sesi Neo 15 byte dikenali");
                linked = true;
                negotiationAt = now();
                while (!earlyVideo.isEmpty()) {
                    EarlyVideo v = earlyVideo.removeFirst();
                    if (received - v.at <= 400) { preAckPackets++; acceptVideo(v.data, v.at); }
                }
                state(openLoop ? "UDP diakui · Open-Loop eksperimental" : "UDP diakui · negosiasi sesi Neo");
                // Queue initial setup frames through deferred and flush in gentle 4-packet paced batches
                // so we never burst 13 packets simultaneously over Neo 1's startup IDR keyframe.
                enqueueDeferred(NeoWire.registration(identity, next()));
                for (int target : new int[]{0x0e, 0x1f, 0xa2, 0x01}) {
                    enqueueDeferred(new Duml.Packet(2, target, next(), 0x40, 0, 1, new byte[0]).encode());
                }
                for (byte[] init : NeoWire.initFrames(this::next)) enqueueDeferred(init);
                enqueueDeferred(wlm.nodeRegistration());
                enqueueDeferred(wlm.status(++statusCounter, 0));
                enqueueDeferred(wlm.linkRequest());
                flushDeferred();
                lastPing = lastStatus = now();
                return;
            }
            if (!linked) {
                if (type == 2 && videoEnabled && b.length > 20 && b.length <= 2048) {
                    if (earlyVideo.size() >= 224) earlyVideo.removeFirst();
                    earlyVideo.addLast(new EarlyVideo(b, received));
                }
                return;
            }
            if (type == 1) {
                if (b.length >= 28) {
                    peerAck = Duml.le16(b, 24);
                    peerEnd = Duml.le16(b, 26);
                    if (wire.ack(peerAck)) { uplinkAcked = true; peerAckAt = lastRx; }
                    flushDeferred();
                }
                if (b.length >= 20) {
                    int t2Start = Duml.le16(b, 8), t2End = Duml.le16(b, 10);
                    if (t2Start != 0 || t2End != 0) videoWindow.syncCursor(t2End);
                    int t3Start = Duml.le16(b, 16), t3End = Duml.le16(b, 18);
                    if (t3Start != 0 || t3End != 0) dataWindow.syncCursor(t3End);
                }
            }
            if (type == 2 && b.length > 20) { acceptVideo(b, received); return; }
            if (type == 3 && b.length >= 20) dataWindow.accept(Duml.le16(b, 4), Duml.le16(b, 8));
            if (type == 1 || type == 3) {
                for (Duml.Packet frame : Duml.parse(Arrays.copyOfRange(b, 8, b.length))) {
                    handle(frame);
                    if (frame.set == 0x51 && frame.id == 1) {
                        for (Duml.Packet inner : Duml.parse(frame.payload)) handle(inner);
                    }
                }
            }
        } catch (Exception e) {
            fail(e.getMessage());
        }
    }

    private void recordCensus(Duml.Packet p) {
        int key = (p.set << 24) | (p.id << 16) | (p.sender << 8) | p.receiver;
        synchronized (rxCensus) {
            Integer prev = rxCensus.get(key);
            if (prev != null) rxCensus.put(key, prev + 1);
            else if (rxCensus.size() < RX_CENSUS_LIMIT) rxCensus.put(key, 1);
        }
    }

    private void logCameraReply(Duml.Packet p) {
        if ((p.type & 0x80) == 0) return;
        boolean interesting = (p.set == 0x02 && (p.id == 0xb5 || p.id == 0xeb))
                || (p.set == 0x09 && p.id == 0xfd)
                || (p.set == 0x18 && (p.id == 0x3c || p.id == 0x47))
                || (p.set == 0x01 && p.id == 0x01);
        if (!interesting) return;
        int sampleLen = Math.min(4, p.payload.length);
        String hex = sampleLen == 0 ? "kosong" : Duml.hex(Arrays.copyOf(p.payload, sampleLen));
        String tag = String.format(Locale.ROOT, "Balasan kamera %02X/%02X (%02X->%02X) len=%d head=%s",
                p.set, p.id, p.sender, p.receiver, p.payload.length, hex);
        if (cameraDiagnostics.size() < 12 && cameraDiagnostics.add(tag)) emit("VIDEO-CMD", tag);
    }

    private void handle(Duml.Packet p) throws Exception {
        recordCensus(p);
        logCameraReply(p);

        // Intentionally do NOT ACK drone 03/D7 flight-record download announcements/chunks:
        // ACKing 03/D7 triggers Neo 1 to stream hundreds of flight-log chunks over the live control channel.

        // Rate-limit repeated 51/17 reconnect requests once WLM is already negotiated so sticks aren't starved.
        boolean isRepeat5117 = negotiated && p.set == 0x51 && p.id == 0x17 && (p.type & 0x80) == 0;
        long nowMs = now();
        if (isRepeat5117 && nowMs - lastReconnectReplyAt < WLM_RECONNECT_REPLY_GAP_MS) {
            reconnect5117Deduped++;
        } else {
            for (byte[] response : wlm.receive(p)) {
                if (isRepeat5117) lastReconnectReplyAt = nowMs;
                framed(response, false);
            }
        }

        String diagnostic = wlm.diagnostic();
        if (!diagnostic.isEmpty() && wlmDiagnostics.size() < WLM_DIAGNOSTIC_LIMIT && wlmDiagnostics.add(diagnostic)) {
            emit("WLM", diagnostic);
        }
        if (!negotiated && wlm.ready()) {
            negotiated = true;
            state("WLM selesai · menunggu telemetri/kamera");
            refreshPhase();
            framedBestEffort(wlm.tunnel(NeoWire.registration(identity, next())));
            framedBestEffort(wlm.tunnel(wlm.nodeRegistration()));
            recover(true);
        } else if (!cameraStarted && videoEnabled && openLoop && wlm.identityKnown()) {
            cameraStarted = true;
            recover(true);
        }

        NeoTelemetry observed = NeoTelemetry.parse(p, now());
        NeoBattery energy = NeoBattery.parse(p, now());
        if (energy != null) {
            battery = energy;
            if (!firstBatteryLogged) {
                firstBatteryLogged = true;
                emit("telemetry", "Telemetri baterai asli diterima (" + energy.percent + "%)");
            }
        }
        if (observed != null) {
            boolean first = telemetry == null;
            telemetry = observed;
            if (first) {
                emit("telemetry", String.format(Locale.ROOT,
                        "Telemetri FC asli diterima · mode=0x%02X · startReason=0x%02X", observed.mode, observed.startReason));
                refreshPhase();
            }
            // Auto-complete landing the instant FC OSD confirms touchdown and motors stopped!
            if ((forceLandUntil > 0 || landingModeUntil > 0) && !observed.motors && !observed.inAir
                    && now() - landingStartedAt >= 800) {
                forceLandUntil = 0;
                landingModeUntil = 0;
                confirmLandAt = 0;
                emit("command", "Neo mendarat · motor berhenti");
            }
            // Only lock control for startReason!=0 while on the ground (motors off); NEVER revoke control mid-air!
            if (observed.startReason != 0 && !observed.motors && !observed.inAir && input.enabled()) {
                takeoffAttemptsRemaining = 0;
                input.lock();
                emit("command", "Kontrol dikunci di tanah · FC start reason 0x" + String.format("%02X", observed.startReason));
            }
        }
        String flightDiagnostic = flightReplyDiagnostic(p, flightSequence);
        if (!flightDiagnostic.isEmpty() && flightDiagnostics.size() < WLM_DIAGNOSTIC_LIMIT && flightDiagnostics.add(flightDiagnostic)) {
            emit("FC", flightDiagnostic);
        }
        if (p.set == 3 && p.id == 0x2a && p.sender == 3 && p.receiver == 2 && (p.type & 0x80) != 0 && p.seq == flightSequence && p.payload.length > 0) {
            int code = Duml.u(p.payload[0]);
            takeoffAttemptsRemaining = 0;
            emit("command", command + " · respons FC 0x" + String.format("%02X", code)
                    + (code == 0 ? " (diterima FC)" : " (ditolak)"));
            command = "";
            flightSequence = -1;
            if (code != 0 && (telemetry == null || !telemetry.motors)) input.lock();
        }
    }

    private void tick(long own) {
        if (generation != own || socket == null) return;
        long t = now();
        try {
            if (!linked) {
                if (t - openedAt > 8000) { fail("Neo tidak membalas. Periksa Wi-Fi dan pairing."); return; }
                if (t - lastRetry > 350) { send(wire.open()); lastRetry = t; }
                return;
            }
            if (lastTickAt > 0) {
                long gap = t - lastTickAt;
                worstTick = Math.max(worstTick, gap);
                if (gap >= 150 && t - lastGapWarning >= 2000) {
                    lastGapWarning = t;
                    emit("TIMING", "Jeda protokol " + gap + " ms · antrean " + queued.get());
                }
            }
            lastTickAt = t;
            if (t - lastRx > RX_TIMEOUT_MS) { fail("Balasan Neo terputus > 2,5 detik; input dikunci"); return; }
            if (!negotiated && !openLoop && t - negotiationAt >= WLM_TIMEOUT_MS) {
                fail("Negosiasi WLM melewati 15 detik · " + wlm.phase() + " · coba aktifkan Mode Open-Loop");
                return;
            }
            if (t - lastAck >= 30) { send(wire.ackFrame(videoWindow, dataWindow)); lastAck = t; }
            if (t - lastRetry >= RETRY_CHECK_INTERVAL_MS) {
                // Only neutralize genuinely stale sticks (>=180 ms), never clobbering fresh pilot sticks!
                wire.neutralizeStalePendingSticks(t);
                // When Neo's end26 > ack24, later packets already arrived; resend ONLY the 1 head-of-line gap slot.
                int retryBurst = (peerAck >= 0 && peerEnd != peerAck) ? 1 : NeoWire.MAX_RETRY_BURST;
                for (byte[] bytes : wire.retry(t, retryBurst)) send(bytes);
                lastRetry = t;
            }
            flushDeferred();
            if (!input.fresh(t) || takeoffEpoch != actionEpoch.get()) takeoffAttemptsRemaining = 0;
            if (!input.fresh(t) || !controlReady() || forceLandEpoch != actionEpoch.get()) forceLandUntil = 0;
            // Scheduled +600 ms 0x1E ForceLanding confirmation (clears DJI Neo 1 Landing Protection hover pause).
            if (confirmLandAt > 0 && t >= confirmLandAt && wire.canSend() && deferred.isEmpty()) {
                confirmLandAt = 0;
                NeoTelemetry tel = telemetry;
                if (landingModeUntil > t && (tel == null || tel.motors || tel.inAir)) {
                    sendFlightCommand(0x1e);
                }
            }
            if (openLoop && takeoffAttemptsRemaining > 0 && input.fresh(t) && controlReady()
                    && t - lastTakeoffAttemptAt >= TAKEOFF_RETRY_INTERVAL_MS && wire.canSend() && deferred.isEmpty()) {
                takeoffAttemptsRemaining--;
                lastTakeoffAttemptAt = t;
                sendFlightCommand(1);
            }
            if (t - lastStatus >= 200) { framedBestEffort(wlm.status(++statusCounter, t - openedAt)); lastStatus = t; }
            boolean engaged = negotiated || (openLoop && wlm.identityKnown());
            if (negotiated || openLoop) {
                if (!controlReady() && input.enabled()) {
                    takeoffAttemptsRemaining = 0;
                    input.lock();
                    emit("command", "Telemetri kedaluwarsa · input dikunci");
                }
                boolean descending = forceLandUntil > t && input.fresh(t) && controlReady() && forceLandEpoch == actionEpoch.get();
                if (descending) {
                    // Pilot override safety: pushing throttle UP (R even at 10% gain, or gamepad up) immediately aborts landing!
                    double[] pilotRaw = input.sample(t);
                    if (pilotRaw[2] > 0.08) {
                        forceLandUntil = 0;
                        landingModeUntil = 0;
                        confirmLandAt = 0;
                        descending = false;
                        emit("command", "Pendaratan dibatalkan pilot (throttle naik)");
                    }
                }
                if ((uplinkAcked || t - negotiationAt >= 250) && t - lastStick >= 50) {
                    boolean linkDegraded = (t - lastRx > LINK_DEGRADED_NEUTRAL_MS) || (wire.oldestMotionAge(t) > 600);
                    double[] axes;
                    boolean activeControl = descending || (input.enabled() && controlReady());
                    if (linkDegraded) {
                        axes = new double[4];
                    } else if (descending) {
                        // Full throttle down (-1.0 -> channel 364): smooth FC-limited descent + auto motor cutoff on touchdown!
                        axes = new double[]{0, 0, -1.0, 0};
                    } else {
                        axes = activeControl ? input.flightSample(t) : new double[4];
                    }
                    boolean hasMotion = activeControl && !linkDegraded && (Math.abs(axes[0]) > 1e-4 || Math.abs(axes[1]) > 1e-4 || Math.abs(axes[2]) > 1e-4 || Math.abs(axes[3]) > 1e-4);
                    framedStick(NeoWire.stick(axes, next(), ++counter), activeControl, hasMotion || descending, t);
                    lastStick = t;
                }
                if (engaged && t - lastAuthority >= 1000) {
                    framedBestEffort(NeoWire.flycAuthority(next(), System.currentTimeMillis() / 1000L));
                    lastAuthority = t;
                }
                // Suppress 03/F9 modeManual while landing is active so it NEVER cancels DJI Neo 1's AUTO_LANDING!
                boolean suppressManualMode = descending || (landingModeUntil > t);
                if (engaged && !suppressManualMode && (input.enabled() || negotiated) && t - lastMode >= 500) {
                    framedBestEffort(wlm.tunnel(NeoWire.modeManual(next())));
                    lastMode = t;
                }
                if (engaged && videoEnabled) {
                    if (pump == null && video != null) video.expire(t);
                    if (video != null) videoDrops = video.dropped;
                    if (t - lastCamKeepAlive >= 333) {
                        int step = camKeepAliveStep++ % 3;
                        byte[] camCmd = step == 0 ? NeoWire.cameraPollD8(next()) : step == 1 ? NeoWire.cameraPollE8(next()) : NeoWire.cameraFeedEb(next());
                        framedBestEffort(wlm.tunnel(camCmd));
                        lastCamKeepAlive = t;
                    }
                    // Stage 0 — Wi-Fi Auto-GDR (ZERO disconnect): bila P-frame aktif mengalir >1,5 dtk tanpa IDR
                    // dan VPS/SPS/PPS sudah tersedia (live atau cache/lintas O4), langsung nyalakan GDR software;
                    // HevcDecoder otomatis upgrade ke hardware c2.mtk begitu IDR asli tiba!
                    if (hevc != null && !hevc.hasReceivedKeyframe() && !wifiGdrFailed && !wifiGdrTriggered
                            && hevc.configured() && firstVideoAt > 0 && lastVideoAt > 0
                            && (t - firstVideoAt >= WIFI_AUTO_GDR_DELAY_MS)
                            && (t - lastVideoAt <= WIFI_AUTO_GDR_STALE_MS)) {
                        wifiGdrTriggered = true;
                        hevc.setBootstrapEnabled(true);
                        emit("video", "Auto-GDR Wi-Fi aktif (decoder software) · otomatis naik ke hardware saat IDR tiba");
                    }
                    // Stage 1: Re-send Neo camera & AirLink IDR commands (02/B5 + 09/FD + 02/EB + 08/72).
                    // Stage 2 (GROUND ONLY, motors OFF, controls LOCKED, & bukan sedang Auto-GDR aktif):
                    // bila masih 0 IDR setelah 5 dtk tanpa gambar tampil, buka ulang UDP di Wi-Fi aktif.
                    if (hevc != null && hevc.needsKeyframeRefresh()) {
                        if (!hevc.hasReceivedKeyframe()) {
                            if (noKeyframeSince == 0) noKeyframeSince = t;
                            if (!hevc.bootstrapActive() && !reopenRequestedThisSession && autoVideoReopens < MAX_AUTO_VIDEO_REOPENS
                                    && safeForGroundVideoReopen() && videoPackets > 0
                                    && t - noKeyframeSince >= GROUND_VIDEO_REOPEN_WAIT_MS) {
                                reopenRequestedThisSession = true;
                                autoVideoReopens++;
                                emit("video", "IDR awal tertinggal (drops=" + videoDrops() + ") · auto-buka ulang sesi UDP #"
                                        + autoVideoReopens + "/" + MAX_AUTO_VIDEO_REOPENS + " di Wi-Fi aktif");
                                listener.renegotiateVideoSession();
                            } else if (t - lastRecovery >= KEYFRAME_MIN_INTERVAL_MS) {
                                recover(!hevc.bootstrapActive());
                            }
                        } else {
                            noKeyframeSince = 0;
                            int streak = hevc.consecutiveDiscontinuities();
                            long interval = streak >= 3 ? KEYFRAME_MIN_INTERVAL_MS : 5000;
                            if (t - lastRecovery >= interval) {
                                boolean escalate = streak >= 5 && hevc.lastKeyAgeMs(t) >= 8000 && t - lastCameraInit >= 8000;
                                recover(escalate);
                            }
                        }
                    } else {
                        noKeyframeSince = 0;
                    }
                }
            }
            if (t - lastPing >= 1000) {
                if (!negotiated) {
                    framedBestEffort(wlm.linkRequest());
                    String progress = openLoop ? "Open-Loop eksperimental · " + wlm.phase() : wlm.phase();
                    if (!progress.equals(phase)) state(progress);
                } else {
                    framedBestEffort(new Duml.Packet(2, 7, next(), 0x40, 0, 1, new byte[0]).encode());
                }
                lastPing = t;
            }
            flushBackground();
            if (!command.isEmpty() && t - commandAt > 2500) {
                emit("command", command + " tanpa respons FC yang cocok; status tidak diketahui");
                command = "";
                flightSequence = -1;
            }
        } catch (Exception e) {
            fail(e.getMessage());
        }
    }

    private void recover(boolean startCamera) {
        if (!linked || !videoEnabled) return;
        if (!negotiated && (!openLoop || !wlm.identityKnown())) {
            emit("video", "Video menunggu negosiasi WLM; permintaan stream belum dikirim");
            return;
        }
        try {
            // Send ONLY DJI Neo 1 commands verified to return 0x00:
            // never 0xE0-rejected 18/47, 01/01, 09/A8 and never 0xD6-rejected 13-byte 02/EB!
            long t = now();
            boolean streamSilent = lastVideoAt == 0 || t - lastVideoAt > 2000;
            framedBestEffort(wlm.tunnel(NeoWire.cameraStart(next())));
            framedBestEffort(wlm.tunnel(NeoWire.cameraFeedEb(next())));
            // Kirim juga permintaan IDR AirLink 08/72 bila konfigurasi HEVC atau keyframe awal belum diterima.
            if (!hasVideoConfig() || !hasReceivedKeyframe()) {
                framedBestEffort(wlm.tunnel(NeoWire.requestLinkKeyframe(0x0e, next())));
                framedBestEffort(wlm.tunnel(NeoWire.requestLinkKeyframe(0x09, next())));
            }
            if (startCamera) {
                boolean needSdr = !cameraStarted || streamSilent;
                cameraStarted = true;
                cameraStartAttempts++;
                lastCameraInit = t;
                if (needSdr) {
                    for (byte[] sdr : NeoWire.sdrVideoInit()) {
                        framedBestEffort(sdr);
                    }
                }
                for (byte[] param : NeoWire.liveViewParams(this::next)) {
                    framedBestEffort(wlm.tunnel(param));
                }
                emit("video", negotiated
                        ? "Permintaan stream & IDR kamera dikirim (02/B5 + 09/FD + 02/EB + 08/72)"
                        : "Permintaan stream kamera Open-Loop dikirim (02/B5 + 09/FD + 08/72)");
            } else if (!keyframeRequestLogged) {
                keyframeRequestLogged = true;
                emit("video", "Meminta penyegaran IDR HEVC (02/B5 + 02/EB + 08/72)");
            }
            lastRecovery = t;
        } catch (Exception e) {
            fail(e.getMessage());
        }
    }

    private void framedBestEffort(byte[] duml) throws Exception {
        background.offer(duml);
        flushBackground();
    }

    private void enqueueDeferred(byte[] duml) {
        if (deferred.size() >= 64) throw new IllegalStateException("Antrean sesi penuh; periksa ACK Neo");
        deferred.add(duml);
    }

    /** Real-time 20 Hz stick samples NEVER enter the mandatory deferred WLM queue. */
    private void framedStick(byte[] duml, boolean activeControl, boolean motion, long now) throws Exception {
        if (activeControl) {
            if (wire.canSend()) send(wire.frame(duml, now, motion));
            else sticksDroppedWindow++;
        } else if (deferred.isEmpty() && wire.pendingCount() < IDLE_STICK_WINDOW_CAP && wire.canSend()) {
            send(wire.frame(duml, now, false));
        }
    }

    private void framed(byte[] duml, boolean motion) throws Exception {
        if (motion) {
            if (wire.canSend()) send(wire.frame(duml, now(), true));
            else sticksDroppedWindow++;
            return;
        }
        if (wire.canSend() && deferred.isEmpty()) send(wire.frame(duml, now(), false));
        else enqueueDeferred(duml);
    }

    private void flushDeferred() throws Exception {
        int sent = 0;
        while (wire.canSend() && !deferred.isEmpty() && sent < DEFERRED_FLUSH_BURST) {
            send(wire.frame(deferred.remove(), now(), false));
            sent++;
        }
        flushBackground();
    }

    private void flushBackground() throws Exception {
        // Cap background traffic at 2 slots so 6 slots are ALWAYS free for active pilot sticks & WLM handshakes.
        while (deferred.isEmpty() && wire.pendingCount() < BACKGROUND_WINDOW_CAP && background.size() > 0) {
            send(wire.frame(background.poll(), now(), false));
        }
    }

    private void send(byte[] b) throws Exception {
        DatagramSocket s = socket;
        if (s != null && !s.isClosed()) {
            s.send(new DatagramPacket(b, b.length));
            tx++;
        }
    }

    private void neutral() {
        if (linked && (negotiated || openLoop)) {
            try {
                wire.neutralizePendingSticks();
                framedStick(NeoWire.stick(new double[4], next(), ++counter), true, false, now());
            } catch (Exception ignored) {}
        }
    }

    private void emit(String kind, String message) {
        listener.event(kind, message == null ? "Kesalahan koneksi" : message);
    }

    private void state(String message) {
        phase = message;
        emit("state", message);
    }

    private void fail(String message) {
        lastTransportFailure = liveTransportSummary();
        emit("TRANSPORT", "Sebelum sesi dihentikan · " + lastTransportFailure);
        takeoffAttemptsRemaining = 0;
        forceLandUntil = 0;
        landingModeUntil = 0;
        confirmLandAt = 0;
        input.lock();
        neutral();
        closeInternal();
        state("Sesi terhenti");
        emit("error", message);
    }

    private void closeInternal() {
        actionEpoch.incrementAndGet();
        generation++;
        linked = negotiated = false;
        takeoffAttemptsRemaining = 0;
        forceLandUntil = 0;
        landingModeUntil = 0;
        confirmLandAt = 0;
        input.lock();
        earlyVideo.clear();
        closeVideo();
        telemetry = null;
        battery = null;
        deferred.clear();
        background.clear();
        if (loop != null) loop.cancel(false);
        loop = null;
        DatagramSocket s = socket;
        socket = null;
        if (s != null) s.close();
        listener.videoReset();
    }
}
