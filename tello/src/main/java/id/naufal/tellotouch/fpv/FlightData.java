package id.naufal.tellotouch.fpv;

/**
 * FLIGHT_MSG (0x56) payload, ~10 Hz. Field layout from the public protocol description
 * (TelloPy / Gobot, both open source). Height is in decimetres; speeds in cm/s (per Gobot docs).
 */
public record FlightData(int heightDm, int northSpeed, int eastSpeed, int verticalSpeed, int flyTimeDs,
                         boolean imuWarning, boolean visionOk, boolean windWarning, int battery,
                         boolean flying, boolean onGround, boolean hovering, boolean batteryLow,
                         boolean temperatureHigh) {
    private static int s16(byte[] b, int i) { return (short) ((b[i] & 0xff) | (b[i + 1] & 0xff) << 8); }
    /** @return null when the payload is too short to be a flight message. */
    public static FlightData parse(byte[] p) {
        if (p == null || p.length < 24) return null;
        int flags = p[10] & 0xff, state = p[17] & 0xff;
        return new FlightData(s16(p, 0), s16(p, 2), s16(p, 4), s16(p, 6), s16(p, 8),
                (flags & 1) != 0, (flags & 4) != 0, (flags & 0x80) != 0, p[12] & 0xff,
                (state & 1) != 0, (state & 2) != 0, (state & 8) != 0, (state & 0x20) != 0,
                (p[23] & 1) != 0);
    }
    public int heightCm() { return heightDm * 10; }
    public int flightSeconds() { return Math.max(0, flyTimeDs / 10); }
}
