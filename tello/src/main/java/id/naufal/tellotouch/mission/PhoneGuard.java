package id.naufal.tellotouch.mission;

import java.util.Locale;

/**
 * Safety limits for commands that arrive by phone call. This class decides last for the real drone: whatever the
 * server or a language model asks for, only what passes here is sent to the Tello.
 * Same rules as bridge/guard.py. Both are tested with src/test/resources/phone_guard_cases.txt.
 */
public final class PhoneGuard {
    public static final int MIN_HEIGHT = 30, MAX_HEIGHT = 150, MAX_RADIUS = 500, MIN_STEP = 20, MAX_STEP = 100,
            MAX_TURN = 180, MAX_SENTENCE = 300, MIN_TAKEOFF_BATTERY = 30, LAND_BATTERY = 20;
    public static final String OK = "ok";
    private PhoneGuard() { }

    /** Dead reckoning from the takeoff point: x to the right, y ahead (cm), heading clockwise in degrees. */
    public static final class Pose {
        public final boolean airborne;
        public final int battery, height, heading;
        public final double x, y;
        public Pose(boolean airborne, int battery, int height, double x, double y, int heading) {
            this.airborne = airborne; this.battery = battery; this.height = height; this.x = x; this.y = y; this.heading = heading;
        }
        public double distance() { return Math.hypot(x, y); }
    }

    public static boolean isMove(String name) {
        switch (name) {
            case "forward": case "back": case "left": case "right": case "up": case "down": return true;
            default: return false;
        }
    }
    public static boolean isTurn(String name) { return name.equals("cw") || name.equals("ccw"); }
    public static String name(String command) { return command.split(" ", 2)[0]; }

    /** The number of a "forward 100" style command, or -1 when it is not written exactly like that. */
    public static int amount(String command) {
        int space = command.indexOf(' ');
        if (space < 0) return -1;
        String number = command.substring(space + 1);
        if (number.isEmpty() || number.length() > 4) return -1;
        for (int i = 0; i < number.length(); i++) if (number.charAt(i) < '0' || number.charAt(i) > '9') return -1;
        return Integer.parseInt(number);
    }

    /** @param used centimeters this sentence has already flown. @return {@link #OK} or the reason for refusing. */
    public static String check(String command, Pose pose, int used) {
        if (command == null) return "unknown";
        if (command.equals("land") || command.equals("look")) return OK;
        if (command.equals("takeoff")) return pose.airborne ? "already_flying" : pose.battery >= MIN_TAKEOFF_BATTERY ? OK : "battery_low";
        String name = name(command); int n = amount(command);
        if (!isMove(name) && !isTurn(name) || n < 0) return "unknown";
        if (!pose.airborne) return "not_flying";
        if (pose.battery <= LAND_BATTERY) return "battery_low";
        if (isTurn(name)) return n >= 1 && n <= MAX_TURN ? OK : "step_size";
        if (n < MIN_STEP || n > MAX_STEP) return "step_size";
        if (used + n > MAX_SENTENCE) return "too_long";
        Pose after = move(command, pose);
        if (name.equals("up") && after.height > MAX_HEIGHT) return "too_high";
        if (name.equals("down") && after.height < MIN_HEIGHT) return "too_low";
        if (after.distance() > MAX_RADIUS + .5 && after.distance() > pose.distance()) return "too_far";
        return OK;
    }

    /** Where the drone is after an accepted move or turn. */
    public static Pose move(String command, Pose p) {
        String name = name(command); int n = Math.max(0, amount(command));
        double a = Math.toRadians(p.heading), ahead = 0, side = 0; int height = p.height, heading = p.heading;
        switch (name.toLowerCase(Locale.ROOT)) {
            case "forward": ahead = n; break;
            case "back": ahead = -n; break;
            case "right": side = n; break;
            case "left": side = -n; break;
            case "up": height += n; break;
            case "down": height -= n; break;
            case "cw": heading = Math.floorMod(heading + n, 360); break;
            case "ccw": heading = Math.floorMod(heading - n, 360); break;
            default: break;
        }
        return new Pose(p.airborne, p.battery, height, p.x + ahead * Math.sin(a) + side * Math.cos(a), p.y + ahead * Math.cos(a) - side * Math.sin(a), heading);
    }
}
