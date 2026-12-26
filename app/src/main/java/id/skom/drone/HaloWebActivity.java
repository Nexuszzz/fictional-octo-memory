package id.skom.drone;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Halaman Halo di dalam aplikasi: latihan, tonton drone, dan posko. Berjalan di proses sendiri (:web) supaya WebView
 * tidak membebani kokpit drone. Hanya alamat server Halo yang dibuka di sini; tautan lain dibuka di browser.
 */
public final class HaloWebActivity extends Activity {
    public static final String EXTRA_URL = "url";
    private static final int MICROPHONE = 7;
    private WebView web;
    private TextView trouble;
    private String host = "";
    private PermissionRequest asked;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String url = getIntent().getStringExtra(EXTRA_URL);
        Uri uri = url == null ? Uri.EMPTY : Uri.parse(url);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null) { finish(); return; }
        host = uri.getHost();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this); root.setBackgroundColor(getColor(R.color.skom_bg)); root.setFitsSystemWindows(true);
        web = new WebView(this); web.setBackgroundColor(getColor(R.color.skom_bg));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false); s.setAllowContentAccess(false); s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setUserAgentString(s.getUserAgentString() + " HaloApp"); // halaman menyembunyikan menu mode dan tombol simpan berkas
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri to = request.getUrl();
                if ("https".equals(to.getScheme()) && host.equals(to.getHost())) return false;
                try { startActivity(new Intent("tel".equals(to.getScheme()) ? Intent.ACTION_DIAL : Intent.ACTION_VIEW, to)); } catch (RuntimeException none) { }
                return true;
            }
            @Override public void onPageStarted(WebView view, String page, android.graphics.Bitmap icon) { trouble.setVisibility(View.GONE); }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) { if (request.isForMainFrame()) trouble.setVisibility(View.VISIBLE); }
        });
        web.setWebChromeClient(new WebChromeClient() {
            /** Hanya mikrofon, dan hanya untuk server Halo: dipakai saat menelepon lewat halaman. */
            @Override public void onPermissionRequest(PermissionRequest request) {
                String[] wants = request.getResources();
                if (!host.equals(request.getOrigin().getHost()) || wants.length != 1 || !wants[0].equals(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) { request.deny(); return; }
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { request.grant(wants); return; }
                asked = request; requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MICROPHONE);
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        trouble = new TextView(this); trouble.setText("Server Halo tidak terjangkau.\nPeriksa internet HP, lalu ketuk di sini untuk mencoba lagi.");
        trouble.setTextColor(getColor(R.color.skom_text)); trouble.setTextSize(18); trouble.setGravity(Gravity.CENTER); trouble.setTypeface(getResources().getFont(id.skom.drone.share.R.font.rounded_bold));
        trouble.setBackgroundColor(getColor(R.color.skom_bg)); trouble.setVisibility(View.GONE); trouble.setOnClickListener(v -> web.loadUrl(url));
        root.addView(trouble, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        web.loadUrl(url);
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        if (code != MICROPHONE || asked == null) return;
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) asked.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE}); else asked.deny();
        asked = null;
    }
    @Override public void onBackPressed() { if (web != null && web.canGoBack()) web.goBack(); else super.onBackPressed(); }
    @Override protected void onPause() { if (web != null) web.onPause(); super.onPause(); }
    @Override protected void onResume() { super.onResume(); if (web != null) web.onResume(); }
    @Override protected void onDestroy() { if (web != null) web.destroy(); super.onDestroy(); }
}
