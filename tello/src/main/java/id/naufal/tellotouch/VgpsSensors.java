package id.naufal.tellotouch;

import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Phone GPS + compass for the VGPS sync. Compass = direction the BACK CAMERA points (rotation vector sensor),
 * turned to true north with the magnetic declination at the phone's position, smoothed over ~1 s.
 * Never asks for permissions itself: the caller does that on the ground (a permission dialog takes focus,
 * and focus loss lands the drone).
 */
final class VgpsSensors implements SensorEventListener, LocationListener {
    private final Context context; private final LocationManager locations; private final SensorManager sensors;
    private boolean running; private Location location;
    private double sinSum, cosSum; private boolean hasAzimuth; private float tilt; private int accuracy = -1; private long azimuthAt;
    private final float[] rotation = new float[9];

    VgpsSensors(Context context) {
        this.context = context;
        locations = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        sensors = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
    }
    boolean permitted() { return context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED; }
    boolean running() { return running; }
    boolean hasCompass() { return sensors != null && sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null; }

    /** @return null when started, else a user message. */
    @android.annotation.SuppressLint("MissingPermission")
    String start() {
        if (!permitted()) return "Izin lokasi presisi belum diberikan.";
        if (!hasCompass()) return "HP ini tidak punya sensor kompas (rotation vector).";
        if (running) return null;
        boolean gps = false;
        try { if (locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) { locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper()); gps = true; } } catch (RuntimeException ignored) { }
        if (!gps) return "GPS HP mati. Aktifkan Lokasi di pengaturan HP.";
        try { Location cached = locations.getLastKnownLocation(LocationManager.GPS_PROVIDER); if (usable(cached)) location = cached; } catch (RuntimeException ignored) { }
        sensors.registerListener(this, sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR), SensorManager.SENSOR_DELAY_GAME);
        running = true; return null;
    }
    void stop() {
        if (!running) return; running = false;
        try { locations.removeUpdates(this); } catch (RuntimeException ignored) { }
        sensors.unregisterListener(this); hasAzimuth = false;
    }
    private static boolean usable(Location l) {
        if (l == null || !l.hasAccuracy()) return false;
        long age = SystemClock.elapsedRealtime() - l.getElapsedRealtimeNanos() / 1_000_000;
        return age >= 0 && age <= 10000;
    }
    /** Fresh GPS fix (≤10 s old) or null. */
    Location location() { return usable(location) ? location : null; }

    /** True azimuth (deg, clockwise from north) of the back camera, or NaN when unknown / phone held flat. */
    double azimuth() {
        if (!hasAzimuth || SystemClock.elapsedRealtime() - azimuthAt > 1000 || tilt < .5f) return Double.NaN;
        double magnetic = Math.toDegrees(Math.atan2(sinSum, cosSum)), declination = 0;
        Location l = location();
        if (l != null) declination = new GeomagneticField((float) l.getLatitude(), (float) l.getLongitude(), (float) l.getAltitude(), System.currentTimeMillis()).getDeclination();
        return ((magnetic + declination) % 360 + 360) % 360;
    }
    /** SensorManager accuracy of the rotation vector (3 = high), -1 unknown. */
    int compassAccuracy() { return accuracy; }
    boolean phoneFlat() { return hasAzimuth && tilt < .5f; }

    @Override public void onSensorChanged(SensorEvent e) {
        SensorManager.getRotationMatrixFromVector(rotation, e.values);
        // Back camera looks along device -Z; in world coordinates (x east, y north, z up) that is -(R[2], R[5], R[8]).
        double east = -rotation[2], north = -rotation[5];
        tilt = (float) Math.hypot(east, north);
        if (tilt < .2f) return;
        double a = Math.atan2(east, north), k = .08; // ~1 s smoothing at SENSOR_DELAY_GAME (~50 Hz)
        if (!hasAzimuth) { sinSum = Math.sin(a); cosSum = Math.cos(a); hasAzimuth = true; }
        else { sinSum += (Math.sin(a) - sinSum) * k; cosSum += (Math.cos(a) - cosSum) * k; }
        azimuthAt = SystemClock.elapsedRealtime();
    }
    @Override public void onAccuracyChanged(Sensor sensor, int value) { accuracy = value; }
    @Override public void onLocationChanged(Location value) { if (value != null && value.hasAccuracy()) location = value; }
    @Override public void onProviderEnabled(String provider) { }
    @Override public void onProviderDisabled(String provider) { }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
}
