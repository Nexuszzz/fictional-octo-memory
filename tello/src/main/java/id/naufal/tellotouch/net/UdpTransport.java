package id.naufal.tellotouch.net;

import android.net.Network;
import android.os.SystemClock;
import id.naufal.tellotouch.core.Telemetry;
import id.naufal.tellotouch.core.Transport;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

public final class UdpTransport implements Transport {
    private final Network network;
    private final String host;
    private final int commandPort, localCommandPort, localStatePort;
    private volatile boolean running;
    private DatagramSocket command, state;
    private final ArrayBlockingQueue<String> replies = new ArrayBlockingQueue<>(8);
    private Listener listener;
    /** Menyiapkan koneksi UDP standar DJI Tello: 192.168.10.1 port 8889 (perintah) & 8890 (telemetri). */
    public UdpTransport(Network network) {
        this(java.util.Objects.requireNonNull(network), "192.168.10.1", 8889, 8889, 8890);
    }
    /** Alternate endpoints for local protocol tests; the flight UI uses the fixed Tello constructor. */
    public UdpTransport(Network network, String host, int commandPort, int localCommandPort, int localStatePort) {
        this.network = network; this.host = host; this.commandPort = commandPort; this.localCommandPort = localCommandPort; this.localStatePort = localStatePort;
    }
    public int boundStatePort() { return state == null ? -1 : state.getLocalPort(); }
    /**
     * Membuka socket UDP terikat ke jaringan Wi-Fi Tello, memulai thread penerima ACK & telemetri,
     * mengirim "command" hingga dibalas "ok", lalu mengaktifkan kamera dengan "streamon".
     */
    public void connect(Listener value) throws Exception {
        listener = value;
        try {
            InetAddress drone = InetAddress.getByName(host);
            command = new DatagramSocket(null); if (network != null) network.bindSocket(command); command.bind(new InetSocketAddress(localCommandPort)); command.connect(drone, commandPort);
            state = new DatagramSocket(null); if (network != null) network.bindSocket(state); state.bind(new InetSocketAddress(localStatePort));
            command.setSoTimeout(500); state.setSoTimeout(500); running = true;
            Thread ack = new Thread(() -> read(command, false, drone), "tello-ack"); ack.setDaemon(true); ack.start();
            Thread telemetry = new Thread(() -> read(state, true, drone), "tello-state"); telemetry.setDaemon(true); telemetry.start();
            replies.clear(); send("command"); String reply = replies.poll(6, TimeUnit.SECONDS);
            if (reply == null || !reply.trim().equalsIgnoreCase("ok")) throw new IllegalStateException("SDK tidak menjawab. Sambungkan Wi-Fi TELLO dan tutup aplikasi pengendali lain.");
            // Movement and flight state rely on fresh telemetry, not uncorrelated text ACKs.
            send("streamon");
        } catch (Exception e) { close(); throw e; }
    }
    private void read(DatagramSocket socket, boolean telemetry, InetAddress drone) {
        byte[] buffer = new byte[4096];
        while (running) try {
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length); socket.receive(packet);
            if (!packet.getAddress().equals(drone)) continue;
            String text = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.US_ASCII).trim();
            if (telemetry) {
                Telemetry t = Telemetry.parse(text, SystemClock.elapsedRealtime()); if (t != null) listener.telemetry(t);
            } else { replies.offer(text); if (text.startsWith("error")) listener.message("Tello: " + text); }
        } catch (java.net.SocketTimeoutException ignored) {
        } catch (Exception e) { if (running) listener.message("UDP terputus: " + e.getMessage()); }
    }
    /** Mengirim satu perintah teks ASCII Tello SDK (mis. "takeoff", "land", "rc a b c d") lewat UDP 8889. */
    public synchronized void send(String text) throws Exception {
        if (!running || command == null || command.isClosed()) throw new IllegalStateException("UDP belum tersambung");
        byte[] data = text.getBytes(StandardCharsets.US_ASCII); command.send(new DatagramPacket(data, data.length));
    }
    public boolean simulator() { return false; }
    /** Menghentikan aliran kamera ("streamoff") dan menutup socket UDP dengan bersih. */
    public synchronized void close() {
        if (running) try { send("streamoff"); } catch (Exception ignored) { }
        running = false; if (command != null) command.close(); if (state != null) state.close(); replies.clear();
    }
}
