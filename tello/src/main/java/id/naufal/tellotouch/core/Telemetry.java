package id.naufal.tellotouch.core;

import java.util.HashMap;
import java.util.Map;

/** @param yaw degrees, clockwise positive (Tello SDK "yaw"), or {@link #NO_YAW} when the source does not report it. */
public record Telemetry(int battery, int heightCm, int flightSeconds, int temperature, long atMs, int yaw) {
    public static final int NO_YAW = Integer.MIN_VALUE;
    public Telemetry(int battery, int heightCm, int flightSeconds, int temperature, long atMs) { this(battery, heightCm, flightSeconds, temperature, atMs, NO_YAW); }
    public boolean hasYaw() { return yaw != NO_YAW; }
    public static Telemetry parse(String packet, long now) {
        Map<String, Integer> fields = new HashMap<>();
        for (String item : packet.split(";")) {
            String[] pair = item.split(":", 2);
            if (pair.length == 2) try { fields.put(pair[0].trim(), Integer.parseInt(pair[1].trim())); } catch (NumberFormatException ignored) { }
        }
        // Missing fields are unknown. Never manufacture a 0% battery or grounded drone.
        if (!fields.containsKey("bat") || !fields.containsKey("h")) return null;
        int bat = fields.get("bat"), h = fields.get("h");
        // h is relative to the takeoff point and may be negative; dropping it would look like a lost link.
        if (bat < 0 || bat > 100 || h < -1000 || h > 10000) return null;
        Integer yaw = fields.get("yaw");
        return new Telemetry(bat, h, fields.getOrDefault("time", 0), fields.getOrDefault("temph", -1), now,
                yaw != null && yaw >= -360 && yaw <= 360 ? yaw : NO_YAW);
    }
    public boolean fresh(long now) { return now >= atMs && now - atMs <= 1500; }
}
