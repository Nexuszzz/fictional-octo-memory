package id.naufal.tellotouch.core;

/**
 * One position sample from the drone's own vision positioning (VPS), in its start frame:
 * north = forward at power-on, east = right, yaw clockwise from north. Not GPS.
 * @param valid the drone marks the position as valid and its vision system sees the ground.
 */
public record Vps(double north, double east, double vNorth, double vEast, double yawDeg, int heightCm, boolean valid, long atMs) {
    public interface Source { Vps vps(); }
    public double distanceTo(double n, double e) { return Math.hypot(n - north, e - east); }
    /** Clockwise bearing (deg, 0 = north) from this sample to (n, e). */
    public double bearingTo(double n, double e) { return Math.toDegrees(Math.atan2(e - east, n - north)); }
    public static double wrap(double deg) { return ((deg % 360) + 540) % 360 - 180; }
}
