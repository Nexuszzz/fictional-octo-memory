package id.naufal.tellotouch;

import android.app.Application;
import android.os.Build;
import android.os.SystemClock;
import id.naufal.tellotouch.core.ControlSession;
import id.naufal.tellotouch.core.SimTransport;
import java.io.BufferedReader;
import java.io.FileReader;

/**
 * Kelas Application yang sadar proses untuk Hub SKOM DRONE (tanpa beban silang antar-modul):
 * - Proses :tello : menyiapkan ControlSession DJI Tello + SimTransport seperti versi mandiri.
 * - Proses :neo   : memisahkan folder data Chromium WebView ("neo") tanpa memuat thread Tello.
 * - Proses :web   : folder data WebView sendiri untuk halaman Halo.
 * - Proses utama  : sangat ringan, tidak menginisialisasi Tello/Neo/WebView/AI sama sekali.
 */
public class TelloApplication extends Application {
    public ControlSession session;
    /** Status VGPS / RTH penerbangan Tello; hidup mengikuti sesi, bukan satu Activity. */
    public final id.naufal.tellotouch.core.VgpsSession vgps = new id.naufal.tellotouch.core.VgpsSession();

    /** Memeriksa apakah proses yang sedang berjalan adalah proses khusus DJI Tello (:tello). */
    public static boolean isTelloProcess(String processName) {
        return processName != null && processName.endsWith(":tello");
    }

    /** Memeriksa apakah proses yang sedang berjalan adalah proses khusus DJI Neo 1 (:neo). */
    public static boolean isNeoProcess(String processName) {
        return processName != null && processName.endsWith(":neo");
    }

    /** Membaca nama proses OS Android yang sedang aktif saat ini. */
    private String currentProcessName() {
        if (Build.VERSION.SDK_INT >= 28) {
            String name = Application.getProcessName();
            if (name != null && !name.isEmpty()) return name;
        }
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/cmdline"))) {
            String line = r.readLine();
            if (line != null) return line.replace("\0", "").trim();
        } catch (Exception ignored) {}
        return getPackageName();
    }

    /**
     * Inisialisasi selektif saat proses dimulai: hanya menyalakan komponen milik proses yang bersangkutan.
     */
    @Override
    public void onCreate() {
        super.onCreate();
        String proc = currentProcessName();
        if (isTelloProcess(proc)) {
            session = new ControlSession(SystemClock::elapsedRealtime);
            session.connect(new SimTransport());
        } else if (isNeoProcess(proc) && Build.VERSION.SDK_INT >= 28) {
            try {
                android.webkit.WebView.setDataDirectorySuffix("neo");
            } catch (Throwable ignored) {}
        } else if (proc != null && proc.endsWith(":web") && Build.VERSION.SDK_INT >= 28) {
            try {
                android.webkit.WebView.setDataDirectorySuffix("web"); // dua proses tidak boleh memakai satu folder WebView
            } catch (Throwable ignored) {}
        }
    }
}
