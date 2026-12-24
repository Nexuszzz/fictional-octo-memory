package id.zekken.moontopia.core;

import java.util.Locale;

/**
 * Parses DJI RC-N3 / RC-N2 live physical stick telemetry from DUML 06/05 (DataRcGetPushParams)
 * carried over USB-C Android Open Accessory LogicLink channel 0x5749.
 *
 * Verified against both dji-sdk-provided-4.18.jar (DataRcGetPushParams: getAileron@0, getElevator@2,
 * getThrottle@4, getRudder@6, getGyroValue@8, buttons@12) and live RC-N3 USB-C AOA capture (06/05 06->02):
 *   payload[0..1] u16 LE = Aileron  (Roll,     364..1024..1684, +1 = right)
 *   payload[2..3] u16 LE = Elevator (Pitch,    364..1024..1684, +1 = forward)
 *   payload[4..5] u16 LE = Throttle (Altitude, 364..1024..1684, +1 = up)
 *   payload[6..7] u16 LE = Rudder   (Yaw,      364..1024..1684, +1 = CW/right)
 *   payload[8..9] u16 LE = Gimbal wheel       (364..1024..1684)
 *   payload[12]   u8     = Hardware button flags
 */
public final class RcN3Sticks {
    public static final int CENTER = 1024;
    public static final double SPAN = 660.0;
    public static final int RAW_DEADZONE = 20;
    public static final int RAW_MIN_VALID = 200;
    public static final int RAW_MAX_VALID = 1850;

    public static final class Sample {
        public final int rawAileron, rawElevator, rawThrottle, rawRudder, rawWheel, buttons, payloadLen;
        public final double roll, pitch, throttle, yaw;
        public final long at;

        public Sample(int rawAileron, int rawElevator, int rawThrottle, int rawRudder,
                      int rawWheel, int buttons, int payloadLen, long at) {
            this.rawAileron = rawAileron;
            this.rawElevator = rawElevator;
            this.rawThrottle = rawThrottle;
            this.rawRudder = rawRudder;
            this.rawWheel = rawWheel;
            this.buttons = buttons;
            this.payloadLen = payloadLen;
            this.at = at;
            this.roll = normalize(rawAileron);
            this.pitch = normalize(rawElevator);
            this.throttle = normalize(rawThrottle);
            this.yaw = normalize(rawRudder);
        }

        public boolean active() {
            return Math.abs(roll) > 0 || Math.abs(pitch) > 0 || Math.abs(throttle) > 0 || Math.abs(yaw) > 0;
        }

        public String compactLabel() {
            return String.format(Locale.ROOT,
                    "R %+d%% · P %+d%% · T %+d%% · Y %+d%% (raw %d/%d/%d/%d)",
                    Math.round(roll * 100), Math.round(pitch * 100),
                    Math.round(throttle * 100), Math.round(yaw * 100),
                    rawAileron, rawElevator, rawThrottle, rawRudder);
        }
    }

    private RcN3Sticks() {}

    public static boolean isStickPacket(Duml.Packet p) {
        return p != null && p.set == 0x06 && p.id == 0x05 && p.sender == 0x06 && p.payload.length >= 8;
    }

    /** Parses a validated DUML 06/05 RC push packet; returns null if out of plausible physical stick bounds. */
    public static Sample parse(Duml.Packet p, long nowMs) {
        if (!isStickPacket(p)) return null;
        int ail = Duml.le16(p.payload, 0);
        int ele = Duml.le16(p.payload, 2);
        int thr = Duml.le16(p.payload, 4);
        int rud = Duml.le16(p.payload, 6);
        if (!inRange(ail) || !inRange(ele) || !inRange(thr) || !inRange(rud)) return null;
        int wheel = p.payload.length >= 10 ? Duml.le16(p.payload, 8) : CENTER;
        int buttons = p.payload.length >= 13 ? Duml.u(p.payload[12]) : 0;
        return new Sample(ail, ele, thr, rud, wheel, buttons, p.payload.length, nowMs);
    }

    private static boolean inRange(int raw) {
        return raw >= RAW_MIN_VALID && raw <= RAW_MAX_VALID;
    }

    public static double normalize(int raw) {
        int delta = raw - CENTER;
        if (Math.abs(delta) <= RAW_DEADZONE) return 0.0;
        double effective = Math.abs(delta) - RAW_DEADZONE;
        double maxEffective = SPAN - RAW_DEADZONE;
        double scaled = Math.min(1.0, effective / maxEffective);
        return delta > 0 ? scaled : -scaled;
    }
}
