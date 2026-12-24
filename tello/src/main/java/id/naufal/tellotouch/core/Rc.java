package id.naufal.tellotouch.core;

/** SDK channel values, not a promise of centimetres/second. */
public record Rc(int roll, int pitch, int throttle, int yaw) {
    public static final Rc ZERO = new Rc(0, 0, 0, 0);
    public Rc { roll = clamp(roll); pitch = clamp(pitch); throttle = clamp(throttle); yaw = clamp(yaw); }
    private static int clamp(int n) { return Math.max(-100, Math.min(100, n)); }
    public String command() { return "rc " + roll + " " + pitch + " " + throttle + " " + yaw; }
    public boolean moving() { return !equals(ZERO); }
}
