package id.zekken.moontopia;

import id.skom.drone.share.ShareDialog;
import id.skom.drone.share.ShareLink;
import id.skom.drone.share.ShareOverlay;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.webkit.*;
import android.widget.FrameLayout;
import org.json.JSONObject;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

@SuppressWarnings("deprecation")
public final class MainActivity extends Activity {
    private static final long IN_FLIGHT_FOCUS_GRACE_MS = 1500;

    private CameraTools camera;
    private boolean details, wasEnabled;
    private volatile long bridgeStarted, bridgeToken, blockedRefresh, lastHeartbeat, heartbeatMax, heartbeatGaps, reportAt, inputLagMax;
    private volatile int staleActions;
    private static long nowMs() { return id.zekken.moontopia.core.NeoClient.now(); }
    private final id.zekken.moontopia.core.VideoRecovery recovery = new id.zekken.moontopia.core.VideoRecovery();
    private WebView web;
    private volatile ControlService service;
    private boolean bound, loaded;
    private volatile boolean resumed, windowFocused;
    private volatile long focusEpoch;
    private TextureView videoView;
    private Surface videoSurface;
    private int textureGeneration = -1;
    private long textureUpdatesCurrent, textureUpdatesLifetime, lastTextureUpdate;
    private long lastSurfaceNudgeAt;
    private int surfaceNudges;
    private ToneGenerator tone;
    private id.zekken.moontopia.ai.PeoplePipeline people;
    private id.zekken.moontopia.ai.PeopleOverlay peopleOverlay;
    private String aiStatus = "AI Orang: OFF";
    private long fpsAt, fpsFrames, uiExpected, uiLagMax;
    private double presentedFps = -1;
    private final Handler main = new Handler(Looper.getMainLooper());
    private static final int PERMISSIONS = 3, EXPORT = 4, WIFI_PERMISSIONS = 6;
    private String pendingBleAddress = "";
    private Intent pendingUsbIntent;

    /** The live camera for people far away. It only reads the picture on this screen; it cannot reach the flight controls. */
    private final ShareLink.Source shareSource = new ShareLink.Source() {
        private boolean linked() {
            ControlService s = service;
            return s != null && !s.demo && textureUpdatesCurrent > 0 && (s.o4Mode ? s.rcn3 != null && s.rcn3.active() : s.neo.linked() && s.neo.videoEnabled());
        }
        @Override public Surface surface() { return videoSurface; }
        @Override public int width() { HevcDecoder d = activeDecoder(); return d == null ? 0 : d.width; }
        @Override public int height() { HevcDecoder d = activeDecoder(); return d == null ? 0 : d.height; }
        @Override public long frame() { return linked() ? textureUpdatesLifetime : 0; }
        @Override public long age() { return linked() ? nowMs() - lastTextureUpdate : Long.MAX_VALUE; }
        @Override public void state(JSONObject out) throws org.json.JSONException {
            ControlService s = service;
            if (s == null) return;
            JSONObject all = s.snapshot();
            out.put("airborne", s.inFlight()).put("mode", "flown by hand").put("fps", Math.max(0, Math.round(presentedFps)));
            if (!all.isNull("liveHeight")) out.put("height", Math.round(all.optDouble("liveHeight") * 100)); // meters to centimeters
            if (!all.isNull("battery")) out.put("battery", all.optInt("battery"));
        }
        @Override public void area(android.view.View overlay, android.graphics.RectF out) {
            float w = videoView.getWidth(), h = videoView.getHeight(), vw = Math.max(1, width()), vh = Math.max(1, height()), k = Math.min(w / vw, h / vh);
            int[] at = new int[2], from = new int[2];
            videoView.getLocationInWindow(at);
            overlay.getLocationInWindow(from);
            float left = at[0] - from[0] + (w - vw * k) / 2, top = at[1] - from[1] + (h - vh * k) / 2;
            out.set(left, top, left + vw * k, top + vh * k);
        }
    };
    /** A dialog takes the focus and locks the controls, so in the air this starts or stops with the saved server. */
    private void shareCamera(ControlService s) {
        ShareLink link = ShareLink.get(this);
        if (s.demo && !link.sharing()) { s.commandStatus = "Simulator tidak punya kamera. Pilih mode Neo atau O4 dulu."; return; }
        if (!s.inFlight() && !s.neo.input.enabled()) { ShareDialog.open(this, "neo"); return; }
        String problem = link.toggle("neo");
        s.commandStatus = problem == null ? link.summary() : "Mendarat dulu untuk mengisi alamat server dan token";
    }

    private HevcDecoder activeDecoder() {
        ControlService s = service;
        return s == null ? null : s.decoder;
    }

    /** Adopts the TextureView's active SurfaceTexture and swaps MediaCodec onto it via API 23 setOutputSurface(). */
    private void bindVideoSurfaceToService(ControlService s) {
        if (s == null || videoView == null) return;
        if (videoView.isAvailable()) {
            SurfaceTexture current = videoView.getSurfaceTexture();
            if (current != null && !current.isReleased()) {
                s.adoptSurfaceTexture(current);
                videoSurface = s.sharedSurface;
                s.setDisplayActive(resumed);
                if (s.decoder != null && s.decoder.width > 0) {
                    fitVideo(s.decoder.width, s.decoder.height);
                    if (peopleOverlay != null) peopleOverlay.videoSize(s.decoder.width, s.decoder.height);
                }
            }
        }
    }

    private final Runnable deferredFocusLock = () -> {
        ControlService s = service;
        if (!windowFocused && s != null) {
            s.lockForFocus("fokus aplikasi hilang > 1,5 dtk");
        }
    };

    private final ServiceConnection connection = new ServiceConnection() {
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((ControlService.LocalBinder) binder).service();
            service.decoderUiListener = new ControlService.DecoderUiListener() {
                public void format(int width, int height) {
                    main.post(() -> {
                        if (isDestroyed()) return;
                        fitVideo(width, height);
                        if (peopleOverlay != null) peopleOverlay.videoSize(width, height);
                        if (videoView != null) videoView.invalidate();
                    });
                }
                public void rendered() {
                    if (resumed && videoView != null) {
                        videoView.postInvalidateOnAnimation();
                    }
                }
            };
            service.videoListener = new ControlService.VideoListener() {
                public void frame(id.zekken.moontopia.core.HevcStream.Frame f) {
                    // HevcDecoder is fed directly by ControlService so decoding stays alive in background!
                    camera.media.encoded(f);
                }
                public void reset() {
                    main.post(() -> { if (!isDestroyed()) camera.invalidate(); });
                }
            };
            bindVideoSurfaceToService(service);
            service.uiForeground(resumed);
            if (pendingUsbIntent != null && service.rcn3 != null) {
                if (android.hardware.usb.UsbManager.ACTION_USB_ACCESSORY_ATTACHED.equals(pendingUsbIntent.getAction()) && !service.o4Mode && !service.inFlight()) {
                    service.setMode("o4");
                }
                service.rcn3.handleIntent(pendingUsbIntent);
                pendingUsbIntent = null;
            }
            if (service.neo.linked() && (service.decoder == null || !service.decoder.hasActiveCodec())) {
                service.neo.recoverVideo();
            }
            publish();
        }
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            camera.pause();
            recovery.reset();
        }
    };

    /**
     * Dipanggil saat kokpit DJI Neo 1 (:neo) dibuka.
     * Memuat layout XML activity_neo_main.xml (TextureView video + PeopleOverlay AI + WebView kokpit),
     * menyiapkan pipeline AI LiteRT, lalu mengikat ke ControlService.
     */
    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideBars();
        try { tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 70); } catch (Exception ignored) {}
        people = new id.zekken.moontopia.ai.PeoplePipeline(this, new id.zekken.moontopia.ai.PeoplePipeline.Listener() {
            public void state(String value) { aiStatus = value; }
            public void result(id.zekken.moontopia.ai.PeopleResult result) {
                if (camera != null) camera.result(result);
                if (peopleOverlay != null) peopleOverlay.result(result);
            }
        });
        camera = new CameraTools(this, people);
        setContentView(R.layout.activity_neo_main);
        videoView = findViewById(R.id.neo_video_view);
        peopleOverlay = findViewById(R.id.neo_people_overlay);
        web = findViewById(R.id.neo_webview);
        addContentView(new ShareOverlay(this, 78), new FrameLayout.LayoutParams(-1, -1));
        videoView.setOpaque(true);
        videoView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture texture, int w, int h) {
                ControlService s = service;
                if (s == null) return;
                // Always adopt the TextureView's own fresh SurfaceTexture and swap the decoder onto it
                // via API 23 setOutputSurface(). Calling TextureView.setSurfaceTexture(old) after
                // background/recreate can freeze onSurfaceTextureUpdated after 1 frame on Android 16 MediaTek!
                s.adoptSurfaceTexture(texture);
                videoSurface = s.sharedSurface;
                s.setDisplayActive(resumed);
                if (s.decoder != null && s.decoder.width > 0) {
                    fitVideo(s.decoder.width, s.decoder.height);
                    if (peopleOverlay != null) peopleOverlay.videoSize(s.decoder.width, s.decoder.height);
                }
                if (videoView != null) videoView.invalidate();
                if (!s.o4Mode && s.neo.linked() && (s.decoder == null || !s.decoder.hasActiveCodec())) {
                    s.neo.recoverVideo();
                }
            }
            public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int w, int h) {
                HevcDecoder dec = activeDecoder();
                if (dec != null) fitVideo(dec.width, dec.height);
            }
            public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
                camera.pause();
                recovery.reset();
                ControlService s = service;
                if (s != null && texture == s.sharedSurfaceTexture) {
                    // Android 16 / MediaTek: returning false and calling setSurfaceTexture() later
                    // can freeze onSurfaceTextureUpdated after 1 frame. Instead, let TextureView
                    // clean up cleanly while ControlService keeps HevcDecoder alive offscreen via
                    // setOutputSurface() to the fresh SurfaceTexture on resume!
                    s.setDisplayActive(false);
                    return false;
                }
                return true;
            }
            public void onSurfaceTextureUpdated(SurfaceTexture texture) {
                syncTextureGeneration();
                HevcDecoder dec = activeDecoder();
                if (dec != null && dec.renderedCurrent > 0) {
                    textureUpdatesCurrent++;
                    textureUpdatesLifetime++;
                    lastTextureUpdate = nowMs();
                    long frameNow = SystemClock.elapsedRealtime();
                    fpsFrames++;
                    if (fpsAt == 0) fpsAt = frameNow;
                    if (frameNow - fpsAt >= 1000) {
                        presentedFps = fpsFrames * 1000d / (frameNow - fpsAt);
                        fpsAt = frameNow;
                        fpsFrames = 0;
                    }
                    // Keep UI main thread ultra-light when AI and recording are idle!
                    if (people.enabled() || camera.isCapturing()) {
                        ControlService s = service;
                        boolean sourceLive = s != null && (s.o4Mode ? (s.rcn3 != null && s.rcn3.active()) : (!s.demo && s.neo.linked() && s.neo.videoEnabled()));
                        boolean live = resumed && windowFocused && sourceLive;
                        people.previewLoad(presentedFps, dec.queuedFrames());
                        people.active(live);
                        if (live) camera.frame(videoSurface, dec.width, dec.height, frameNow, dec.queuedFrames());
                    }
                }
            }
        });
        web.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setMediaPlaybackRequiresUserGesture(true);
        web.addJavascriptInterface(new Bridge(), "NeoNative");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) { return true; }
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String path = request.getUrl().getPath();
                if ("neo.local".equals(request.getUrl().getHost()) && path != null
                        && (path.equals("/index.html") || path.equals("/app.js") || path.equals("/style.css") || path.equals("/fpv.css"))) {
                    try {
                        return new WebResourceResponse(path.endsWith("js") ? "text/javascript" : path.endsWith("css") ? "text/css" : "text/html",
                                "UTF-8", getAssets().open(path.substring(1)));
                    } catch (Exception ignored) {}
                }
                return new WebResourceResponse("text/plain", "UTF-8", new java.io.ByteArrayInputStream(new byte[0]));
            }
            @Override public void onPageFinished(WebView view, String url) { loaded = true; publish(); }
        });
        web.loadUrl("https://neo.local/index.html");
        pendingUsbIntent = getIntent();
        bound = bindService(new Intent(this, ControlService.class), connection, BIND_AUTO_CREATE);
        main.post(update);
    }

    /**
     * Dipanggil Android ketika kabel USB-C DJI RC-N3 dicolokkan saat aplikasi sudah terbuka.
     * Otomatis berpindah ke mode O4 RC-N3 (bila sedang tidak terbang) dan menyerahkan intent USB ke RcN3UsbProbe.
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        ControlService s = service;
        if (s != null && s.rcn3 != null) {
            if (intent != null && android.hardware.usb.UsbManager.ACTION_USB_ACCESSORY_ATTACHED.equals(intent.getAction()) && !s.o4Mode && !s.inFlight()) {
                s.setMode("o4");
            }
            s.rcn3.handleIntent(intent);
            publish();
        } else {
            pendingUsbIntent = intent;
        }
    }

    private void feedback(int toneType, int durationMs, int vibrateMs) {
        try { if (tone != null) tone.startTone(toneType, durationMs); } catch (Exception ignored) {}
        try {
            Vibrator v = getSystemService(Vibrator.class);
            if (v != null && v.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(vibrateMs, VibrationEffect.DEFAULT_AMPLITUDE));
                else v.vibrate(vibrateMs);
            }
        } catch (Exception ignored) {}
    }

    public WebView webView() { return web; }

    private void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private final Runnable update = new Runnable() {
        public void run() {
            long now = SystemClock.elapsedRealtime();
            if (resumed && uiExpected > 0) uiLagMax = Math.max(uiLagMax, Math.max(0, now - uiExpected));
            publish();
            uiExpected = now + 120;
            main.postDelayed(this, 120);
        }
    };

    private void syncTextureGeneration() {
        HevcDecoder dec = activeDecoder();
        if (dec == null) return;
        int current = dec.generation();
        if (textureGeneration != current) {
            textureGeneration = current;
            textureUpdatesCurrent = 0;
            lastTextureUpdate = 0;
            ControlService s = service;
            if (s != null) s.launch.reset();
            fpsAt = 0;
            fpsFrames = 0;
            presentedFps = -1;
            camera.invalidate();
        }
    }

    private void publish() {
        ControlService s = service;
        HevcDecoder dec = s == null ? null : s.decoder;
        if (loaded && s != null && dec != null && resumed) {
            syncTextureGeneration();
            long now = nowMs();
            if (now - reportAt >= 1000) {
                reportAt = now;
                s.uiTiming = "heartbeatGapMaxMs=" + heartbeatMax + " inputLagMaxMs=" + inputLagMax
                        + " over250=" + heartbeatGaps + " delayedActions=" + staleActions
                        + " skippedUI=" + blockedRefresh + " focused=" + windowFocused;
                s.aiSummary = people.summary() + " presentedVideoFps=" + String.format(java.util.Locale.ROOT, "%.1f", presentedFps)
                        + " decoderQueue=" + dec.queuedFrames() + " uiLoopDelayMaxMs=" + uiLagMax;
                s.decoderSummary = dec.summary() + " autoRecovery=" + recovery.total()
                        + " · textureUpdatesCurrent=" + textureUpdatesCurrent + " textureUpdatesLifetime=" + textureUpdatesLifetime
                        + " textureAgeMs=" + (lastTextureUpdate == 0 ? -1 : now - lastTextureUpdate)
                        + " surfaceNudges=" + surfaceNudges;
            }
            JSONObject state = s.snapshot(details);
            try {
                boolean o4 = s.o4Mode;
                boolean sourceLinked = o4 ? (s.rcn3 != null && s.rcn3.active()) : s.neo.linked();
                boolean sourceVideoOn = o4 || s.neo.videoEnabled();
                // Android 16 / MediaTek TextureView stall guard: if MediaCodec is actively outputting
                // frames (outCurrent >= 8 & fresh < 400ms) while TextureView stopped firing
                // onSurfaceTextureUpdated (stale > 900ms), force a fresh TextureView + setOutputSurface() swap!
                boolean decoderProducing = !s.demo && sourceLinked && sourceVideoOn
                        && dec.renderedCurrent >= 8 && dec.lastFrame > 0 && now - dec.lastFrame < 400;
                boolean textureStalled = textureUpdatesCurrent == 0 || lastTextureUpdate == 0 || now - lastTextureUpdate > 900;
                if (resumed && decoderProducing && textureStalled && videoView != null && now - lastSurfaceNudgeAt >= 2000) {
                    lastSurfaceNudgeAt = now;
                    surfaceNudges++;
                    s.log("VIDEO", "TextureView berhenti memperbarui layar (decOut=" + dec.renderedCurrent
                            + ", texUpd=" + textureUpdatesCurrent + ") · menyegarkan Surface otomatis #" + surfaceNudges);
                    recreateVideoSurface(s);
                }
                boolean live = !s.demo && sourceLinked && sourceVideoOn
                        && dec.lastFrame > 0 && now - dec.lastFrame < 750
                        && textureUpdatesCurrent > 0 && now - lastTextureUpdate < 750;
                boolean focused = getWindow().getDecorView().hasWindowFocus();
                windowFocused = focused;
                people.active(live && focused);
                camera.publish(state, live, focused);
                boolean enabled = !o4 && s.neo.input.enabled();
                if (enabled != wasEnabled) {
                    if (!enabled && !s.demo && !o4) {
                        s.log("LOCK", "Input nonaktif · fokus=" + focused + " UDP=" + s.neo.linked()
                                + " OSD=" + state.optBoolean("telemetryFresh") + " FC=" + state.optInt("startReason")
                                + " ackMs=" + s.neo.ackAge());
                    }
                    lastHeartbeat = 0;
                    wasEnabled = enabled;
                }
                long videoAgeMs = o4 ? (s.rcn3 == null ? -1 : s.rcn3.videoAgeMs()) : s.neo.videoAge();
                boolean waitCfg = o4 ? (s.rcn3 == null || !s.rcn3.hasConfig()) : !s.neo.hasVideoConfig();
                boolean waitKey = o4 ? (s.rcn3 == null || s.rcn3.awaitingKeyframe() || dec.needsKeyframe()) : (s.neo.awaitingKeyframe() || dec.needsKeyframe());
                boolean moving = !o4 && live && focused && now - lastTextureUpdate < 450 && now - dec.lastFrame < 450
                        && videoAgeMs >= 0 && videoAgeMs < 450 && !s.neo.awaitingKeyframe();
                String launchReason = o4 ? "" : s.launch.observe(now, s.strictReady(), moving, s.neo.ackAge());
                state.put("launchReason", launchReason).put("launchReady", !o4 && s.launch.ready(now));
                state.put("videoPacketAge", videoAgeMs).put("waitConfig", waitCfg)
                        .put("waitKey", waitKey).put("fps", Math.max(0, Math.round(presentedFps)));
                if (o4) {
                    if (s.rcn3 != null && sourceLinked) {
                        s.rcn3.displayState(live);
                        if (!live) s.rcn3.requestIdrIfNeeded();
                    }
                } else {
                    long age = s.neo.age();
                    boolean eligible = focused && !s.demo && s.neo.linked() && s.neo.videoEnabled()
                            && videoSurface != null && videoSurface.isValid() && age >= 0 && age < 2500
                            && (s.neo.negotiated() || (s.neo.openLoop() && s.neo.wlmIdentityKnown()));
                    if (recovery.tick(now, eligible, live)) {
                        s.log("VIDEO", "Pemulihan otomatis #" + recovery.total() + " · usia video " + s.neo.videoAge()
                                + " ms · cfg=" + s.neo.hasVideoConfig() + " waitKey=" + s.neo.awaitingKeyframe()
                                + " decNeedKey=" + dec.needsKeyframe());
                        if (dec.needsKeyframe() && !s.inFlight() && !s.neo.input.enabled()
                                && !s.neo.videoBootstrapActive()
                                && s.neo.videoPackets() > 0 && recovery.total() >= 3) {
                            s.renegotiateVideoIfStuckOnGround();
                        } else {
                            s.neo.recoverVideo();
                        }
                    }
                }
                state.put("recoveries", recovery.total());
                state.put("share", ShareLink.get(this).summary()).put("sharing", ShareLink.get(this).sharing());
                state.put("aiEnabled", people.enabled()).put("aiStatus", aiStatus).put("videoLive", live)
                        .put("videoEverDisplayed", textureUpdatesCurrent > 0)
                        .put("videoTextureUpdates", textureUpdatesCurrent).put("videoStatus", o4 && s.rcn3 != null ? s.rcn3.liveStatus() : s.videoStatus)
                        .put("videoFrames", dec.renderedCurrent).put("videoWidth", dec.width).put("videoHeight", dec.height);
                state.put("videoAge", dec.lastFrame > 0 ? nowMs() - dec.lastFrame : -1);
            } catch (Exception e) {
                android.util.Log.w("Moontopia", "Status UI", e);
            }
            if (bridgeStarted == 0 || now - bridgeStarted > 1000) {
                long token = ++bridgeToken;
                bridgeStarted = now;
                web.evaluateJavascript("window.receiveNative(" + state + ")", ignored -> { if (bridgeToken == token) bridgeStarted = 0; });
            } else blockedRefresh++;
            if (s.joinSuggested && !s.ssid.isEmpty() && !s.password.isEmpty()) {
                s.joinSuggested = false;
                feedback(ToneGenerator.TONE_PROP_ACK, 120, 40);
                joinWifi();
            }
        }
    }

    private void fitVideo(int width, int height) {
        if (videoView == null || width <= 0 || height <= 0) return;
        float w = videoView.getWidth(), h = videoView.getHeight();
        if (w <= 0 || h <= 0) return;
        float scale = Math.min(w / width, h / height);
        Matrix matrix = new Matrix();
        matrix.setScale(width * scale / w, height * scale / h, w / 2, h / 2);
        videoView.setTransform(matrix);
    }

    /**
     * Pemulihan anti-freeze Android 16: mengganti TextureView yang macet dengan yang baru secara in-place,
     * lalu memindahkan HevcDecoder ke Surface baru lewat setOutputSurface() tanpa mereset video/DPB.
     */
    private void recreateVideoSurface(ControlService s) {
        if (videoView == null || s == null || isDestroyed()) return;
        ViewParent parent = videoView.getParent();
        if (!(parent instanceof FrameLayout container)) return;
        int index = container.indexOfChild(videoView);
        if (index < 0) return;
        TextureView.SurfaceTextureListener listener = videoView.getSurfaceTextureListener();
        // Force a brand-new SurfaceTexture instead of re-adopting the stalled one!
        SurfaceTexture stalled = s.sharedSurfaceTexture;
        s.sharedSurfaceTexture = null;
        TextureView freshView = new TextureView(this);
        freshView.setOpaque(true);
        freshView.setSurfaceTextureListener(listener);
        container.removeViewAt(index);
        container.addView(freshView, index, new FrameLayout.LayoutParams(-1, -1));
        videoView = freshView;
        freshView.invalidate();
        if (stalled != null) {
            main.postDelayed(() -> {
                if (stalled != s.sharedSurfaceTexture) {
                    try { stalled.release(); } catch (Exception ignored) {}
                }
            }, 1500);
        }
    }

    /**
     * Jembatan komunikasi JavaScript (app.js) -> Java native (NeoNative.post).
     * Input kendali WASD/R/F/Yaw & Netral diproses langsung di thread Binder (<1 ms) tanpa antre di UI thread.
     */
    private final class Bridge {
        @JavascriptInterface
        public void post(String json) {
            if (json == null || json.length() > 2048) return;
            final long receivedAt = nowMs();
            final long receivedEpoch = focusEpoch;
            final JSONObject p;
            final String action;
            try {
                p = new JSONObject(json);
                action = p.optString("action");
            } catch (Exception e) {
                return;
            }
            // LOCK-FREE REAL-TIME INPUT FAST PATH:
            // Touch WASD/RF/Yaw and Neutral update FlightInput directly on the WebView Binder thread (<1 ms),
            // completely bypassing Android UI Main Thread stalls (e.g. TextureView/PixelCopy/evaluateJavascript).
            if (action.equals("input") || action.equals("yaw")) {
                ControlService s = service;
                if (s == null || !resumed || !windowFocused || receivedEpoch != focusEpoch || !s.neo.input.enabled()) return;
                long now = nowMs();
                inputLagMax = Math.max(inputLagMax, Math.max(0, now - receivedAt));
                if (action.equals("input")) {
                    long gap = lastHeartbeat == 0 ? 0 : now - lastHeartbeat;
                    heartbeatMax = Math.max(heartbeatMax, gap);
                    lastHeartbeat = now;
                    if (gap > 250) {
                        heartbeatGaps++;
                        if (heartbeatGaps < 6) main.post(() -> { ControlService srv = service; if (srv != null) srv.log("TIMING", "Jeda input " + gap + " ms"); });
                    }
                    s.neo.input.update(p.optString("keys"), now);
                } else {
                    s.neo.input.updateTouchYaw(p.optDouble("value", 0), now);
                }
                return;
            }
            if (action.equals("neutral")) {
                ControlService s = service;
                if (s != null) {
                    s.neo.cancelForceLand();
                    s.neo.input.instantNeutral(nowMs());
                }
                main.post(() -> {
                    ControlService srv = service;
                    if (srv == null || !resumed) return;
                    srv.neutral();
                    feedback(ToneGenerator.TONE_PROP_NACK, 70, 25);
                    publish();
                });
                return;
            }
            main.post(() -> {
                try {
                    ControlService s = service;
                    if (s == null || !resumed) return;
                    boolean discrete = action.equals("arm") || action.equals("takeoff") || action.equals("land") || action.equals("forceLand");
                    long wait = nowMs() - receivedAt;
                    if (discrete && (receivedEpoch != focusEpoch || !hasWindowFocus() || wait > id.zekken.moontopia.core.FlightInput.INPUT_TTL_MS)) {
                        staleActions++;
                        s.log("GUARD", "Aksi " + action + " dibatalkan · tunggu " + wait + " ms · fokus=" + hasWindowFocus());
                        return;
                    }
                    if (action.equals("panel")) { details = p.optBoolean("open"); s.setPanelOpen(details); return; }
                    switch (action) {
                        case "arm": s.enable(); feedback(ToneGenerator.TONE_PROP_BEEP, 90, 35); break;
                        case "mode": camera.pause(); people.enable(false); s.setMode(p.optString("value", "demo")); break;
                        case "aiToggle": camera.toggleAi(p.optBoolean("enabled", false)); break;
                        case "photo": case "record": case "captureMode": case "profile": case "gallery":
                        case "sound": case "voice": case "boxes":
                            if (receivedEpoch != focusEpoch || !hasWindowFocus()) break;
                            HevcDecoder camDec = s.decoder;
                            boolean camLive = s.o4Mode
                                    ? (s.rcn3 != null && s.rcn3.active() && textureUpdatesCurrent > 0)
                                    : (!s.demo && s.neo.linked() && s.neo.videoEnabled() && textureUpdatesCurrent > 0);
                            Runnable keyReq = s.o4Mode
                                    ? () -> { if (s.rcn3 != null) s.rcn3.requestIdrManual(); }
                                    : s.neo::requestVideoKeyframe;
                            camera.action(action, p, videoSurface, camDec == null ? 0 : camDec.width, camDec == null ? 0 : camDec.height,
                                    camLive, !s.neo.input.enabled() && !s.snapshot().optBoolean("motors"), keyReq);
                            peopleOverlay.setVisibility(camera.boxes() ? View.VISIBLE : View.INVISIBLE);
                            break;
                        case "openLoop": s.openLoop(p.optBoolean("enabled", true)); break;
                        case "gain": s.gain(p.optDouble("value", .25)); break;
                        case "connect": s.connect(); break;
                        case "disconnect": camera.pause(); s.disconnectUdp(); break;
                        case "releaseWifi": camera.pause(); s.disconnect(); break;
                        case "takeoff": s.flight(1); feedback(ToneGenerator.TONE_PROP_BEEP2, 160, 70); break;
                        case "land": s.flight(2); feedback(ToneGenerator.TONE_PROP_ACK, 140, 60); break;
                        case "forceLand": s.forceLand(); feedback(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 180, 90); break;
                        case "video": if (!p.optBoolean("enabled", true)) camera.pause(); s.neo.videoEnabled(p.optBoolean("enabled", true)); break;
                        case "recoverVideo":
                            if (s.o4Mode) { if (s.rcn3 != null) s.rcn3.requestIdrManual(); }
                            else s.neo.recoverVideo();
                            break;
                        case "scan": pendingBleAddress = ""; if (ensurePermissions()) s.ble.scan(); break;
                        case "pair": pendingBleAddress = p.optString("address"); if (ensurePermissions()) { s.pair(pendingBleAddress); pendingBleAddress = ""; } break;
                        case "joinWifi": joinWifi(); break;
                        case "wifi": s.joinSuggested = false; startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)); break;
                        case "credentials": showCredentials(); break;
                        case "rcn3Probe": if (s.rcn3 != null) s.rcn3.scanAndStart(); break;
                        case "rcn3Control": s.rcn3Control(p.optBoolean("enabled", true)); break;
                        case "rcn3Idr": if (s.o4Mode && s.rcn3 != null) s.rcn3.requestIdrManual(p.optString("route", "link")); break;
                        case "rcn3Software": if (s.o4Mode && s.rcn3 != null) s.rcn3.setSoftwareBootstrap(p.optBoolean("enabled", true)); break;
                        case "rcn3AutoIdr": if (s.rcn3 != null) s.rcn3.setAutoIdrEnabled(p.optBoolean("enabled", true)); break;
                        case "rcn3AutoGdr": if (s.rcn3 != null) s.rcn3.setAutoGdrEnabled(p.optBoolean("enabled", true)); break;
                        case "rcn3Bootstrap": if (s.rcn3 != null) s.rcn3.setBootstrapEnabled(p.optBoolean("enabled", false)); break;
                        case "rcn3Stop": if (s.rcn3 != null) s.rcn3.stop("Dihentikan pengguna"); break;
                        case "share": shareCamera(s); break;
                        case "export": export(); break;
                        case "guide": showGuide(); break;
                        case "hub":
                            if (s.inFlight() || s.neo.input.enabled()) {
                                s.commandStatus = "Mendarat & kunci kontrol dulu sebelum kembali ke Hub";
                                break;
                            }
                            camera.pause();
                            people.enable(false);
                            if (s.rcn3 != null && s.rcn3.active()) s.rcn3.stop("Kembali ke Hub SKOM DRONE");
                            s.disconnect();
                            Intent hub = new Intent("id.skom.drone.OPEN_HUB").setPackage(getPackageName())
                                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                            if (hub.resolveActivity(getPackageManager()) != null) startActivity(hub);
                            finish();
                            break;
                        default: break;
                    }
                    publish();
                } catch (Exception e) {
                    ControlService s = service;
                    if (s != null) s.log("UI", e.getClass().getSimpleName());
                }
            });
        }
    }

    private boolean ensurePermissions() {
        String[] needed = Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
        for (String p : needed) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(needed, PERMISSIONS);
            return false;
        }
        return true;
    }

    private void joinWifi() {
        ControlService s = service;
        if (s == null || !resumed) return;
        if (s.demo || s.ssid.isEmpty() || s.password.isEmpty()) { s.joinWifi(); return; }
        if (Build.VERSION.SDK_INT < 29) { s.wifiStatus = "Android 8–9: sambungkan Wi-Fi melalui pengaturan Android"; showCredentials(); return; }
        String[] needed = Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.NEARBY_WIFI_DEVICES}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
        for (String permission : needed) if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(needed, WIFI_PERMISSIONS);
            return;
        }
        s.joinWifi();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        ControlService s = service;
        if (s == null) return;
        if (request == CameraTools.STORAGE) {
            camera.notifyUser(grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED
                    ? "Izin diberikan, tekan Foto atau Rekam lagi" : "Izin simpan belum diberikan");
        }
        if (request == PERMISSIONS) {
            boolean ok = grants.length > 0;
            for (int grant : grants) ok &= grant == PackageManager.PERMISSION_GRANTED;
            if (ok) {
                if (pendingBleAddress.isEmpty()) s.ble.scan();
                else { s.pair(pendingBleAddress); pendingBleAddress = ""; }
            } else {
                pendingBleAddress = "";
                s.bleStatus = "Izin perangkat sekitar diperlukan untuk pairing BLE";
            }
        }
        if (request == WIFI_PERMISSIONS) {
            boolean ok = grants.length > 0;
            for (int grant : grants) ok &= grant == PackageManager.PERMISSION_GRANTED;
            if (ok && !s.demo) {
                if (resumed) s.joinWifi();
                else s.joinSuggested = true;
            } else s.wifiStatus = "Izin Wi-Fi belum diberikan; koneksi langsung dibatalkan";
        }
    }

    private void showCredentials() {
        ControlService s = service;
        if (s == null || s.password.isEmpty()) return;
        new AlertDialog.Builder(this).setTitle("Wi-Fi Neo 1")
                .setMessage("Jaringan: " + s.ssid + "\nSandi: " + s.password
                        + "\n\nAndroid 10+ menyambungkan otomatis. Untuk sambungan manual, pilih jaringan ini di pengaturan Wi-Fi lalu kembali dan tekan Hubungkan UDP.")
                .setPositiveButton(Build.VERSION.SDK_INT >= 29 ? "Hubungkan langsung" : "Buka Wi-Fi",
                        (d, w) -> { if (Build.VERSION.SDK_INT >= 29) joinWifi(); else startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)); })
                .setNeutralButton("Salin sandi", (d, w) -> {
                    android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
                    clipboard.setPrimaryClip(ClipData.newPlainText("Sandi Wi-Fi Neo", s.password));
                })
                .setNegativeButton("Tutup", null).show();
    }

    private void showGuide() {
        new AlertDialog.Builder(this).setTitle("MOONTOPIA 1.0.13")
                .setMessage("Moontopia 1.0.13 (" + getPackageName() + ") mendukung 3 mode:\n\n"
                        + "• O4 RC-N3 (FPV Murni Tanpa Wi-Fi): Terbang 100% memakai radio O4 asli RC-N3 ↔ Neo 1 (0 perintah terbang dari aplikasi). Lewat USB-C: video HEVC ~10 Mbps, OSD (03/43), Baterai, Foto/Rekam, dan AI Deteksi Orang/Pendaki.\n"
                        + "  ↳ Auto-GDR aktif otomatis (<1 detik saat colok USB-C), Auto 09/FD memicu VPS/SPS/PPS + IDR pada pemasangan baru, dan pemulihan Surface otomatis mencegah layar macet.\n"
                        + "• Wi-Fi (Neo 1 Native): Tidak diubah — tetap stabil seperti biasa (termasuk stik fisik RC-N3).\n"
                        + "• Simulator: Latihan aman tanpa drone.\n\n"
                        + "Hasil foto & video tersimpan di Galeri HP pada folder Moontopia.")
                .setPositiveButton("Mengerti", null)
                .setNeutralButton("Lisensi", (d, w) -> showLicenses()).show();
    }

    private void showLicenses() {
        try (java.io.InputStream stream = getAssets().open("third_party_notices.txt");
             java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[2048];
            int n;
            while ((n = stream.read(buffer)) != -1) bytes.write(buffer, 0, n);
            String text = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            new AlertDialog.Builder(this).setTitle("Lisensi kode protokol").setMessage(text).setPositiveButton("Tutup", null).show();
        } catch (Exception ignored) {}
    }

    private void export() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "MOONTOPIA-diagnostics.txt");
        startActivityForResult(intent, EXPORT);
    }

    @Override
    public void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        ControlService s = service;
        if (request == EXPORT && result == RESULT_OK && data != null && s != null) {
            Uri uri = data.getData();
            try (OutputStream stream = getContentResolver().openOutputStream(uri)) {
                if (stream != null) stream.write(s.report().getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                s.log("EXPORT", "Ekspor gagal: " + e.getClass().getSimpleName());
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        ShareLink.get(this).show(shareSource);
        windowFocused = hasWindowFocus();
        main.removeCallbacks(deferredFocusLock);
        peopleOverlay.setVisibility(camera.boxes() ? View.VISIBLE : View.INVISIBLE);
        uiExpected = 0;
        fpsAt = 0;
        fpsFrames = 0;
        hideBars();
        if (web != null) web.onResume();
        ControlService s = service;
        if (s != null) {
            bindVideoSurfaceToService(s);
            s.uiForeground(true);
            if (s.decoder != null && s.decoder.width > 0) fitVideo(s.decoder.width, s.decoder.height);
            if (videoView != null) videoView.invalidate();
        }
    }

    @Override
    protected void onPause() {
        focusEpoch++;
        resumed = false;
        ShareLink.get(this).hide(shareSource);
        windowFocused = false;
        main.removeCallbacks(deferredFocusLock);
        bridgeStarted = 0;
        lastHeartbeat = 0;
        camera.pause();
        recovery.reset();
        ControlService s = service;
        if (s != null) s.uiForeground(false);
        if (people != null) people.active(false);
        if (web != null) {
            web.evaluateJavascript("window.clearControls && window.clearControls()", null);
            web.onPause();
        }
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        windowFocused = focus;
        ControlService s = service;
        if (!focus) {
            focusEpoch++;
            if (camera != null) camera.invalidate();
            recovery.reset();
            if (people != null) people.active(false);
            if (web != null) web.evaluateJavascript("window.clearControls && window.clearControls()", null);
            if (s != null) {
                // Always neutralize sticks IMMEDIATELY when focus is lost (zero runaway!).
                s.neo.input.instantNeutral(nowMs());
                if (s.inFlight()) {
                    // Transient system popup (volume / Wi-Fi notice) while airborne: neutralize now,
                    // lock permanently only if focus doesn't return within 1.5 s.
                    main.removeCallbacks(deferredFocusLock);
                    main.postDelayed(deferredFocusLock, IN_FLIGHT_FOCUS_GRACE_MS);
                    s.log("FOCUS", "Fokus hilang sesaat di udara · stik dinetralkan (tenggang 1,5 dtk)");
                } else {
                    s.lockForFocus("fokus aplikasi hilang");
                }
            }
        } else {
            main.removeCallbacks(deferredFocusLock);
            hideBars();
        }
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        ControlService s = service;
        if (s != null && resumed && windowFocused
                && (event.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                && event.getAction() == MotionEvent.ACTION_MOVE) {
            double roll = event.getAxisValue(MotionEvent.AXIS_X);
            double pitch = -event.getAxisValue(MotionEvent.AXIS_Y);
            double yaw = event.getAxisValue(MotionEvent.AXIS_Z);
            if (Math.abs(yaw) < 0.01) yaw = event.getAxisValue(MotionEvent.AXIS_RX);
            double r2 = Math.max(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS));
            double l2 = Math.max(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE));
            double throttle = r2 - l2;
            if (Math.abs(throttle) < 0.05) {
                double ry = -event.getAxisValue(MotionEvent.AXIS_RZ);
                if (Math.abs(ry) < 0.05) ry = -event.getAxisValue(MotionEvent.AXIS_RY);
                throttle = ry;
            }
            InputDevice dev = event.getDevice();
            s.inputAnalog(roll, pitch, throttle, yaw, dev == null ? "Gamepad Android" : dev.getName());
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        ControlService s = service;
        if (s != null && resumed && windowFocused && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0
                && ((e.getSource() & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (e.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK)) {
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_BUTTON_R1: s.flight(1); feedback(ToneGenerator.TONE_PROP_BEEP2, 160, 70); publish(); return true;
                case KeyEvent.KEYCODE_BUTTON_L1: s.forceLand(); feedback(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 180, 90); publish(); return true;
                case KeyEvent.KEYCODE_BUTTON_B: s.neutral(); feedback(ToneGenerator.TONE_PROP_NACK, 70, 25); publish(); return true;
                case KeyEvent.KEYCODE_BUTTON_START: s.enable(); feedback(ToneGenerator.TONE_PROP_BEEP, 90, 35); publish(); return true;
                default: break;
            }
        }
        if (s != null && resumed && windowFocused && (e.getKeyCode() == KeyEvent.KEYCODE_Q || e.getKeyCode() == KeyEvent.KEYCODE_E)) {
            boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
            s.inputYaw(down ? (e.getKeyCode() == KeyEvent.KEYCODE_E ? 1 : -1) : 0);
            return true;
        }
        String key = null;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_W: key = "W"; break;
            case KeyEvent.KEYCODE_A: key = "A"; break;
            case KeyEvent.KEYCODE_S: key = "S"; break;
            case KeyEvent.KEYCODE_D: key = "D"; break;
            case KeyEvent.KEYCODE_R: key = "R"; break;
            case KeyEvent.KEYCODE_F: key = "F"; break;
            case KeyEvent.KEYCODE_SPACE: key = " "; break;
        }
        if (key != null && loaded) {
            String v = JSONObject.quote(key);
            web.evaluateJavascript("window.hardwareKey(" + v + "," + (e.getAction() == KeyEvent.ACTION_DOWN) + ")", null);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public void onBackPressed() {
        if (loaded) web.evaluateJavascript("window.closePanel()", null);
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (tone != null) { try { tone.release(); } catch (Exception ignored) {} tone = null; }
        ControlService s = service;
        if (s != null) {
            s.videoListener = null;
            s.decoderUiListener = null;
            s.setDisplayActive(false);
        }
        if (bound) unbindService(connection);
        if (camera != null) camera.close();
        if (people != null) people.close();
        if (web != null) { web.removeJavascriptInterface("NeoNative"); web.destroy(); }
        super.onDestroy();
    }
}
