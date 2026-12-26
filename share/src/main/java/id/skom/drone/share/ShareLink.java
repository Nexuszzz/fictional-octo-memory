package id.skom.drone.share;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.RectF;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Surface;
import android.view.View;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * One shared camera per drone process. It outlives the flight screens: each one only says "this is the camera now", so
 * the code stays the same when the operator goes from hand flying to a mission. Use it on the main thread.
 */
public final class ShareLink {
    /** The video on the flight screen in front. */
    public interface Source {
        Surface surface();
        int width();
        int height();
        /** A number that changes with every new video picture; 0 before the first one. */
        long frame();
        long age();
        /** airborne, height (cm), battery (%), mode, fps; leave out what is not known. */
        void state(JSONObject out) throws JSONException;
        /** Where the picture is drawn, in the coordinates of {@code overlay}. */
        void area(View overlay, RectF out);
    }
    interface Watcher { void changed(); void asked(String text, float x, float y); }

    private static ShareLink one;
    public static ShareLink get(Context context) { if (one == null) one = new ShareLink(context.getApplicationContext()); return one; }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Watcher> watchers = new CopyOnWriteArraySet<>();
    private final FrameGrab grab = new FrameGrab();
    private ConnectivityManager.NetworkCallback mobileData;
    private Source source;
    private boolean ticking;
    final CameraShare share = new CameraShare(new CameraShare.Screen() {
        @Override public void asked(String text, float x, float y) { for (Watcher w : watchers) w.asked(text, x, y); }
        @Override public void changed() { for (Watcher w : watchers) w.changed(); }
    }, main::post, SystemClock::elapsedRealtime);

    private ShareLink(Context app) { this.app = app; }

    void watch(Watcher w) { watchers.add(w); }
    void unwatch(Watcher w) { watchers.remove(w); }
    Source source() { return source; }

    /** Call this when a flight screen comes to the front. */
    public void show(Source value) {
        source = value;
        share.camera(new CameraShare.Camera() {
            @Override public long frame() { return value.frame(); }
            @Override public long age() { return value.age(); }
            @Override public void picture(int quality, CameraShare.Picture result) { grab.take(value.surface(), value.width(), value.height(), quality, result); }
            @Override public JSONObject state() {
                JSONObject s = new JSONObject();
                try { value.state(s); } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
                return s;
            }
        });
    }
    /** Call this when that screen goes away. Sharing goes on without a picture, and ends by itself after two minutes. */
    public void hide(Source value) { if (source == value) { source = null; share.camera(null); } }

    /** Also true while mobile data is still being looked for. */
    public boolean sharing() { return share.wanted() || mobileData != null; }
    /** One line for a button or a card. */
    public String summary() {
        if (!share.live()) return share.status.isEmpty() ? "Kamera tidak dibagikan" : share.status;
        return "SIAR " + spaced() + " · " + (share.viewers == 0 ? "belum ada penonton" : share.viewers + " penonton");
    }
    String spaced() { return share.code.length() == 6 ? share.code.substring(0, 3) + " " + share.code.substring(3) : share.code; }

    SharedPreferences saved() { return app.getSharedPreferences("halo_drone", Context.MODE_PRIVATE); }
    /** In the air there is no time for a form: start or stop with the saved server. @return null, or what is missing */
    public String toggle(String drone) {
        if (sharing()) { stop(); return null; }
        return start(saved().getString("server", ""), saved().getString("token", ""), drone);
    }
    /** @return null, or what is wrong with the address or the token */
    String start(String server, String token, String drone) {
        String url = CameraShare.address(server);
        if (url == null) return "Isi alamat server, misalnya halo.contoh.com";
        if (token.trim().length() < 16) return "Token drone minimal 16 karakter";
        saved().edit().putString("server", server.trim()).putString("token", token.trim()).apply();
        stop();
        share.status = "Mencari data seluler…";
        // The Wi-Fi belongs to the drone and has no internet, so the pictures go over mobile data. With a drone that is not
        // on Wi-Fi (Neo with the RC-N3 cable), any network will do.
        ConnectivityManager manager = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        mobileData = new ConnectivityManager.NetworkCallback() {
            private Network used;
            @Override public void onAvailable(Network found) { main.post(() -> {
                if (mobileData != this || found.equals(used)) return;
                boolean first = used == null; used = found;
                OkHttpClient client = client().socketFactory(found.getSocketFactory()).dns(host -> Arrays.asList(found.getAllByName(host))).build();
                if (first) share.start(client, url, token.trim(), drone); else share.network(client);
                run();
            }); }
            @Override public void onUnavailable() { main.post(() -> { if (mobileData == this) { share.start(client().build(), url, token.trim(), drone); run(); } }); }
        };
        manager.requestNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), mobileData, 8000);
        for (Watcher w : watchers) w.changed();
        return null;
    }
    private static OkHttpClient.Builder client() { return new OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).pingInterval(3, TimeUnit.SECONDS); }
    public void stop() { release(); share.stop(""); }
    private void release() {
        if (mobileData != null) try { ((ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE)).unregisterNetworkCallback(mobileData); } catch (IllegalArgumentException gone) { }
        mobileData = null;
    }
    private void run() { if (!ticking) { ticking = true; main.post(tick); } }
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            share.tick();
            if (share.wanted()) main.postDelayed(this, 40); else { ticking = false; release(); }
        }
    };
}
