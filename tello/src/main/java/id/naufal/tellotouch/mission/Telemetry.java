package id.naufal.tellotouch.mission;

import java.util.*;

/** Only fields actually reported by Tello. No GPS or invented horizontal position. */
public final class Telemetry {
    public final int battery, heightCm, yaw, tofCm, flightSeconds;
    /** Highest board temperature (°C), or -1 if not reported. Tello limits/refuses flight when hot. */
    public final int tempHigh;
    public final double pitch, roll, vx, vy, vz;
    public final long receivedAt;
    public final String raw;
    private Telemetry(Map<String, Double> m, String raw, long now) {
        battery = m.get("bat").intValue(); heightCm = m.get("h").intValue();
        yaw = m.getOrDefault("yaw", 0d).intValue(); tofCm = m.getOrDefault("tof", 0d).intValue();
        flightSeconds = m.getOrDefault("time", 0d).intValue(); tempHigh = m.getOrDefault("temph", -1d).intValue();
        pitch = m.getOrDefault("pitch", 0d); roll = m.getOrDefault("roll", 0d);
        vx = m.getOrDefault("vgx", 0d); vy = m.getOrDefault("vgy", 0d); vz = m.getOrDefault("vgz", 0d);
        receivedAt = now; this.raw = raw;
    }
    public static Telemetry parse(String text, long now) {
        if (text == null || text.length() > 2048) return null;
        Map<String, Double> values = new HashMap<>();
        for (String field : text.trim().split(";")) {
            String[] p = field.split(":", 2);
            if (p.length != 2) continue;
            // Non-numeric fields (e.g. Tello EDU "mpry:0,0,0") are ignored, not a reason to drop the packet.
            try { double value = Double.parseDouble(p[1].trim()); if (Double.isFinite(value)) values.put(p[0].trim(), value); }
            catch (NumberFormatException ignored) { }
        }
        // h is relative to the takeoff point and may be negative (lower ground, barometer drift).
        if (!values.containsKey("bat") || !values.containsKey("h") || values.get("bat") < 0 || values.get("bat") > 100
            || values.get("h") < -1000 || values.get("h") > 10000) return null;
        return new Telemetry(values, text, now);
    }
    public boolean fresh(long now) { return now >= receivedAt && now - receivedAt <= 3000; }
}
