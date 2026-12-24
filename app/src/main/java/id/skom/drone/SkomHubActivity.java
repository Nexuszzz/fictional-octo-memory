package id.skom.drone;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Activity utama (Hub pemilih drone) untuk SKOM DRONE 2.0.1 (proses utama: id.skom.drone).
 *
 * Arsitektur tanpa downgrade (0% penurunan performa):
 * - Tampilan didefinisikan di res/layout/activity_skom_hub.xml agar mudah dilihat & diubah di Android Studio.
 * - Proses utama ini sangat ringan (tidak memuat WebView, MediaCodec, Vosk, LiteRT, atau socket drone).
 * - Mengetuk kartu DJI Tello meluncurkan SKOM DRONE 1.15.2 di proses OS terpisah (:tello).
 * - Mengetuk kartu DJI Neo 1 meluncurkan Moontopia 1.0.13 di proses OS terpisah (:neo).
 * - Mencolokkan kabel USB-C remote DJI RC-N3 langsung membuka Moontopia (:neo) tanpa lewat Hub.
 */
public final class SkomHubActivity extends Activity {

    /**
     * Dipanggil Android pertama kali saat layar Hub dibuka.
     * Memuat layout XML activity_skom_hub.xml, mengisi label versi modul, lalu memasang aksi klik kartu/tombol.
     */
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_skom_hub);
        bindHubViews();
        hideSystemBars();
    }

    /**
     * Dipanggil saat jendela kembali mendapat fokus agar layar tetap fullscreen (tanpa status bar/navigasi).
     */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    /**
     * Menghubungkan komponen tampilan dari activity_skom_hub.xml ke logika peluncuran modul drone.
     */
    private void bindHubViews() {
        TextView versionPill = findViewById(R.id.tv_hub_version);
        TextView telloBadge = findViewById(R.id.tv_tello_badge);
        TextView neoBadge = findViewById(R.id.tv_neo_badge);
        View cardTello = findViewById(R.id.card_tello);
        View cardNeo = findViewById(R.id.card_neo);
        Button btnOpenTello = findViewById(R.id.btn_open_tello);
        Button btnOpenNeo = findViewById(R.id.btn_open_neo);

        versionPill.setText("HUB v" + HubPolicy.HUB_VERSION);
        telloBadge.setText("SKOM DRONE v" + HubPolicy.TELLO_VERSION + " · PROSES :tello");
        neoBadge.setText("MOONTOPIA v" + HubPolicy.NEO_VERSION + " · PROSES :neo");

        View.OnClickListener openTello = v -> launchTarget(HubPolicy.Target.TELLO);
        View.OnClickListener openNeo = v -> launchTarget(HubPolicy.Target.NEO);

        cardTello.setOnClickListener(openTello);
        btnOpenTello.setOnClickListener(openTello);
        cardNeo.setOnClickListener(openNeo);
        btnOpenNeo.setOnClickListener(openNeo);
    }

    /**
     * Menyembunyikan status bar dan navigation bar agar tampilan kokpit landscape lega penuh.
     */
    @SuppressWarnings("deprecation")
    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        }
    }

    /**
     * Meluncurkan Activity target (DJI Tello di proses :tello atau DJI Neo 1 di proses :neo) lewat Intent eksplisit.
     */
    private void launchTarget(HubPolicy.Target target) {
        try {
            Intent intent = new Intent();
            intent.setClassName(this, target.activityClass);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Gagal membuka " + target.label + ": " + e.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
    }
}
