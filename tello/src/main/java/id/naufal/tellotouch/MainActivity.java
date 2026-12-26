package id.naufal.tellotouch;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import id.naufal.tellotouch.ai.PeoplePipeline;
import id.naufal.tellotouch.ai.PeopleResult;
import id.naufal.tellotouch.ai.PersonAlertPolicy;
import id.naufal.tellotouch.ai.PersonSound;
import id.naufal.tellotouch.core.ControlSession;
import id.naufal.tellotouch.core.FlightPolicy;
import id.naufal.tellotouch.core.InputState;
import id.naufal.tellotouch.core.OfflineTransport;
import id.naufal.tellotouch.core.SimTransport;
import id.naufal.tellotouch.core.Telemetry;
import id.naufal.tellotouch.net.UdpTransport;
import id.naufal.tellotouch.fpv.FpvTransport;
import id.naufal.tellotouch.ui.FlightView;
import id.naufal.tellotouch.ui.FpvButton;
import id.skom.drone.share.ShareDialog;
import id.skom.drone.share.ShareLink;
import id.skom.drone.share.ShareOverlay;
import id.naufal.tellotouch.ui.HoldKey;
import id.naufal.tellotouch.ui.Theme;
import id.naufal.tellotouch.video.TelloVideo;
import id.naufal.tellotouch.video.PreviewLayout;
import id.naufal.tellotouch.media.GalleryFile;
import id.naufal.tellotouch.media.MediaController;
import java.util.ArrayList;
import java.util.List;

public final class MainActivity extends Activity {
    private ControlSession session;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<HoldKey> keys = new ArrayList<>();
    private Button arm, takeoff, land, mode, connect, ai, sound, mic, followButton, followDistance, panelRecord;
    private TextView recState; private long recordingSince;
    /** Follow-me: fed by the person boxes (real AI or the simulated person) and yaw telemetry; driven by the 20 Hz loop. */
    private final id.naufal.tellotouch.core.FollowController follow = new id.naufal.tellotouch.core.FollowController();
    private final ControlSession.Autopilot followPilot = new ControlSession.Autopilot() {
        public id.naufal.tellotouch.core.Rc command(long now) { return follow.command(now); }
        public void cancelled(String reason) { follow.stop(reason); if (reason != null) session.policy.message(reason); handler.post(() -> updateStatus()); }
    };
    private id.naufal.tellotouch.core.SimPeople simPeople; private boolean simPersonOn; private String followShown;
    /** VGPS / RTH (1.15.0): position from the drone's VPS (protocol FPV or simulator); phone GPS + compass only for the map sync. */
    private VgpsSensors vgpsSensors; private boolean vgpsSensorsWanted, rthLand, simField; private int rthMinCm; private String vgpsShown;
    private Button rthButton, vgpsHome, vgpsGps, vgpsSync, vgpsMission, vgpsGeoMission, vgpsRthLand, vgpsRthHeight, vgpsSimField, vgpsMap;
    private TextView vgpsStatus; private LinearLayout vgpsSettings; private long vgpsSavedAt;
    private static final int REQUEST_LOCATION = 42;
    private static final int[] RTH_HEIGHTS_CM = {0, 200, 300, 500};
    private id.naufal.tellotouch.voice.VoiceControl voice;
    /** User's mic choice; listening additionally requires the screen in the foreground. Off at every launch. */
    private boolean voiceWanted;
    private static final int REQUEST_MIC = 41;
    private PersonSound personSound;
    private PeopleResult latestPeople;
    private boolean soundEnabled;
    private TextView note, link;
    private FlightView flightView;
    private SurfaceView texture;
    private FrameLayout videoFeed, stage;
    private FrameLayout leftPad, rightPad;
    private LinearLayout mediaQuick, mediaPanel, flightActions, identity, speedEditor, connectionSettings, speedPresets;
    private ScrollView settingsPanel;
    private Button menuButton, mediaMore, padHover, emergencyButton, slow, normal, custom, applySpeed;
    private TextView speedValue, settingsHeading;
    private Button settingsHelp;
    private SeekBar speedSlider;
    private int customSpeed = 60, draftSpeed = 60;
    private boolean customSelected;
    private TextView leftHint, rightHint;
    private int insetLeft, insetRight, insetBottom;
    private PeoplePipeline people;
    private MediaController media;
    private Button captureMode, photo, record, gallery, annotatedProfile, viewport;
    private LinearLayout previewSettings;
    private PreviewLayout.Mode previewMode = PreviewLayout.Mode.FILL;
    /** Lancar: keep decoding through Wi-Fi packet loss. Bersih: 1.8.2 behaviour, wait for a clean keyframe. */
    private boolean smoothVideo = true;
    private Button videoRecovery, bitrateButton;
    /** Experimental low-level ("FPV") protocol: keyframe requests, bitrate, VPS status. */
    private boolean fpvProtocol;
    private FpvTransport fpvTransport;
    private int fpvBitrate;
    private long nextVideoRestart;
    private TextView mediaStatus;
    private long lastTextureFrame;
    private int videoWidth = 960, videoHeight = 720;
    private TelloVideo video;
    private Surface surface;
    private Network droneNetwork;
    private boolean resumed, focused, selectedReal;
    private int uiTicks;
    private final java.util.Set<Integer> keyboardDown = new java.util.HashSet<>();
    private final Runnable render = new Runnable() {
        public void run() {
            if (!resumed) return;
            if (focused) session.heartbeat();
            if (video != null && focused && session.policy.sdkReady() && !session.connecting()) {
                String refresh = video.pollStreamRefresh();
                if (refresh != null && session.refreshVideo() && media != null) media.message("Memulihkan stream kamera…");
                if (!video.running() && droneNetwork != null && surface != null && surface.isValid()
                        && SystemClock.elapsedRealtime() >= nextVideoRestart) {
                    // 1.8.5: rebuild the local receiver only; the drone's stream keeps running (no streamoff).
                    nextVideoRestart=SystemClock.elapsedRealtime()+3000;stopVideo(false);startVideo();
                }
            }
            if (video != null && (videoWidth != video.width() || videoHeight != video.height())) {
                videoWidth = video.width(); videoHeight = video.height();
                videoAspect(videoFeed.getWidth(), videoFeed.getHeight());
            }
            if (video != null && video.lastFrame() > lastTextureFrame) {
                lastTextureFrame = video.lastFrame();
                if (media != null) media.frame(surface, videoWidth, videoHeight, lastTextureFrame, video.fps(), video.queueLatencyMs());
            }
            tickSimPerson(); tickFollow(); tickVgps(); tickRecordState();
            flightView.postInvalidateOnAnimation();
            if (media != null) media.tick(lastTextureFrame);
            updatePersonSound();
            if (++uiTicks % 4 == 0) { updateStatus(); updateWifiLock(); }
            logVideoStats();
            handler.postDelayed(this, 33);
        }
    };
    private Button shareButton;
    /** The live camera for people far away. It only reads the picture on this screen; it cannot reach the flight controls. */
    private final ShareLink.Source shareSource = new ShareLink.Source() {
        @Override public Surface surface() { return surface; }
        @Override public int width() { return videoWidth; }
        @Override public int height() { return videoHeight; }
        @Override public long frame() { return video == null ? 0 : video.frames(); }
        @Override public long age() { return video == null || video.lastFrame() == 0 ? Long.MAX_VALUE : SystemClock.elapsedRealtime() - video.lastFrame(); }
        @Override public void state(org.json.JSONObject out) throws org.json.JSONException {
            Telemetry t = session.policy.telemetry();
            out.put("airborne", session.policy.phase() != FlightPolicy.Phase.GROUNDED).put("mode", "flown by hand");
            if (video != null) out.put("fps", video.fps());
            if (t != null && t.fresh(SystemClock.elapsedRealtime())) out.put("battery", t.battery()).put("height", t.heightCm());
        }
        @Override public void area(View overlay, android.graphics.RectF out) {
            int[] at = new int[2], from = new int[2]; texture.getLocationInWindow(at); overlay.getLocationInWindow(from);
            out.set(at[0] - from[0], at[1] - from[1], at[0] - from[0] + texture.getWidth(), at[1] - from[1] + texture.getHeight());
        }
    };
    private void shareCamera() {
        ShareLink link = ShareLink.get(this);
        if (session.simulator() && !link.sharing()) { media.message("Simulator tidak punya kamera. Pilih Tello asli dulu."); return; }
        if (session.policy.phase() == FlightPolicy.Phase.GROUNDED) { ShareDialog.open(this, "tello"); return; }
        String problem = link.toggle("tello"); // in the air a dialog would take the focus away from the controls
        media.message(problem == null ? link.summary() : "Mendarat dulu untuk mengisi alamat server dan token");
    }
    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    /**
     * Dipanggil Android saat kokpit DJI Tello (:tello) dibuka.
     * Menyiapkan sesi kendali, preferensi kecepatan/suara, perintah suara Vosk, antarmuka dari activity_tello_main.xml,
     * serta pipeline AI deteksi orang LiteRT dan perekam media.
     */
    @Override public void onCreate(Bundle state) {
        super.onCreate(state); session = ((TelloApplication) getApplication()).session; selectedReal = !session.simulator();
        previewMode=PreviewLayout.Mode.read(getPreferences(MODE_PRIVATE).getString("preview_layout","FILL"));
        smoothVideo=getPreferences(MODE_PRIVATE).getBoolean("video_smooth",true);
        fpvBitrate=Math.max(0,Math.min(5,getPreferences(MODE_PRIVATE).getInt("fpv_bitrate",0)));
        if (session.transport() instanceof FpvTransport existing) { fpvProtocol = true; fpvTransport = existing; }
        customSpeed = Math.max(ControlSession.MIN_SPEED, Math.min(ControlSession.MAX_SPEED,
                getPreferences(MODE_PRIVATE).getInt("custom_rc_speed", 60)));
        customSelected = state != null ? state.getBoolean("custom_speed_selected", false)
                : session.speed() != 25 && session.speed() != 40;
        customSelected &= session.speed() == customSpeed;
        soundEnabled = getPreferences(MODE_PRIVATE).getBoolean("person_sound_enabled", true);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        personSound = new PersonSound(this, message -> { if (media != null) media.message(message); });
        personSound.voice(PersonSound.Voice.read(getPreferences(MODE_PRIVATE).getString("person_sound_voice", PersonSound.Voice.HARI_IBU.name())));
        session.telemetryTap(t -> { if (t.hasYaw()) follow.yaw(t.atMs(), t.yaw()); });
        voice = new id.naufal.tellotouch.voice.VoiceControl(this, new id.naufal.tellotouch.voice.VoiceControl.Listener() {
            public void command(id.naufal.tellotouch.voice.VoiceCommand.Action action, String heard) { onVoice(action, heard); }
            public void status(String message) { session.policy.message(message); if (!voice.listening() && !voice.loading()) voiceWanted = false; updateMicButton(); updateStatus(); }
        });
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        buildUi();
        people = new PeoplePipeline(this, new PeoplePipeline.Listener() {
            public void state(String message) {
                flightView.aiStatus(message); ai.setText(people.enabled() ? "AI ON" : "AI OFF");
                ai.setTextColor(people.enabled() ? Theme.LIME : Theme.MUTED);
                ai.setContentDescription(people.enabled() ? "Matikan deteksi orang" : "Aktifkan deteksi orang");
                if (media != null && media.needsAi() && (!people.enabled() || people.failed())) media.stop("AI gagal; rekaman diselesaikan");
                updatePersonSound();
            }
            public void result(PeopleResult result) {
                if (simPersonOn) return; // the simulator shows its own person
                latestPeople = result; flightView.people(result); if (media != null) media.people(result); updatePersonSound();
                if (result != null) follow.observe(result.boxes(), result.frameAt(), SystemClock.elapsedRealtime());
            }
        });
        media = new MediaController(this, people, message -> {
            mediaStatus.setText(message); captureMode.setText("Format: " + media.mode().label);
            annotatedProfile.setText("Video AI: "+media.profile().label);
            record.setText(media.finishing() ? "Simpan…" : media.recording() ? "■ Stop" : "● Rekam");
            if (panelRecord != null) panelRecord.setText(media.finishing() ? "Menyimpan…" : media.recording() ? "■ Stop" : "● Rekam");
            record.setTextColor(media.recording() ? Theme.AMBER : Theme.TEXT);
            photo.setText(media.photoBusy() ? "Proses..." : "Foto");
            record.setContentDescription(media.recording() ? "Stop dan simpan video" : "Rekam video");
            // Short feedback stays at the screen edge; details remain in the media panel.
            note.setText(message); note.setTextColor(Theme.LIME); mediaFeedbackUntil = SystemClock.elapsedRealtime() + 5000;
        });
        captureMode.setText("Format: "+media.mode().label);annotatedProfile.setText("Video AI: "+media.profile().label);
    }
    private void updatePersonSound() {
        if (personSound != null) personSound.audible(PersonAlertPolicy.audible(soundEnabled, resumed && focused,
                people != null && people.enabled(), video == null ? 0 : video.lastFrame(), latestPeople, SystemClock.elapsedRealtime()));
    }
    private Button soundVoice; private android.media.MediaPlayer voicePreview;
    /** Mengambil label teks tombol pemilih suara deteksi orang yang sedang aktif. */
    private String soundVoiceLabel() { return "Suara orang: " + (personSound == null ? PersonSound.Voice.HARI_IBU : personSound.voice()).label; }
    /** Mengganti suara peringatan orang (Hari Ibu -> Asli), menyimpannya, dan memutar pratinjau 1 kali. */
    private void cycleSoundVoice() {
        PersonSound.Voice next = personSound.voice().next(); personSound.voice(next);
        getPreferences(MODE_PRIVATE).edit().putString("person_sound_voice", next.name()).apply();
        soundVoice.setText(soundVoiceLabel());
        if (voicePreview != null) { voicePreview.release(); voicePreview = null; }
        android.media.MediaPlayer p = android.media.MediaPlayer.create(this, next.raw);
        if (p != null) { voicePreview = p; p.setOnCompletionListener(done -> { done.release(); if (voicePreview == done) voicePreview = null; }); p.start(); }
        if (media != null) media.message("Suara deteksi orang: " + next.label + (soundEnabled ? "" : " · Suara masih OFF"));
    }
    private void updateSoundButton() {
        sound.setText(soundEnabled ? "Suara ON" : "Suara OFF");
        sound.setTextColor(soundEnabled ? Theme.LIME : Theme.MUTED);
        sound.setSelected(soundEnabled);
        sound.setContentDescription(soundEnabled ? "Matikan suara deteksi orang" : "Aktifkan suara deteksi orang");
    }
    private long mediaFeedbackUntil;
    private LinearLayout linear(boolean vertical) {
        LinearLayout l = new LinearLayout(this); l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL); l.setMotionEventSplittingEnabled(true); return l;
    }
    private TextView label(String text, int size, int color, boolean mono) {
        TextView v = new TextView(this); v.setText(text); v.setTextSize(size); v.setTextColor(color); v.setGravity(Gravity.CENTER_VERTICAL); if (mono) v.setTypeface(Theme.MONO); return v;
    }
    private Button button(String text, int color, int textColor, View.OnClickListener listener) {
        Button b = new Button(this); b.setText(text); b.setTextSize(11); b.setAllCaps(false); b.setTextColor(textColor); b.setPadding(dp(9), 0, dp(9), 0); b.setMinHeight(0); b.setMinimumHeight(0); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setBackground(Theme.box(color, dp(12), color == Theme.LIME ? 0 : Theme.LINE)); b.setOnClickListener(listener); b.setElevation(0); b.setStateListAnimator(null); return b;
    }
    private void weighted(LinearLayout row, View v, int height) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(height), 1); p.setMargins(dp(3), dp(3), dp(3), dp(3)); row.addView(v, p);
    }
    private HoldKey hold(InputState.Key key, String title) { HoldKey v = new HoldKey(this, session, key, title); keys.add(v); return v; }
    private FpvButton tool(FpvButton.Icon icon, String title, String description, View.OnClickListener listener) {
        FpvButton b = new FpvButton(this, icon, title, description); b.setOnClickListener(listener); return b;
    }
    private void place(View view, int width, int height, int gravity, int left, int top, int right, int bottom) {
        FrameLayout.LayoutParams old = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (old != null && old.width == width && old.height == height && old.gravity == gravity
                && old.leftMargin == left && old.topMargin == top && old.rightMargin == right && old.bottomMargin == bottom) return;
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(width, height, gravity);
        p.setMargins(left, top, right, bottom); view.setLayoutParams(p);
    }
    private void overlay(View view) { stage.addView(view, new FrameLayout.LayoutParams(-2, -2)); }
    private void padKey(FrameLayout pad, InputState.Key key, String title, int column, int row) { padKey(pad, key, title, column, row, column, row); }
    /** Tag = {2x2 column, 2x2 row, cross column, cross row}. */
    private void padKey(FrameLayout pad, InputState.Key key, String title, int column, int row, int crossColumn, int crossRow) {
        HoldKey v = hold(key, title); v.setTag(new int[]{column, row, crossColumn, crossRow}); pad.addView(v, new FrameLayout.LayoutParams(dp(60), dp(60)));
    }
    /** 1.15.2: movement keys as a cross (Maju top, Mundur bottom, Kiri/Kanan at the sides) like 1.12; false = the 1.13 2x2 grid. */
    private boolean crossKeys = true; private Button keyLayout;
    private String keyLayoutLabel() { return crossKeys ? "Tombol gerak: Silang ✚ (seperti 1.12)" : "Tombol gerak: Kotak 2×2"; }
    // ------------------------------------------------------------------ SKOM DRONE shell (1.13.0)
    // Four tabs over the full-screen camera. Kontrol = the flight screen itself; Kamera = media panel;
    // Rencana = mission planner; Koneksi = connection page (ground only). Flight controls are unchanged.
    private static final String[] SHELL_TABS = {"Kontrol", "Kamera", "Rencana", "Koneksi"};
    private static final int[] TAB_ICONS = {R.drawable.ic_tab_control, R.drawable.ic_tab_camera, R.drawable.ic_tab_map, R.drawable.ic_tab_wifi};
    private LinearLayout tabBar; private final Button[] tabButtons = new Button[SHELL_TABS.length]; private int styledTab = -1;
    private ScrollView connectionPage; private id.naufal.tellotouch.ui.TelloConnectionArt connectionArt;
    private TextView connTitle, connSub, rowLink, rowTelemetry, rowCamera; private final TextView[] stepDots = new TextView[3];
    private Button connPrimary, connMode;
    /**
     * Membangun bilah 4 tab utama (Kontrol, Kamera, Rencana, Koneksi) dan halaman Koneksi langsung
     * di atas layar kamera tanpa membuka Activity baru agar aliran video tidak terputus.
     */
    private void buildShell() {
        tabBar = linear(false); tabBar.setGravity(Gravity.CENTER_VERTICAL); tabBar.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabBar.setBackground(Theme.box(0xe00d1624, dp(14), Theme.LINE));
        for (int i = 0; i < SHELL_TABS.length; i++) {
            final int index = i; Button b = button(SHELL_TABS[i], Theme.KEY, Theme.MUTED, v -> selectShellTab(index));
            b.setTextSize(11); b.setContentDescription("Tab " + SHELL_TABS[i]); tabButtons[i] = b;
            b.setCompoundDrawablesRelativeWithIntrinsicBounds(TAB_ICONS[i], 0, 0, 0); b.setCompoundDrawablePadding(dp(6)); b.setPadding(dp(10), 0, dp(10), 0);
            tabBar.addView(b, new LinearLayout.LayoutParams(0, -1, 1));
        }
        connectionPage = new ScrollView(this); connectionPage.setVisibility(View.GONE); connectionPage.setClickable(true);
        connectionPage.setBackground(Theme.box(Theme.BG, dp(18), 0));
        LinearLayout page = linear(true); page.setPadding(dp(6), dp(4), dp(6), dp(6)); connectionPage.addView(page, new ScrollView.LayoutParams(-1, -2));
        LinearLayout top = linear(false); top.setBaselineAligned(false); page.addView(top, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout hero = linear(false); hero.setBaselineAligned(false); hero.setGravity(Gravity.CENTER_VERTICAL); hero.setPadding(dp(10), dp(10), dp(14), dp(12));
        hero.setBackground(Theme.box(Theme.PANEL, dp(18), Theme.LINE));
        connectionArt = new id.naufal.tellotouch.ui.TelloConnectionArt(this, null);
        hero.addView(connectionArt, new LinearLayout.LayoutParams(dp(150), dp(130)));
        LinearLayout heroText = linear(true); hero.addView(heroText, new LinearLayout.LayoutParams(0, -2, 1));
        TextView kicker = label("KONEKSI LANGSUNG", 10, Theme.ACCENT, false); kicker.setLetterSpacing(.08f); heroText.addView(kicker, new LinearLayout.LayoutParams(-1, dp(18)));
        connTitle = label("Hubungkan Tello", 19, Theme.TEXT, false); connTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); heroText.addView(connTitle, new LinearLayout.LayoutParams(-1, dp(30)));
        connSub = label("Sambungkan HP ke Wi-Fi TELLO-XXXXXX", 11, Theme.MUTED, false); connSub.setMaxLines(2); heroText.addView(connSub, new LinearLayout.LayoutParams(-1, -2));
        connPrimary = button("Hubungkan", Theme.LIME, Theme.BG, v -> connectFromPage()); connPrimary.setTextSize(13);
        LinearLayout.LayoutParams primary = new LinearLayout.LayoutParams(-1, dp(44)); primary.topMargin = dp(8); heroText.addView(connPrimary, primary);
        LinearLayout heroButtons = linear(false); heroText.addView(heroButtons);
        connMode = button("Mode", Theme.KEY, Theme.TEXT, v -> chooseMode()); weighted(heroButtons, connMode, 40);
        weighted(heroButtons, button("Pengaturan Wi-Fi", Theme.KEY, Theme.TEXT, v -> {
            if (session.policy.flightIntent()) { session.policy.message("Landing dahulu sebelum membuka Wi-Fi HP."); return; }
            startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)); }), 40);
        LinearLayout.LayoutParams heroParams = new LinearLayout.LayoutParams(0, -2, 1.45f); heroParams.setMargins(dp(3), dp(3), dp(5), dp(3)); top.addView(hero, heroParams);
        LinearLayout status = linear(true); status.setPadding(dp(10), dp(8), dp(10), dp(8)); status.setBackground(Theme.box(Theme.PANEL, dp(18), Theme.LINE));
        rowLink = statusRow(status, "Wi-Fi / SDK"); rowTelemetry = statusRow(status, "Telemetri"); rowCamera = statusRow(status, "Kamera");
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(0, -1, 1); statusParams.setMargins(dp(5), dp(3), dp(3), dp(3)); top.addView(status, statusParams);
        LinearLayout guide = linear(false); guide.setGravity(Gravity.CENTER_VERTICAL); guide.setPadding(dp(14), dp(6), dp(14), dp(6)); guide.setBackground(Theme.box(Theme.PANEL, dp(18), Theme.LINE));
        TextView guideTitle = label("Mulai dalam 3 langkah", 12, Theme.TEXT, false); guideTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); guide.addView(guideTitle, new LinearLayout.LayoutParams(-2, dp(36)));
        String[] steps = {"Pilih Wi-Fi TELLO", "Hubungkan SDK", "Periksa kamera"};
        for (int i = 0; i < steps.length; i++) {
            TextView dot = label(String.valueOf(i + 1), 12, Theme.ACCENT, false); dot.setGravity(Gravity.CENTER); dot.setBackground(Theme.box(Theme.KEY, dp(14), 0)); stepDots[i] = dot;
            LinearLayout.LayoutParams dp1 = new LinearLayout.LayoutParams(dp(28), dp(28)); dp1.setMargins(dp(14), 0, dp(6), 0); guide.addView(dot, dp1);
            guide.addView(label(steps[i], 11, Theme.MUTED, false), new LinearLayout.LayoutParams(0, dp(36), 1));
        }
        LinearLayout.LayoutParams guideParams = new LinearLayout.LayoutParams(-1, -2); guideParams.setMargins(dp(3), dp(6), dp(3), dp(3)); page.addView(guide, guideParams);
        overlay(connectionPage); overlay(tabBar); styleTabs();
    }
    private TextView statusRow(LinearLayout parent, String title) {
        LinearLayout row = linear(false); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(dp(12), 0, dp(12), 0); row.setBackground(Theme.box(Theme.KEY, dp(12), 0));
        TextView name = label(title, 12, Theme.TEXT, false); row.addView(name, new LinearLayout.LayoutParams(0, -1, 1));
        TextView value = label("Menunggu", 11, Theme.MUTED, false); value.setGravity(Gravity.CENTER_VERTICAL | Gravity.END); row.addView(value, new LinearLayout.LayoutParams(-2, -1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(40)); p.setMargins(0, dp(3), 0, dp(3)); parent.addView(row, p); return value;
    }
    /**
     * Memindahkan tampilan aktif di antara 4 tab (0=Kontrol, 1=Kamera, 2=Rencana/Misi, 3=Koneksi).
     */
    private void selectShellTab(int index) {
        releaseKeys();
        if (index == 0) closePanels();
        else if (index == 1) {
            boolean open = mediaPanel.getVisibility() != View.VISIBLE; closePanels();
            if (open) { mediaPanel.setVisibility(View.VISIBLE); mediaMore.setContentDescription("Tutup pengaturan media"); }
        } else if (index == 2) { closePanels(); openMissions(); }
        else {
            if (session.policy.flightIntent()) { session.policy.message("Landing dahulu sebelum membuka Koneksi."); updateStatus(); return; }
            closePanels(); connectionPage.setVisibility(View.VISIBLE); connectionArt.resumed(resumed); updateConnectionPage();
        }
        styleTabs();
    }
    private int shellTab() { return connectionPage != null && connectionPage.getVisibility() == View.VISIBLE ? 3 : mediaPanel != null && mediaPanel.getVisibility() == View.VISIBLE ? 1 : 0; }
    private void styleTabs() {
        if (tabBar == null) return; int current = shellTab(); if (current == styledTab) return; styledTab = current;
        for (int i = 0; i < tabButtons.length; i++) {
            boolean on = i == current; tabButtons[i].setTextColor(on ? Theme.BG : Theme.MUTED); tabButtons[i].setSelected(on); tabButtons[i].setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(on ? Theme.BG : Theme.MUTED));
            tabButtons[i].setBackground(on ? Theme.box(Theme.ACCENT, dp(11), 0) : null);
        }
    }
    /**
     * Memeriksa apakah HP sedang tersambung ke jaringan Wi-Fi DJI Tello pada subnet 192.168.10.x.
     */
    private boolean telloWifiPresent() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        for (Network n : cm.getAllNetworks()) { LinkProperties props = cm.getLinkProperties(n); if (props == null) continue;
            for (LinkAddress address : props.getLinkAddresses()) if (address.getAddress().getHostAddress().startsWith("192.168.10.")) return true; }
        return false;
    }
    private void connectFromPage() {
        if (session.policy.flightIntent()) { session.policy.message("Landing dahulu sebelum mengubah koneksi."); return; }
        if (session.simulator()) { chooseMode(); return; }
        connectDrone(); updateConnectionPage();
    }
    private void updateConnectionPage() {
        if (connectionPage == null || connectionPage.getVisibility() != View.VISIBLE) return;
        long now = SystemClock.elapsedRealtime(); Telemetry t = session.policy.telemetry();
        boolean sim = session.simulator(), connecting = session.connecting(), ready = session.policy.sdkReady() && !sim;
        boolean fresh = t != null && t.fresh(now), wifi = !sim && telloWifiPresent();
        boolean camera = !sim && video != null && video.lastFrame() > 0 && now - video.lastFrame() < 1500;
        boolean fpv = fpvTransport != null && session.transport() == fpvTransport;
        String modeName = !selectedReal ? "Simulator" : fpvProtocol ? "Tello FPV (eksperimen)" : "Tello asli · SDK";
        connMode.setText("Mode: " + modeName + " ▾");
        connTitle.setText(ready && fresh ? "Tello terhubung" : sim ? "Mode simulator" : "Hubungkan Tello");
        connSub.setText(sim ? "Latihan tanpa drone. Pilih mode Tello asli untuk terbang." : ready && fresh ? (fpv ? "Protokol FPV aktif. Kamera dan kontrol siap di tab Kontrol." : "SDK aktif. Kamera dan kontrol siap di tab Kontrol.")
                : wifi ? "Wi-Fi TELLO ditemukan. Tekan Hubungkan." : "Sambungkan HP ke Wi-Fi TELLO-XXXXXX, lalu kembali ke sini.");
        connPrimary.setText(sim ? "Pilih Tello asli" : connecting ? "Menghubungkan…" : ready ? "Sambung ulang" : "Hubungkan");
        setRow(rowLink, sim ? "Simulator" : connecting ? "Menghubungkan…" : ready ? (fpv ? "FPV tersambung" : "SDK tersambung") : wifi ? "Wi-Fi TELLO siap" : "Menunggu", ready || sim);
        setRow(rowTelemetry, fresh ? String.format(java.util.Locale.US, "BAT %d%% · %.2f m", t.battery(), t.heightCm() / 100f).replace('.', ',') : "Menunggu", fresh);
        setRow(rowCamera, sim ? "Tidak ada (simulator)" : camera ? video.fps() + " fps" : "Menunggu", camera);
        boolean[] done = {wifi || ready, ready && fresh, camera};
        for (int i = 0; i < 3; i++) { stepDots[i].setText(done[i] ? "✓" : String.valueOf(i + 1)); stepDots[i].setTextColor(done[i] ? Theme.BG : Theme.ACCENT); stepDots[i].setBackground(Theme.box(done[i] ? Theme.GREEN : Theme.KEY, dp(14), 0)); }
        connectionArt.setConnectionState(ready && fresh, connecting);
    }
    private void setRow(TextView row, String text, boolean ok) { if (!text.contentEquals(row.getText())) row.setText(text); row.setTextColor(ok ? Theme.GREEN : Theme.MUTED); }
    private void closePanels() {
        if (connectionPage != null && connectionPage.getVisibility() == View.VISIBLE) { connectionPage.setVisibility(View.GONE); connectionArt.resumed(false); }
        mediaPanel.setVisibility(View.GONE); settingsPanel.setVisibility(View.GONE);
        showSpeedEditor(false);
        mediaMore.setContentDescription("Buka format media dan hasil"); menuButton.setContentDescription("Buka menu penerbangan");
    }
    /**
     * Memuat wadah XML activity_tello_main.xml (tello_stage, tello_video_feed, tello_surface_view),
     * lalu menyusun tombol kendali sentuh multi-touch (WASD, Q/E/R/F), bar aksi terbang, dan panel pengaturan.
     */
    private void buildUi() {
        setContentView(R.layout.activity_tello_main);
        stage = findViewById(R.id.tello_stage); stage.setMotionEventSplittingEnabled(true);
        videoFeed = findViewById(R.id.tello_video_feed);
        texture = findViewById(R.id.tello_surface_view);
        videoFeed.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) videoAspect(r - l, b - t);
        });
        flightView = new FlightView(this, session);flightView.previewMode(previewMode); videoFeed.addView(flightView, new FrameLayout.LayoutParams(-1, -1));
        videoFeed.addView(new ShareOverlay(this, 62), new FrameLayout.LayoutParams(-1, -1));
        texture.getHolder().addCallback(new SurfaceHolder.Callback() {
            public void surfaceCreated(SurfaceHolder holder) { surface = holder.getSurface(); startVideo(); }
            public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) { surface = holder.getSurface(); videoAspect(videoFeed.getWidth(), videoFeed.getHeight()); }
            public void surfaceDestroyed(SurfaceHolder holder) { stopVideo(); surface = null; }
        });

        // Independent siblings let a second finger use the edge tools while a movement key stays held.
        leftPad = new FrameLayout(this); leftPad.setMotionEventSplittingEnabled(true); overlay(leftPad);
        crossKeys = getPreferences(MODE_PRIVATE).getBoolean("keys_cross", true);
        padKey(leftPad, InputState.Key.W, "Maju", 0, 0, 1, 0);
        padKey(leftPad, InputState.Key.S, "Mundur", 1, 0, 1, 2);
        padKey(leftPad, InputState.Key.A, "Kiri", 0, 1, 0, 1);
        padKey(leftPad, InputState.Key.D, "Kanan", 1, 1, 2, 1);
        padHover = tool(FpvButton.Icon.HOVER, "Hover", "Hover, hentikan semua gerakan", v -> hover());
        padHover.setTextColor(Theme.LIME); padHover.setVisibility(View.GONE); leftPad.addView(padHover, new FrameLayout.LayoutParams(dp(60), dp(48))); // Hover lives in the action bar (SKOM layout)
        leftPad.setBackground(Theme.box(0x990d1624, dp(18), Theme.LINE));
        rightPad = new FrameLayout(this); rightPad.setMotionEventSplittingEnabled(true); rightPad.setBackground(Theme.box(0x990d1624, dp(18), Theme.LINE)); overlay(rightPad);
        padKey(rightPad, InputState.Key.Q, "Putar kiri", 0, 0); padKey(rightPad, InputState.Key.E, "Putar kanan", 1, 0);
        padKey(rightPad, InputState.Key.R, "Naik", 0, 1); padKey(rightPad, InputState.Key.F, "Turun", 1, 1);
        leftHint = label("GERAK · TAHAN", 8, Theme.TEXT, true); leftHint.setGravity(Gravity.CENTER); overlay(leftHint);
        rightHint = label("ARAH / TINGGI", 8, Theme.TEXT, true); rightHint.setGravity(Gravity.CENTER); overlay(rightHint);

        menuButton = tool(FpvButton.Icon.GEAR, "Menu", "Buka menu penerbangan", v -> {
            boolean open = settingsPanel.getVisibility() != View.VISIBLE; closePanels();
            settingsPanel.setVisibility(open ? View.VISIBLE : View.GONE);
            menuButton.setContentDescription(open ? "Tutup menu penerbangan" : "Buka menu penerbangan");
        }); overlay(menuButton);
        identity = linear(false); identity.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageView logo = new android.widget.ImageView(this); logo.setImageResource(R.drawable.ic_brand); logo.setScaleType(android.widget.ImageView.ScaleType.CENTER); logo.setBackground(Theme.box(Theme.KEY, dp(12), Theme.LINE));
        identity.addView(logo, new LinearLayout.LayoutParams(dp(40), dp(40))); LinearLayout brandText = linear(true); brandText.setPadding(dp(9), 0, 0, 0); identity.addView(brandText, new LinearLayout.LayoutParams(-2, -2));
        android.text.SpannableString name = new android.text.SpannableString("SKOM DRONE");
        name.setSpan(new android.text.style.ForegroundColorSpan(Theme.ACCENT), 5, 10, 0);
        TextView brand = label("", 14, Theme.TEXT, false); brand.setText(name); brand.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        brandText.addView(brand, new LinearLayout.LayoutParams(-2, dp(21)));
        brandText.addView(label("author: zekken", 9, Theme.MUTED, true), new LinearLayout.LayoutParams(-2, dp(17))); overlay(identity);
        emergencyButton = tool(FpvButton.Icon.STOP, "Motor stop", "Matikan motor darurat, perlu konfirmasi", v -> confirmEmergency());
        emergencyButton.setTextColor(Theme.RED);
        link = label("SIMULATOR", 10, Theme.LIME, false); link.setGravity(Gravity.CENTER); link.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_tab_wifi, 0, 0, 0); link.setCompoundDrawablePadding(dp(6)); link.setPadding(dp(10), 0, dp(10), 0);
        overlay(link);

        mediaQuick = linear(false); mediaQuick.setBaselineAligned(false); mediaQuick.setGravity(Gravity.CENTER_VERTICAL);
        ai = tool(FpvButton.Icon.AI, "AI OFF", "Aktifkan deteksi orang", v -> {
            if (session.simulator()) { simPerson(!simPersonOn); return; }
            if (media != null && media.needsAi()) { media.message("Rekaman AI memakai deteksi orang; tekan Stop dahulu"); return; }
            people.enable(!people.enabled());
        }); ai.setTextColor(Theme.MUTED);
        sound = tool(FpvButton.Icon.SOUND, "", "", v -> {
            soundEnabled = !soundEnabled;
            getPreferences(MODE_PRIVATE).edit().putBoolean("person_sound_enabled", soundEnabled).apply();
            updateSoundButton(); updatePersonSound();
        }); updateSoundButton();
        photo = tool(FpvButton.Icon.PHOTO, "Foto", "Ambil foto kamera Tello", v -> capturePhoto());
        record = tool(FpvButton.Icon.RECORD, "● Rekam", "Rekam video", v -> toggleRecord());
        mediaMore = tool(FpvButton.Icon.MEDIA, "Media", "Buka format media dan hasil", v -> {
            boolean open = mediaPanel.getVisibility() != View.VISIBLE; closePanels();
            mediaPanel.setVisibility(open ? View.VISIBLE : View.GONE);
            mediaMore.setContentDescription(open ? "Tutup pengaturan media" : "Buka format media dan hasil");
        });
        mediaQuick.addView(ai, new LinearLayout.LayoutParams(dp(54), dp(49)));
        mediaQuick.addView(sound, new LinearLayout.LayoutParams(dp(54), dp(49)));
        mediaQuick.addView(photo, new LinearLayout.LayoutParams(dp(48), dp(49)));
        mediaQuick.addView(record, new LinearLayout.LayoutParams(dp(60), dp(49)));
        mediaQuick.addView(mediaMore, new LinearLayout.LayoutParams(dp(48), dp(49))); overlay(mediaQuick);

        flightActions = linear(false); flightActions.setBaselineAligned(false); flightActions.setGravity(Gravity.CENTER_VERTICAL);
        flightActions.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> flightView.controlsTop(t));
        arm = button("Aktifkan kontrol", 0xd01a2940, Theme.TEXT, v -> { releaseKeys(); session.arm(); updateStatus(); });
        LinearLayout.LayoutParams armParams = new LinearLayout.LayoutParams(dp(106), dp(48)); armParams.setMargins(0, 0, dp(6), 0); flightActions.addView(arm, armParams);
        takeoff = button("↑ Take off", Theme.LIME, Theme.BG, v -> { releaseKeys(); session.takeoff(); updateStatus(); });
        flightActions.addView(takeoff, new LinearLayout.LayoutParams(dp(100), dp(48)));
        land = button("↓ Land", Theme.LIME, Theme.BG, v -> { releaseKeys(); session.land("Landing diminta. Menunggu telemetri."); updateStatus(); });
        land.setContentDescription("Land, mendaratkan drone"); flightActions.addView(land, new LinearLayout.LayoutParams(dp(100), dp(48)));
        Button stop = tool(FpvButton.Icon.HOVER, "Hover", "Hover dari bilah penerbangan", v -> hover());
        LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(dp(54), dp(49)); stopParams.setMargins(dp(6), 0, 0, 0); flightActions.addView(stop, stopParams);
        followButton = tool(FpvButton.Icon.FOLLOW, "Ikuti", "Ikuti orang di tengah kamera", v -> toggleFollow());
        LinearLayout.LayoutParams followParams = new LinearLayout.LayoutParams(dp(54), dp(49)); followParams.setMargins(dp(6), 0, 0, 0);
        flightActions.addView(followButton, followParams); followButton.setVisibility(View.GONE);
        rthButton = tool(FpvButton.Icon.HOME, "RTH", "Pulang ke H memakai posisi VPS", v -> toggleRth());
        LinearLayout.LayoutParams rthParams = new LinearLayout.LayoutParams(dp(54), dp(49)); rthParams.setMargins(dp(6), 0, 0, 0);
        flightActions.addView(rthButton, rthParams); rthButton.setVisibility(View.GONE);
        mic = tool(FpvButton.Icon.MIC, "", "", v -> toggleVoice()); updateMicButton();
        LinearLayout.LayoutParams micParams = new LinearLayout.LayoutParams(dp(54), dp(49)); micParams.setMargins(dp(6), 0, 0, 0); flightActions.addView(mic, micParams);
        View divider = new View(this); divider.setBackgroundColor(Theme.LINE); LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(dp(1), dp(32)); dividerParams.setMargins(dp(12), 0, dp(12), 0); flightActions.addView(divider, dividerParams);
        flightActions.addView(emergencyButton, new LinearLayout.LayoutParams(dp(62), dp(49))); overlay(flightActions);
        note = label("", 9, Theme.TEXT, false); note.setSingleLine(true); note.setGravity(Gravity.CENTER);
        note.setEllipsize(android.text.TextUtils.TruncateAt.END); note.setBackgroundColor(0xb30a101a); overlay(note);

        settingsPanel = new ScrollView(this); settingsPanel.setFillViewport(false);
        LinearLayout settingsContent = linear(true); settingsContent.setPadding(dp(10), dp(8), dp(10), dp(8));
        settingsPanel.addView(settingsContent, new ScrollView.LayoutParams(-1, -2));
        settingsPanel.setBackground(Theme.box(0xf2111c2b, dp(14), Theme.LINE)); settingsPanel.setVisibility(View.GONE);
        settingsHeading = label("PENERBANGAN / PENGATURAN", 10, Theme.LIME, true);
        settingsContent.addView(settingsHeading, new LinearLayout.LayoutParams(-1, dp(24)));
        Button missions = button("Misi & Pemetaan  →", Theme.KEY, Theme.LIME, v -> openMissions());
        missions.setContentDescription("Buka mission planner dan rekonstruksi peta");
        settingsContent.addView(missions, new LinearLayout.LayoutParams(-1, dp(48)));
        LinearLayout connection = connectionSettings = linear(false);
        mode = button("Simulator ▾", Theme.KEY, Theme.TEXT, v -> chooseMode()); weighted(connection, mode, 40);
        connect = button("Koneksi", Theme.KEY, Theme.TEXT, v -> connectionMenu()); weighted(connection, connect, 40); settingsContent.addView(connection);
        LinearLayout speeds = speedPresets = linear(false);
        slow = button("Pelan · 25", Theme.KEY, Theme.TEXT, v -> presetSpeed(25)); weighted(speeds, slow, 48);
        normal = button("Normal · 40", Theme.KEY, Theme.TEXT, v -> presetSpeed(40)); weighted(speeds, normal, 48);
        custom = button("Custom · 60", Theme.KEY, Theme.TEXT, v -> editSpeed()); weighted(speeds, custom, 48);
        custom.setContentDescription("Atur kecepatan custom"); settingsContent.addView(speeds);
        speedEditor = linear(true); speedEditor.setVisibility(View.GONE);
        speedValue = label("", 13, Theme.LIME, true); speedValue.setGravity(Gravity.CENTER);
        speedEditor.addView(speedValue, new LinearLayout.LayoutParams(-1, dp(26)));
        speedSlider = new SeekBar(this); speedSlider.setMax(ControlSession.MAX_SPEED - ControlSession.MIN_SPEED);
        speedSlider.setContentDescription("Nilai kecepatan custom RC, 1 sampai 100");
        speedSlider.setProgressTintList(android.content.res.ColorStateList.valueOf(Theme.LIME));
        speedSlider.setThumbTintList(android.content.res.ColorStateList.valueOf(Theme.LIME));
        speedSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                draftSpeed = progress + ControlSession.MIN_SPEED; updateSpeedDraft();
            }
            public void onStartTrackingTouch(SeekBar bar) { }
            public void onStopTrackingTouch(SeekBar bar) { }
        });
        speedEditor.addView(speedSlider, new LinearLayout.LayoutParams(-1, dp(48)));
        LinearLayout adjust = linear(false);
        Button decrease = button("−", Theme.KEY, Theme.TEXT, v -> speedSlider.setProgress(Math.max(0, speedSlider.getProgress() - 1)));
        decrease.setContentDescription("Kurangi kecepatan custom satu");
        LinearLayout.LayoutParams stepParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        stepParams.setMargins(dp(3), dp(3), dp(3), dp(3)); adjust.addView(decrease, stepParams);
        Button increase = button("+", Theme.KEY, Theme.TEXT, v -> speedSlider.setProgress(Math.min(speedSlider.getMax(), speedSlider.getProgress() + 1)));
        increase.setContentDescription("Tambah kecepatan custom satu");
        adjust.addView(increase, new LinearLayout.LayoutParams(stepParams));
        applySpeed = button("Terapkan", Theme.LIME, Theme.BG, v -> applyCustomSpeed()); weighted(adjust, applySpeed, 48);
        speedEditor.addView(adjust);
        TextView speedHelp = label("RC 1–100 · semua arah, naik/turun dan putar.\nAngka ini bukan km/jam. Uji dari nilai kecil.", 10, Theme.MUTED, false);
        speedEditor.addView(speedHelp, new LinearLayout.LayoutParams(-1, dp(38))); settingsContent.addView(speedEditor);
        buildVgpsSettings(); settingsContent.addView(vgpsSettings);
        LinearLayout helpRow = linear(false);
        settingsHelp = button("Panduan", Theme.KEY, Theme.TEXT, v -> {
            if (speedEditor.getVisibility() == View.VISIBLE) showSpeedEditor(false); else help();
        });
        weighted(helpRow, settingsHelp, 36);
        weighted(helpRow, button("Tutup menu", Theme.KEY, Theme.TEXT, v -> closePanels()), 36); settingsContent.addView(helpRow); overlay(settingsPanel);
        settingsContent.addView(button("Info FPV",Theme.KEY,Theme.TEXT,v->fpvInfo()),new LinearLayout.LayoutParams(-1,dp(36)));
        previewSettings=linear(true);
        keyLayout=button(keyLayoutLabel(),Theme.KEY,Theme.LIME,v->{crossKeys=!crossKeys;getPreferences(MODE_PRIVATE).edit().putBoolean("keys_cross",crossKeys).apply();keyLayout.setText(keyLayoutLabel());releaseKeys();previewLayout();});
        keyLayout.setContentDescription("Ganti susunan tombol gerak: silang atau kotak");previewSettings.addView(keyLayout,new LinearLayout.LayoutParams(-1,dp(44)));
        viewport=button("Layar: "+previewMode.label,Theme.KEY,Theme.LIME,v->{
            previewMode=previewMode.next();getPreferences(MODE_PRIVATE).edit().putString("preview_layout",previewMode.name()).apply();
            viewport.setText("Layar: "+previewMode.label);flightView.previewMode(previewMode);videoAspect(videoFeed.getWidth(),videoFeed.getHeight());
            if(media!=null)media.message(previewMode==PreviewLayout.Mode.FILL?"Layar luas: atas/bawah dipotong; pilih Utuh untuk seluruh gambar":previewMode==PreviewLayout.Mode.FIT?"Gambar utuh tanpa potongan":"Layar penuh: proporsi gambar diregangkan");
        });viewport.setContentDescription("Ganti tampilan FPV: Luas, Utuh, atau Regang");previewSettings.addView(viewport,new LinearLayout.LayoutParams(-1,dp(44)));
        videoRecovery=button(videoRecoveryLabel(),Theme.KEY,Theme.LIME,v->{
            smoothVideo=!smoothVideo;getPreferences(MODE_PRIVATE).edit().putBoolean("video_smooth",smoothVideo).apply();
            videoRecovery.setText(videoRecoveryLabel());if(video!=null)video.smooth(smoothVideo);
            if(media!=null)media.message(smoothVideo?"Video lancar: tidak berhenti saat paket Wi-Fi hilang; kadang ada kotak/blur sesaat":"Video bersih: menunggu gambar utuh; bisa berhenti 1-2 detik saat sinyal buruk");
        });videoRecovery.setContentDescription("Ganti pemulihan video: Lancar atau Bersih");previewSettings.addView(videoRecovery,new LinearLayout.LayoutParams(-1,dp(44)));
        bitrateButton=button("Bitrate FPV: "+FpvTransport.bitrateLabel(fpvBitrate),Theme.KEY,Theme.TEXT,v->{
            fpvBitrate=(fpvBitrate+1)%6;getPreferences(MODE_PRIVATE).edit().putInt("fpv_bitrate",fpvBitrate).apply();
            bitrateButton.setText("Bitrate FPV: "+FpvTransport.bitrateLabel(fpvBitrate));if(fpvTransport!=null)fpvTransport.bitrate(fpvBitrate);
            if(media!=null)media.message(fpvTransport==null?"Bitrate hanya berlaku di mode protokol FPV":"Bitrate rendah lebih tahan sinyal buruk; tinggi lebih tajam");
        });bitrateButton.setContentDescription("Ganti bitrate video protokol FPV");previewSettings.addView(bitrateButton,new LinearLayout.LayoutParams(-1,dp(44)));
        follow.targetM(getPreferences(MODE_PRIVATE).getFloat("follow_distance", 3.5f));
        followDistance=button(followDistanceLabel(),Theme.KEY,Theme.TEXT,v->cycleFollowDistance());
        followDistance.setContentDescription("Ganti jarak ikuti orang: 2,5, 3,5 atau 5 meter");previewSettings.addView(followDistance,new LinearLayout.LayoutParams(-1,dp(44)));
        Button recover=button("Pulihkan kamera",Theme.KEY,Theme.TEXT,v->{if(video!=null){video.recoverPreview();session.refreshVideo();if(media!=null)media.message("Pemulihan kamera diminta");}});
        recover.setContentDescription("Pulihkan preview kamera tanpa mengganti koneksi kontrol");previewSettings.addView(recover,new LinearLayout.LayoutParams(-1,dp(40)));settingsContent.addView(previewSettings);

        mediaPanel = linear(true); mediaPanel.setPadding(dp(10), dp(8), dp(10), dp(8));
        mediaPanel.setBackground(Theme.box(0xf2111c2b, dp(14), Theme.LINE)); mediaPanel.setVisibility(View.GONE);
        LinearLayout mediaHead = linear(false); mediaHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView mediaTitle = label("Kamera & media", 14, Theme.TEXT, false); mediaTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); mediaHead.addView(mediaTitle, new LinearLayout.LayoutParams(0, dp(30), 1));
        recState = label("Siap", 10, Theme.MUTED, false); recState.setGravity(Gravity.CENTER); recState.setPadding(dp(10), 0, dp(10), 0); recState.setBackground(Theme.box(Theme.KEY, dp(12), 0));
        mediaHead.addView(recState, new LinearLayout.LayoutParams(-2, dp(24))); mediaPanel.addView(mediaHead, new LinearLayout.LayoutParams(-1, dp(32)));
        LinearLayout shoot = linear(false);
        weighted(shoot, button("Foto", Theme.KEY, Theme.TEXT, v -> capturePhoto()), 42);
        panelRecord = button("● Rekam", Theme.RED, Theme.TEXT, v -> toggleRecord()); weighted(shoot, panelRecord, 42);
        weighted(shoot, button("Galeri", Theme.KEY, Theme.TEXT, v -> showGallery()), 42); mediaPanel.addView(shoot);
        LinearLayout options = linear(false);
        captureMode = button("Format: Asli", Theme.KEY, Theme.LIME, v -> media.cycle()); captureMode.setTextSize(10); weighted(options, captureMode, 40);
        gallery = button("Hasil", Theme.KEY, Theme.TEXT, v -> showGallery()); weighted(options, gallery, 40); mediaPanel.addView(options); gallery.setVisibility(View.GONE); // Galeri button above replaces it
        shareButton = button("Bagikan kamera", Theme.KEY, Theme.LIME, v -> shareCamera()); shareButton.setTextSize(10); weighted(options, shareButton, 40);
        annotatedProfile=button("Video AI: Lancar · maks 640 px",Theme.KEY,Theme.TEXT,v->media.cycleProfile());annotatedProfile.setTextSize(10);mediaPanel.addView(annotatedProfile,new LinearLayout.LayoutParams(-1,dp(40)));
        soundVoice = button(soundVoiceLabel(), Theme.KEY, Theme.TEXT, v -> cycleSoundVoice()); soundVoice.setTextSize(10);
        soundVoice.setContentDescription("Ganti suara saat orang terdeteksi"); mediaPanel.addView(soundVoice, new LinearLayout.LayoutParams(-1, dp(40)));
        mediaStatus = label("Foto JPG / Video MP4\nPilih Asli, AI, atau Keduanya", 10, Theme.MUTED, false);
        mediaStatus.setMaxLines(2); mediaStatus.setEllipsize(android.text.TextUtils.TruncateAt.END); mediaStatus.setPadding(dp(3), dp(3), dp(3), 0);
        mediaPanel.addView(mediaStatus, new LinearLayout.LayoutParams(-1, dp(42)));
        Button closeMedia = button("Tutup media", Theme.KEY, Theme.TEXT, v -> closePanels());
        mediaPanel.addView(closeMedia, new LinearLayout.LayoutParams(-1, dp(36))); overlay(mediaPanel);
        buildShell(); id.skom.drone.share.HaloType.apply(stage);

        if (android.os.Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams window = getWindow().getAttributes();
            window.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES; getWindow().setAttributes(window);
            stage.setOnApplyWindowInsetsListener((v, insets) -> {
                android.view.DisplayCutout cutout = insets.getDisplayCutout();
                insetLeft = cutout == null ? 0 : cutout.getSafeInsetLeft(); insetRight = cutout == null ? 0 : cutout.getSafeInsetRight();
                insetBottom = cutout == null ? 0 : cutout.getSafeInsetBottom(); stage.post(this::previewLayout); return insets;
            });
        }
        stage.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> previewLayout());
        updateStatus(); updateSpeed();
    }
    private void updateSpeed() {
        speedStyle(slow, !customSelected && session.speed() == 25);
        speedStyle(normal, !customSelected && session.speed() == 40);
        speedStyle(custom, customSelected);
        custom.setText("Custom · " + customSpeed);
        leftHint.setText("01 / GERAK · RC " + session.speed());
        leftHint.setContentDescription("Kecepatan aktif RC " + session.speed());
    }
    private void speedStyle(Button button, boolean selected) {
        button.setSelected(selected);
        button.setBackground(Theme.box(selected ? Theme.LIME : Theme.KEY, dp(10), 0));
        button.setTextColor(selected ? Theme.BG : Theme.TEXT);
    }
    private void presetSpeed(int value) {
        customSelected = false; session.speed(value); showSpeedEditor(false); updateSpeed();
    }
    private void editSpeed() {
        draftSpeed = customSpeed; speedSlider.setProgress(draftSpeed - ControlSession.MIN_SPEED); updateSpeedDraft();
        showSpeedEditor(true);
    }
    private void showSpeedEditor(boolean editing) {
        speedEditor.setVisibility(editing ? View.VISIBLE : View.GONE);
        int menuVisibility = editing ? View.GONE : View.VISIBLE;
        settingsHeading.setVisibility(menuVisibility); connectionSettings.setVisibility(menuVisibility); speedPresets.setVisibility(menuVisibility);
        if(previewSettings!=null)previewSettings.setVisibility(menuVisibility);
        if(vgpsSettings!=null)vgpsSettings.setVisibility(menuVisibility);
        settingsHelp.setText(editing ? "Kembali" : "Panduan");
        settingsPanel.scrollTo(0, 0);
    }
    private void updateSpeedDraft() {
        speedValue.setText("Custom RC " + draftSpeed);
        if (android.os.Build.VERSION.SDK_INT >= 30) speedSlider.setStateDescription("RC " + draftSpeed);
        applySpeed.setText("Terapkan " + draftSpeed);
    }
    private void applyCustomSpeed() {
        customSpeed = draftSpeed; customSelected = true; session.speed(customSpeed);
        getPreferences(MODE_PRIVATE).edit().putInt("custom_rc_speed", customSpeed).apply(); updateSpeed();
    }
    /**
     * Menata ulang posisi setiap tombol kendali, 4 tab, dan panel secara responsif mengikuti ukuran layar & notch HP.
     */
    @android.annotation.SuppressLint("RtlHardcoded") // Flight controls keep their physical left/right positions in every locale.
    private void previewLayout() {
        int w = stage.getWidth(), h = stage.getHeight(); if (w <= 0 || h <= 0) return;
        int left = insetLeft + dp(12), right = insetRight + dp(12), bottom = insetBottom;
        // Row 1 (top 8, 44 high): logo + name | tabs | menu + link status.  Row 2 (top 58): hint | media tools.
        int identityWidth = dp(150), linkWidth = Math.min(dp(150), Math.max(dp(110), w / 7));
        place(identity, identityWidth, dp(44), Gravity.TOP | Gravity.LEFT, left, dp(8), 0, 0);
        place(link, linkWidth, dp(36), Gravity.TOP | Gravity.RIGHT, 0, dp(12), right, 0);
        place(menuButton, dp(48), dp(49), Gravity.TOP | Gravity.RIGHT, 0, dp(4), right + linkWidth + dp(6), 0);
        int tabsStart = left + identityWidth + dp(8), tabsEnd = w - right - linkWidth - dp(60);
        int tabsWidth = Math.min(dp(460), Math.max(dp(220), tabsEnd - tabsStart)), tabsLeft = tabsStart + Math.max(0, (tabsEnd - tabsStart - tabsWidth) / 2);
        if (tabBar != null) place(tabBar, tabsWidth, dp(44), Gravity.TOP | Gravity.LEFT, tabsLeft, dp(8), 0, 0);
        place(mediaQuick, -2, dp(49), Gravity.TOP | Gravity.RIGHT, 0, dp(58), right, 0);
        // Bottom: note line, then the action bar; the telemetry pill (FlightView) sits just above the bar.
        int barBottom = bottom + dp(29), barTop = h - barBottom - dp(49);
        place(flightActions, -2, dp(52), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 0, 0, barBottom - dp(1));
        place(note, w - left - right, dp(20), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 0, 0, bottom + dp(3));
        // Side panels: 2 x 2 rounded keys (Maju Mundur / Kiri Kanan and Putar kiri Putar kanan / Naik Turun).
        int areaTop = dp(126), areaBottom = barTop - dp(10), pad = dp(8);
        int size = Math.min(dp(76), Math.max(dp(48), (areaBottom - areaTop - 3 * pad) / 2)), step = size + pad, panel = 2 * size + 3 * pad;
        int py = areaTop + Math.max(0, (areaBottom - areaTop - panel) / 2);
        // Cross: 3 x 3 cells (corners empty), keys as large as the height allows (max 70 dp).
        int crossSize = Math.min(dp(70), Math.max(dp(44), (areaBottom - areaTop - 4 * pad) / 3)), crossStep = crossSize + pad, crossPanel = 3 * crossSize + 4 * pad;
        int leftSize = crossKeys ? crossSize : size, leftStep = crossKeys ? crossStep : step, leftPanel = crossKeys ? crossPanel : panel;
        int lpy = areaTop + Math.max(0, (areaBottom - areaTop - leftPanel) / 2);
        place(leftPad, leftPanel, leftPanel, Gravity.TOP | Gravity.LEFT, left, lpy, 0, 0);
        place(rightPad, panel, panel, Gravity.TOP | Gravity.RIGHT, 0, py, right, 0);
        for (HoldKey key : keys) {
            int[] cell = (int[]) key.getTag(); boolean onLeft = key.getParent() == leftPad;
            int s = onLeft ? leftSize : size, st = onLeft ? leftStep : step, cx = onLeft && crossKeys ? cell[2] : cell[0], cy = onLeft && crossKeys ? cell[3] : cell[1];
            place(key, s, s, Gravity.TOP | Gravity.LEFT, pad + cx * st, pad + cy * st, 0, 0);
        }
        place(padHover, size, dp(49), Gravity.TOP | Gravity.LEFT, pad, pad, 0, 0);
        place(leftHint, leftPanel, dp(16), Gravity.TOP | Gravity.LEFT, left, lpy - dp(19), 0, 0);
        place(rightHint, panel, dp(16), Gravity.TOP | Gravity.RIGHT, 0, py - dp(19), right, 0);
        if (connectionPage != null) place(connectionPage, w - left - right, Math.max(dp(160), h - dp(64) - bottom - dp(6)), Gravity.TOP | Gravity.LEFT, left, dp(60), 0, 0);
        int panelWidth = Math.min(dp(300), w - left - right - dp(16));
        // Menu and media panels open between the side panels, below the top rows, above the action bar.
        place(settingsPanel, panelWidth, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, dp(60), 0, bottom + dp(92));
        place(mediaPanel, panelWidth, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, dp(60), 0, 0);
        flightView.hudBounds(left, 0, w - left - right, h - bottom);
    }    private void updateStatus() {
        Telemetry t = session.policy.telemetry(); boolean fresh = session.policy.sdkReady() && t != null && t.fresh(SystemClock.elapsedRealtime());
        id.naufal.tellotouch.fpv.FlightData fd = fpvTransport == null ? null : fpvTransport.flight();
        boolean vpsLost = fresh && fd != null && fd.flying() && !fd.visionOk();
        String online = fpvTransport != null ? (vpsLost ? "FPV · VPS hilang" : "Tello FPV") : "Tello Terhubung";
        String linkText = session.simulator() ? "Simulator" : fresh ? online : "Belum terhubung";
        int linkColor = session.simulator() ? Theme.ACCENT : fresh && !vpsLost ? Theme.GREEN : fresh ? Theme.AMBER : Theme.MUTED;
        if (!linkText.contentEquals(link.getText()) || link.getCurrentTextColor() != linkColor) {
            link.setText(linkText); link.setTextColor(linkColor); link.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(linkColor));
            link.setBackground(Theme.box(0xd90d1624, dp(18), (linkColor & 0x00ffffff) | 0x99000000));
        }
        mode.setText(selectedReal ? (fpvProtocol ? "Tello FPV ▾" : "Tello asli ▾") : "Simulator ▾"); connect.setText(session.connecting() ? "Tunggu..." : "Koneksi");
        arm.setText(session.policy.armed() ? "✓ Aktif" : "Aktifkan kontrol"); arm.setTextColor(session.policy.armed() ? Theme.LIME : Theme.TEXT);
        if (shareButton != null) shareButton.setText(ShareLink.get(this).sharing() ? "Siaran: ON" : "Bagikan kamera");
        takeoff.setAlpha(session.policy.armed() && session.policy.phase() == FlightPolicy.Phase.GROUNDED ? 1 : .45f);
        FlightPolicy.Phase phase = session.policy.phase();
        boolean ground = phase == FlightPolicy.Phase.GROUNDED;
        arm.setVisibility(ground ? View.VISIBLE : View.GONE); takeoff.setVisibility(ground ? View.VISIBLE : View.GONE);
        land.setVisibility(ground ? View.GONE : View.VISIBLE);
        if (followButton != null) {
            followButton.setVisibility(ground ? View.GONE : View.VISIBLE);
            boolean on = follow.active(); followButton.setText(on ? "Ikuti ON" : "Ikuti");
            followButton.setTextColor(on ? Theme.LIME : Theme.TEXT); followButton.setSelected(on);
            followButton.setContentDescription(on ? "Hentikan ikuti orang" : "Ikuti orang di tengah kamera");
        }
        if (rthButton != null) {
            id.naufal.tellotouch.core.VgpsPilot pilot = vgps().pilot(); boolean running = vgps().active() && session.autopilot() == pilot;
            rthButton.setVisibility(!ground && vpsSource() != null ? View.VISIBLE : View.GONE);
            rthButton.setText(running ? (pilot.isRth() ? "RTH ON" : "Misi ON") : "RTH");
            rthButton.setTextColor(running ? Theme.LIME : Theme.TEXT); rthButton.setSelected(running);
            rthButton.setContentDescription(running ? "Hentikan RTH atau misi VGPS, drone hover" : "Pulang ke H memakai posisi VPS");
        }
        if (settingsPanel != null && settingsPanel.getVisibility() == View.VISIBLE) updateVgpsPanel();
        // The connection page covers the flight keys: it never stays open once the drone is (or may be) airborne.
        if (connectionPage != null && connectionPage.getVisibility() == View.VISIBLE && session.policy.flightIntent()) closePanels();
        styleTabs(); updateConnectionPage();
        if (SystemClock.elapsedRealtime() >= mediaFeedbackUntil || (phase != FlightPolicy.Phase.GROUNDED && phase != FlightPolicy.Phase.FLYING)) {
            note.setText(session.policy.note()); note.setTextColor(Theme.MUTED);
        }
    }
    private void releaseKeys() { for (HoldKey key : keys) key.release(); session.input.clear(); }
    private void tickRecordState() {
        if (recState == null || media == null) return; boolean rec = media.recording(); long now = SystemClock.elapsedRealtime();
        if (rec && recordingSince == 0) recordingSince = now; else if (!rec) recordingSince = 0;
        String text = rec ? String.format(java.util.Locale.US, "●  Merekam %02d:%02d", (now - recordingSince) / 60000, (now - recordingSince) / 1000 % 60) : media.finishing() ? "Menyimpan…" : "Siap";
        if (!text.contentEquals(recState.getText())) { recState.setText(text); recState.setTextColor(rec ? Theme.RED : Theme.MUTED); }
    }
    private long statsAt;
    /** Every 5 s while the camera runs: decoder/stream counters to logcat (tag TelloVideoStats), read over USB. */
    private void logVideoStats() {
        long now = SystemClock.elapsedRealtime(); TelloVideo v = video;
        if (v == null || now - statsAt < 5000) return;
        statsAt = now;
        id.naufal.tellotouch.video.FrameTiming.Snapshot t = v.frameTiming(); v.resetFrameTiming();
        android.util.Log.i("TelloVideoStats", "mode=" + (fpvTransport != null && session.transport() == fpvTransport ? "FPV" : "SDK")
                + " fps=" + v.fps() + " gaps>100ms=" + t.gapsOver100Ms() + " p95=" + t.p95Ms() + " p99=" + t.p99Ms() + " max=" + t.maxMs() + " n=" + t.samples()
                + " lastFrameAgo=" + (v.lastFrame() == 0 ? -1 : now - v.lastFrame()) + " | " + v.diagnostics()
                + (fpvTransport == null ? "" : " | " + fpvTransport.diagnostics()));
    }
    /** Simulator only: AI ON shows a person walking in a larger practice field, seen and "detected" like the real camera. */
    private void simPerson(boolean on) {
        SimTransport sim = session.transport() instanceof SimTransport s ? s : null;
        if (on && sim == null) return;
        simPersonOn = on;
        if (on) { simPeople = new id.naufal.tellotouch.core.SimPeople(); simPeople.start(SystemClock.elapsedRealtime()); sim.bounds(12); }
        else { if (follow.active()) session.cancelAutopilot("Orang simulasi dimatikan; ikuti orang dihentikan."); simPeople = null; latestPeople = null; flightView.people(null); flightView.simPeople(null); }
        ai.setText(on ? "AI ON" : "AI OFF"); ai.setTextColor(on ? Theme.LIME : Theme.MUTED);
        // Same labels as the real detector: in the simulator, "detection" is the simulated person.
        ai.setContentDescription(on ? "Matikan deteksi orang" : "Aktifkan deteksi orang");
        flightView.aiStatus(on ? "AI: orang simulasi" : "AI Orang: OFF");
        session.policy.message(on ? "Orang simulasi muncul di depan drone dan mulai berjalan setelah 6 detik. Take off, lalu tekan Ikuti." : "Orang simulasi dimatikan.");
        updateStatus();
    }
    private void tickSimPerson() {
        SimTransport sim = session.transport() instanceof SimTransport s ? s : null;
        if (simPersonOn && sim == null) simPerson(false);
        if (sim != null && !simPersonOn && session.policy.phase() == FlightPolicy.Phase.GROUNDED) {
            double wanted = simField ? 30 : 2.2; // VGPS practice field or the training room
            if (sim.bounds() != wanted) sim.bounds(wanted);
        }
        if (!simPersonOn || sim == null) return;
        long now = SystemClock.elapsedRealtime();
        id.naufal.tellotouch.core.SimPeople.Pose pose = new id.naufal.tellotouch.core.SimPeople.Pose(sim.x(), sim.z(), sim.heading(), Math.max(.2, sim.height()));
        simPeople.record(now, pose);
        flightView.simPeople(simPeople.visible(now, pose));
        java.util.List<id.naufal.tellotouch.ai.PersonBox> seen = simPeople.detect(now);
        if (seen == null) return;
        PeopleResult result = new PeopleResult(seen, now, 40);
        latestPeople = result; flightView.people(result); follow.observe(seen, now, now);
    }
    private void tickFollow() {
        String ended = follow.takeEnded();
        if (ended != null) { if (session.autopilot() == followPilot) session.autopilot(null); session.policy.message(ended); }
        String shown = follow.active() ? follow.status() : null;
        if (!java.util.Objects.equals(shown, followShown)) { followShown = shown; flightView.follow(shown); if (shown != null) session.policy.message(shown); }
    }
    private void toggleFollow() {
        releaseKeys();
        if (follow.active()) { session.cancelAutopilot("Ikuti orang dimatikan. Drone hover."); updateStatus(); return; }
        String problem = session.policy.phase() != FlightPolicy.Phase.FLYING || !session.policy.armed() ? "Take off dahulu, lalu tekan Ikuti."
                : fpvTransport != null && session.transport() == fpvTransport ? "Ikuti orang butuh mode Tello asli (SDK): mode protokol FPV tidak mengirim arah drone (yaw)."
                : !follow.hasYaw(SystemClock.elapsedRealtime()) ? "Arah drone (yaw) dari telemetri belum masuk. Tunggu sebentar lalu coba lagi." : null;
        if (problem != null) { session.policy.message(problem); updateStatus(); return; }
        if (session.simulator()) { if (!simPersonOn) simPerson(true); }
        else if (!people.enabled()) people.enable(true);
        follow.start(SystemClock.elapsedRealtime()); session.autopilot(followPilot);
        session.policy.message(follow.status()); updateStatus();
    }
    private void cycleFollowDistance() {
        double[] options = id.naufal.tellotouch.core.FollowController.DISTANCES_M; int next = 0;
        for (int i = 0; i < options.length; i++) if (Math.abs(options[i] - follow.targetM()) < .01) next = (i + 1) % options.length;
        follow.targetM(options[next]); getPreferences(MODE_PRIVATE).edit().putFloat("follow_distance", (float) options[next]).apply();
        followDistance.setText(followDistanceLabel());
    }
    private String followDistanceLabel() { return String.format(java.util.Locale.US, "Jarak ikuti orang: %.1f m", follow.targetM()).replace('.', ','); }

    // ---- VGPS / RTH -------------------------------------------------------------------------------------------
    private id.naufal.tellotouch.core.VgpsSession vgps() { return ((TelloApplication) getApplication()).vgps; }
    /** Protocol FPV (MVO + IMU) or the simulator. SDK mode has no position, so no VGPS there. */
    private id.naufal.tellotouch.core.Vps.Source vpsSource() { return session.transport() instanceof id.naufal.tellotouch.core.Vps.Source s ? s : null; }
    private int vgpsRc() { return Math.max(20, Math.min(id.naufal.tellotouch.core.VgpsPilot.MAX_RC, session.speed())); }
    private void buildVgpsSettings() {
        android.content.SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        rthLand = prefs.getBoolean("rth_land", true); rthMinCm = prefs.getInt("rth_min_cm", 0); simField = prefs.getBoolean("sim_field", false);
        vgpsSensors = new VgpsSensors(this);
        vgpsSettings = linear(true);
        TextView head = label("VGPS / RTH", 10, Theme.LIME, true); vgpsSettings.addView(head, new LinearLayout.LayoutParams(-1, dp(26)));
        vgpsStatus = label("", 10, Theme.TEXT, true); vgpsStatus.setGravity(Gravity.CENTER_VERTICAL | Gravity.LEFT); vgpsStatus.setPadding(dp(6), dp(4), dp(6), dp(4));
        vgpsStatus.setBackground(Theme.box(Theme.KEY, dp(10), Theme.LINE)); vgpsSettings.addView(vgpsStatus, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout row1 = linear(false);
        vgpsHome = button("Set H di sini", Theme.KEY, Theme.TEXT, v -> { session.policy.message(vgps().setHomeHere(vpsSource() == null ? null : vpsSource().vps(), SystemClock.elapsedRealtime())); updateStatus(); });
        vgpsHome.setContentDescription("Simpan posisi drone sekarang sebagai titik pulang H"); weighted(row1, vgpsHome, 40);
        vgpsRthLand = button("", Theme.KEY, Theme.TEXT, v -> { rthLand = !rthLand; getPreferences(MODE_PRIVATE).edit().putBoolean("rth_land", rthLand).apply(); updateVgpsPanel(); });
        weighted(row1, vgpsRthLand, 40); vgpsSettings.addView(row1);
        vgpsRthHeight = button("", Theme.KEY, Theme.TEXT, v -> {
            int next = 0; for (int i = 0; i < RTH_HEIGHTS_CM.length; i++) if (RTH_HEIGHTS_CM[i] == rthMinCm) next = (i + 1) % RTH_HEIGHTS_CM.length;
            rthMinCm = RTH_HEIGHTS_CM[next]; getPreferences(MODE_PRIVATE).edit().putInt("rth_min_cm", rthMinCm).apply(); updateVgpsPanel();
        });
        vgpsRthHeight.setContentDescription("Ganti ketinggian minimum RTH"); vgpsSettings.addView(vgpsRthHeight, new LinearLayout.LayoutParams(-1, dp(40)));
        vgpsMission = button("", Theme.KEY, Theme.LIME, v -> startVgpsMission(false)); vgpsSettings.addView(vgpsMission, new LinearLayout.LayoutParams(-1, dp(44)));
        vgpsGeoMission = button("Misi VGPS di peta (H satelit)", Theme.KEY, Theme.LIME, v -> startVgpsMission(true)); vgpsSettings.addView(vgpsGeoMission, new LinearLayout.LayoutParams(-1, dp(44)));
        LinearLayout row2 = linear(false);
        vgpsGps = button("", Theme.KEY, Theme.TEXT, v -> toggleVgpsSensors()); weighted(row2, vgpsGps, 40);
        vgpsSync = button("Sinkron VGPS", Theme.KEY, Theme.TEXT, v -> syncVgps());
        vgpsSync.setContentDescription("Sinkron VGPS: berdiri di H, arahkan kamera belakang HP ke drone"); weighted(row2, vgpsSync, 40); vgpsSettings.addView(row2);
        vgpsMap = button("Lokasi terakhir drone di Maps", Theme.KEY, Theme.TEXT, v -> openDroneMap()); vgpsSettings.addView(vgpsMap, new LinearLayout.LayoutParams(-1, dp(40)));
        vgpsSimField = button("", Theme.KEY, Theme.TEXT, v -> {
            if (session.policy.flightIntent()) { session.policy.message("Landing dahulu untuk mengganti ukuran area simulator."); return; }
            simField = !simField; getPreferences(MODE_PRIVATE).edit().putBoolean("sim_field", simField).apply(); updateVgpsPanel();
            session.policy.message(simField ? "Simulator: lapangan 60×60 m untuk latihan RTH / misi VGPS." : "Simulator: ruangan latihan 4,4×4,4 m.");
        });
        vgpsSettings.addView(vgpsSimField, new LinearLayout.LayoutParams(-1, dp(40)));
        TextView help = label("RTH & misi VGPS memakai posisi VPS drone (kamera bawah), bukan GPS. Hanya mode protokol FPV atau Simulator. Butuh lantai/tanah bertekstur dan terang, tinggi 0,5–5 m. Tidak ada penghindar rintangan. Tombol gerak, Hover atau Land menghentikannya.", 9, Theme.MUTED, false);
        help.setPadding(dp(4), dp(4), dp(4), dp(6)); vgpsSettings.addView(help, new LinearLayout.LayoutParams(-1, -2));
        updateVgpsPanel();
    }
    private void updateVgpsPanel() {
        if (vgpsSettings == null) return;
        long now = SystemClock.elapsedRealtime(); id.naufal.tellotouch.core.Vps.Source src = vpsSource(); id.naufal.tellotouch.core.VgpsSession g = vgps();
        String text = src == null ? "Mode ini tidak punya posisi VPS.\nPilih Menu → mode Tello asli — protokol FPV, atau Simulator." : g.status(src.vps(), now);
        if (vgpsSensors != null && vgpsSensors.running()) {
            android.location.Location l = vgpsSensors.location(); double az = vgpsSensors.azimuth();
            text += "\nGPS HP: " + (l == null ? "mencari…" : String.format(java.util.Locale.US, "±%.0f m", l.getAccuracy()))
                    + " · Kompas: " + (Double.isNaN(az) ? (vgpsSensors.phoneFlat() ? "tegakkan HP" : "menunggu") : String.format(java.util.Locale.US, "%.0f°", az))
                    + (vgpsSensors.compassAccuracy() >= 0 && vgpsSensors.compassAccuracy() < 2 ? " (kalibrasi: gerakan angka 8)" : "");
        }
        if (!text.contentEquals(vgpsStatus.getText())) vgpsStatus.setText(text);
        vgpsRthLand.setText(rthLand ? "RTH: mendarat di H" : "RTH: hover di H");
        vgpsRthHeight.setText(rthMinCm == 0 ? "RTH tinggi: tetap (tidak naik)" : String.format(java.util.Locale.US, "RTH naik dulu ke %.0f m", rthMinCm / 100.0));
        id.naufal.tellotouch.mission.Mission plan = id.naufal.tellotouch.mission.VgpsRoute.latest;
        boolean running = g.active() && session.autopilot() == g.pilot() && !g.pilot().isRth();
        vgpsMission.setText(running ? "Hentikan misi VGPS" : plan == null ? "Misi VGPS: belum ada rencana" : "Misi VGPS: " + plan.name + " · " + plan.photos + " foto");
        boolean geo = plan != null && g.sync() != null && new id.naufal.tellotouch.mission.SatelliteState(this).hasHome;
        vgpsGeoMission.setVisibility(geo && !running ? View.VISIBLE : View.GONE);
        boolean permitted = vgpsSensors.permitted();
        vgpsGps.setText(!permitted ? "Izinkan lokasi HP" : vgpsSensors.running() ? "GPS + kompas ON" : "GPS + kompas OFF");
        vgpsGps.setTextColor(vgpsSensors.running() ? Theme.LIME : Theme.TEXT);
        vgpsSync.setAlpha(vgpsSensors.running() && session.policy.phase() == FlightPolicy.Phase.FLYING ? 1 : .45f);
        vgpsMap.setVisibility(lastDronePosition() != null && !session.policy.flightIntent() ? View.VISIBLE : View.GONE);
        vgpsSimField.setVisibility(session.simulator() ? View.VISIBLE : View.GONE);
        vgpsSimField.setText(simField ? "Area simulator: lapangan 60 m" : "Area simulator: ruangan 4,4 m");
    }
    private String vgpsFlightProblem() {
        if (session.policy.phase() != FlightPolicy.Phase.FLYING || !session.policy.armed()) return "Take off dahulu.";
        if (vpsSource() == null) return "RTH / misi VGPS butuh posisi VPS: pilih mode Tello asli — protokol FPV, atau Simulator. Mode SDK tidak mengirim posisi.";
        return null;
    }
    private void toggleRth() {
        releaseKeys(); id.naufal.tellotouch.core.VgpsSession g = vgps();
        if (g.active() && session.autopilot() == g.pilot()) { session.cancelAutopilot((g.pilot().isRth() ? "RTH" : "Misi VGPS") + " dihentikan. Drone hover."); updateStatus(); return; }
        String problem = vgpsFlightProblem();
        if (problem != null) { session.policy.message(problem); updateStatus(); return; }
        try { beginVgps(g.startRth(vpsSource(), rthMinCm, rthLand, vgpsRc(), SystemClock.elapsedRealtime())); }
        catch (IllegalStateException e) { session.policy.message(e.getMessage()); updateStatus(); }
    }
    private void startVgpsMission(boolean onMap) {
        releaseKeys(); id.naufal.tellotouch.core.VgpsSession g = vgps();
        if (g.active() && session.autopilot() == g.pilot()) { session.cancelAutopilot("Misi VGPS dihentikan. Drone hover."); updateStatus(); return; }
        String problem = vgpsFlightProblem();
        if (problem != null) { session.policy.message(problem); updateStatus(); return; }
        id.naufal.tellotouch.mission.GeoReference ref = onMap ? new id.naufal.tellotouch.mission.SatelliteState(this).reference() : null;
        if (onMap && ref == null) { session.policy.message("H satelit belum ditandai di Misi → Peta."); return; }
        try { beginVgps(g.startMission(vpsSource(), id.naufal.tellotouch.mission.VgpsRoute.latest, ref, rthLand, vgpsRc(), SystemClock.elapsedRealtime())); closePanels(); }
        catch (IllegalStateException | IllegalArgumentException e) { session.policy.message(e.getMessage()); updateStatus(); }
    }
    private void beginVgps(id.naufal.tellotouch.core.VgpsPilot pilot) {
        session.autopilot(pilot);
        session.policy.message(pilot.isRth() ? "RTH dimulai (RC " + vgpsRc() + "). Tombol gerak, Hover atau RTH ON menghentikannya."
                : "Misi VGPS dimulai: " + pilot.size() + " titik (RC " + vgpsRc() + "). Tombol gerak atau Hover menghentikannya.");
        updateStatus();
    }
    private void tickVgps() {
        id.naufal.tellotouch.core.VgpsSession g = vgps(); long now = SystemClock.elapsedRealtime();
        id.naufal.tellotouch.core.Vps.Source src = vpsSource();
        String auto = g.tick(src == null ? null : src.vps(), session.policy.flightIntent(), now);
        if (auto != null && !follow.active()) session.policy.message(auto);
        id.naufal.tellotouch.core.VgpsPilot pilot = g.pilot();
        if (pilot != null) {
            for (String shot = pilot.takePhoto(); shot != null; shot = pilot.takePhoto()) {
                if (session.simulator()) session.policy.message("Foto simulasi · " + shot); else capturePhoto();
            }
            boolean landNow = pilot.takeLand(); String outcome = pilot.takeOutcome();
            if (landNow) session.land(outcome != null ? outcome : "Tiba di H. Mendarat.");
            else if (outcome != null) session.policy.message(outcome);
            if (pilot.finished()) { if (session.autopilot() == pilot) session.autopilot(null); g.clearPilot(); updateStatus(); }
        }
        String shown = g.active() && session.autopilot() == g.pilot() ? g.pilot().status() : null;
        if (!follow.active() && !java.util.Objects.equals(shown, vgpsShown)) { vgpsShown = shown; flightView.follow(shown); }
        id.naufal.tellotouch.core.Vgps.LatLon last = g.lastDrone();
        if (last != null && g.lastDroneAt() > vgpsSavedAt && now - vgpsSavedAt > 3000) {
            vgpsSavedAt = now;
            getPreferences(MODE_PRIVATE).edit().putString("vgps_last_lat", Double.toString(last.lat())).putString("vgps_last_lon", Double.toString(last.lon())).putLong("vgps_last_at", System.currentTimeMillis()).apply();
        }
    }
    private double[] lastDronePosition() {
        android.content.SharedPreferences p = getPreferences(MODE_PRIVATE);
        try {
            double lat = Double.parseDouble(p.getString("vgps_last_lat", "NaN")), lon = Double.parseDouble(p.getString("vgps_last_lon", "NaN"));
            return Double.isFinite(lat) && Double.isFinite(lon) ? new double[]{lat, lon, p.getLong("vgps_last_at", 0)} : null;
        } catch (NumberFormatException e) { return null; }
    }
    private void openDroneMap() {
        if (session.policy.flightIntent()) { session.policy.message("Landing dahulu: membuka Maps membuat aplikasi kehilangan fokus."); return; }
        double[] at = lastDronePosition(); if (at == null) { session.policy.message("Belum ada lokasi drone: butuh Sinkron VGPS saat terbang."); return; }
        String ll = String.format(java.util.Locale.US, "%.7f,%.7f", at[0], at[1]);
        try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:" + ll + "?q=" + ll + "(Drone%20terakhir)"))); }
        catch (android.content.ActivityNotFoundException e) { session.policy.message("Tidak ada aplikasi peta. Koordinat: " + ll); }
    }
    private void toggleVgpsSensors() {
        if (vgpsSensors.running()) { vgpsSensorsWanted = false; vgpsSensors.stop(); updateVgpsPanel(); return; }
        if (!vgpsSensors.permitted()) {
            // The permission dialog takes window focus, and focus loss lands the drone: ask only on the ground.
            if (session.policy.flightIntent()) { session.policy.message("Landing dahulu untuk memberi izin lokasi."); return; }
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST_LOCATION); return;
        }
        String problem = vgpsSensors.start(); vgpsSensorsWanted = problem == null;
        session.policy.message(problem != null ? problem : "GPS + kompas HP aktif. Untuk sinkron: berdiri di H, terbangkan drone 5–15 m, arahkan kamera belakang HP ke drone, tekan Sinkron VGPS.");
        updateVgpsPanel();
    }
    private void syncVgps() {
        releaseKeys();
        if (session.policy.phase() != FlightPolicy.Phase.FLYING) { session.policy.message("Sinkron VGPS dilakukan saat drone terbang 5–15 m dari H."); return; }
        if (vpsSource() == null) { session.policy.message("Sinkron VGPS butuh mode protokol FPV atau Simulator."); return; }
        if (!vgpsSensors.running()) { session.policy.message("Nyalakan GPS + kompas HP dahulu."); return; }
        android.location.Location l = vgpsSensors.location(); double az = vgpsSensors.azimuth();
        if (l == null) { session.policy.message("GPS HP belum dapat lokasi. Tunggu di tempat terbuka."); return; }
        if (Double.isNaN(az)) { session.policy.message(vgpsSensors.phoneFlat() ? "Tegakkan HP: arahkan kamera belakang ke drone." : "Kompas HP belum siap."); return; }
        if (vgpsSensors.compassAccuracy() >= 0 && vgpsSensors.compassAccuracy() < 2) { session.policy.message("Kompas HP belum terkalibrasi. Gerakkan HP membentuk angka 8, lalu coba lagi."); return; }
        try {
            id.naufal.tellotouch.core.Vgps s = vgps().sync(l.getLatitude(), l.getLongitude(), l.getAccuracy(), az, vpsSource().vps(), SystemClock.elapsedRealtime());
            id.naufal.tellotouch.core.Vgps.LatLon at = vgps().lastDrone();
            session.policy.message(String.format(java.util.Locale.US, "VGPS sinkron: utara VPS = %.0f° utara asli. Drone ≈ %.6f, %.6f (±%.0f m).", s.trueHeading(0), at.lat(), at.lon(), s.gpsAccuracyM + 3));
        } catch (IllegalArgumentException e) { session.policy.message(e.getMessage()); }
        updateStatus();
    }
    private void updateMicButton() {
        if (mic == null) return;
        boolean on = voiceWanted && voice != null && (voice.listening() || voice.loading());
        mic.setText(voice != null && voice.loading() ? "Mic…" : on ? "Mic ON" : "Mic OFF");
        mic.setTextColor(on ? Theme.LIME : Theme.MUTED); mic.setSelected(on);
        mic.setContentDescription(on ? "Matikan perintah suara" : "Aktifkan perintah suara take off dan landing");
        mic.invalidate();
    }
    private void toggleVoice() {
        if (voiceWanted) { voiceWanted = false; voice.stop(); session.policy.message("Mic OFF · perintah suara dimatikan"); updateMicButton(); updateStatus(); return; }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            // The permission dialog takes window focus, and focus loss lands the drone: ask only on the ground.
            if (session.policy.flightIntent()) { session.policy.message("Landing dahulu untuk memberi izin mikrofon"); updateStatus(); return; }
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQUEST_MIC); return;
        }
        voiceWanted = true; if (resumed) voice.start(); updateMicButton();
    }
    /** Same calls as the Take off / Land buttons, so every FlightPolicy gate (armed, battery, telemetry) still applies. */
    private void onVoice(id.naufal.tellotouch.voice.VoiceCommand.Action action, String heard) {
        if (!voiceWanted || !resumed || !focused) return;
        releaseKeys();
        if (action == id.naufal.tellotouch.voice.VoiceCommand.Action.TAKEOFF) {
            boolean grounded = session.policy.phase() == FlightPolicy.Phase.GROUNDED;
            session.takeoff();
            session.policy.message(grounded && session.policy.phase() == FlightPolicy.Phase.TAKING_OFF ? "Suara \"" + heard + "\" · Take off diminta. Menunggu telemetri."
                    : "Suara \"" + heard + "\" ditolak · " + (session.policy.phase() != FlightPolicy.Phase.GROUNDED ? "drone sudah terbang" : "tekan Aktifkan kontrol dahulu"));
        } else {
            if (session.policy.flightIntent()) session.land("Suara \"" + heard + "\" · Landing diminta. Menunggu telemetri.");
            else session.policy.message("Suara \"" + heard + "\" · drone sudah di darat");
        }
        mic.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM);
        updateStatus();
    }
    /**
     * 1.15.2: while a real Tello is connected and this screen is in front, keep the phone's Wi-Fi in low-latency mode
     * (no power-save naps, fewer background scans). Without it, Android may delay sticks by 100-300 ms during scans,
     * which the phone does often when it sees a known network with internet (e.g. a campus hotspot) next to TELLO.
     */
    private android.net.wifi.WifiManager.WifiLock wifiLock;
    private void updateWifiLock() {
        boolean want = resumed && droneNetwork != null && !session.simulator();
        if (want && wifiLock == null) {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wm == null) return;
            int mode = android.os.Build.VERSION.SDK_INT >= 29 ? android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY : android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            try { wifiLock = wm.createWifiLock(mode, "skom-drone-tello"); wifiLock.setReferenceCounted(false); wifiLock.acquire(); }
            catch (RuntimeException e) { wifiLock = null; android.util.Log.w("TelloWifi", "WifiLock unavailable", e); }
        } else if (!want && wifiLock != null) releaseWifiLock();
    }
    private void releaseWifiLock() { if (wifiLock != null) { try { if (wifiLock.isHeld()) wifiLock.release(); } catch (RuntimeException ignored) { } wifiLock = null; } }
    private void hover() { releaseKeys(); session.clearInput(); session.policy.message("Hover diminta. Lepas semua tombol gerak."); }
    private void chooseMode() {
        if (session.policy.flightIntent()) { session.policy.message("Landing dahulu sebelum mengganti mode."); return; }
        new AlertDialog.Builder(this).setTitle("Pilih mode latihan / terbang").setItems(new String[]{"Simulator — tanpa drone", "Tello asli — SDK (stabil)", "Tello asli — protokol FPV (eksperimen)"}, (d, which) -> {
            releaseKeys(); stopVideo(); fpvTransport = null;
            if (which == 0) { selectedReal = false; fpvProtocol = false; droneNetwork = null; session.connect(new SimTransport()); }
            else { selectedReal = true; fpvProtocol = which == 2; droneNetwork = null; session.connect(new OfflineTransport()); connectionMenu(); }
            updateStatus();
        }).show();
    }
    private void connectionMenu() {
        if (session.policy.flightIntent()) { session.policy.message("Landing dahulu sebelum mengubah koneksi."); return; }
        new AlertDialog.Builder(this).setTitle("Koneksi Tello")
            .setMessage("1. Nyalakan Tello dan tutup TelloFPV/aplikasi pengendali lain.\n2. Hubungkan HP ke Wi-Fi TELLO-XXXXXX.\n3. Kembali ke sini, pilih Hubungkan.\n\nKoneksi ini tidak melakukan take off otomatis."
                    + (fpvProtocol ? "\n\nPROTOKOL FPV (eksperimen): matikan lalu nyalakan Tello dulu jika sebelumnya dipakai di mode SDK atau Misi. Uji dulu di darat: video, telemetri, lalu take off rendah." : ""))
            .setNeutralButton("Wi-Fi HP", (d, w) -> startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)))
            .setNegativeButton("Kembali", null).setPositiveButton("Hubungkan", (d, w) -> connectDrone()).show();
    }
    private void connectDrone() {
        if (session.policy.flightIntent()) return;
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE); Network found = null;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(n); LinkProperties props = cm.getLinkProperties(n);
            if (caps == null || props == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
            for (LinkAddress address : props.getLinkAddresses()) if (address.getAddress().getHostAddress().startsWith("192.168.10.")) found = n;
        }
        if (found == null) { session.policy.message("Wi-Fi TELLO belum ditemukan. Hubungkan HP ke TELLO-XXXXXX."); updateStatus(); return; }
        stopVideo(); droneNetwork = found; selectedReal = true;
        id.naufal.tellotouch.core.Transport next;
        if (fpvProtocol) { FpvTransport created = new FpvTransport(found); created.bitrate(fpvBitrate); fpvTransport = created; next = created; }
        else { fpvTransport = null; next = new UdpTransport(found); }
        if (session.connect(next)) { startVideo(); updateStatus(); }
    }
    private void startVideo() {
        if (!resumed || droneNetwork == null || surface == null || video != null) return;
        if (fpvTransport != null && session.transport() == fpvTransport) {
            // Low-level protocol: only clean pictures reach the decoder, so smooth handling is always safe.
            video = new TelloVideo(FpvTransport.HOST, FpvTransport.VIDEO_PORT, fpvTransport); video.smooth(true);
        } else { video = new TelloVideo(); video.smooth(smoothVideo); }
        flightView.video(video); video.start(droneNetwork, surface); session.video(true); videoAspect(videoFeed.getWidth(), videoFeed.getHeight());
        if (people != null) people.active(focused);
    }
    private void videoAspect(int w, int h) {
        if (w <= 0 || h <= 0) return;
        // Fit the real video Surface; async copies contain only video, without controls/HUD.
        id.naufal.tellotouch.ai.BoxMath.Fit fit = PreviewLayout.transform(w, h, videoWidth, videoHeight,previewMode);
        int tw = Math.round(fit.width()), th = Math.round(fit.height());
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) texture.getLayoutParams();
        if (p.width != tw || p.height != th || p.gravity != Gravity.CENTER) {
            texture.setLayoutParams(new FrameLayout.LayoutParams(tw, th, Gravity.CENTER));
            if (people != null) people.reset();
        }
        flightView.videoSize(videoWidth, videoHeight);
    }
    private void stopVideo() { stopVideo(true); }
    /** @param stopDroneStream false when only the local receiver is rebuilt: the drone keeps streaming. */
    private void stopVideo(boolean stopDroneStream) {
        latestPeople = null; if (personSound != null) personSound.audible(false);
        if (media != null) media.invalidateFrames();
        if (media != null) media.stop("Kamera ditutup; rekaman diselesaikan"); lastTextureFrame = 0;
        if (people != null) people.active(false);
        if (video != null) { video.close(); if (stopDroneStream) session.video(false); }
        video = null; if (flightView != null) flightView.video(null);
    }
    private boolean cameraReady() {
        if (session.simulator() || video == null || surface == null || !surface.isValid() || lastTextureFrame == 0 || SystemClock.elapsedRealtime() - lastTextureFrame > 1000) {
            media.message("Hubungkan Tello dan tunggu gambar kamera untuk foto/video"); return false;
        }
        if (android.os.Build.VERSION.SDK_INT < 29 && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            if (session.policy.flightIntent()) { media.message("Landing dahulu untuk memberikan izin penyimpanan"); return false; }
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 40); return false;
        }
        return true;
    }
    private void capturePhoto() { if (cameraReady()) media.photo(surface, videoWidth, videoHeight, lastTextureFrame); }
    private void toggleRecord() {
        if (media.recording()) { media.stop(null); return; }
        if (media.finishing()) { media.message("Tunggu sampai video selesai disimpan"); return; }
        if (cameraReady()) media.start(video, videoWidth, videoHeight);
    }
    private void showGallery() {
        if (session.policy.flightIntent()) { media.message("Landing dahulu sebelum membuka Galeri"); return; }
        GalleryFile.Saved saved = media.lastSaved();
        if (saved == null) { media.message("Hasil ada di Galeri: Pictures atau Movies / TelloTouch / Asli dan AI"); return; }
        try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(saved.uri(), saved.mime()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
        catch (android.content.ActivityNotFoundException e) { media.message("Buka Galeri atau Files: " + saved.folder() + saved.name()); }
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 40) media.message(grants.length > 0 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
                ? "Izin siap; tekan Foto atau Rekam kembali" : "Izin penyimpanan diperlukan pada Android 8–9");
        if (request == REQUEST_LOCATION) {
            if (vgpsSensors != null && vgpsSensors.permitted()) toggleVgpsSensors();
            else session.policy.message("Izin lokasi presisi ditolak: RTH tetap bisa, tetapi Sinkron VGPS dan peta tidak.");
            updateVgpsPanel();
        }
        if (request == REQUEST_MIC) {
            if (grants.length > 0 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) { voiceWanted = true; if (resumed) voice.start(); }
            else session.policy.message("Izin mikrofon ditolak; perintah suara tidak aktif");
            updateMicButton(); updateStatus();
        }
    }
    private void openMissions() {
        if (session.policy.flightIntent() || session.connecting()) {
            session.policy.message("Mendarat dan tunggu koneksi selesai sebelum membuka Misi."); return;
        }
        if (media != null && (media.recording() || media.finishing() || media.photoBusy())) {
            media.message("Selesaikan foto/rekaman sebelum membuka Misi."); return;
        }
        releaseKeys(); stopVideo();
        // Exclusive handoff: manual RC/UDP is disconnected before mission control
        // can bind the same Tello ports. Returning requires a fresh manual connect.
        if (!session.connect(new OfflineTransport())) return;
        selectedReal = true; closePanels();
        startActivity(new Intent(this, id.naufal.tellotouch.mission.MissionActivity.class));
    }
    private void confirmEmergency() {
        releaseKeys();
        new AlertDialog.Builder(this).setTitle("Matikan motor darurat?")
            .setMessage("Motor langsung berhenti dan drone bisa jatuh. Untuk mendarat biasa gunakan Land.")
            .setNegativeButton("Kembali", null).setPositiveButton("MATIKAN MOTOR", (d, w) -> session.emergency()).show();
    }
    private void help() {
        if (session.policy.flightIntent()) { session.policy.message("Landing dahulu sebelum membuka panduan lengkap."); return; }
        new AlertDialog.Builder(this).setTitle("SKOM DRONE / author: zekken")
            .setMessage("Mulai: Aktifkan kontrol → Take off → tahan tombol → Land.\n\nW/S: maju / mundur\nA/D: geser kiri / kanan\nQ/E: putar kiri / kanan\nR/F: naik / turun\n\nBisa tekan beberapa tombol sekaligus. Lepas jari untuk hover. Pelan = RC 25; Normal = 40. Menu → Custom: geser 1–100 atau tekan −/+, lalu Terapkan. Semua arah, naik/turun dan putar memakai angka ini; bukan km/jam. Angka custom diingat, tetapi aplikasi mulai ulang pada Pelan 25.\n\nKeyboard USB/Bluetooth: WASD QERF, T take off, L land, Space hover.\n\nPerintah suara: tekan Mic di bilah bawah sampai Mic ON. Ucapkan \"take off\" setelah Aktifkan kontrol, dan \"landing\" atau \"land\" untuk mendarat. Bahasa Inggris, offline tanpa internet. Ucapkan perintahnya saja, lalu diam sebentar. Take off lewat suara tetap memakai pengaman yang sama dengan tombol. Mic mati saat aplikasi ditinggalkan.\n\nIkuti orang (eksperimen): saat terbang, arahkan kamera ke orang lalu tekan Ikuti. Drone hanya memutar badan dan maju/mundur untuk menjaga jarak (Menu: 2,5 / 3,5 / 5 m), tidak naik/turun dan tidak bergeser samping. Tidak ada penghindar rintangan: drone bisa menabrak pohon atau tembok di jalurnya. Tombol gerak mana pun, Hover, Land atau perintah suara landing langsung menghentikannya. Bila orang hilang, drone diam di tempat dan hanya menoleh; setelah 6 detik ikuti berhenti. Hanya mode Tello asli (SDK). Latihan: Simulator → AI ON memunculkan orang simulasi.\n\nRTH / VGPS (eksperimen, mode protokol FPV atau Simulator): posisi diambil dari VPS drone (kamera bawah), seperti Tello FPV. H tersimpan otomatis saat take off. Tombol RTH: naik ke tinggi minimum (Menu), menghadap H, terbang pulang, lalu mendarat atau hover. Misi VGPS menerbangkan rencana terakhir dari Misi → Rencana (Lurus, Persegi, dst.) dengan posisi VPS. Sinkron VGPS (opsional): berdiri di H, GPS + kompas ON, terbangkan drone 5–15 m, arahkan kamera belakang HP ke drone, tekan Sinkron; setelah itu posisi drone tampil sebagai koordinat dan misi bisa memakai H satelit. Batas: VPS butuh permukaan bertekstur dan terang, tinggi rendah; di atas air, lantai polos/mengkilap, gelap atau angin kencang posisi hilang dan autopilot berhenti (drone hover). Batas 60 m dari H. Tidak ada penghindar rintangan. Tombol gerak, Hover, Land atau RTH ON menghentikannya.\n\nAI Orang: tekan ON untuk kotak orang dan skor pada kamera Tello. Model EfficientDet-Lite0 INT8 berjalan offline di HP. Simulator tidak memiliki orang/kamera untuk dideteksi. Deteksi tidak mengendalikan drone dan bisa melewatkan orang kecil, gelap, atau tertutup.\n\nSuara ON/OFF: tombol speaker di sebelah AI. Suara MP3 berulang selama orang terdeteksi pada kamera live. Pilih suaranya di Media → Suara orang (\"Selamat Hari Ibu!\" atau suara asli). Berhenti saat tidak ada orang, AI OFF, kamera terputus, atau aplikasi kehilangan fokus. Pilihan suara diingat; volume mengikuti volume media HP.\n\nMode simulator untuk latihan tanpa drone. Aplikasi tidak menghindari tembok. Gunakan propeller guard dan ruang yang cukup.\n\nSaat aplikasi kehilangan fokus, kontrol dinetralkan dan landing diminta. Landing hanya ditampilkan selesai setelah telemetri mendukungnya.")
            .setNeutralButton("Foto / video", (d, w) -> new AlertDialog.Builder(this).setTitle("Foto / video · SKOM DRONE")
                    .setMessage("Kamera menjadi latar seluruh layar. Tombol WASD dan Q/E/R/F transparan dan dapat ditahan bersama. Menu kiri atas berisi mode, koneksi, kecepatan dan panduan.\n\nFoto dan Rekam/Stop selalu tersedia di kanan atas. Tekan Media untuk Format dan Hasil. Tekan tombol Media lagi, Tutup media, atau Back untuk menutup panel. Menu penerbangan dan media tetap di layar yang sama, sehingga membuka menu tidak memutus kontrol.\n\nFormat Asli: kamera bersih tanpa kotak AI.\nFormat AI: kamera dengan kotak deteksi orang.\nFormat Keduanya: dua file dengan nama sesi yang sama.\n\nFoto JPG: Pictures/TelloTouch/Asli atau AI.\nVideo MP4: Movies/TelloTouch/Asli atau AI.\nHasil terlihat di Galeri HP.\n\nVideo asli mempertahankan stream kamera dan cocok untuk diproses jadi 3D di laptop. Video AI maksimal 960 px dan 10 fps, tanpa suara. Kotak video memakai hasil deteksi terbaru, dapat terlambat atau keliru. Rekaman selesai saat aplikasi kehilangan fokus atau kamera terputus.\n\nFoto AI dianalisis dari foto yang diambil. Simulator tidak menghasilkan foto/video drone.")
                    .setPositiveButton("Mengerti", null).show())
            .setPositiveButton("Mengerti", null).show();
    }
    private String videoRecoveryLabel(){return smoothVideo?"Video: Lancar":"Video: Bersih";}
    private void fpvInfo(){
        if(session.policy.flightIntent()){session.policy.message("Mendarat dahulu untuk membuka diagnostik FPV.");return;}
        String timing=video==null?"Belum ada video":video.frameTiming().toString();
        String report="SKOM DRONE 1.15.2 · "+previewMode.label+" · Video "+(smoothVideo?"Lancar":"Bersih")+"\n"+android.os.Build.MANUFACTURER+" "+android.os.Build.MODEL+"\n"+(video==null?"Kamera belum tersambung":video.diagnostics())+(fpvTransport==null?"":"\n"+fpvTransport.diagnostics())+"\nJarak waktu frame: "+timing+"\n"+(media==null?"":media.diagnostics())+"\nStatistik lokal; bukan latency kamera-ke-layar.";
        new AlertDialog.Builder(this).setTitle("Info FPV").setMessage(report).setNeutralButton("Salin",(d,w)->{android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);clipboard.setPrimaryClip(android.content.ClipData.newPlainText("TelloTouch FPV",report));}).setPositiveButton("Tutup",null).show();
    }
    private InputState.Key movement(int code) {
        return switch (code) { case KeyEvent.KEYCODE_W -> InputState.Key.W; case KeyEvent.KEYCODE_A -> InputState.Key.A; case KeyEvent.KEYCODE_S -> InputState.Key.S; case KeyEvent.KEYCODE_D -> InputState.Key.D; case KeyEvent.KEYCODE_Q -> InputState.Key.Q; case KeyEvent.KEYCODE_E -> InputState.Key.E; case KeyEvent.KEYCODE_R -> InputState.Key.R; case KeyEvent.KEYCODE_F -> InputState.Key.F; default -> null; };
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        InputState.Key k = movement(event.getKeyCode());
        if (k != null && focused) {
            if (event.getAction() == KeyEvent.ACTION_UP) { keyboardDown.remove(event.getKeyCode()); session.key("keyboard", k, false); }
            else if (event.getAction() == KeyEvent.ACTION_DOWN && keyboardDown.add(event.getKeyCode())) session.key("keyboard", k, true);
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && focused) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_T) { releaseKeys(); session.takeoff(); return true; }
            if (event.getKeyCode() == KeyEvent.KEYCODE_L) { releaseKeys(); session.land("Landing diminta dari keyboard."); return true; }
            if (event.getKeyCode() == KeyEvent.KEYCODE_SPACE || event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE) { hover(); return true; }
        }
        return super.dispatchKeyEvent(event);
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus); updateFocus(hasFocus);
    }
    private void updateFocus(boolean hasFocus) {
        focused = hasFocus;
        if (!hasFocus && media != null) media.stop("Aplikasi kehilangan fokus; rekaman diselesaikan");
        if (!hasFocus && mediaPanel != null) closePanels();
        if (people != null) people.active(resumed && hasFocus && video != null);
        updatePersonSound();
        if (session != null) { keyboardDown.clear(); releaseKeys(); session.foreground(resumed && hasFocus); }
    }
    @Override public void onResume() {
        super.onResume(); resumed = true; ShareLink.get(this).show(shareSource);
        // Android may preserve the focused Window on recreation without a new focus callback.
        updateFocus(getWindow().getDecorView().hasWindowFocus()); handler.post(render); startVideo();
        if (voiceWanted && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) voice.start();
        updateMicButton(); if (connectionArt != null) connectionArt.resumed(connectionPage.getVisibility() == View.VISIBLE);
        if (vgpsSensorsWanted && vgpsSensors != null && vgpsSensors.start() != null) vgpsSensorsWanted = false;
    }
    @Override public void onPause() { resumed = false; ShareLink.get(this).hide(shareSource); releaseWifiLock(); if (vgpsSensors != null) vgpsSensors.stop(); if (connectionArt != null) connectionArt.resumed(false); if (voice != null) voice.stop(); updateMicButton(); if (personSound != null) personSound.audible(false); if (voicePreview != null) { voicePreview.release(); voicePreview = null; } handler.removeCallbacks(render); releaseKeys(); session.foreground(false); stopVideo(); super.onPause(); }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("custom_speed_selected", customSelected); super.onSaveInstanceState(state);
    }
    @Override public void onDestroy() { handler.removeCallbacks(render); stopVideo(); if (media != null) media.close(); if (people != null) people.close(); if (personSound != null) personSound.close(); if (voice != null) voice.close(); super.onDestroy(); }
    @Override public void onBackPressed() {
        if (mediaPanel.getVisibility() == View.VISIBLE || settingsPanel.getVisibility() == View.VISIBLE) { closePanels(); return; }
        if (session.policy.flightIntent()) { releaseKeys(); session.land("Landing diminta sebelum keluar. Tunggu konfirmasi."); }
        else super.onBackPressed();
    }
}
