package id.skom.drone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/**
 * Layar awal SKOM DRONE. Dua mode:
 * - Warga: menelepon Halo, menonton kamera drone, dan latihan. Tanpa PIN, dan tidak ada yang bisa menerbangkan drone.
 * - Operator: kokpit DJI Tello (:tello) dan DJI Neo 1 (:neo), posko, dan pengaturan. Memakai PIN.
 *
 * Proses utama ini tetap ringan: kokpit dan halaman web berjalan di proses OS masing-masing (:tello, :neo, :web).
 * Mencolokkan kabel USB-C remote DJI RC-N3 tetap langsung membuka Neo tanpa lewat layar ini.
 */
public final class SkomHubActivity extends Activity {
    private OperatorLock lock;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_skom_hub);
        lock = new OperatorLock(hub().getString("pin", ""), SystemClock::elapsedRealtime);
        click(R.id.tab_people, () -> { lock.close(); show(); });
        click(R.id.tab_operator, this::askOperator);
        click(R.id.card_phone, this::callHalo);
        click(R.id.card_watch, () -> open("/control/"));
        click(R.id.card_training, () -> open("/"));
        click(R.id.card_tello, () -> launchTarget(HubPolicy.Target.TELLO));
        click(R.id.card_neo, () -> launchTarget(HubPolicy.Target.NEO));
        click(R.id.card_desk, () -> open("/admin/"));
        click(R.id.btn_settings, this::settings);
        show(); hideSystemBars();
        if (HubPolicy.site(shared().getString("server", "")) != null) findNumber(null);
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) { super.onWindowFocusChanged(hasFocus); if (hasFocus) hideSystemBars(); }

    private void click(int id, Runnable action) { findViewById(id).setOnClickListener(v -> action.run()); }
    private SharedPreferences hub() { return getSharedPreferences("halo_hub", MODE_PRIVATE); }
    /** Alamat server dan token yang juga dipakai kartu Telepon dan Bagikan kamera di kedua kokpit. */
    private SharedPreferences shared() { return getSharedPreferences("halo_drone", MODE_PRIVATE); }
    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    // ---- mode ------------------------------------------------------------------------------------------------

    private void show() {
        boolean operator = lock.open();
        findViewById(R.id.row_people).setVisibility(operator ? View.GONE : View.VISIBLE);
        findViewById(R.id.row_operator).setVisibility(operator ? View.VISIBLE : View.GONE);
        findViewById(R.id.btn_settings).setVisibility(operator ? View.VISIBLE : View.GONE);
        tab(R.id.tab_people, !operator); tab(R.id.tab_operator, operator);
        ((TextView) findViewById(R.id.tv_hub_title)).setText(operator ? "Siap terbang" : "Di mana apinya?");
        ((TextView) findViewById(R.id.tv_hub_subtitle)).setText(operator ? "Kamu yang memegang drone. Pastikan 6 meter di sekelilingnya kosong." : "Setiap telepon menarik satu garis. Di titik temunya, di situ apinya.");
    }
    private void tab(int id, boolean on) {
        TextView t = findViewById(id); t.setSelected(on);
        t.setBackgroundResource(on ? R.drawable.bg_hub_switch_on : 0); t.setTextColor(getColor(on ? R.color.skom_bg : R.color.skom_muted));
    }
    private void askOperator() {
        if (lock.open()) return;
        EditText pin = field("4 sampai 8 angka", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        boolean first = !lock.set();
        dialog(first ? "Buat PIN operator" : "PIN operator", first ? "PIN ini menjaga kendali drone dan posko di HP ini." : null, first ? "Simpan" : "Masuk", () -> {
            String typed = pin.getText().toString();
            if (first) { String keep = lock.choose(typed); if (keep == null) toast("PIN harus 4 sampai 8 angka."); else hub().edit().putString("pin", keep).apply(); }
            else if (lock.waitMs() > 0) toast("Terlalu banyak salah. Tunggu " + (lock.waitMs() / 1000 + 1) + " detik.");
            else if (!lock.enter(typed)) toast(lock.waitMs() > 0 ? "Lima kali salah. Terkunci satu menit." : "PIN salah.");
            show();
        }, pin);
    }

    // ---- Halo ------------------------------------------------------------------------------------------------

    private void open(String path) {
        String site = HubPolicy.site(shared().getString("server", ""));
        if (site == null) { askServer(() -> open(path)); return; }
        startActivity(new Intent(this, HaloWebActivity.class).putExtra(HaloWebActivity.EXTRA_URL, site + path));
    }
    private void callHalo() {
        String number = hub().getString("number", "");
        if (HubPolicy.phone(number)) { try { startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + number))); } catch (RuntimeException none) { toast("HP ini tidak bisa menelepon. Nomornya " + number); } return; }
        if (HubPolicy.site(shared().getString("server", "")) == null) askServer(this::callHalo); else { toast("Mencari nomor Halo…"); findNumber(this::callHalo); }
    }
    private void askServer(Runnable then) {
        EditText server = field("Misalnya halo.contoh.com", shared().getString("server", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        dialog("Alamat Halo", "Tanyakan ke pengurus posko, atau lihat di posternya.", "Simpan", () -> {
            if (HubPolicy.site(server.getText().toString()) == null) { toast("Alamatnya belum benar, misalnya halo.contoh.com"); return; }
            shared().edit().putString("server", server.getText().toString().trim()).apply(); then.run();
        }, server);
    }
    /** Server memberi tahu nomor teleponnya sendiri, jadi tidak ada yang perlu diketik. */
    private void findNumber(Runnable then) {
        String site = HubPolicy.site(shared().getString("server", ""));
        new Thread(() -> {
            String found = "";
            try {
                HttpsURLConnection c = (HttpsURLConnection) new URL(site + "/api/info").openConnection(); c.setConnectTimeout(5000); c.setReadTimeout(5000);
                try (InputStream in = c.getInputStream()) {
                    ByteArrayOutputStream all = new ByteArrayOutputStream(); byte[] part = new byte[2048];
                    for (int n; (n = in.read(part)) > 0 && all.size() < 20_000; ) all.write(part, 0, n);
                    found = new JSONObject(all.toString("UTF-8")).optString("number");
                } finally { c.disconnect(); }
            } catch (Exception unreachable) { }
            final String number = found;
            runOnUiThread(() -> {
                if (HubPolicy.phone(number)) hub().edit().putString("number", number).apply();
                if (then != null && !isFinishing()) { if (HubPolicy.phone(number)) then.run(); else toast("Server Halo belum menjawab, atau belum punya nomor telepon."); }
            });
        }, "halo-number").start();
    }

    // ---- pengaturan operator ---------------------------------------------------------------------------------

    private void settings() {
        EditText server = field("Alamat server Halo", shared().getString("server", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText token = field("Token drone", shared().getString("token", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText pin = field("PIN baru, kosongkan kalau tetap", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        dialog("Pengaturan", "Alamat dan token dipakai untuk telepon, kamera langsung, dan posko.\nHub " + HubPolicy.HUB_VERSION + " · Tello " + HubPolicy.TELLO_VERSION + " · Neo " + HubPolicy.NEO_VERSION, "Simpan", () -> {
            String s = server.getText().toString().trim(), t = token.getText().toString().trim(), p = pin.getText().toString();
            if (!s.isEmpty() && HubPolicy.site(s) == null) { toast("Alamatnya belum benar, misalnya halo.contoh.com"); return; }
            if (!t.isEmpty() && t.length() < 16) { toast("Token drone minimal 16 karakter."); return; }
            shared().edit().putString("server", s).putString("token", t).apply(); hub().edit().remove("number").apply();
            if (!s.isEmpty()) findNumber(null);
            if (!p.isEmpty()) { String keep = lock.choose(p); if (keep == null) toast("PIN harus 4 sampai 8 angka."); else hub().edit().putString("pin", keep).apply(); }
        }, server, token, pin);
    }
    private EditText field(String hint, String value, int kind) {
        EditText e = new EditText(this); e.setHint(hint); e.setText(value); e.setSingleLine(true); e.setInputType(kind); e.setTextSize(18); return e;
    }
    private void dialog(String title, String text, String yes, Runnable action, EditText... fields) {
        LinearLayout page = new LinearLayout(this); page.setOrientation(LinearLayout.VERTICAL);
        int side = Math.round(24 * getResources().getDisplayMetrics().density); page.setPadding(side, side / 4, side, 0);
        for (EditText e : fields) page.addView(e);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(title).setView(page).setNegativeButton("Batal", null).setPositiveButton(yes, (d, which) -> action.run());
        if (text != null) b.setMessage(text);
        b.show();
    }

    // ---- jendela ---------------------------------------------------------------------------------------------

    /** Menyembunyikan status bar dan navigation bar agar tampilan landscape lega penuh. */
    @SuppressWarnings("deprecation")
    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) { c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars()); c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); }
        } else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
    }
    /** Membuka kokpit di proses OS-nya sendiri. */
    private void launchTarget(HubPolicy.Target target) {
        try { startActivity(new Intent().setClassName(this, target.activityClass)); }
        catch (Exception e) { toast("Gagal membuka " + target.label + ": " + e.getClass().getSimpleName()); }
    }
}
