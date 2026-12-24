package id.zekken.moontopia;

import android.app.*;
import android.content.*;
import android.graphics.SurfaceTexture;
import android.net.*;
import android.os.*;
import android.view.Surface;
import id.zekken.moontopia.core.*;
import org.json.*;
import java.net.DatagramSocket;
import java.util.*;

public final class ControlService extends Service {
    public final class LocalBinder extends Binder { public ControlService service() { return ControlService.this; } }
    private final IBinder binder = new LocalBinder();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> logs = new ArrayDeque<>();
    public NeoClient neo;
    public BleConnector ble;
    public NeoWifiLink wifi;
    public RcN3UsbProbe rcn3;
    private volatile boolean rcn3ControlEnabled = true;
    private volatile boolean rcn3LoggedFirstStick;
    private volatile boolean panelOpen;
    public HevcDecoder decoder;
    public SurfaceTexture sharedSurfaceTexture;
    public Surface sharedSurface;
    private Network wifiNetwork;
    private android.net.wifi.WifiManager.WifiLock previewWifi;
    private PowerManager.WakeLock sessionWake;
    private boolean lowLatencyFailed, wakeFailed;
    private boolean userDisconnectedUdp;
    private int bgUdpReconnects;
    private static final int MAX_BG_UDP_RECONNECTS = 3;

    public interface DecoderUiListener {
        void format(int width, int height);
        void rendered();
    }
    public volatile DecoderUiListener decoderUiListener;
    public volatile String videoStatus = "Menunggu kamera Neo";

    @SuppressWarnings("deprecation")
    private void tuneWifi(boolean keepSessionAlive) {
        if (!keepSessionAlive) {
            if (previewWifi != null) {
                try { if (previewWifi.isHeld()) previewWifi.release(); } catch (RuntimeException ignored) {}
                previewWifi = null;
            }
            if (sessionWake != null) {
                try { if (sessionWake.isHeld()) sessionWake.release(); } catch (RuntimeException ignored) {}
                sessionWake = null;
            }
            lowLatencyFailed = false;
            wakeFailed = false;
            return;
        }
        if (previewWifi == null && !lowLatencyFailed && Build.VERSION.SDK_INT >= 29) {
            try {
                android.net.wifi.WifiManager wifiManager = getApplicationContext().getSystemService(android.net.wifi.WifiManager.class);
                if (wifiManager == null) { lowLatencyFailed = true; }
                else {
                    android.net.wifi.WifiManager.WifiLock request = wifiManager.createWifiLock(
                            android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "Moontopia:link");
                    request.setReferenceCounted(false);
                    request.acquire();
                    previewWifi = request;
                    log("WIFI", "Kunci Wi-Fi latensi rendah aktif (termasuk latar belakang)");
                }
            } catch (RuntimeException denied) {
                lowLatencyFailed = true;
                log("WIFI", "Latensi rendah tidak tersedia · " + denied.getClass().getSimpleName());
            }
        }
        if (sessionWake == null && !wakeFailed) {
            try {
                PowerManager pm = getApplicationContext().getSystemService(PowerManager.class);
                if (pm == null) { wakeFailed = true; }
                else {
                    PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Moontopia:session");
                    wl.setReferenceCounted(false);
                    wl.acquire(30 * 60 * 1000L); // bounded 30-min safety cap, released on disconnect/destroy
                    sessionWake = wl;
                    log("POWER", "WakeLock latar belakang aktif agar sesi UDP & video tetap tersambung");
                }
            } catch (RuntimeException denied) {
                wakeFailed = true;
                log("POWER", "WakeLock tidak tersedia · " + denied.getClass().getSimpleName());
            }
        }
    }

    /** Adopts the TextureView's SurfaceTexture and hands its Surface to HevcDecoder via API 23 setOutputSurface(). */
    public void adoptSurfaceTexture(SurfaceTexture texture) {
        if (texture == null) return;
        if (texture == sharedSurfaceTexture && sharedSurface != null && sharedSurface.isValid()) {
            decoder.attachSurfacePreservingCodec(sharedSurface);
            return;
        }
        Surface oldSurface = sharedSurface;
        SurfaceTexture oldTexture = sharedSurfaceTexture;
        Surface fresh = new Surface(texture);
        sharedSurfaceTexture = texture;
        sharedSurface = fresh;
        if (oldSurface == null) {
            decoder.surface(fresh);
        } else {
            decoder.attachSurfacePreservingCodec(fresh);
            // Release retired surface/texture safely after decode thread finishes setOutputSurface().
            main.postDelayed(() -> {
                try { oldSurface.release(); } catch (Exception ignored) {}
                if (oldTexture != null && oldTexture != sharedSurfaceTexture) {
                    try { oldTexture.release(); } catch (Exception ignored) {}
                }
            }, 1000);
        }
    }

    public void setDisplayActive(boolean active) {
        if (decoder != null) decoder.setRenderEnabled(active);
    }

    /** Membuka ulang sesi UDP cepat di tanah bila video benar-benar macet (dilewati saat Auto-GDR aktif atau latar belakang). */
    public void renegotiateVideoIfStuckOnGround() {
        main.post(() -> {
            if (demo || !foreground || inFlight() || neo.input.enabled() || neo.videoBootstrapActive()) return;
            if (neo.autoVideoReopens() >= 3) return;
            Network net = isNetworkAlive(wifiNetwork) ? wifiNetwork : findNeoWifiNetwork();
            if (net != null) {
                wifiNetwork = net;
                neo.recordAutoVideoReopen();
                log("VIDEO", "Decoder masih menunggu keyframe di tanah · membuka ulang sesi UDP cepat pada Wi-Fi aktif");
                connectOnNetwork(net);
            }
        });
    }

    public boolean joinSuggested;
    public String wifiStatus = "Wi-Fi belum diminta";
    public interface VideoListener { void frame(HevcStream.Frame frame); void reset(); }
    public volatile VideoListener videoListener;
    public boolean demo = true, o4Mode = false, foreground;
    public String status = "Simulator siap", bleStatus = "Bluetooth belum digunakan", commandStatus = "", ssid = "", password = "", gamepadName = "";
    public volatile String decoderSummary = "belum dimulai";
    public JSONArray devices = new JSONArray();
    private boolean foregroundService, networkWork, simFlying, simLanding;
    private double x, y, height, gain = .25;
    private long lastTick;
    public String identity;
    public String aiSummary = "OFF";
    public String uiTiming = "";
    public final LaunchReadiness launch = new LaunchReadiness();

    public String modeName() { return demo ? "demo" : (o4Mode ? "o4" : "neo"); }

    public boolean strictReady() {
        if (o4Mode) return false;
        NeoTelemetry t = neo.telemetry();
        long now = NeoClient.now();
        return foreground && !demo && !neo.openLoop() && neo.linked() && neo.negotiated()
                && t != null && t.freshForControl(now) && !t.motors && !t.inAir && t.startReason == 0;
    }

    public boolean inFlight() {
        if (o4Mode) {
            NeoTelemetry t = rcn3 == null ? null : rcn3.lastTelemetry();
            return t != null && t.fresh(NeoClient.now()) && (t.motors || t.inAir);
        }
        NeoTelemetry t = neo.telemetry();
        return !demo && neo.linked() && t != null && (t.motors || t.inAir);
    }

    public void lockForFocus(String why) {
        launch.reset();
        if (neo.input.enabled()) {
            commandStatus = "Kontrol dikunci · " + why;
            log("LOCK", commandStatus);
        }
        neo.release();
    }

    private int logVersion, sentLog = -1;
    private long logAt;
    private static final int WIFI_AUTO_RETRIES = 4;
    private int wifiRetries;

    @Override
    public void onCreate() {
        super.onCreate();
        SharedPreferences prefs = getSharedPreferences("moontopia_neo", 0);
        identity = prefs.getString("identity", "");
        if (identity.isEmpty()) {
            identity = UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
            prefs.edit().putString("identity", identity).apply();
        }
        decoder = new HevcDecoder(new HevcDecoder.Listener() {
            public void state(String text) { videoStatus = text; }
            public void format(int width, int height) {
                DecoderUiListener ui = decoderUiListener;
                if (ui != null) ui.format(width, height);
            }
            public void rendered() {
                videoStatus = "Kamera Neo · HEVC";
                DecoderUiListener ui = decoderUiListener;
                if (ui != null) ui.rendered();
            }
            public void needKeyframe() {
                main.post(() -> {
                    if (o4Mode) {
                        if (rcn3 != null) rcn3.requestIdrIfNeeded();
                    } else if (neo != null && neo.linked()) {
                        neo.requestVideoKeyframe();
                    }
                });
            }
            public void error(String message, boolean wasBootstrap) {
                if (wasBootstrap) {
                    int failedGeneration = decoder.generation();
                    main.post(() -> {
                        if (decoder == null || decoder.generation() != failedGeneration) return;
                        if (o4Mode && rcn3 != null) rcn3.bootstrapFailed(message);
                        else if (!o4Mode && neo != null) neo.wifiBootstrapFailed(message);
                    });
                }
            }
            public void log(String msg) {
                main.post(() -> {
                    if (decoder != null) decoderSummary = decoder.summary();
                    ControlService.this.log("DECODER", msg);
                });
            }
        });
        neo = new NeoClient(identity, new NeoClient.Listener() {
            public void event(String kind, String message) {
                main.post(() -> {
                    if (kind.equals("state") || kind.equals("error")) {
                        status = message;
                        if (!neo.linked()) launch.reset();
                    }
                    if (kind.equals("command")) commandStatus = message;
                    if (neo.negotiated()) bgUdpReconnects = 0;
                    log(kind, message);
                    if (kind.equals("error") && !demo && !userDisconnectedUdp && !neo.linked()) {
                        Network liveNet = isNetworkAlive(wifiNetwork) ? wifiNetwork : findNeoWifiNetwork();
                        if (liveNet != null && bgUdpReconnects < MAX_BG_UDP_RECONNECTS) {
                            wifiNetwork = liveNet;
                            bgUdpReconnects++;
                            final int attempt = bgUdpReconnects;
                            log("UDP", "Sesi UDP terputus sementara · menyambung ulang otomatis #"
                                    + attempt + "/" + MAX_BG_UDP_RECONNECTS + " dalam 1,5 dtk");
                            main.postDelayed(() -> {
                                if (!demo && !userDisconnectedUdp && !neo.linked() && bgUdpReconnects == attempt) {
                                    Network checkNet = isNetworkAlive(wifiNetwork) ? wifiNetwork : findNeoWifiNetwork();
                                    if (checkNet != null) {
                                        wifiNetwork = checkNet;
                                        connectOnNetwork(checkNet);
                                    }
                                }
                            }, 1500);
                        }
                    }
                });
            }
            public void video(HevcStream.Frame frame) {
                if (decoder != null) decoder.offer(frame);
                VideoListener target = videoListener;
                if (target != null) target.frame(frame);
            }
            public void videoReset() {
                if (decoder != null) decoder.reset();
                videoStatus = "Menunggu VPS/SPS/PPS dan keyframe Neo";
                VideoListener target = videoListener;
                if (target != null) target.reset();
            }
            public void videoConfig(byte[] configuration) {
                if (configuration != null && configuration.length >= 12 && configuration.length <= 2048) {
                    getSharedPreferences("moontopia_neo", 0).edit()
                            .putString("hevc_csd", Duml.hex(configuration))
                            .apply();
                }
            }
            public void renegotiateVideoSession() {
                main.post(() -> {
                    if (demo || !foreground || inFlight() || neo.input.enabled() || neo.videoBootstrapActive()) return;
                    Network net = isNetworkAlive(wifiNetwork) ? wifiNetwork : findNeoWifiNetwork();
                    if (net != null) {
                        wifiNetwork = net;
                        log("VIDEO", "Membuka ulang sesi UDP pada Wi-Fi aktif untuk memicu IDR awal baru");
                        connectOnNetwork(net);
                    }
                });
            }
        });
        // Berbagi cache VPS/SPS/PPS dari sesi Wi-Fi maupun sesi O4 agar instalasi/pindah mode tidak mentok cfg=---.
        byte[] wifiSeed = readO4Seed("moontopia_neo");
        if (wifiSeed == null) wifiSeed = readO4Seed("moontopia_o4");
        if (wifiSeed != null) neo.seedVideoConfig(wifiSeed);
        neo.openLoop(false);
        ble = new BleConnector(this, identity, new BleConnector.Listener() {
            public void status(String text) { bleStatus = text; log("BLE", text); }
            public void devices(JSONArray list) { devices = list; }
            public void credentials(String network, String secret) {
                ssid = network;
                password = secret;
                log("BLE", "Kredensial Wi-Fi tersedia di memori");
            }
        });
        wifi = new NeoWifiLink(this, new NeoWifiLink.Listener() {
            public void status(String text) { wifiStatus = text; log("WIFI", text); }
            public void available(Network network) {
                wifiRetries = 0;
                wifiNetwork = network;
                wifiStatus = "Wi-Fi Neo tersambung · membuka sesi UDP";
                connectOnNetwork(network);
            }
            public void lost() {
                wifiNetwork = null;
                neo.disconnect();
                wifi.cancel();
                wifiStatus = "Wi-Fi Neo terputus · kontrol dikunci";
                status = wifiStatus;
                stopNetworkNotification();
            }
            public void unavailable() {
                wifiNetwork = null;
                neo.disconnect();
                status = wifiStatus;
                if (!demo && !ssid.isEmpty() && !password.isEmpty() && wifiRetries < WIFI_AUTO_RETRIES) {
                    wifiRetries++;
                    final int attempt = wifiRetries;
                    wifiStatus = "Wi-Fi Neo belum siap · coba otomatis " + attempt + "/" + WIFI_AUTO_RETRIES + " dalam 4 dtk";
                    status = wifiStatus;
                    log("WIFI", wifiStatus);
                    main.postDelayed(() -> {
                        if (foreground && !demo && wifiNetwork == null && !wifi.active()
                                && !ssid.isEmpty() && !password.isEmpty() && wifiRetries == attempt) {
                            joinWifi();
                        }
                    }, 4000);
                    return;
                }
                stopNetworkNotification();
            }
        });
        rcn3 = new RcN3UsbProbe(this, new RcN3UsbProbe.Listener() {
            public void status(String text) {
                if (o4Mode) main.post(() -> { status = text; });
            }
            public void log(String text) { main.post(() -> ControlService.this.log("RC-N3", text)); }
            public void sticks(id.zekken.moontopia.core.RcN3Sticks.Sample s) {
                if (s == null) return;
                gamepadName = "DJI RC-N3 (USB-C AOA)";
                if (!rcn3LoggedFirstStick) {
                    rcn3LoggedFirstStick = true;
                    main.post(() -> ControlService.this.log("RC-N3", "Stik fisik 06/05 terbaca: " + s.compactLabel()));
                }
                if (!o4Mode && rcn3ControlEnabled && foreground && !panelOpen && neo.input.enabled()) {
                    neo.input.updateAnalog(s.roll, s.pitch, s.throttle, s.yaw, NeoClient.now());
                }
            }
            public void video(HevcStream.Frame frame) {
                if (!o4Mode) return;
                if (decoder != null) decoder.offerO4(frame, rcn3.softwareBootstrap());
                VideoListener target = videoListener;
                if (target != null) target.frame(frame);
            }
            public void videoReset() {
                if (!o4Mode) return;
                if (decoder != null) decoder.reset();
                videoStatus = "O4 RC-N3 · menunggu VPS/SPS/PPS dan IDR";
                VideoListener target = videoListener;
                if (target != null) target.reset();
            }
            public void videoConfig(byte[] configuration) {
                if (configuration != null && configuration.length >= 12 && configuration.length <= 2048) {
                    getSharedPreferences("moontopia_o4", 0).edit()
                            .putString("hevc_csd", Duml.hex(configuration))
                            .apply();
                    // Bagikan juga VPS/SPS/PPS hasil O4 ke jalur Wi-Fi agar Auto-GDR Wi-Fi langsung siap.
                    if (neo != null) neo.seedVideoConfig(configuration);
                }
            }
            public void detached() {
                rcn3LoggedFirstStick = false;
                if ("DJI RC-N3 (USB-C AOA)".equals(gamepadName)) gamepadName = "";
                if (o4Mode && decoder != null) {
                    main.post(() -> {
                        status = "Kabel USB-C RC-N3 terputus · sambungkan ulang untuk FPV O4";
                        ControlService.this.log("O4", status);
                    });
                }
                if (neo.input.enabled()) {
                    neo.input.instantNeutral(NeoClient.now());
                    main.post(() -> ControlService.this.log("RC-N3", "Kabel USB-C terputus · stik otomatis dinetralkan"));
                }
            }
        });
        lastTick = SystemClock.elapsedRealtime();
        main.post(tick);
        log("APP", "MOONTOPIA 1.0.13 Native · O4 Auto-GDR + Auto 09/FD + Anti-Freeze Surface + Wi-Fi Utuh");
    }

    private byte[] readO4Seed(String preferences) {
        String hex = getSharedPreferences(preferences, 0).getString("hevc_csd", "");
        if (hex == null || hex.length() < 24 || hex.length() > 4096) return null;
        try {
            byte[] cfg = Duml.hex(hex);
            HevcStream check = new HevcStream(frame -> {});
            check.seedConfiguration(cfg);
            if (check.configured() && HevcStream.dimensions(cfg) != null) return check.exportConfiguration();
        } catch (IllegalArgumentException invalid) {
            log("O4", "Cache HEVC tidak valid · " + preferences);
        }
        return null;
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "disconnect".equals(intent.getAction())) { disconnect(); return START_NOT_STICKY; }
        if (networkWork) startNotification();
        else stopSelf(startId);
        return START_NOT_STICKY;
    }

    public void uiForeground(boolean yes) {
        foreground = yes;
        neo.input.foreground(yes);
        if (!yes) {
            // Safely neutralize & lock flight controls when leaving app, while KEEPING Wi-Fi, WakeLock, UDP, O4 USB-C & HEVC DPB alive!
            setDisplayActive(false);
            lockForFocus("layar ditinggalkan");
            if (o4Mode && rcn3 != null && rcn3.active()) {
                log("APP", "Aplikasi ke latar belakang · stream O4 USB-C & decoder HEVC tetap aktif");
            } else if (!demo && (neo.linked() || wifiNetwork != null)) {
                log("APP", "Aplikasi ke latar belakang · koneksi Neo 1 & decoder HEVC tetap aktif (stik terkunci netral)");
            }
            return;
        }
        setDisplayActive(true);
        bgUdpReconnects = 0;
        if (o4Mode) {
            if (rcn3 != null && !rcn3.active()) rcn3.scanAndStart();
            return;
        }
        if (!demo && !userDisconnectedUdp) {
            if (!neo.linked()) {
                Network liveNet = isNetworkAlive(wifiNetwork) ? wifiNetwork : findNeoWifiNetwork();
                if (liveNet != null) {
                    wifiNetwork = liveNet;
                    log("APP", "Kembali ke Moontopia · Wi-Fi Neo masih aktif, membuka ulang UDP otomatis");
                    neo.resetAutoVideoReopens();
                    connectOnNetwork(liveNet);
                } else if (!ssid.isEmpty() && !password.isEmpty() && wifi.supported() && !wifi.active()) {
                    log("APP", "Kembali ke Moontopia · menyambungkan ulang Wi-Fi Neo otomatis");
                    wifiRetries = 0;
                    joinWifi();
                }
            } else if (decoder != null && !decoder.hasActiveCodec()) {
                neo.recoverVideo();
            }
        }
    }

    public void mode(boolean simulation) {
        setMode(simulation ? "demo" : "neo");
    }

    public void setMode(String nextMode) {
        String normalized = "o4".equals(nextMode) ? "o4" : ("neo".equals(nextMode) ? "neo" : "demo");
        if (normalized.equals(modeName())) return;
        if (!demo && !o4Mode && (inFlight() || neo.input.enabled())) {
            commandStatus = inFlight()
                    ? "Mendarat dulu sebelum pindah mode"
                    : "Tekan Kunci kontrol dulu sebelum pindah mode";
            log("MODE", commandStatus);
            return;
        }
        disconnect();
        if ("o4".equals(normalized)) {
            demo = false;
            o4Mode = true;
            simFlying = simLanding = false;
            x = y = height = 0;
            commandStatus = "";
            neo.input.lock();
            launch.reset();
            networkWork = true;
            startForegroundService(new Intent(this, ControlService.class));
            if (decoder != null) decoder.reset();
            if (rcn3 != null) {
                rcn3.seedVideoConfig(readO4Seed("moontopia_o4"), readO4Seed("moontopia_neo"));
                rcn3.setO4Mode(true);
                if (!rcn3.active()) rcn3.scanAndStart();
                status = rcn3.liveStatus();
            } else {
                status = "O4 RC-N3 · colok kabel USB-C port atas RC-N3";
            }
            log("MODE", "O4 RC-N3 FPV murni (tanpa Wi-Fi · kendali asli radio O4 · 0 perintah terbang dari aplikasi)");
            return;
        }
        if (o4Mode && decoder != null) decoder.reset();
        o4Mode = false;
        if (rcn3 != null) rcn3.setO4Mode(false);
        demo = "demo".equals(normalized);
        neo.input.foreground(foreground);
        simFlying = simLanding = false;
        x = y = height = 0;
        commandStatus = "";
        if (!demo) {
            neo.openLoop(false);
            userDisconnectedUdp = false;
        }
        launch.reset();
        status = demo ? "Simulator siap" : "Neo 1 Wi-Fi · siap hubungkan Bluetooth tanpa DJI Fly";
        log("MODE", demo ? "Simulator" : "Neo 1 Wi-Fi mandiri (mode ketat)");
    }

    public void openLoop(boolean enabled) {
        if (neo.input.enabled()) { log("MODE", "Perubahan mode ditolak saat kontrol aktif"); return; }
        launch.reset();
        neo.openLoop(enabled);
        log("MODE", enabled ? "Mode Open-Loop diaktifkan (tanpa DJI Fly/OSD)" : "Mode ketat diaktifkan (wajib WLM/OSD)");
    }

    private boolean isNetworkAlive(Network network) {
        if (network == null) return false;
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm == null) return false;
        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }

    private Network findNeoWifiNetwork() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm == null) return null;
        for (Network network : cm.getAllNetworks()) {
            NetworkCapabilities c = cm.getNetworkCapabilities(network);
            if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                LinkProperties properties = cm.getLinkProperties(network);
                if (properties != null) {
                    for (LinkAddress address : properties.getLinkAddresses()) {
                        if (address.getAddress().getHostAddress().startsWith("192.168.2.")) {
                            return network;
                        }
                    }
                }
            }
        }
        return null;
    }

    public void connect() {
        if (demo) { status = "Simulator offline · tidak memakai radio"; return; }
        if (o4Mode) { status = "Mode O4 RC-N3 tidak memakai Wi-Fi/UDP"; return; }
        userDisconnectedUdp = false;
        bgUdpReconnects = 0;
        if (isNetworkAlive(wifiNetwork)) { neo.resetAutoVideoReopens(); connectOnNetwork(wifiNetwork); return; }
        wifiNetwork = null;
        Network selected = findNeoWifiNetwork();
        if (selected != null) {
            wifiNetwork = selected;
            neo.resetAutoVideoReopens();
            connectOnNetwork(selected);
            return;
        }
        // Smart auto-rejoin: if Wi-Fi dropped but BLE credentials are still in memory, re-request Wi-Fi automatically!
        if (!ssid.isEmpty() && !password.isEmpty() && wifi.supported()) {
            wifi.cancel();
            wifiRetries = 0;
            status = "Menyambungkan ulang Wi-Fi Neo lalu membuka UDP...";
            log("WIFI", status);
            joinWifi();
            return;
        }
        status = "Wi-Fi Neo 192.168.2.x belum ditemukan; hubungkan Wi-Fi HP ke Neo";
        log("WIFI", status);
    }

    private void connectOnNetwork(Network network) {
        if (demo) return;
        networkWork = true;
        Intent service = new Intent(this, ControlService.class);
        startForegroundService(service);
        status = "Membuka sesi UDP Neo 1";
        commandStatus = "";
        neo.input.foreground(foreground);
        neo.connect(() -> {
            DatagramSocket socket = new DatagramSocket(null);
            try {
                network.bindSocket(socket);
                socket.bind(null);
                return socket;
            } catch (Exception e) {
                socket.close();
                String msg = e.getMessage();
                if (msg != null && msg.contains("EPERM")) {
                    throw new java.io.IOException("Gagal ikat Wi-Fi Neo (EPERM) · matikan VPN/AdGuard atau izinkan Wi-Fi aplikasi", e);
                }
                throw e;
            }
        }, "192.168.2.1", 9003);
    }

    public void pair(String address) {
        if (demo || o4Mode) return;
        userDisconnectedUdp = false;
        bgUdpReconnects = 0;
        joinSuggested = false;
        neo.disconnect();
        wifi.cancel();
        wifiNetwork = null;
        ssid = password = "";
        wifiRetries = 0;
        wifiStatus = "Menunggu kredensial Wi-Fi lewat Bluetooth";
        joinSuggested = true;
        ble.connect(address);
    }

    public void joinWifi() {
        joinSuggested = false;
        if (demo) { wifiStatus = "Simulator offline · tidak memakai radio"; return; }
        if (o4Mode) { wifiStatus = "Mode O4 RC-N3 tidak memakai Wi-Fi"; return; }
        if (ssid.isEmpty() || password.isEmpty()) { wifiStatus = "SSID/sandi belum tersedia; pilih Neo lewat Bluetooth"; return; }
        if (wifi.active()) { wifiStatus = wifiNetwork == null ? "Menunggu koneksi Wi-Fi Android" : "Wi-Fi Neo sudah tersambung"; return; }
        userDisconnectedUdp = false;
        bgUdpReconnects = 0;
        neo.disconnect();
        wifiNetwork = null;
        networkWork = true;
        startForegroundService(new Intent(this, ControlService.class));
        wifi.request(ssid, password);
    }

    private void stopNetworkNotification() {
        networkWork = false;
        if (foregroundService) { stopForeground(STOP_FOREGROUND_REMOVE); foregroundService = false; }
        stopSelf();
    }

    /** Disconnects ONLY the UDP control/video session while keeping local Neo Wi-Fi & credentials warm for 1-tap reconnect. */
    public void disconnectUdp() {
        userDisconnectedUdp = true;
        launch.reset();
        neo.disconnect();
        neo.input.lock();
        if (isNetworkAlive(wifiNetwork)) {
            status = "Sesi UDP diputus · Wi-Fi Neo tetap aktif (siap Hubungkan UDP)";
            wifiStatus = "Wi-Fi Neo tetap tersambung · tekan Hubungkan UDP untuk sambung ulang";
        } else {
            tuneWifi(false);
            wifiNetwork = null;
            status = !ssid.isEmpty() ? "Sesi UDP diputus · tekan Hubungkan UDP untuk sambung ulang" : "Terputus";
        }
        log("UDP", status);
    }

    /** Full teardown: stops UDP, releases Android WifiNetworkSpecifier, closes BLE, and clears credentials. */
    public void disconnect() {
        userDisconnectedUdp = true;
        tuneWifi(false);
        launch.reset();
        joinSuggested = false;
        wifiRetries = WIFI_AUTO_RETRIES;
        neo.disconnect();
        wifi.cancel();
        wifiNetwork = null;
        ble.close();
        password = "";
        ssid = "";
        wifiStatus = "Wi-Fi & BLE dilepas";
        status = "Terputus penuh · Wi-Fi dilepas";
        neo.input.lock();
        stopNetworkNotification();
    }

    public void enable() {
        if (o4Mode) { commandStatus = "Mode O4: kendali terbang langsung dari stik radio RC-N3"; return; }
        NeoTelemetry t = neo.telemetry();
        if (!demo && t != null && t.startReason != 0 && !t.motors && !t.inAir) {
            commandStatus = "FC menolak start · alasan terakhir 0x" + String.format("%02X", t.startReason);
            return;
        }
        if (!demo && !neo.controlReady()) {
            commandStatus = neo.openLoop() ? "Tunggu koneksi UDP Neo tersambung" : "Tunggu negosiasi WLM dan telemetri Neo";
            return;
        }
        if (neo.input.enabled()) {
            neo.release();
            commandStatus = "Kontrol dikunci";
            log("LOCK", "Dikunci oleh pengguna");
        } else {
            neo.input.enable();
            log("INPUT", "Kontrol diaktifkan · mode=" + (neo.openLoop() ? "open" : "ketat"));
            commandStatus = neo.openLoop()
                    ? "Kontrol Neo 1 aktif (Open-Loop) · pantau visual langsung"
                    : "Kontrol aktif · tahan tombol arah / stik gamepad";
        }
    }

    public void input(String keys) { neo.input.update(keys, NeoClient.now()); }
    public void inputYaw(double yaw) { neo.input.updateTouchYaw(yaw, NeoClient.now()); }

    public void inputAnalog(double roll, double pitch, double throttle, double yaw, String deviceName) {
        if (deviceName != null && !deviceName.isEmpty()) gamepadName = deviceName;
        neo.input.updateAnalog(roll, pitch, throttle, yaw, NeoClient.now());
    }

    public void setPanelOpen(boolean open) {
        panelOpen = open;
        if (open && neo.input.enabled()) neo.input.instantNeutral(NeoClient.now());
    }

    public void rcn3Control(boolean enabled) {
        rcn3ControlEnabled = enabled;
        if (!enabled && neo.input.enabled()) neo.input.instantNeutral(NeoClient.now());
        log("RC-N3", enabled ? "Kendali stik fisik DJI RC-N3 diaktifkan" : "Kendali stik fisik DJI RC-N3 dinonaktifkan (baca-saja)");
    }

    public void neutral() {
        neo.cancelForceLand();
        neo.input.instantNeutral(NeoClient.now());
        commandStatus = "Input netral";
        log("INPUT", "Input netral diminta");
    }

    public void gain(double value) {
        if (!Double.isFinite(value)) return;
        neo.input.gain(value);
        gain = Math.max(.1, Math.min(.6, value));
        neo.input.instantNeutral(NeoClient.now());
        log("INPUT", "Amplitudo input " + Math.round(gain * 100) + "%");
    }

    public void flight(int action) {
        if (o4Mode) { commandStatus = "Mode O4: gunakan stik/tombol asli RC-N3 untuk Takeoff/Land"; return; }
        if (demo) {
            if (action == 1 && !neo.input.enabled()) { commandStatus = "Aktifkan kontrol dulu"; return; }
            if (action == 1) { simFlying = true; simLanding = false; height = Math.max(height, .8); commandStatus = "Simulator mengudara"; }
            else { simLanding = true; commandStatus = "Simulator mendarat"; }
            log("SIM", commandStatus);
        } else {
            if (action == 1 && (!strictReady() || !launch.ready(NeoClient.now()) || neo.ackAge() < 0 || neo.ackAge() > 450)) {
                commandStatus = "Takeoff diblokir · koneksi atau video belum stabil";
                log("GUARD", commandStatus);
                return;
            }
            log("ACTION", action == 1 ? "Permintaan takeoff" : "Permintaan mendarat");
            neo.flight(action);
        }
    }

    public void forceLand() {
        if (o4Mode) { commandStatus = "Mode O4: gunakan stik/tombol asli RC-N3 untuk mendarat"; return; }
        if (demo) { simLanding = true; commandStatus = "Simulator force-land (turun manual)"; log("SIM", commandStatus); }
        else neo.forceLand();
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            long t = SystemClock.elapsedRealtime();
            double dt = Math.min(.15, (t - lastTick) / 1000.0);
            lastTick = t;
            if (demo && simFlying) {
                double[] a = neo.input.flightSample(NeoClient.now());
                x = Math.max(-20, Math.min(20, x + a[0] * dt * 4));
                y = Math.max(-20, Math.min(20, y + a[1] * dt * 4));
                height = Math.max(0, Math.min(10, height + (simLanding ? -.6 : a[2] * 2) * dt));
                if (height == 0) {
                    simFlying = simLanding = false;
                    neo.input.lock();
                    commandStatus = "Simulator mendarat · kontrol dikunci";
                }
            }
            // Hold Wi-Fi low-latency + partial WakeLock whenever Neo Wi-Fi or RC-N3 O4 USB-C session is active!
            tuneWifi((o4Mode && rcn3 != null && rcn3.active()) || (!demo && !o4Mode && (neo.linked() || wifiNetwork != null || wifi.active())));
            main.postDelayed(this, 50);
        }
    };

    private void startNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("moontopia-control", "Koneksi Moontopia Neo", NotificationManager.IMPORTANCE_LOW));
        Intent openIntent = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent open = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stopIntent = new Intent(this, ControlService.class).setAction("disconnect");
        PendingIntent stopPending = PendingIntent.getService(this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notification = new Notification.Builder(this, "moontopia-control")
                .setSmallIcon(id.zekken.moontopia.R.drawable.ic_moontopia)
                .setContentTitle(o4Mode ? "MOONTOPIA · O4 FPV RC-N3 aktif" : "MOONTOPIA · DJI Neo 1 aktif di latar belakang")
                .setContentText(o4Mode ? "Stream HEVC 10 Mbps & telemetri USB-C aktif · ketuk untuk kembali" : "Wi-Fi, UDP & decoder video tetap tersambung · ketuk untuk kembali")
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Putuskan", stopPending).build())
                .setOngoing(true)
                .build();
        startForeground(7, notification);
        foregroundService = true;
    }

    public void log(String kind, String text) {
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            android.util.Log.d("Moontopia", "[" + kind + "] " + text);
        }
        String stamp = String.format(Locale.ROOT, "%tT", new Date());
        logVersion++;
        logs.add(stamp + " [" + kind + "] " + text);
        while (logs.size() > 600) logs.remove();
    }

    public String report() {
        NeoTelemetry measured = o4Mode ? (rcn3 == null ? null : rcn3.lastTelemetry()) : neo.telemetry();
        boolean fresh = measured != null && (o4Mode ? measured.fresh(NeoClient.now()) : measured.freshForControl(NeoClient.now()));
        NeoBattery energy = o4Mode ? (rcn3 == null ? null : rcn3.lastBattery()) : neo.battery();
        boolean battFresh = energy != null && energy.fresh(NeoClient.now());
        StringBuilder b = new StringBuilder("MOONTOPIA 1.0.13 Native (" + getPackageName() + ")\nAndroid: " + Build.VERSION.RELEASE + " / " + Build.MODEL
                + "\nMode: " + (demo ? "simulator" : (o4Mode ? "O4 RC-N3 FPV murni (tanpa Wi-Fi)" : (neo.openLoop() ? "Neo 1 Open-Loop (tanpa DJI Fly)" : "Neo 1 Wi-Fi ketat"))) + "\n");
        b.append("Gamepad: ").append(gamepadName.isEmpty() ? "tidak terdeteksi" : gamepadName).append('\n');
        b.append("Bluetooth: ").append(bleStatus).append('\n');
        b.append("Wi-Fi: ").append(wifiStatus).append(" · request=").append(wifi.active()).append(" · connected=").append(wifiNetwork != null).append('\n');
        b.append("UDP: linked=").append(neo.linked()).append(" · tx=").append(neo.tx()).append(" · rx=").append(neo.rx()).append(" · ageMs=").append(neo.age()).append(" · ackAgeMs=").append(neo.ackAge()).append('\n');
        b.append("WLM: negotiated=").append(neo.negotiated()).append(" · identityKnown=").append(neo.wlmIdentityKnown())
                .append(" · peerTriplet=").append(neo.wlmPeerTriplet().isEmpty() ? "-" : neo.wlmPeerTriplet())
                .append(" · openLoop=").append(neo.openLoop()).append(" · ").append(neo.phase()).append('\n');
        b.append("OSD: fresh=").append(fresh).append(" · startReason=").append(fresh ? String.format(Locale.ROOT, "0x%02X", measured.startReason) : "belum diukur");
        if (fresh) b.append(String.format(Locale.ROOT, " · alt=%.1fm · mode=0x%02X · motors=%s · raw51=0x%02X", measured.height, measured.mode, measured.motors, measured.noStartActionRaw));
        b.append('\n');
        b.append("Battery: ").append(battFresh ? energy.percent + "%" : "belum diterima").append('\n');
        b.append("Video UDP: ").append(neo.videoPackets()).append(" packets / ").append(neo.videoBytes()).append(" bytes / drops=").append(neo.videoDrops()).append('\n');
        b.append("Video Pipeline: ").append(neo.videoSummary()).append('\n');
        b.append("Transport: ").append(neo.transportSummary()).append('\n');
        b.append("AI People: ").append(aiSummary).append('\n');
        b.append("Decoder: ").append(decoderSummary).append('\n');
        b.append("RC-N3 USB-C Probe: ").append(rcn3 == null ? "tidak aktif" : rcn3.report()).append('\n');
        b.append("RX Census: ").append(neo.rxSummary()).append("\n\n");
        b.append("UI: ").append(uiTiming).append(" lowLatencyRequested=").append(previewWifi != null)
                .append(" wakeLockHeld=").append(sessionWake != null && sessionWake.isHeld())
                .append(" active=").append(neo.input.enabled()).append(" fresh=").append(neo.input.fresh(NeoClient.now())).append('\n');
        for (String line : logs) b.append(line).append('\n');
        return b.toString();
    }

    public JSONObject snapshot() { return snapshot(true); }

    public JSONObject snapshot(boolean detail) {
        JSONObject out = new JSONObject();
        try {
            long nowMs = NeoClient.now();
            boolean o4Active = o4Mode && rcn3 != null && rcn3.active();
            int step = neo.linked() ? 4 : (wifiNetwork != null || wifi.active()) ? 3 : (!password.isEmpty()) ? 2
                    : (devices.length() > 0 || bleStatus.contains("00/02") || bleStatus.contains("Mencari")) ? 1 : 0;
            out.put("mode", modeName()).put("o4Mode", o4Mode).put("o4Active", o4Active)
                    .put("step", step).put("enabled", !o4Mode && neo.input.enabled())
                    .put("linked", o4Mode ? o4Active : neo.linked()).put("openLoop", !o4Mode && neo.openLoop())
                    .put("forceLanding", !o4Mode && neo.forceLanding())
                    .put("gamepad", gamepadName);
            out.put("status", o4Mode ? (rcn3 == null ? status : rcn3.liveStatus()) : status)
                    .put("bleStatus", bleStatus).put("command", o4Mode ? "" : commandStatus).put("devices", devices)
                    .put("ssid", ssid).put("credentials", !password.isEmpty()).put("tx", neo.tx()).put("rx", neo.rx())
                    .put("age", demo ? -1 : (o4Mode ? (rcn3 == null ? -1 : rcn3.videoAgeMs()) : neo.age()))
                    .put("ackAge", demo || o4Mode ? -1 : neo.ackAge()).put("gain", gain);
            out.put("simFlying", simFlying).put("x", x).put("y", y).put("height", demo ? height : JSONObject.NULL)
                    .put("axes", new JSONArray(o4Mode && rcn3 != null && rcn3.lastSticks() != null
                            ? new double[]{rcn3.lastSticks().roll, rcn3.lastSticks().pitch, rcn3.lastSticks().throttle, rcn3.lastSticks().yaw}
                            : neo.input.sample(nowMs)));
            NeoTelemetry measured = o4Mode ? (rcn3 == null ? null : rcn3.lastTelemetry()) : neo.telemetry();
            boolean fresh = measured != null && (o4Mode ? measured.fresh(nowMs) : measured.freshForControl(nowMs));
            out.put("negotiated", !o4Mode && neo.negotiated()).put("ready", !o4Mode && neo.controlReady())
                    .put("phase", o4Mode ? (rcn3 == null ? "Colok RC-N3 USB-C" : rcn3.liveStatus()) : neo.phase())
                    .put("telemetryFresh", fresh);
            NeoBattery energy = o4Mode ? (rcn3 == null ? null : rcn3.lastBattery()) : neo.battery();
            boolean batteryFresh = energy != null && energy.fresh(nowMs);
            out.put("liveHeight", fresh ? measured.height : JSONObject.NULL)
                    .put("battery", batteryFresh ? energy.percent : JSONObject.NULL).put("batteryFresh", batteryFresh);
            out.put("startReason", fresh && !o4Mode ? measured.startReason : 0).put("motors", fresh && measured.motors);
            out.put("videoEnabled", o4Mode || neo.videoEnabled())
                    .put("videoPackets", o4Mode ? (rcn3 == null ? 0 : rcn3.videoPackets()) : neo.videoPackets())
                    .put("videoBytes", o4Mode ? (rcn3 == null ? 0 : rcn3.videoBytes()) : neo.videoBytes())
                    .put("videoDrops", o4Mode ? (rcn3 == null ? 0 : rcn3.videoDrops()) : neo.videoDrops())
                    .put("videoBootstrap", o4Mode ? (rcn3 != null && rcn3.bootstrapActive()) : neo.videoBootstrapActive());
            out.put("wifiStatus", wifiStatus).put("wifiRequest", wifi.active())
                    .put("wifiConnected", wifiNetwork != null).put("wifiDirectSupported", wifi.supported());
            out.put("rcn3Active", rcn3 != null && rcn3.active())
                    .put("rcn3ControlEnabled", rcn3ControlEnabled)
                    .put("rcn3AutoIdr", rcn3 == null || rcn3.autoIdrEnabled())
                    .put("rcn3AutoGdr", rcn3 == null || rcn3.autoGdrEnabled())
                    .put("rcn3Bootstrap", rcn3 != null && rcn3.bootstrapEnabled())
                    .put("rcn3Software", rcn3 == null || rcn3.softwareBootstrap())
                    .put("rcn3Config", rcn3 == null ? "" : rcn3.configSource())
                    .put("rcn3GdrStatus", rcn3 == null ? "" : rcn3.bootstrapStatus())
                    .put("rcn3Attempts", rcn3 == null ? 0 : rcn3.autoAttempts())
                    .put("rcn3Key", rcn3 != null && rcn3.hasKeyframe())
                    .put("rcn3IdrSent", rcn3 == null ? 0 : rcn3.idrRequestsSent())
                    .put("rcn3LastReply", rcn3 == null ? "" : rcn3.lastCamReply())
                    .put("o4Mbps", rcn3 == null ? 0.0 : rcn3.videoMbps())
                    .put("o4AccessUnits", rcn3 == null ? 0 : rcn3.videoAccessUnits())
                    .put("rcn3StickFrames", rcn3 == null ? 0 : rcn3.stickFrames())
                    .put("rcn3Sticks", (rcn3 != null && rcn3.lastSticks() != null)
                            ? ("Stik RC-N3: " + rcn3.lastSticks().compactLabel())
                            : "Stik RC-N3: menunggu paket 06/05 (gerakkan stik untuk uji)")
                    .put("rcn3Status", rcn3 == null ? "Belum terdeteksi" : rcn3.liveStatus());
            if (detail && (sentLog != logVersion || NeoClient.now() - logAt >= 1500)) {
                JSONArray tail = new JSONArray();
                int i = 0;
                for (String line : logs) if (i++ >= Math.max(0, logs.size() - 35)) tail.put(line);
                out.put("logs", tail);
                sentLog = logVersion;
                logAt = NeoClient.now();
            }
            if (!detail) sentLog = -1;
        } catch (JSONException ignored) {}
        return out;
    }

    @Override
    public void onDestroy() {
        tuneWifi(false);
        main.removeCallbacksAndMessages(null);
        joinSuggested = false;
        wifiRetries = WIFI_AUTO_RETRIES;
        wifi.cancel();
        neo.stop();
        ble.close();
        if (rcn3 != null) { rcn3.close(); rcn3 = null; }
        if (decoder != null) { decoder.close(); decoder = null; }
        if (sharedSurface != null) { try { sharedSurface.release(); } catch (Exception ignored) {} sharedSurface = null; }
        if (sharedSurfaceTexture != null) { try { sharedSurfaceTexture.release(); } catch (Exception ignored) {} sharedSurfaceTexture = null; }
        password = "";
        super.onDestroy();
    }
}
