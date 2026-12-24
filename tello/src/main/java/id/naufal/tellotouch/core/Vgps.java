package id.naufal.tellotouch.core;

/**
 * Virtual GPS: ties the drone's VPS frame to the earth, like the Tello FPV vGPS module.
 * Sync: the pilot stands at H (where the drone took off) with a GPS fix, flies the drone 4-20 m away and points
 * the phone's back camera at it. The compass azimuth to the drone minus the VPS bearing from H to the drone is
 * the rotation between the VPS frame and true north. Afterwards any VPS position converts to latitude/longitude.
 * Accuracy = phone GPS + compass + VPS errors, which add up; a help, not a navigation GPS.
 */
public final class Vgps {
    public static final double R = 6378137.0, MIN_SYNC_M = 4, MAX_SYNC_M = 20, MAX_GPS_ACCURACY_M = 15;
    public final double homeLat, homeLon, homeN, homeE, offsetDeg, gpsAccuracyM;
    public record LatLon(double lat, double lon) { }
    private Vgps(double homeLat, double homeLon, double homeN, double homeE, double offsetDeg, double accuracy) {
        this.homeLat = homeLat; this.homeLon = homeLon; this.homeN = homeN; this.homeE = homeE; this.offsetDeg = offsetDeg; this.gpsAccuracyM = accuracy;
    }
    /**
     * @param trueAzimuthToDrone compass bearing from the pilot (at H) to the drone, degrees from true north.
     * @param drone current VPS sample; (homeN, homeE) = VPS position of H.
     * @throws IllegalArgumentException with a user message when the geometry or GPS is not good enough.
     */
    public static Vgps sync(double phoneLat, double phoneLon, double gpsAccuracyM, double trueAzimuthToDrone, Vps drone, double homeN, double homeE) {
        if (!Double.isFinite(phoneLat) || !Double.isFinite(phoneLon) || Math.abs(phoneLat) > 85) throw new IllegalArgumentException("Lokasi GPS HP belum ada.");
        if (gpsAccuracyM > MAX_GPS_ACCURACY_M) throw new IllegalArgumentException(String.format(java.util.Locale.US, "GPS HP belum akurat (±%.0f m, perlu ±%.0f m atau lebih baik). Tunggu di tempat terbuka.", gpsAccuracyM, MAX_GPS_ACCURACY_M));
        if (drone == null || !drone.valid()) throw new IllegalArgumentException("VPS drone tidak valid. Terbang di atas tanah bertekstur.");
        double d = drone.distanceTo(homeN, homeE);
        if (d < MIN_SYNC_M || d > MAX_SYNC_M) throw new IllegalArgumentException(String.format(java.util.Locale.US, "Drone %.1f m dari H. Terbangkan %.0f–%.0f m dari H, berdiri di H, lalu sinkron.", d, MIN_SYNC_M, MAX_SYNC_M));
        double vpsBearing = Math.toDegrees(Math.atan2(drone.east() - homeE, drone.north() - homeN));
        return new Vgps(phoneLat, phoneLon, homeN, homeE, Vps.wrap(trueAzimuthToDrone - vpsBearing), gpsAccuracyM);
    }
    public static Vgps of(double homeLat, double homeLon, double homeN, double homeE, double offsetDeg) { return new Vgps(homeLat, homeLon, homeN, homeE, Vps.wrap(offsetDeg), 0); }
    public double trueHeading(double vpsYawDeg) { return ((vpsYawDeg + offsetDeg) % 360 + 360) % 360; }
    public double vpsYaw(double trueHeadingDeg) { return Vps.wrap(trueHeadingDeg - offsetDeg); }
    public LatLon toLatLon(double n, double e) {
        double a = Math.toRadians(offsetDeg), dn = n - homeN, de = e - homeE;
        double north = dn * Math.cos(a) - de * Math.sin(a), east = dn * Math.sin(a) + de * Math.cos(a);
        return new LatLon(homeLat + Math.toDegrees(north / R), homeLon + Math.toDegrees(east / (R * Math.cos(Math.toRadians(homeLat)))));
    }
    /** @return {north, east} in the VPS frame. */
    public double[] toVps(double lat, double lon) {
        double north = Math.toRadians(lat - homeLat) * R, east = Math.toRadians(lon - homeLon) * R * Math.cos(Math.toRadians(homeLat));
        double a = Math.toRadians(-offsetDeg);
        return new double[]{homeN + north * Math.cos(a) - east * Math.sin(a), homeE + north * Math.sin(a) + east * Math.cos(a)};
    }
}
