package id.skom.drone.share;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Locale;

/** Start and stop sharing, on the ground: a dialog takes the focus away from the flight controls. */
public final class ShareDialog {
    private ShareDialog() { }

    public static void open(Activity screen, String drone) {
        ShareLink link = ShareLink.get(screen);
        if (link.sharing()) running(screen, link); else form(screen, link, drone);
    }
    private static void form(Activity screen, ShareLink link, String drone) {
        LinearLayout page = page(screen);
        page.addView(text(screen, "Orang di tempat jauh bisa melihat kamera drone ini di halaman Ruang Kendali. Mereka hanya bisa melihat dan memberi saran; yang menerbangkan tetap kamu.\n\nSiapa pun yang punya kode bisa melihat dan menyimpan gambarnya, jadi minta izin orang yang terekam. Gambar dikirim lewat data seluler, kira-kira 20 MB per menit, hanya selama ada penonton."));
        EditText server = field(screen, "Alamat server, misalnya halo.contoh.com", link.saved().getString("server", ""), InputType.TYPE_TEXT_VARIATION_URI);
        EditText token = field(screen, "Token drone", link.saved().getString("token", ""), InputType.TYPE_TEXT_VARIATION_PASSWORD);
        page.addView(server); page.addView(token);
        new AlertDialog.Builder(screen).setTitle("Bagikan kamera").setView(page).setNegativeButton("Batal", null).setPositiveButton("Bagikan", (dialog, which) -> {
            String problem = link.start(server.getText().toString(), token.getText().toString(), drone);
            if (problem != null) Toast.makeText(screen, problem, Toast.LENGTH_LONG).show();
        }).show();
    }
    private static void running(Activity screen, ShareLink link) {
        CameraShare share = link.share;
        String host = link.saved().getString("server", "").replaceFirst("^(https|wss)://", "").replaceFirst("/.*$", ""), address = "https://" + host + "/control/#" + share.code;
        LinearLayout page = page(screen);
        page.addView(text(screen, share.live() ? "Buka " + host + "/control lalu ketik kode ini:" : share.status));
        if (share.live()) { TextView code = text(screen, link.spaced()); code.setTextSize(40); code.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); page.addView(code); }
        page.addView(text(screen, String.format(Locale.US, "%d penonton · %.1f MB data terkirim", share.viewers, share.bytes / 1_000_000.0)));
        AlertDialog.Builder dialog = new AlertDialog.Builder(screen).setTitle("Kamera dibagikan").setView(page).setPositiveButton("Tutup", null).setNegativeButton("Berhenti", (d, which) -> link.stop());
        if (share.live()) dialog.setNeutralButton("Salin tautan", (d, which) -> ((ClipboardManager) screen.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Halo", address)));
        dialog.show();
    }
    private static int dp(Context c, float n) { return Math.round(n * c.getResources().getDisplayMetrics().density); }
    private static LinearLayout page(Context c) { LinearLayout page = new LinearLayout(c); page.setOrientation(LinearLayout.VERTICAL); page.setPadding(dp(c, 24), dp(c, 8), dp(c, 24), 0); return page; }
    private static TextView text(Context c, String value) { TextView t = new TextView(c); t.setText(value); t.setTextSize(14); t.setPadding(0, dp(c, 6), 0, dp(c, 6)); return t; }
    private static EditText field(Context c, String hint, String value, int kind) {
        EditText e = new EditText(c); e.setHint(hint); e.setText(value); e.setSingleLine(true); e.setInputType(InputType.TYPE_CLASS_TEXT | kind); return e;
    }
}
