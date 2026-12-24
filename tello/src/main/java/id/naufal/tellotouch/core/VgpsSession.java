package id.naufal.tellotouch.core;

import id.naufal.tellotouch.mission.GeoReference;
import id.naufal.tellotouch.mission.Mission;
import id.naufal.tellotouch.mission.VgpsRoute;
import java.util.List;
import java.util.Locale;

/**
 * VGPS state for one flight: home point H in the drone's VPS frame, the optional VGPS sync (phone GPS + compass,
 * to show the drone on a map and fly map-anchored plans), and the running RTH / VGPS mission pilot.
 * H is taken automatically from the first valid VPS sample after take off (within 20 s) and cleared at the next
 * take off, together with the sync: the VPS frame is not trusted across flights. Independent of Android.
 */
public final class VgpsSession {
    public static final long AUTO_HOME_MS = 20000;
    private double homeN, homeE; private boolean hasHome, airborne; private long airborneAt;
    private Vgps sync; private VgpsPilot pilot; private Vgps.LatLon lastDrone; private long lastDroneAt;

    public static boolean fresh(Vps v, long now) { return v != null && v.valid() && now - v.atMs() <= VgpsPilot.VPS_STALE_MS; }

    /** Call every UI tick. @return a message when H was set automatically, else null. */
    public synchronized String tick(Vps v, boolean flightIntent, long now) {
        if (!flightIntent) { airborne = false; return null; }
        if (!airborne) { airborne = true; airborneAt = now; hasHome = false; sync = null; }
        String message = null;
        if (!hasHome && fresh(v, now) && now - airborneAt <= AUTO_HOME_MS) { home(v); message = "H tersimpan di posisi take off (VPS). RTH siap."; }
        if (sync != null && fresh(v, now)) { lastDrone = sync.toLatLon(v.north(), v.east()); lastDroneAt = now; }
        return message;
    }
    public synchronized boolean hasHome() { return hasHome; }
    public synchronized double homeN() { return homeN; }
    public synchronized double homeE() { return homeE; }
    public synchronized Vgps sync() { return sync; }
    public synchronized VgpsPilot pilot() { return pilot; }
    public synchronized boolean active() { return pilot != null && !pilot.finished(); }
    /** Last drone position on the map (only after a VGPS sync); survives landing until the next take off. */
    public synchronized Vgps.LatLon lastDrone() { return lastDrone; }
    public synchronized long lastDroneAt() { return lastDroneAt; }

    public synchronized String setHomeHere(Vps v, long now) {
        if (!fresh(v, now)) return "VPS belum valid: posisi drone tidak terbaca. Terbang rendah (0,5–3 m) di atas lantai bertekstur dan terang.";
        if (active()) return "Hentikan RTH / misi VGPS dahulu.";
        home(v); sync = null;
        return "H baru disimpan di posisi drone sekarang. Sinkron VGPS diulang bila dibutuhkan.";
    }
    private void home(Vps v) { homeN = v.north(); homeE = v.east(); hasHome = true; }

    /** Phone stands at H, its camera pointed at the drone (4–20 m away). Throws IllegalArgumentException with a user message. */
    public synchronized Vgps sync(double lat, double lon, double accuracyM, double trueAzimuth, Vps v, long now) {
        if (!hasHome) throw new IllegalArgumentException("H belum ada. Take off di tempat Anda berdiri, atau tekan Set H.");
        if (!fresh(v, now)) throw new IllegalArgumentException("VPS belum valid: posisi drone tidak terbaca.");
        sync = Vgps.sync(lat, lon, accuracyM, trueAzimuth, v, homeN, homeE);
        lastDrone = sync.toLatLon(v.north(), v.east()); lastDroneAt = now;
        return sync;
    }

    public synchronized VgpsPilot startRth(Vps.Source source, int minHeightCm, boolean land, int maxRc, long now) {
        if (!hasHome) throw new IllegalStateException("H belum tersimpan. Tunggu VPS valid setelah take off, atau tekan Set H.");
        Vps v = source.vps();
        if (!fresh(v, now)) throw new IllegalStateException("VPS tidak valid: drone tidak bisa menghitung posisinya. RTH tidak dimulai; kendalikan manual.");
        double d = v.distanceTo(homeN, homeE);
        if (d > VgpsPilot.GEOFENCE_M) throw new IllegalStateException(String.format(Locale.US, "Drone %.0f m dari H, di luar batas %d m. Kendalikan manual.", d, (int) VgpsPilot.GEOFENCE_M));
        pilot = VgpsPilot.rth(source, homeN, homeE, minHeightCm, land, maxRc);
        return pilot;
    }

    /**
     * @param ref satellite H + forward bearing of the plan; with a VGPS sync the plan is flown at those map positions.
     *            Null = relative: plan H = the drone now, plan forward = its current heading.
     */
    public synchronized VgpsPilot startMission(Vps.Source source, Mission plan, GeoReference ref, boolean land, int maxRc, long now) {
        if (plan == null) throw new IllegalStateException("Belum ada rencana. Buka Misi → Rencana, pilih pola, tekan Terapkan, lalu kembali.");
        Vps v = source.vps();
        if (!fresh(v, now)) throw new IllegalStateException("VPS tidak valid: misi VGPS tidak dimulai.");
        if (!hasHome) home(v);
        List<VgpsPilot.Target> route;
        double fenceN, fenceE;
        if (ref != null) {
            if (sync == null) throw new IllegalStateException("Misi di peta butuh Sinkron VGPS dahulu.");
            route = VgpsRoute.geo(plan, ref, sync);
            VgpsPilot.Target first = route.get(0);
            double toStart = v.distanceTo(first.north(), first.east());
            if (toStart > 15) throw new IllegalStateException(String.format(Locale.US, "Titik H peta %.0f m dari drone (batas 15 m). Periksa H peta dan sinkron VGPS.", toStart));
            fenceN = first.north(); fenceE = first.east();
        } else {
            route = VgpsRoute.relative(plan, v.north(), v.east(), v.yawDeg());
            fenceN = v.north(); fenceE = v.east();
        }
        for (VgpsPilot.Target t : route) if (Math.hypot(t.north() - fenceN, t.east() - fenceE) > VgpsPilot.GEOFENCE_M - 5)
            throw new IllegalStateException("Rute lebih dari " + (int) (VgpsPilot.GEOFENCE_M - 5) + " m dari titik awal. Perkecil rencana.");
        pilot = VgpsPilot.mission(source, route, fenceN, fenceE, land, maxRc);
        return pilot;
    }
    public synchronized void clearPilot() { pilot = null; }

    public synchronized String status(Vps v, long now) {
        StringBuilder s = new StringBuilder();
        if (v == null) s.append("VPS: belum ada data");
        else if (!fresh(v, now)) s.append("VPS: tidak valid");
        else s.append(String.format(Locale.US, "VPS: U %.1f m · T %.1f m · %.1f m tinggi", v.north(), v.east(), v.heightCm() / 100.0));
        if (hasHome && v != null) s.append(String.format(Locale.US, "\nH: %.1f m dari drone", v.distanceTo(homeN, homeE)));
        else s.append(hasHome ? "\nH: tersimpan" : "\nH: belum (otomatis saat take off)");
        if (sync != null) {
            s.append(String.format(Locale.US, "\nVGPS: sinkron (GPS ±%.0f m)", sync.gpsAccuracyM));
            if (lastDrone != null) s.append(String.format(Locale.US, "\nDrone: %.6f, %.6f", lastDrone.lat(), lastDrone.lon()));
        } else s.append("\nVGPS: belum sinkron (opsional, untuk peta)");
        return s.toString();
    }
}
