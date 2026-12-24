package id.naufal.tellotouch.core;

/** Choosing real mode cannot leave a hidden simulator connection ready to fly. */
public final class OfflineTransport implements Transport {
    public void connect(Listener listener) { throw new IllegalStateException("Hubungkan Wi-Fi TELLO, lalu pilih Koneksi → Hubungkan."); }
    public void send(String command) { }
    public boolean simulator() { return false; }
    public void close() { }
}
