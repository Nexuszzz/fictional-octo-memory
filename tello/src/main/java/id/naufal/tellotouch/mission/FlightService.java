package id.naufal.tellotouch.mission;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.net.*;
import android.os.*;
import android.view.Surface;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** Flight/mode state survives UI rebinding. Real control is explicit; default
 * simulation never creates network sockets or fabricates captured drone data. */
public final class FlightService extends Service {
    public static final String CONNECT = "id.skom.tello.CONNECT", LAND = "id.skom.tello.LAND", DISCONNECT = "id.skom.tello.DISCONNECT";
    public interface Listener { void changed(); }
    public interface PhotoSource { void capture(PhotoResult result); }
    public interface PhotoResult { void photo(Bitmap bitmap, long monotonicMs); }
    public final class LocalBinder extends Binder { public FlightService service() { return FlightService.this; } }
    private final LocalBinder localBinder = new LocalBinder();
    private final Handler main = new Handler(Looper.getMainLooper());
    public final ExecutorService files = Executors.newSingleThreadExecutor();
    public Listener listener;
    public PhotoSource photoSource;
    public boolean simulation = true, connected, connecting, running, paused, airborne, busy, acquiring;
    public String status = "Simulasi · belum ada koneksi drone", videoStatus = "Hubungkan Tello untuk video langsung";
    public String missionStatus = "Rancang rute, lalu coba Simulasi";
    public Telemetry telemetry;
    public Mission plan = Mission.grid(4, 4, 1, 120, 30);
    public int stepIndex;
    public double x, y, heading;
    public int currentHeight;
    public SessionStore session;
    public MissionVideo video;
    public final ArrayList<String> log = new ArrayList<>();
    /** Live 3D scan link to the laptop; independent of flight control. */
    public final ScanLink scan = new ScanLink();
    /** Flights asked for by phone call. Its own rules (PhoneGuard) decide before anything reaches the Tello. */
    public final PhoneLink phone = new PhoneLink(new PhoneFlight(), command -> main.post(command), TelloClient::now);
    private PhoneLink.Result phoneResult;
    private ConnectivityManager.NetworkCallback mobileData;
    private TelloClient client;
    private Network network;
    private int missionToken;
    private boolean foreground, noticeFlight, takingPhoto, settling, manualPoseUnknown;
    private int photoSchedule;
    private long landingAt;
    private long groundedSince = -1;
    private boolean completedRoute;
    private PowerManager.WakeLock wake;
    private long lastUi;
    /** Main-thread telemetry history, used to judge a motion whose reply was lost or refused. */
    private final ArrayDeque<Telemetry> history = new ArrayDeque<>();
    /** What "Lanjut" does after an automatic pause; null = continue the route. */
    private Runnable resumeAction;
    /** A motion's outcome could not be established: the route must not continue from a guessed pose. */
    public boolean poseUncertain;
    private Surface videoSurface;
    @Override public void onCreate() {
        super.onCreate();
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(new NotificationChannel("tello_flight", "Koneksi Tello", NotificationManager.IMPORTANCE_LOW));
        wake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SKOM:TelloFlight");
        main.post(tick);
    }
    @Override public IBinder onBind(Intent intent) { return localBinder; }
    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && CONNECT.equals(intent.getAction())) { showForeground(); connect(); }
        else if (intent != null && LAND.equals(intent.getAction())) landNow("Mendarat diminta pengguna");
        else if (intent != null && DISCONNECT.equals(intent.getAction())) disconnect();
        return START_NOT_STICKY;
    }
    public void changed() {
        if (foreground && noticeFlight != airborne) { noticeFlight = airborne; showForeground(); }
        if (listener != null) listener.changed();
    }
    private void event(String message) {
        log.add(new java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date()) + "  " + message);
        if (log.size() > 80) log.remove(0);
        if (session != null) session.event("APP", message); changed();
    }
    private void showForeground() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MissionActivity.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent land = PendingIntent.getService(this, 1, new Intent(this, FlightService.class).setAction(LAND), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "tello_flight").setSmallIcon(id.naufal.tellotouch.R.drawable.ic_mission_drone).setContentTitle("SKOM Tello · " + (airborne ? "kendali penerbangan" : "koneksi Wi-Fi"))
            .setContentText("Buka aplikasi untuk memantau · " + status).setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "Mendarat", land).build()).build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(21, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE); else startForeground(21, n);
        foreground = true;
    }
    public void mode(boolean useSimulation) {
        if (running || airborne || busy) { event("Mendarat/selesaikan aksi sebelum mengganti mode."); return; }
        disconnect(); simulation = useSimulation;
        status = simulation ? "Simulasi · tanpa koneksi drone" : "Langsung · sambungkan Wi-Fi TELLO-xxxx dahulu"; changed();
    }
    private void connect() {
        if (simulation) { status = "Pilih mode Langsung sebelum menyambungkan drone"; stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; changed(); return; }
        if (connected || connecting || airborne) return;
        cleanupClient(); telemetry = null; connecting = true; status = "Mencari jaringan Wi-Fi Tello…"; changed();
        ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        network = null;
        for (Network candidate : manager.getAllNetworks()) {
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(candidate);
            LinkProperties properties = manager.getLinkProperties(candidate);
            if (capabilities == null || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || properties == null) continue;
            boolean telloSubnet = false;
            for (LinkAddress address : properties.getLinkAddresses()) if (address.getAddress().getHostAddress().startsWith("192.168.10.")) telloSubnet = true;
            if (telloSubnet) { network = candidate; break; }
        }
        if (network == null) { connecting = false; status = "Wi-Fi Tello belum ditemukan. Pilih TELLO-xxxx dan tetap terhubung meski tanpa internet."; changed(); stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; stopSelf(); return; }
        final Network selected = network;
        try {
            TelloClient created = new TelloClient("192.168.10.1", 8889, 8889, 8890, selected::bindSocket, new TelloClient.Listener() {
                @Override public void state(Telemetry state) { main.post(() -> {
                    if (network != selected) return; telemetry = state;
                    history.addLast(state); while (history.size() > 400 || state.receivedAt - history.peekFirst().receivedAt > 60000) history.removeFirst();
                    driftGuard(state.receivedAt);
                    if (session != null && acquiring) session.telemetry(state); changed(); }); }
                @Override public void event(String text) { main.post(() -> FlightService.this.event(text)); }
            });
            client = created;
            created.connect((ok, text) -> main.post(() -> {
                if (client != created) return;
                connecting = false; connected = ok;
                status = ok ? "SDK siap · telemetri dan video Wi-Fi" : "Koneksi gagal: " + text;
                event(status);
                if (!ok) { cleanupClient(); stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; stopSelf(); return; }
                try {
                    video = new MissionVideo(selected, new MissionVideo.Listener() {
                        @Override public void event(String message) { main.post(() -> { videoStatus = message; changed(); }); }
                        @Override public void frame() { /* UI polls at2 Hz; no render on every frame. */ }
                    });
                    video.surface(videoSurface); video.start();
                    created.send("streamon", 6000, (stream, response) -> main.post(() -> { if (client == created) { videoStatus = stream ? "Menunggu keyframe kamera…" : "streamon gagal: " + response; changed(); } }));
                } catch (IOException error) { videoStatus = "Video gagal: " + error.getMessage(); changed(); }
            }));
        } catch (IOException error) { connecting = false; status = "Koneksi tidak dapat dimulai: " + error.getMessage(); changed(); }
    }
    public void surface(Surface surface) { videoSurface = surface; if (video != null) video.surface(surface); }
    public void setPlan(Mission value) { if (!running && !airborne) { plan = value; VgpsRoute.latest = value; x = y = heading = 0; stepIndex = 0; missionStatus = "Rute siap · " + value.photos + " foto direncanakan"; changed(); } }
    public String preflight() {
        if (running || airborne || busy) return "Selesaikan aksi atau mendarat terlebih dahulu.";
        if (simulation) return null;
        if (!connected || client == null || !client.ready()) return "Sambungkan SDK Tello terlebih dahulu.";
        if (telemetry == null || !telemetry.fresh(TelloClient.now())) return "Telemetri belum tersedia atau sudah basi.";
        if (telemetry.battery < 30) return "Baterai minimal30% untuk memulai misi.";
        if (telemetry.heightCm > 30) return "Drone tampak belum berada di darat. Mendarat dahulu.";
        if (video == null || TelloClient.now() - video.lastFrameAt() > 2000 || photoSource == null) return "Tunggu video langsung aktif pada tab Terbang sebelum memulai.";
        return null;
    }
    public void startMission() {
        String problem = preflight(); if (problem != null) { event(problem); return; }
        try { session = new SessionStore(this, plan, simulation); }
        catch (IOException error) { event("Sesi tidak dapat dibuat: " + error.getMessage()); return; }
        missionToken++; final int token = missionToken;
        running = true; paused = false; settling = false; manualPoseUnknown = false; poseUncertain = false; resumeAction = null; stepIndex = 0; x = y = heading = 0; missionStatus = "Persiapan lepas landas";
        completedRoute = false; groundedSince = -1;
        if (!simulation) { wake.acquire(10 * 60 * 1000L); acquiring = true; video.record(new File(session.directory, "video.mp4")); }
        if (!simulation && plan.scanMode != null)
            event(scan.connected() ? "Scan 3D: frame dikirim ke laptop setelah drone mencapai ketinggian scan" : "Scan 3D tanpa laptop: hanya foto dan MP4 disimpan; ekspor dataset ZIP untuk diproses nanti");
        if (!simulation && telemetry != null && telemetry.tempHigh >= 90) event("Peringatan: Tello panas (" + telemetry.tempHigh + " °C). Bisa menolak take off atau gerakan.");
        event(simulation ? "SIMULASI dimulai; tidak mengirim perintah atau membuat citra drone" : "Misi langsung dimulai atas perintah pengguna");
        action("speed " + plan.speed, 6000, token, () -> action("takeoff", 8000, token, () -> afterTakeoff(token, TelloClient.now(), () -> {
            airborne = true; currentHeight = 100; changed();
            int delta = plan.altitudeCm - (simulation || telemetry == null ? 100 : telemetry.heightCm);
            Runnable begin = () -> { beginScanStream(); advance(); };
            if (Math.abs(delta) >= 20) changeHeight(delta, token, begin); else begin.run();
        })));
    }
    /**
     * 1.12.1: hover until telemetry shows a steady hover (1.5-4 s) before the first move.
     * On 2 Dec the first "up 40" was sent 0.3 s after takeoff and Tello answered "error No valid imu".
     */
    private void afterTakeoff(int token, long since, Runnable next) {
        if (token != missionToken) return;
        airborne = true;
        if (simulation) { next.run(); return; }
        long now = TelloClient.now(), waited = now - since; List<Telemetry> after = new ArrayList<>();
        for (Telemetry t : history) if (t.receivedAt > since) after.add(t);
        if (waited < MotionCheck.AFTER_TAKEOFF_MIN_MS || (!MotionCheck.settled(after, now) && waited < MotionCheck.AFTER_TAKEOFF_MAX_MS)) {
            missionStatus = "Take off selesai · menunggu drone stabil…"; changed();
            main.postDelayed(() -> afterTakeoff(token, since, next), 250); return;
        }
        next.run();
    }
    /** Takeoff reply lost: decide from telemetry whether the drone is in the air (then continue) or not. */
    private void judgeTakeoff(int token, Runnable done, long sentAt, int polls) {
        if (token != missionToken) return;
        long now = TelloClient.now(); List<Telemetry> after = new ArrayList<>();
        for (Telemetry t : history) if (t.receivedAt > sentAt) after.add(t);
        MotionCheck.Takeoff verdict = MotionCheck.takeoff(after, now);
        if (verdict == MotionCheck.Takeoff.UNCLEAR && polls < 16) { main.postDelayed(() -> judgeTakeoff(token, done, sentAt, polls + 1), 250); return; }
        if (session != null) session.event("MOTION_CHECK", "takeoff -> " + verdict);
        if (verdict == MotionCheck.Takeoff.AIRBORNE) {
            busy = false; airborne = true;
            event("Balasan takeoff hilang, tetapi telemetri: drone sudah melayang stabil. Misi dilanjutkan.");
            done.run(); return;
        }
        busy = false;
        landNow(verdict == MotionCheck.Takeoff.GROUNDED ? "Drone tidak lepas landas (telemetri: masih di darat); misi dihentikan" + heat()
                : "Take off tidak pasti; misi dihentikan" + heat());
    }
    /** Advice when Tello is hot: it refuses takeoff/moves and may switch itself off. */
    private String heat() {
        int temp = telemetry == null ? -1 : telemetry.tempHigh;
        return temp >= 90 ? ". Tello panas (" + temp + " °C): matikan, dinginkan 10-15 menit di depan kipas, lalu coba lagi." : "";
    }
    private int refusedRetries;
    /** When no command has been in flight since; -1 while a command runs. */
    private long idleSince = -1;
    /**
     * 1.14.0: if the drone slides away while it should hover (no command for > 1.2 s, mission running or paused),
     * the ground is not readable for its vision positioning or the wind is too strong. Land at once instead of
     * continuing a route whose positions are no longer true.
     */
    private void driftGuard(long now) {
        if (simulation || !(running || phone.flying()) || !airborne || busy) { idleSince = -1; return; }
        if (idleSince < 0) { idleSince = now; return; }
        if (now - idleSince < MotionCheck.DRIFT_IDLE_MS) return;
        List<Telemetry> recent = new ArrayList<>(); for (Telemetry t : history) if (t.receivedAt > idleSince) recent.add(t);
        if (!MotionCheck.drifting(recent, now)) return;
        if (session != null) session.event("DRIFT", "hover tidak stabil, kecepatan >= " + (int) MotionCheck.DRIFT_CM_S + " cm/dtk");
        idleSince = -1;
        landNow("Drone hanyut saat seharusnya diam. Sensor bawah tidak bisa membaca permukaan (air, lantai polos/mengkilap, ubin berulang, daun pohon, gelap) atau angin terlalu kencang. Misi dihentikan, drone mendarat di tempat.");
    }
    /**
     * Start the live map only once the drone hovers at scan height facing the object. Frames from the ground
     * and the climb would become keyframe 0 of the map and make tracking fail when the view changes.
     */
    private void beginScanStream() {
        if (simulation || plan.scanMode == null || !scan.connected()) return;
        scan.restartSession(); scan.sending(true); scanGaveUp = false; scanWaitSince = -1;
        event("Scan 3D dimulai: peta laptop baru, mode " + scan.mode().label);
    }
    private void changeHeight(int delta, int token, Runnable done) {
        int amount = Math.min(100, Math.abs(delta));
        if (amount < 20) { currentHeight = plan.altitudeCm; done.run(); return; }
        action((delta > 0 ? "up " : "down ") + amount, 15000, token, () -> changeHeight(delta > 0 ? delta - amount : delta + amount, token, done));
    }
    private void action(String command, int timeout, int token, Runnable done) {
        if (token != missionToken) return;
        final boolean motion = MotionCheck.isMotion(command);
        // The reply of a 1 m move normally arrives after ~4 s; waiting 20 s left the drone hovering blind.
        final int wait = motion ? MotionCheck.timeoutMs(command, plan.speed) : timeout;
        busy = true; if (command.equals("takeoff")) airborne = true; changed();
        if (simulation) main.postDelayed(() -> { if (token == missionToken) { busy = false; event("SIM · " + command); done.run(); } }, 250);
        else if (client != null && client.ready()) {
            final Telemetry before = telemetry; final long sentAt = TelloClient.now();
            client.send(command, wait, (ok, response) -> main.post(() -> {
                if (token != missionToken) return;
                if (ok) { busy = false; refusedRetries = 0; if (session != null) session.event("COMMAND_OK", command); done.run(); return; }
                event(command + " gagal: " + response);
                if (motion && airborne && MotionCheck.refusedNotStarted(response) && refusedRetries < 2) {
                    // Tello refused without moving: hover a moment and send the same command again (max 2x).
                    refusedRetries++; missionStatus = "Tello menolak " + command + " · hover 2 detik lalu kirim ulang (" + refusedRetries + "/2)"; changed();
                    main.postDelayed(() -> action(command, timeout, token, done), 2000); return;
                }
                if (command.equals("takeoff")) {
                    boolean explicit = response != null && response.trim().startsWith("error");
                    if (explicit) { busy = false; landNow("Tello menolak take off; misi dihentikan" + heat()); }
                    else { missionStatus = "Balasan takeoff hilang · memeriksa telemetri…"; changed(); judgeTakeoff(token, done, sentAt, 0); }
                    return;
                }
                if (motion && airborne) { missionStatus = "Balasan " + command + " bermasalah · drone hover, memeriksa telemetri…"; changed(); judge(command, timeout, token, done, before, sentAt, 0); }
                else { busy = false; landNow("Perintah gagal/tidak pasti; misi dihentikan"); }
            }));
        }
        else { busy = false; landNow("Koneksi SDK tidak siap; misi dihentikan"); }
    }
    /** Wait until the drone hovers again (max ~3 s), then decide from telemetry. Never re-sends on its own. */
    private void judge(String command, int timeout, int token, Runnable done, Telemetry before, long sentAt, int polls) {
        if (token != missionToken) return;
        long now = TelloClient.now(); List<Telemetry> after = new ArrayList<>();
        for (Telemetry t : history) if (t.receivedAt > sentAt) after.add(t);
        if (!MotionCheck.settled(after, now) && polls < 12) { main.postDelayed(() -> judge(command, timeout, token, done, before, sentAt, polls + 1), 250); return; }
        busy = false;
        MotionCheck.Verdict verdict = MotionCheck.verdict(command, before, after);
        if (session != null) session.event("MOTION_CHECK", command + " -> " + verdict);
        if (phoneResult != null) { // asked by phone: nobody can check the position by eye, so an unclear one means landing
            if (verdict == MotionCheck.Verdict.DONE) done.run();
            else if (verdict == MotionCheck.Verdict.NOT_STARTED) phoneDone(false, "not_started");
            else landNow("Posisi tidak pasti setelah " + command + " lewat telepon; mendarat");
            return;
        }
        if (!running) { // manual command: no route to continue
            if (verdict != MotionCheck.Verdict.DONE) manualPoseUnknown = true;
            event("Hasil " + command + " menurut telemetri: " + label(verdict) + ". Drone tetap hover."); return;
        }
        paused = true; settling = false; photoSchedule++;
        switch (verdict) {
            case DONE:
                // Deferred: some continuations (height changes) send the next command immediately.
                resumeAction = done;
                missionStatus = "Balasan hilang, tetapi telemetri: " + command + " sudah selesai. Drone hover · tekan Lanjut atau Land";
                break;
            case NOT_STARTED:
                resumeAction = () -> action(command, timeout, token, done);
                missionStatus = "Telemetri: " + command + " belum dijalankan. Drone hover · Lanjut mengirim ulang, atau Land";
                break;
            default:
                poseUncertain = true; resumeAction = null;
                missionStatus = "Posisi tidak pasti setelah " + command + ". Drone hover · rute tidak dilanjutkan, tekan Land";
        }
        event(missionStatus);
    }
    private static String label(MotionCheck.Verdict v) { return v == MotionCheck.Verdict.DONE ? "selesai" : v == MotionCheck.Verdict.NOT_STARTED ? "belum bergerak" : "tidak pasti"; }
    /** Max hover while waiting for the laptop: keyframe 0 (mapper 2-5 s), or relocalisation after a lost track. */
    static final long SCAN_FIRST_KEYFRAME_MS = 15000, SCAN_RELOCALIZE_MS = 6000;
    private long scanWaitSince = -1;
    /** After one timeout, do not wait again until the laptop tracks again (bounded total hover time). */
    private boolean scanGaveUp;
    /** @return true when the mission must hover a little longer so the live map can keep up. */
    private boolean scanHold(Mission.Step step) {
        if (simulation || plan.scanMode == null || !scan.sending() || step.capture()) { scanWaitSince = -1; return false; }
        boolean first = scan.keyframes == 0, lost = "lost".equals(scan.state);
        if (!first && !lost) { scanWaitSince = -1; scanGaveUp = false; return false; }
        if (scanGaveUp) return false;
        long now = TelloClient.now(); if (scanWaitSince < 0) scanWaitSince = now;
        if (now - scanWaitSince >= (first ? SCAN_FIRST_KEYFRAME_MS : SCAN_RELOCALIZE_MS)) { scanWaitSince = -1; scanGaveUp = true; event(first ? "Laptop belum membuat keyframe pertama; scan dilanjutkan tanpa menunggu" : "Pelacakan laptop belum pulih; scan dilanjutkan"); return false; }
        missionStatus = first ? "Hover: menunggu laptop membuat keyframe pertama…" : "Hover: menunggu laptop melacak ulang…"; changed();
        return true;
    }
    private void advance() {
        if (!running || paused || busy || takingPhoto || settling) return;
        final int token = missionToken;
        if (stepIndex < plan.steps.size() && scanHold(plan.steps.get(stepIndex))) {
            if (!simulation && (telemetry == null || !telemetry.fresh(TelloClient.now()))) { landNow("Telemetri basi; misi dihentikan"); return; }
            main.postDelayed(() -> { if (token == missionToken) advance(); }, 250); return;
        }
        if (stepIndex >= plan.steps.size()) {
            missionStatus = "Rute selesai; mendarat";
            action("land", 20000, token, () -> {
                running = false; acquiring = false; completedRoute = true; landingAt = TelloClient.now(); groundedSince = -1;
                if (simulation) { airborne = false; missionStatus = "Simulasi selesai · bukan hasil terbang"; }
                else missionStatus = "Land diterima; menunggu konfirmasi tinggi dari telemetri";
                stopRecording(); if (simulation && wake.isHeld()) wake.release(); event(missionStatus);
            }); return;
        }
        if (!simulation && (telemetry == null || !telemetry.fresh(TelloClient.now()))) { landNow("Telemetri basi; misi dihentikan"); return; }
        Mission.Step step = plan.steps.get(stepIndex); missionStatus = step.label + " · " + (stepIndex + 1) + "/" + plan.steps.size(); changed();
        if (step.capture()) {
            if (simulation) { stepIndex++; main.postDelayed(this::advance, 180); changed(); }
            else {
                settling = true; final int schedule = ++photoSchedule;
                main.postDelayed(() -> photoWhenVideo(token, schedule, 0), 1000);
            }
        } else action(step.command, 20000, token, () -> {
            x = step.x; y = step.y; heading = step.heading; stepIndex++; changed(); main.postDelayed(this::advance, 180);
        });
    }
    /** A short video stall (weak Wi-Fi) no longer pauses the mission at once: wait up to 3 s for a fresh frame. */
    private void photoWhenVideo(int token, int schedule, int polls) {
        if (token != missionToken || schedule != photoSchedule) return;
        boolean stale = video == null || TelloClient.now() - video.lastFrameAt() > 2000;
        if (stale && polls < 12) { missionStatus = "Menunggu video untuk foto…"; changed(); main.postDelayed(() -> photoWhenVideo(token, schedule, polls + 1), 250); return; }
        settling = false;
        if (!paused && running) capture(() -> { if (token == missionToken) { stepIndex++; main.postDelayed(this::advance, 200); } });
    }
    public void pause() { if (running) { paused = true; settling = false; photoSchedule++; missionStatus = "Dijeda setelah gerakan yang sedang berjalan selesai"; changed(); } }
    public void resume() {
        if (!running || !paused || busy) return;
        if (poseUncertain) { event("Posisi drone tidak pasti; rute tidak dilanjutkan. Tekan Land."); return; }
        paused = false; Runnable next = resumeAction; resumeAction = null;
        if (next != null) next.run(); else advance(); changed();
    }
    public void background() { photoSource = null; phone.revoke(); if (!simulation && (running || airborne)) landNow("Aplikasi ditinggalkan; landing diminta"); }
    public void capture(Runnable done) {
        if (simulation) { event("Foto hanya tersedia dari video Tello langsung"); return; }
        if (takingPhoto || photoSource == null || video == null || TelloClient.now() - video.lastFrameAt() > 2000) { pause(); event("Foto belum diambil: tunggu video baru dan buka tab Terbang"); return; }
        try { if (session == null || session.simulation) session = new SessionStore(this, plan, false); }
        catch (IOException error) { event("Tidak bisa menyimpan sesi"); return; }
        takingPhoto = true; final SessionStore target = session; final Telemetry state = telemetry;
        final double px = manualPoseUnknown ? Double.NaN : x, py = manualPoseUnknown ? Double.NaN : y, yaw = manualPoseUnknown ? Double.NaN : heading;
        photoSource.capture((bitmap, capturedAt) -> {
            if (bitmap == null) { takingPhoto = false; pause(); event("Frame kamera belum dapat diambil"); return; }
            files.execute(() -> {
                try {
                    File result = target.savePhoto(bitmap, px, py, yaw, state, capturedAt);
                    main.post(() -> { takingPhoto = false; event("Foto " + target.photoCount + " tersimpan · " + result.getName()); if (done != null) done.run(); });
                } catch (IOException error) { main.post(() -> { takingPhoto = false; pause(); event("Simpan foto gagal: " + error.getMessage()); }); }
                finally { bitmap.recycle(); }
            });
        });
    }
    public void recordManual() {
        if (simulation || video == null || !connected) { event("Hubungkan video Tello untuk merekam"); return; }
        if (video.recordingRequested()) { stopRecording(); return; }
        try {
            if (session == null || session.simulation) session = new SessionStore(this, plan, false);
            acquiring = true; video.record(session.nextVideo()); event("Menunggu keyframe untuk rekaman MP4");
        } catch (IOException error) { event("Rekaman tidak dapat disiapkan"); }
    }
    public void stopRecording() { if (video != null) video.stopRecord(); if (!running) acquiring = false; changed(); }
    public void manual(String command) {
        if (phone.flying()) { event("Drone dikendalikan lewat telepon. Pakai Land atau Cabut izin."); return; }
        if (running || busy) { event("Selesaikan misi atau mendarat sebelum kendali manual"); return; }
        if (simulation) { event("SIM · kendali manual " + command); return; }
        if (!connected || client == null || !client.ready() || telemetry == null || !telemetry.fresh(TelloClient.now())) { event("Koneksi/telemetri belum siap"); return; }
        if (command.equals("takeoff") && (airborne || telemetry.heightCm > 30 || telemetry.battery < 30)) { event("Lepas landas ditahan; cek posisi dan baterai"); return; }
        if (!command.equals("takeoff") && !airborne) { event("Lepas landas dahulu untuk gerakan manual"); return; }
        final int token = missionToken;
        if (command.equals("takeoff") && !wake.isHeld()) wake.acquire(10 * 60 * 1000L);
        manualPoseUnknown = true;
        action(command, 20000, token, () -> { if (command.equals("takeoff")) airborne = true; event("Perintah selesai · " + command); });
    }
    public void landNow(String reason) {
        missionToken++; photoSchedule++; settling = false; running = false; paused = false; busy = false; takingPhoto = false; acquiring = false; landingAt = TelloClient.now();
        resumeAction = null; poseUncertain = false;
        groundedSince = -1; completedRoute = false;
        stopRecording();
        if (simulation) { airborne = false; missionStatus = "Simulasi dihentikan"; event(reason + " · SIM"); }
        else {
            boolean sent = client != null && client.landNow(); connected = false;
            missionStatus = reason; status = sent ? "Perintah land dikirim; tunggu drone mendarat, lalu sambungkan ulang" : "Land belum dapat dikirim; periksa koneksi drone";
            event(status);
        }
        if (wake.isHeld()) wake.release(); phoneDone(false, "landing"); changed();
    }

    // ---- Halo Drone: flights by phone call ---------------------------------------------------------------------

    /**
     * Connect to the server over mobile data. The Tello Wi-Fi has no internet, so the socket is bound to the
     * cellular network. In simulation any network will do.
     */
    public void phoneConnect(String url, String token) {
        phoneDisconnect(); phone.status = "Mencari data seluler…"; changed();
        ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        mobileData = new ConnectivityManager.NetworkCallback() {
            private Network used;
            @Override public void onAvailable(Network found) { main.post(() -> {
                if (mobileData != this || found.equals(used)) return;
                boolean first = used == null; used = found;
                okhttp3.OkHttpClient client = new okhttp3.OkHttpClient.Builder().socketFactory(found.getSocketFactory()).dns(host -> Arrays.asList(found.getAllByName(host)))
                        .connectTimeout(5, TimeUnit.SECONDS).pingInterval(3, TimeUnit.SECONDS).build();
                if (first) phone.connect(client, url, token); else phone.network(client);
                event("Telepon: memakai data seluler");
            }); }
            @Override public void onUnavailable() { main.post(() -> {
                if (mobileData != this) return;
                if (simulation) phone.connect(new okhttp3.OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).pingInterval(3, TimeUnit.SECONDS).build(), url, token);
                else { phone.status = "Data seluler tidak tersedia. Nyalakan data seluler, lalu coba lagi."; changed(); }
            }); }
        };
        manager.requestNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), mobileData, 8000);
    }
    public void phoneDisconnect() {
        phone.disconnect();
        if (mobileData != null) try { ((ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(mobileData); } catch (IllegalArgumentException gone) { }
        mobileData = null; changed();
    }
    private void phoneDone(boolean ok, String why) { PhoneLink.Result r = phoneResult; phoneResult = null; if (r != null) r.done(ok, why); }

    private final class PhoneFlight implements PhoneLink.Flight {
        @Override public PhoneLink.State state() {
            PhoneLink.State s = new PhoneLink.State(); Telemetry t = telemetry;
            boolean fresh = t != null && t.fresh(TelloClient.now());
            s.sim = simulation; s.airborne = airborne; s.status = missionStatus;
            s.connected = simulation || connected && client != null && client.ready() && fresh;
            s.height = simulation ? (airborne ? currentHeight : 0) : t == null ? 0 : t.heightCm; s.battery = simulation ? 100 : fresh ? t.battery : 0;
            return s;
        }
        @Override public void run(String command, PhoneLink.Result result) {
            if (running || busy || phoneResult != null) { result.done(false, "busy"); return; }
            phoneResult = result; manualPoseUnknown = true; final int token = missionToken;
            boolean takeoff = command.equals("takeoff");
            if (simulation) {
                busy = true; if (takeoff) { airborne = true; currentHeight = 80; } missionStatus = "SIMULASI telepon · " + command; changed();
                main.postDelayed(() -> {
                    if (token != missionToken) return;
                    busy = false;
                    if (command.startsWith("up ")) currentHeight += PhoneGuard.amount(command); else if (command.startsWith("down ")) currentHeight -= PhoneGuard.amount(command);
                    event("SIM telepon · " + command); phoneDone(true, "");
                }, 1200);
                return;
            }
            missionStatus = "Perintah telepon · " + command; event(missionStatus);
            if (!takeoff) { action(command, 20000, token, () -> phoneDone(true, "")); return; }
            if (!wake.isHeld()) wake.acquire(10 * 60 * 1000L);
            groundedSince = -1; refusedRetries = 0; landingAt = TelloClient.now();
            action("speed 40", 6000, token, () -> action("takeoff", 8000, token, () -> afterTakeoff(token, TelloClient.now(), () -> phoneDone(true, ""))));
        }
        /** A step in progress is interrupted; otherwise a normal landing keeps the SDK session for the next flight. */
        @Override public void land(String why) {
            if (simulation || busy || !connected || client == null || !client.ready()) { landNow(why); return; }
            event(why); missionStatus = why; landingAt = TelloClient.now();
            action("land", 20000, missionToken, () -> { landingAt = TelloClient.now(); missionStatus = "Land diterima; menunggu konfirmasi tinggi dari telemetri"; changed(); });
        }
        /** One frame of the live video, 640 px and at most 200 KB. The age is that of the video frame, not of the file. */
        @Override public void picture(PhoneLink.Picture result) {
            MissionVideo source = video;
            if (simulation || source == null || photoSource == null || takingPhoto) { result.done(null, 0, "no_picture"); return; }
            final long frameAt = source.lastFrameAt();
            photoSource.capture((bitmap, copiedAt) -> {
                if (bitmap == null) { result.done(null, 0, "no_picture"); return; }
                files.execute(() -> {
                    byte[] jpeg = null;
                    try { jpeg = smallJpeg(bitmap); } finally { bitmap.recycle(); }
                    final byte[] data = jpeg; final long age = TelloClient.now() - frameAt;
                    main.post(() -> result.done(data, age, "no_picture"));
                });
            });
        }
        @Override public void changed() { FlightService.this.changed(); }
    }
    private static byte[] smallJpeg(Bitmap full) {
        float k = Math.min(1f, 640f / Math.max(full.getWidth(), full.getHeight()));
        Bitmap small = Bitmap.createScaledBitmap(full, Math.round(full.getWidth() * k), Math.round(full.getHeight() * k), true);
        try {
            for (int quality = 80; quality >= 30; quality -= 25) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(120_000);
                if (small.compress(Bitmap.CompressFormat.JPEG, quality, out) && out.size() <= 200_000) return out.toByteArray();
            }
            return null;
        } finally { if (small != full) small.recycle(); }
    }
    public void disconnect() {
        if (!simulation && airborne) { landNow("Mendarat sebelum putus koneksi"); return; }
        missionToken++; running = paused = connected = connecting = busy = acquiring = false;
        cleanupClient(); status = simulation ? "Simulasi · tanpa koneksi drone" : "Belum terhubung";
        if (foreground) { stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; stopSelf(); } changed();
    }
    private void cleanupClient() { network = null; if (client != null) client.close(); client = null; if (video != null) video.close(); video = null; }
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long now = TelloClient.now();
            if (!simulation && airborne) {
                if (telemetry != null && telemetry.fresh(now) && telemetry.heightCm <= 5 && now - landingAt > 1000 && !running && !busy) {
                    if (groundedSince < 0) groundedSince = now;
                    if (now - groundedSince >= 600) {
                        airborne = false; missionStatus = completedRoute ? "Misi selesai · landing teramati · dataset tersimpan" : "Landing teramati dari telemetri";
                        if (scan.sending()) { scan.sending(false); if (completedRoute && plan.scanMode != null) missionStatus += " · tekan Buat model akhir di laptop"; }
                        if (!connected) status = "Drone di darat; sambungkan SDK ulang untuk aksi berikutnya";
                        if (wake.isHeld()) wake.release(); event(missionStatus);
                    }
                } else groundedSince = -1;
                if (connected && telemetry != null && (!telemetry.fresh(now) || telemetry.battery <= 20)) landNow("Telemetri terputus/baterai rendah; misi dihentikan");
            }
            if (connected && client != null && client.ready() && !busy && !client.busy() && now - client.lastCommandAt > 7000) {
                TelloClient target = client;
                target.send("command", 4000, (ok, response) -> main.post(() -> { if (client == target && !ok) { if (airborne) landNow("Keepalive SDK gagal"); else { connected = false; status = "SDK tidak menjawab; sambungkan ulang"; changed(); } } }));
            }
            phone.tick();
            if (now - lastUi > 500) { lastUi = now; changed(); }
            main.postDelayed(this, 250);
        }
    };
    @Override public void onDestroy() {
        if (!simulation && airborne && client != null) client.landNow();
        phoneDisconnect(); cleanupClient(); scan.close(); if (wake.isHeld()) wake.release(); main.removeCallbacksAndMessages(null); files.shutdown(); super.onDestroy();
    }
}
