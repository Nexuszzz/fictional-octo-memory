package id.zekken.moontopia;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbAccessory;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import id.zekken.moontopia.core.Duml;
import id.zekken.moontopia.core.HevcAccessUnitAssembler;
import id.zekken.moontopia.core.HevcStream;
import id.zekken.moontopia.core.NeoClient;
import id.zekken.moontopia.core.NeoTelemetry;
import id.zekken.moontopia.core.NeoBattery;
import id.zekken.moontopia.core.NeoWire;
import id.zekken.moontopia.core.O4AutoGdr;
import id.zekken.moontopia.core.O4KeyframeRequests;
import id.zekken.moontopia.core.RcN3Analyzer;
import id.zekken.moontopia.core.RcN3O4Protocol;
import id.zekken.moontopia.core.RcN3Sticks;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * DJI RC-N3 USB-C Android Open Accessory (AOA) bridge:
 * - In Wi-Fi / Simulator mode: strictly PASSIVE / READ-ONLY (0 bytes written; reads 06/05 physical sticks & census).
 * - In O4 FPV mode (`o4Mode = true`): demuxes `55 CC 4A 57` unencrypted ~10 Mbps HEVC Annex-B video straight into
 *   HevcStream/HevcDecoder, parses `03/43(0E->02)` OSD + `0D/02` Battery + `06/05` Sticks, and sends ONLY allowlisted
 *   live-view requests via 55 CC 49 57.
 */
public final class RcN3UsbProbe {
    public interface Listener {
        void status(String text);
        void log(String text);
        default void sticks(RcN3Sticks.Sample sample) {}
        default void video(HevcStream.Frame frame) {}
        default void videoReset() {}
        default void videoConfig(byte[] configuration) {}
        default void detached() {}
    }

    private static final String ACTION_USB_PERMISSION = "id.zekken.moontopia.RCN3_USB_PERMISSION";
    private final O4KeyframeRequests requests = new O4KeyframeRequests();
    private final O4AutoGdr autoGdr = new O4AutoGdr();

    private final Context context;
    private final UsbManager usbManager;
    private final Listener listener;
    private final RcN3Analyzer analyzer = new RcN3Analyzer();
    private final RcN3O4Protocol o4Protocol = new RcN3O4Protocol();
    private Duml.Stream o4CtrlStream;
    private volatile HevcStream o4Hevc;
    private volatile HevcAccessUnitAssembler o4Assembler;
    private volatile int session;
    private volatile boolean softwareBootstrap = true;
    private volatile byte[] wifiConfig;
    private volatile String configSource = "belum ada";
    private volatile boolean liveConfig;
    private volatile String bootstrapStatus = "";
    private final ExecutorService txExecutor = Executors.newSingleThreadExecutor(r -> new Thread(r, "moontopia-rcn3-tx"));
    private final AtomicInteger dumlSeq = new AtomicInteger(0x4100);

    private volatile boolean running;
    private volatile boolean o4Mode;
    private volatile boolean autoIdrEnabled = true;
    private volatile boolean bootstrapEnabled;
    private volatile byte[] cachedConfig;
    private volatile String accessoryMeta = "belum terdeteksi";
    private volatile String hostDeviceMeta = "none";
    private volatile String lastStatus = "Belum terdeteksi · colok kabel USB-C port atas RC-N3";
    private volatile String lastError = "";
    private volatile String lastCamReply = "";
    private volatile String lastO4Snapshot = "";
    private volatile long o4VideoBytes, o4VideoPackets, o4FirstVideoAt, o4LastVideoAt;
    private volatile long rateWindowAt, rateWindowBytes;
    private volatile double o4VideoMbps;
    private volatile long idrRequestsSent, idrTxErrors;
    private volatile ParcelFileDescriptor activePfd;
    private volatile FileOutputStream lazyOut;
    private volatile long lastOpenedAt;
    private volatile String activeAccessoryKey = "";
    private Thread readerThread;
    private boolean receiverRegistered;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String action = intent.getAction();
            if (ACTION_USB_PERMISSION.equals(action)) {
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                UsbAccessory acc = getAccessoryExtra(intent);
                if (granted && acc != null) {
                    listener.log("Izin USB AOA diberikan untuk " + describeAccessory(acc));
                    openAndRead(acc);
                } else {
                    setStatus("Izin USB AOA ditolak Android");
                    listener.log("Izin USB AOA ditolak atau accessory null");
                }
            } else if (UsbManager.ACTION_USB_ACCESSORY_DETACHED.equals(action)) {
                listener.log("Kabel USB-C AOA dicabut");
                stop("Kabel USB-C RC-N3 dicabut");
            } else if (UsbManager.ACTION_USB_ACCESSORY_ATTACHED.equals(action)) {
                UsbAccessory acc = getAccessoryExtra(intent);
                if (acc != null) {
                    listener.log("USB AOA terpasang: " + describeAccessory(acc));
                    requestOrOpen(acc);
                }
            }
        }
    };

    @SuppressWarnings("deprecation")
    private static UsbAccessory getAccessoryExtra(Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY, UsbAccessory.class);
        }
        return intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY);
    }

    public RcN3UsbProbe(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.usbManager = this.context.getSystemService(UsbManager.class);
        this.listener = listener;
        this.autoGdr.setEnabled(this.context.getSharedPreferences("moontopia_o4", 0).getBoolean("auto_gdr", true));
        createVideoPipeline();
        this.analyzer.onSticks(listener::sticks);
        registerReceiver();
    }

    private void createVideoPipeline() {
        o4CtrlStream = new Duml.Stream();
        o4Hevc = new HevcStream(frame -> {
            if (!o4Mode || !running) return;
            if (frame.keyframe) {
                bootstrapEnabled = false;
                bootstrapStatus = "";
                listener.log("Keyframe O4 diteruskan · AU=" + o4Assembler.accessUnits + " · " + configSource);
            }
            listener.video(frame);
        }, true);
        o4Assembler = new HevcAccessUnitAssembler(o4Hevc);
        o4Assembler.onLiveConfiguration(this::liveConfiguration);
        liveConfig = false;
        bootstrapStatus = "";
        byte[] seed = cachedConfig != null ? cachedConfig : wifiConfig;
        if (seed != null) o4Hevc.seedConfiguration(seed);
        configSource = cachedConfig != null ? "cache O4"
                : wifiConfig != null ? "cache Wi-Fi lama · kecocokan belum diketahui" : "belum ada";
    }

    private void liveConfiguration(byte[] cfg) {
        if (cfg.length > 2048 || HevcStream.dimensions(cfg) == null) {
            listener.log("Konfigurasi HEVC O4 tidak dapat divalidasi");
            return;
        }
        if (liveConfig && Arrays.equals(cachedConfig, cfg)) return;
        boolean changed = !Arrays.equals(o4Hevc.exportConfiguration(), cfg);
        if (changed && o4Hevc.bootstrapActive()) {
            o4Hevc.setBootstrapEnabled(false);
            listener.videoReset();
            o4Hevc.setBootstrapEnabled(bootstrapEnabled);
        }
        liveConfig = true;
        configSource = "O4 langsung";
        if (wifiConfig != null) {
            configSource += Arrays.equals(wifiConfig, cfg) ? " · sama dengan cache Wi-Fi" : " · byte berbeda dari cache Wi-Fi";
        }
        listener.log("VPS/SPS/PPS diterima · " + configSource);
        cachedConfig = cfg.clone();
        listener.videoConfig(cfg);
    }

    private void registerReceiver() {
        if (receiverRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_USB_PERMISSION);
        filter.addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED);
        filter.addAction(UsbManager.ACTION_USB_ACCESSORY_ATTACHED);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
            receiverRegistered = true;
        } catch (RuntimeException e) {
            lastError = "registerReceiver: " + e.getClass().getSimpleName();
        }
    }

    public boolean active() { return running; }
    public boolean o4Mode() { return o4Mode; }
    public boolean autoIdrEnabled() { return autoIdrEnabled; }
    public boolean autoGdrEnabled() { return autoGdr.isEnabled(); }
    public boolean bootstrapEnabled() { return bootstrapEnabled; }
    public boolean bootstrapActive() { return o4Hevc.bootstrapActive(); }
    public boolean hasKeyframe() { return o4Hevc.hasReceivedKeyframe(); }
    public boolean hasConfig() { return o4Hevc.configured(); }
    public boolean awaitingKeyframe() { return o4Hevc.waiting(); }
    public long videoBytes() { return o4VideoBytes; }
    public long videoPackets() { return o4VideoPackets; }
    public long videoAccessUnits() { return o4Assembler.accessUnits; }
    public long videoDrops() { return o4Assembler.droppedOversize; }
    public long idrRequestsSent() { return idrRequestsSent; }
    public String lastCamReply() { return lastCamReply; }
    public double videoMbps() {
        long age = videoAgeMs();
        return (running && age >= 0 && age <= 2000) ? o4VideoMbps : 0.0;
    }
    public long videoAgeMs() {
        long at = o4LastVideoAt;
        return at == 0 ? -1 : Math.max(0, NeoClient.now() - at);
    }
    public NeoTelemetry lastTelemetry() { return analyzer.lastTelemetry(); }
    public NeoBattery lastBattery() { return analyzer.lastBattery(); }
    public RcN3Sticks.Sample lastSticks() { return analyzer.lastSticks(); }
    public long stickFrames() { return analyzer.stickFrames(); }
    public String status() { return lastStatus; }

    public void seedVideoConfig(byte[] o4, byte[] wifi) {
        cachedConfig = o4;
        wifiConfig = wifi;
    }

    public String configSource() { return configSource; }
    public String bootstrapStatus() { return bootstrapStatus; }
    public boolean softwareBootstrap() { return softwareBootstrap; }
    public int autoAttempts() { return requests.attempts(); }

    public void setSoftwareBootstrap(boolean software) {
        if (!o4Mode || software == softwareBootstrap) return;
        if (bootstrapEnabled) setBootstrapEnabled(false);
        softwareBootstrap = software;
    }

    public void displayState(boolean live) {
        if (o4Mode && running) requests.display(live, NeoClient.now());
    }

    public synchronized void setO4Mode(boolean enabled) {
        if (o4Mode == enabled) return;
        if (o4Mode) snapshotO4IfPopulated();
        o4Mode = enabled;
        resetO4Pipeline();
        if (enabled) {
            listener.log("Mode FPV O4 RC-N3 aktif · video 0x574A + OSD/Baterai 0x5749 (0 perintah terbang dikirim)");
        } else {
            o4Hevc.setBootstrapEnabled(false);
            closeLazyOut();
            listener.log("Kembali ke mode pasif RC-N3 (0 byte dikirim ke RC-N3)");
        }
    }

    public void setAutoIdrEnabled(boolean enabled) {
        autoIdrEnabled = enabled;
        if (enabled) requests.restartAuto();
        listener.log(enabled ? "Auto IDR 08/72 aktif" : "Auto IDR nonaktif");
    }

    public void setAutoGdrEnabled(boolean enabled) {
        autoGdr.setEnabled(enabled);
        context.getSharedPreferences("moontopia_o4", 0).edit().putBoolean("auto_gdr", enabled).apply();
        listener.log(enabled ? "Auto-GDR O4 aktif (<1 dtk saat colok USB-C)" : "Auto-GDR O4 nonaktif (tunggu IDR asli / manual)");
        if (enabled && o4Mode && running) {
            synchronized (o4Protocol) {
                maybeAutoGdr(NeoClient.now());
            }
        }
    }

    public void setBootstrapEnabled(boolean enabled) {
        if (!o4Mode || !running) return;
        autoGdr.onManualBootstrap(enabled);
        applyBootstrap(enabled, false);
    }

    private void maybeAutoGdr(long now) {
        if (!o4Mode || !running || bootstrapEnabled) return;
        if (autoGdr.shouldTrigger(now, o4FirstVideoAt, o4LastVideoAt, hasConfig(), hasKeyframe(), o4Hevc.bootstrapActive())) {
            applyBootstrap(true, true);
        }
    }

    private void applyBootstrap(boolean enabled, boolean automatic) {
        synchronized (o4Protocol) {
            if (!o4Mode || !running || enabled == bootstrapEnabled) return;
            if (enabled && (!hasConfig() || hasKeyframe())) {
                bootstrapStatus = hasKeyframe() ? "Keyframe sudah diterima" : "VPS/SPS/PPS belum tersedia";
                if (!automatic) listener.log(bootstrapStatus);
                return;
            }
            boolean wasActive = o4Hevc.bootstrapActive();
            bootstrapEnabled = enabled;
            o4Hevc.setBootstrapEnabled(enabled);
            bootstrapStatus = enabled
                    ? (automatic ? "Auto-GDR " : "GDR ") + (softwareBootstrap ? "software" : "sistem") + " · " + configSource
                    : "";
            if (!enabled && wasActive) listener.videoReset();
            listener.log(enabled ? bootstrapStatus : "GDR dimatikan");
        }
    }

    public void bootstrapFailed(String message) {
        if (!o4Mode || !running || !bootstrapEnabled || hasKeyframe()) return;
        autoGdr.onBootstrapFailed();
        applyBootstrap(false, false);
        bootstrapStatus = "GDR gagal · " + message;
        listener.log(bootstrapStatus);
    }

    private String videoDiagnostics() {
        return " · IRAP raw=" + o4Protocol.rawKeyHeaders + " assembled=" + o4Assembler.keyNals
                + " resyncBytes=" + o4Protocol.resyncBytes + " liveVPS/SPS/PPS="
                + o4Assembler.vpsCount + "/" + o4Assembler.spsCount + "/" + o4Assembler.ppsCount
                + " cfgSource=" + configSource + " softwareGDR=" + softwareBootstrap
                + " " + autoGdr.summary()
                + " " + bootstrapStatus + " · " + requests.summary();
    }

    private void snapshotO4IfPopulated() {
        if (o4VideoPackets == 0 && o4Assembler.accessUnits == 0) return;
        lastO4Snapshot = String.format(Locale.ROOT,
                "o4Pkt=%d o4AU=%d o4Nals=%d o4Drop=%d txIdr=%d txErr=%d · o4Hevc=[%s]%s\n  Last O4 Stream: %s",
                o4VideoPackets, o4Assembler.accessUnits, o4Assembler.nalsSeen, o4Assembler.droppedOversize,
                idrRequestsSent, idrTxErrors, o4Hevc.summary(),
                videoDiagnostics(),
                analyzer.report());
    }

    private void resetO4Pipeline() {
        synchronized (o4Protocol) {
            session++;
            o4Protocol.reset();
            requests.reset();
            autoGdr.resetSession();
            idrRequestsSent = idrTxErrors = 0;
            o4VideoBytes = o4VideoPackets = o4FirstVideoAt = o4LastVideoAt = 0;
            rateWindowAt = rateWindowBytes = 0;
            o4VideoMbps = 0.0;
            lastCamReply = "";
            bootstrapEnabled = false;
            createVideoPipeline();
            listener.videoReset();
        }
    }

    public void requestIdrManual() { requestIdrManual("link"); }

    public void requestIdrManual(String route) {
        if (!o4Mode || !running) return;
        if ("eb".equals(route)) {
            sendVideoRequest(NeoWire.cameraFeedEb(nextSeq()), false);
        } else if ("fd".equals(route)) {
            for (byte[] packet : NeoWire.liveViewParams(this::nextSeq)) sendVideoRequest(packet, false);
        } else if ("link".equals(route)) {
            sendVideoRequest(requests.manual(NeoClient.now(), nextSeq()), false);
        }
    }

    public void requestIdrIfNeeded() {
        if (!o4Mode || !running || !autoIdrEnabled) return;
        long now = NeoClient.now();
        if (requests.shouldAutoSendParams(now, o4FirstVideoAt, o4LastVideoAt, hasConfig(), hasKeyframe())) {
            listener.log("Auto O4 · mengirim 3 parameter kamera 09/FD (memicu VPS/SPS/PPS + IDR)");
            for (byte[] p : NeoWire.liveViewParams(this::nextSeq)) sendVideoRequest(p, true);
        }
        byte[] packet = requests.automatic(now, o4FirstVideoAt, o4LastVideoAt, this::nextSeq);
        if (packet != null) sendVideoRequest(packet, true);
    }

    private int nextSeq() { return dumlSeq.incrementAndGet() & 0xffff; }

    private void sendVideoRequest(byte[] duml, boolean automatic) {
        final int expectedSession = session;
        final byte[] env;
        try {
            env = RcN3O4Protocol.encodeControlEnvelope(duml);
        } catch (IllegalArgumentException blocked) {
            listener.log("TX O4 diblokir pengaman: " + blocked.getMessage());
            return;
        }
        final ParcelFileDescriptor pfd = activePfd;
        if (pfd == null || !running || !o4Mode) return;
        Duml.Packet packet = Duml.parse(duml).get(0);
        String label = String.format(Locale.ROOT, "%s %02X/%02X ke %02X seq=%d data=%s",
                automatic ? "Auto #" + requests.attempts() : "Manual",
                packet.set, packet.id, packet.receiver, packet.seq, Duml.hex(packet.payload));
        txExecutor.execute(() -> {
            if (!running || !o4Mode || activePfd != pfd || expectedSession != session) return;
            try {
                FileOutputStream out = ensureOut(pfd);
                if (out == null || expectedSession != session || (automatic && !autoIdrEnabled)) return;
                requests.sending(packet, NeoClient.now());
                out.write(env);
                out.flush();
                if (expectedSession != session) return;
                idrRequestsSent++;
                listener.log("TX O4 " + label + " terkirim (" + env.length + "B via 55CC 0x5749)");
            } catch (IOException e) {
                if (expectedSession != session || activePfd != pfd) return;
                idrTxErrors++;
                closeLazyOut();
                listener.log("TX O4 " + label + " gagal: " + e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : ""));
            }
        });
    }

    private synchronized FileOutputStream ensureOut(ParcelFileDescriptor pfd) {
        if (activePfd != pfd || !running || !o4Mode) return null;
        if (lazyOut == null) {
            lazyOut = new FileOutputStream(pfd.getFileDescriptor());
        }
        return lazyOut;
    }

    private synchronized void closeLazyOut() {
        FileOutputStream out = lazyOut;
        lazyOut = null;
        if (out != null) {
            try { out.close(); } catch (IOException ignored) {}
        }
    }

    public void handleIntent(Intent intent) {
        if (intent == null) return;
        if (UsbManager.ACTION_USB_ACCESSORY_ATTACHED.equals(intent.getAction())) {
            UsbAccessory acc = getAccessoryExtra(intent);
            if (acc != null) {
                if (isAlreadyReadingSameAccessory(acc)) {
                    listener.log("Intent AOA dilewati (koneksi USB-C RC-N3 sudah aktif)");
                    return;
                }
                listener.log("Intent AOA diterima: " + describeAccessory(acc));
                requestOrOpen(acc);
            }
        }
    }

    private synchronized boolean isAlreadyReadingSameAccessory(UsbAccessory acc) {
        if (!running || activePfd == null || acc == null) return false;
        String key = describeAccessory(acc);
        return key.equals(activeAccessoryKey) && (NeoClient.now() - lastOpenedAt < 4000 || o4VideoPackets > 0 || analyzer.chunks() > 0);
    }

    public synchronized void scanAndStart() {
        if (usbManager == null) {
            setStatus("UsbManager Android tidak tersedia");
            return;
        }
        inventoryHostDevices();
        UsbAccessory[] list = usbManager.getAccessoryList();
        if (list == null || list.length == 0) {
            accessoryMeta = "none";
            if (!"none".equals(hostDeviceMeta)) {
                setStatus("Terdeteksi mode USB Host (bukan AOA) · cek port USB-C ATAS RC-N3 & matikan DJI Fly");
                listener.log("AOA kosong, tetapi USB Host melihat: " + hostDeviceMeta);
            } else {
                setStatus("Belum ada RC-N3 USB-C · pakai port atas RC-N3 & tutup/Force Stop DJI Fly");
                listener.log("Scan USB-C: accessoryList=0, hostDevices=0");
            }
            return;
        }
        UsbAccessory chosen = list[0];
        for (UsbAccessory acc : list) {
            String m = acc.getManufacturer() == null ? "" : acc.getManufacturer();
            String mod = acc.getModel() == null ? "" : acc.getModel();
            if (m.toUpperCase(Locale.ROOT).contains("DJI") || mod.toLowerCase(Locale.ROOT).contains("logiclink")) {
                chosen = acc;
                break;
            }
        }
        if (isAlreadyReadingSameAccessory(chosen)) {
            listener.log("Scan USB-C: RC-N3 sudah aktif, mempertahankan sesi");
            return;
        }
        listener.log("Ditemukan " + list.length + " AOA accessory · memilih " + describeAccessory(chosen));
        requestOrOpen(chosen);
    }

    private void inventoryHostDevices() {
        Map<String, UsbDevice> devices = usbManager.getDeviceList();
        if (devices == null || devices.isEmpty()) {
            hostDeviceMeta = "none";
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (UsbDevice d : devices.values()) {
            if (sb.length() > 0) sb.append(" | ");
            sb.append(String.format(Locale.ROOT, "vid=%04X pid=%04X cls=%d ifaces=%d(",
                    d.getVendorId(), d.getProductId(), d.getDeviceClass(), d.getInterfaceCount()));
            for (int i = 0; i < d.getInterfaceCount(); i++) {
                UsbInterface iface = d.getInterface(i);
                if (i > 0) sb.append(',');
                sb.append(String.format(Locale.ROOT, "if%d:%02X/%02X/%02X[",
                        iface.getId(), iface.getInterfaceClass(), iface.getInterfaceSubclass(), iface.getInterfaceProtocol()));
                for (int e = 0; e < iface.getEndpointCount(); e++) {
                    UsbEndpoint ep = iface.getEndpoint(e);
                    if (e > 0) sb.append(';');
                    String dir = ep.getDirection() == UsbConstants.USB_DIR_IN ? "IN" : "OUT";
                    sb.append(String.format(Locale.ROOT, "%02X:%s:%d", ep.getAddress(), dir, ep.getType()));
                }
                sb.append(']');
            }
            sb.append(')');
        }
        hostDeviceMeta = sb.toString();
    }

    private void requestOrOpen(UsbAccessory acc) {
        accessoryMeta = describeAccessory(acc);
        if (usbManager.hasPermission(acc)) {
            openAndRead(acc);
        } else {
            setStatus("Meminta izin USB AOA Android untuk " + safeStr(acc.getModel()) + "…");
            listener.log("Meminta izin USB AOA: " + accessoryMeta);
            Intent permIntent = new Intent(ACTION_USB_PERMISSION).setPackage(context.getPackageName());
            int flags = Build.VERSION.SDK_INT >= 31
                    ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE)
                    : PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent pi = PendingIntent.getBroadcast(context, 0, permIntent, flags);
            usbManager.requestPermission(acc, pi);
        }
    }

    private synchronized void openAndRead(UsbAccessory acc) {
        if (isAlreadyReadingSameAccessory(acc)) return;
        stopInternal();
        if (o4Mode) snapshotO4IfPopulated();
        accessoryMeta = describeAccessory(acc);
        activeAccessoryKey = accessoryMeta;
        lastOpenedAt = NeoClient.now();
        lastError = "";
        analyzer.reset();
        resetO4Pipeline();
        ParcelFileDescriptor pfd;
        try {
            pfd = usbManager.openAccessory(acc);
        } catch (RuntimeException e) {
            lastError = "openAccessory: " + e.getClass().getSimpleName();
            setStatus("Gagal membuka USB AOA (" + e.getClass().getSimpleName() + ")");
            listener.log(lastError);
            return;
        }
        if (pfd == null) {
            lastError = "openAccessory returned null";
            setStatus("openAccessory gagal (null) · pastikan DJI Fly sudah Force Stop lalu colok ulang");
            listener.log(lastError);
            return;
        }
        startReader(pfd, safeStr(acc.getManufacturer()) + " / " + safeStr(acc.getModel()));
    }

    synchronized void startReader(ParcelFileDescriptor pfd, String device) {
        if (running || activePfd != null) throw new IllegalStateException("USB reader already active");
        activePfd = pfd;
        running = true;
        setStatus((o4Mode ? "O4 FPV aktif: " : "AOA Baca-Saja aktif: ") + device);
        listener.log((o4Mode ? "AOA dibuka (Mode O4 FPV · hanya permintaan video): " : "AOA dibuka (READ-ONLY, 0 byte dikirim): ") + accessoryMeta);

        readerThread = new Thread(() -> readLoop(pfd), "moontopia-rcn3-aoa");
        readerThread.setDaemon(true);
        readerThread.start();
    }

    private void readLoop(ParcelFileDescriptor pfd) {
        byte[] buffer = new byte[16384];
        long lastProgressLog = 0;
        boolean loggedFirst = false;
        final RcN3O4Protocol.Sink o4Sink = new RcN3O4Protocol.Sink() {
            public void control(byte[] dumlBytes, long nowMs) {
                for (int offset = 0; offset < dumlBytes.length; offset += 65536) {
                    byte[] part = dumlBytes.length <= 65536 ? dumlBytes :
                            Arrays.copyOfRange(dumlBytes, offset, Math.min(offset + 65536, dumlBytes.length));
                    for (Duml.Packet p : o4CtrlStream.feed(part)) {
                        if (p.set == 2 && p.id == 0x80) requests.observeCamera(p);
                        logVideoReply(p, nowMs);
                        if (p.set == 0x51 && p.id == 1) {
                            for (Duml.Packet inner : Duml.parse(p.payload)) logVideoReply(inner, nowMs);
                        }
                    }
                }
            }
            public void video(byte[] hevcBytes, long nowMs) {
                o4VideoPackets++;
                o4VideoBytes += hevcBytes.length;
                if (o4FirstVideoAt == 0) o4FirstVideoAt = nowMs;
                o4LastVideoAt = nowMs;
                if (rateWindowAt == 0) rateWindowAt = nowMs;
                rateWindowBytes += hevcBytes.length;
                long dt = nowMs - rateWindowAt;
                if (dt >= 500) {
                    o4VideoMbps = (rateWindowBytes * 8.0) / (dt * 1000.0);
                    rateWindowAt = nowMs;
                    rateWindowBytes = 0;
                }
                o4Assembler.feed(hevcBytes, nowMs);
            }
        };
        try (FileInputStream in = new FileInputStream(pfd.getFileDescriptor())) {
            while (running) {
                int n = in.read(buffer);
                if (n < 0) {
                    listener.log("Stream USB AOA berakhir (EOF)");
                    break;
                }
                if (n == 0) continue;
                if (!running || activePfd != pfd) break;
                long now = NeoClient.now();
                analyzer.feed(buffer, n, now);
                if (o4Mode) {
                    synchronized (o4Protocol) {
                        if (!o4Mode || activePfd != pfd) continue;
                        o4Protocol.feed(buffer, n, now, o4Sink);
                        maybeAutoGdr(now);
                        requestIdrIfNeeded();
                    }
                }
                if (!loggedFirst) {
                    loggedFirst = true;
                    listener.log("Data USB-C pertama masuk (" + n + " byte) · " + analyzer.compactStatus());
                    setStatus(liveStatus());
                    lastProgressLog = now;
                } else if (now - lastProgressLog >= 3000) {
                    lastProgressLog = now;
                    String compact = analyzer.compactStatus();
                    setStatus(liveStatus());
                    listener.log("Progress USB-C: " + compact + (o4Mode ? String.format(Locale.ROOT, " · O4=%.1fMbps aus=%d key=%s", o4VideoMbps, o4Assembler.accessUnits, o4Hevc.hasReceivedKeyframe()) : ""));
                }
            }
        } catch (IOException e) {
            if (running && activePfd == pfd) {
                lastError = "read: " + e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
                listener.log("Baca USB AOA berhenti: " + lastError);
            }
        } finally {
            boolean wasRunning = false;
            synchronized (this) {
                if (activePfd == pfd) {
                    wasRunning = running;
                    running = false;
                    closeLazyOut();
                    try { pfd.close(); } catch (IOException ignored) {}
                    activePfd = null;
                }
            }
            if (wasRunning) {
                setStatus("Koneksi USB-C berhenti · " + analyzer.compactStatus());
                listener.detached();
            }
        }
    }

    private void logVideoReply(Duml.Packet p, long now) {
        String result = requests.reply(p, now);
        if (result == null) return;
        lastCamReply = result;
        listener.log("Balasan video O4 " + result);
    }

    private void stopInternal() {
        running = false;
        activeAccessoryKey = "";
        closeLazyOut();
        ParcelFileDescriptor pfd = activePfd;
        activePfd = null;
        if (pfd != null) {
            try { pfd.close(); } catch (IOException ignored) {}
        }
        Thread t = readerThread;
        readerThread = null;
        if (t != null) t.interrupt();
    }

    public synchronized void stop(String reason) {
        stopInternal();
        String msg = (reason == null || reason.isEmpty())
                ? ("USB-C dihentikan · " + analyzer.compactStatus())
                : (reason + " · " + analyzer.compactStatus());
        setStatus(msg);
        listener.detached();
    }

    public synchronized void close() {
        stopInternal();
        txExecutor.shutdownNow();
        if (receiverRegistered) {
            try { context.unregisterReceiver(receiver); } catch (RuntimeException ignored) {}
            receiverRegistered = false;
        }
    }

    private void setStatus(String text) {
        lastStatus = text;
        listener.status(text);
    }

    private static String safeStr(String s) {
        return (s == null || s.isEmpty()) ? "-" : s;
    }

    private static String describeAccessory(UsbAccessory acc) {
        int serialLen = acc.getSerial() == null ? 0 : acc.getSerial().length();
        return String.format(Locale.ROOT, "mfg=%s model=%s desc=%s ver=%s serialLen=%d",
                safeStr(acc.getManufacturer()), safeStr(acc.getModel()),
                safeStr(acc.getDescription()), safeStr(acc.getVersion()), serialLen);
    }

    public String liveStatus() {
        if (running) {
            if (o4Mode) {
                return String.format(Locale.ROOT, "O4 aktif · %.1f Mbps · %d AU · %s",
                        videoMbps(), o4Assembler.accessUnits,
                        o4Hevc.waiting() ? (hasConfig() ? "menunggu IDR" : "menunggu VPS/SPS/PPS")
                                : (o4Hevc.bootstrapActive() ? "GDR · tanpa IDR" : "keyframe diterima"));
            }
            return "AOA aktif · " + analyzer.compactStatus();
        }
        return lastStatus;
    }

    public String report() {
        StringBuilder b = new StringBuilder();
        b.append("active=").append(running)
                .append(" o4Mode=").append(o4Mode)
                .append(" autoIdr=").append(autoIdrEnabled)
                .append(" bootstrap=").append(bootstrapEnabled)
                .append(" txIdr=").append(idrRequestsSent)
                .append(" txErr=").append(idrTxErrors)
                .append(String.format(Locale.ROOT, " o4Mbps=%.2f o4Pkt=%d o4AU=%d o4Nals=%d o4Drop=%d",
                        videoMbps(), o4VideoPackets, o4Assembler.accessUnits, o4Assembler.nalsSeen, o4Assembler.droppedOversize))
                .append(" · o4Hevc=[").append(o4Hevc.summary()).append(']')
                .append(videoDiagnostics())
                .append(" · accessory=[").append(accessoryMeta).append(']')
                .append(" · hostDevices=[").append(hostDeviceMeta).append(']');
        if (!lastError.isEmpty()) b.append(" · lastErr=").append(lastError);
        if (!lastO4Snapshot.isEmpty()) b.append("\n  Saved O4 Session: ").append(lastO4Snapshot);
        b.append("\n  RC-N3 Stream: ").append(analyzer.report());
        return b.toString();
    }
}
