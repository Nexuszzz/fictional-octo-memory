package id.naufal.tellotouch.fpv;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * LOG_DATA (0x1051) records, layout per the Apache-2.0 TelloPy library: each record is
 * 0x55 | length LE16 | checksum | id LE16 | tick LE32 | payload (length-12 bytes, XOR with the first tick byte) | CRC16.
 * Decoded records:
 * <ul>
 * <li>MVO (id 29): velocity (int16/100, m/s) and position (float, m) from the drone's downward vision system,
 *     relative to where it started (x north / y east of the IMU frame). Byte 76 holds validity flags; both bits
 *     0x30 set = position valid (the same test the Tello FPV app applies before trusting a position).</li>
 * <li>IMU attitude (id 2048): quaternion q0..q3 at payload byte 48. Yaw in the same frame as the MVO position,
 *     clockwise positive.</li>
 * </ul>
 * Estimates by the drone itself, not GPS.
 */
public final class FpvLog {
    /** @param valid MVO validity flags set (true when the record is too short to carry them). */
    public record Mvo(double vx, double vy, double vz, double x, double y, double z, boolean valid) {
        public Mvo(double vx, double vy, double vz, double x, double y, double z) { this(vx, vy, vz, x, y, z, true); }
    }
    /** @param yawDeg heading, degrees, clockwise positive, -180..180. */
    public record Imu(double q0, double q1, double q2, double q3, double yawDeg) { }
    public record Records(Mvo mvo, Imu imu) { }
    private FpvLog() { }
    /** @param payload packet payload (bytes 9..length-2 of the packet). @return last MVO record found, or null. */
    public static Mvo parse(byte[] payload) { return parseAll(payload).mvo(); }
    /** Last MVO and last IMU record of one LOG_DATA payload (either may be null). */
    public static Records parseAll(byte[] payload) {
        if (payload == null || payload.length < 2) return new Records(null, null);
        Mvo mvo = null; Imu imu = null; int pos = 1; // payload[0] precedes the first record
        try {
            while (pos + 12 <= payload.length) {
                if ((payload[pos] & 0xff) != 0x55) break;
                int length = (payload[pos + 1] & 0xff) | (payload[pos + 2] & 0xff) << 8;
                if (length < 12 || pos + length > payload.length) break;
                int id = (payload[pos + 4] & 0xff) | (payload[pos + 5] & 0xff) << 8;
                int key = payload[pos + 6] & 0xff, size = length - 12;
                if ((id == 29 && size >= 20) || (id == 2048 && size >= 64)) {
                    byte[] data = new byte[size];
                    for (int i = 0; i < size; i++) data[i] = (byte) (payload[pos + 10 + i] ^ key);
                    ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
                    if (id == 29) {
                        double vx = b.getShort(2) / 100.0, vy = b.getShort(4) / 100.0, vz = b.getShort(6) / 100.0;
                        float x = b.getFloat(8), y = b.getFloat(12), z = b.getFloat(16);
                        boolean valid = size < 77 || (data[76] & 0x30) == 0x30;
                        if (finite(x, y, z)) mvo = new Mvo(vx, vy, vz, x, y, z, valid);
                    } else {
                        float q0 = b.getFloat(48), q1 = b.getFloat(52), q2 = b.getFloat(56), q3 = b.getFloat(60);
                        Imu value = imu(q0, q1, q2, q3); if (value != null) imu = value;
                    }
                }
                pos += length;
            }
        } catch (RuntimeException corrupt) { /* a damaged record never invents a position */ }
        return new Records(mvo, imu);
    }
    /** Yaw from the Tello attitude quaternion (q0 = scalar). Null for a non-finite or degenerate quaternion. */
    public static Imu imu(double q0, double q1, double q2, double q3) {
        double norm = q0 * q0 + q1 * q1 + q2 * q2 + q3 * q3;
        if (!Double.isFinite(norm) || norm < .5 || norm > 1.5) return null;
        double yaw = Math.toDegrees(Math.atan2(2 * (q0 * q3 - q1 * q2), 1 - 2 * (q1 * q1 + q3 * q3)));
        return new Imu(q0, q1, q2, q3, yaw);
    }
    private static boolean finite(float x, float y, float z) {
        return Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z) && Math.abs(x) < 1e4 && Math.abs(y) < 1e4 && Math.abs(z) < 1e4;
    }
}
