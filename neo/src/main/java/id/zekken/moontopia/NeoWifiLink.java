package id.zekken.moontopia;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * App-scoped local Wi-Fi connection using credentials obtained through BLE.
 * Call the public methods on the main thread. Credentials are neither persisted nor logged.
 * The caller must bind its own sockets to the delivered Network; this class never binds the process.
 * Source: https://developer.android.com/develop/connectivity/wifi/wifi-bootstrap
 */
public final class NeoWifiLink {
    public interface Listener {
        void status(String text);
        void available(Network network);
        void lost();
        void unavailable();
    }

    private static final int REQUEST_TIMEOUT_MS = 30_000;

    private final ConnectivityManager connectivity;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private long generation;
    private RequestCallback callback;
    private Network deliveredNetwork;

    public NeoWifiLink(Context context, Listener listener) {
        Context supplied = Objects.requireNonNull(context, "context");
        Context application = supplied.getApplicationContext();
        connectivity = (application == null ? supplied : application)
                .getSystemService(ConnectivityManager.class);
        this.listener = Objects.requireNonNull(listener, "listener");
    }

    public boolean supported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
    }

    /** True while a request is pending or holding a connection, including after a temporary loss. */
    public boolean active() {
        return callback != null;
    }

    public void request(String ssid, String passphrase) {
        cancel();
        final long attempt = generation;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            failLocally(attempt, "Android ini memerlukan sambungan Wi-Fi manual melalui Pengaturan");
            return;
        }
        if (!validSsid(ssid) || !validPassphrase(passphrase)) {
            failLocally(attempt, "Kredensial Wi-Fi dari BLE tidak valid; ulangi pembacaan BLE");
            return;
        }
        if (connectivity == null) {
            failLocally(attempt, "Layanan Wi-Fi Android tidak tersedia; gunakan Pengaturan Wi-Fi");
            return;
        }

        final RequestCallback next = new RequestCallback(attempt);
        try {
            WifiNetworkSpecifier specifier = new WifiNetworkSpecifier.Builder()
                    .setSsid(ssid)
                    .setWpa2Passphrase(passphrase)
                    .build();
            NetworkRequest request = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .setNetworkSpecifier(specifier)
                    .build();
            callback = next;
            connectivity.requestNetwork(request, next, main, REQUEST_TIMEOUT_MS);
        } catch (SecurityException error) {
            failRequest(next, "Izin Wi-Fi/perangkat sekitar belum diberikan (SecurityException)");
            return;
        } catch (IllegalArgumentException | UnsupportedOperationException error) {
            failRequest(next, "Permintaan Wi-Fi ditolak Android (" + error.getClass().getSimpleName() + ")");
            return;
        } catch (RuntimeException error) {
            // Framework exception messages may contain the specifier, so expose only its class.
            failRequest(next, "Tidak bisa meminta Wi-Fi (" + error.getClass().getSimpleName() + ")");
            return;
        }
        if (isCurrent(next)) {
            listener.status("Menunggu persetujuan sambungan Wi-Fi Neo di Android");
        }
    }

    /** Releases only this app's request. Explicit cancellation never emits lost(). */
    public void cancel() {
        RequestCallback previous = callback;
        ++generation;
        callback = null;
        deliveredNetwork = null;
        unregister(previous);
    }

    private void unregister(RequestCallback previous) {
        if (previous == null || connectivity == null) return;
        try {
            connectivity.unregisterNetworkCallback(previous);
        } catch (SecurityException error) {
            listener.status("Izin Wi-Fi berubah saat melepas sambungan (SecurityException)");
        } catch (IllegalArgumentException ignored) {
            // Android may already have released an unavailable/timed-out request.
        } catch (RuntimeException error) {
            listener.status("Tidak bisa melepas permintaan Wi-Fi (" + error.getClass().getSimpleName() + ")");
        }
    }

    private boolean isCurrent(RequestCallback candidate) {
        return callback == candidate && generation == candidate.generation;
    }

    private void failRequest(RequestCallback failed, String status) {
        if (generation != failed.generation || (callback != null && callback != failed)) return;
        callback = null;
        deliveredNetwork = null;
        // Also safe if requestNetwork threw before registering the callback.
        unregister(failed);
        failLocally(failed.generation, status);
    }

    private void failLocally(long attempt, String status) {
        if (generation != attempt || callback != null) return;
        listener.status(status);
        if (generation == attempt && callback == null) listener.unavailable();
    }

    private static boolean validSsid(String ssid) {
        if (ssid == null) return false;
        // Reject malformed UTF-16 instead of silently replacing it during UTF-8 encoding.
        for (int i = 0; i < ssid.length(); ++i) {
            char value = ssid.charAt(i);
            if (Character.isHighSurrogate(value)) {
                if (++i >= ssid.length() || !Character.isLowSurrogate(ssid.charAt(i))) return false;
            } else if (Character.isLowSurrogate(value)) {
                return false;
            }
        }
        int bytes = ssid.getBytes(StandardCharsets.UTF_8).length;
        return bytes >= 1 && bytes <= 32;
    }

    private static boolean validPassphrase(String passphrase) {
        if (passphrase == null || passphrase.length() < 8 || passphrase.length() > 63) return false;
        for (int i = 0; i < passphrase.length(); ++i) {
            char value = passphrase.charAt(i);
            if (value < 0x20 || value > 0x7e) return false;
        }
        return true;
    }

    private void onMain(Runnable action) {
        if (Looper.myLooper() == main.getLooper()) action.run();
        else main.post(action);
    }

    private final class RequestCallback extends ConnectivityManager.NetworkCallback {
        final long generation;

        RequestCallback(long generation) {
            this.generation = generation;
        }

        @Override public void onAvailable(Network network) {
            onMain(() -> {
                if (!isCurrent(this) || network == null || network.equals(deliveredNetwork)) return;
                deliveredNetwork = network;
                listener.status("Wi-Fi lokal Neo tersambung");
                if (isCurrent(this) && network.equals(deliveredNetwork)) listener.available(network);
            });
        }

        @Override public void onLost(Network network) {
            onMain(() -> {
                if (!isCurrent(this) || network == null || !network.equals(deliveredNetwork)) return;
                deliveredNetwork = null;
                listener.status("Wi-Fi Neo terputus; menunggu sambungan kembali");
                if (isCurrent(this) && deliveredNetwork == null) listener.lost();
            });
        }

        @Override public void onUnavailable() {
            onMain(() -> {
                if (!isCurrent(this)) return;
                // Android releases a failed/timed-out request automatically.
                callback = null;
                deliveredNetwork = null;
                failLocally(generation, "Wi-Fi Neo belum siap (~5–15 dtk setelah BLE) atau dibatalkan Android; coba lagi");
            });
        }
    }
}
