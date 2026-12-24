package id.naufal.tellotouch.core;

/** Deterministic simulation. Its room boundary is NOT Tello obstacle avoidance. */
public final class SimTransport implements Transport, Vps.Source {
    private Listener listener;
    private Rc rc = Rc.ZERO;
    private boolean motors, ascending, descending, connected;
    private double x, z, height, heading, battery = 100, flightTime, bounds = 2.2;
    public synchronized double x() { return x; }
    public synchronized double z() { return z; }
    public synchronized double heading() { return heading; }
    public synchronized double height() { return height; }
    private double vn, ve; private long stepAt;
    /** Simulator VPS: north = z, east = x, yaw = heading (same frame as a real Tello MVO + IMU). */
    @Override public synchronized Vps vps() { return connected && motors ? new Vps(z, x, vn, ve, Vps.wrap(heading), (int) Math.round(height * 100), true, stepAt) : null; }
    /** Half size of the flight area in metres; 2.2 = training room. The follow-me practice uses a larger field. */
    public synchronized void bounds(double meters) { bounds = Math.max(1, meters); }
    public synchronized double bounds() { return bounds; }
    public synchronized void connect(Listener value) { listener = value; connected = true; }
    public synchronized void send(String command) {
        if (!connected) return;
        if (command.equals("takeoff")) { motors = true; ascending = true; descending = false; }
        else if (command.equals("land")) { descending = true; rc = Rc.ZERO; }
        else if (command.equals("emergency")) { motors = false; height = 0; rc = Rc.ZERO; }
        else if (command.startsWith("rc ")) {
            String[] v = command.split(" "); rc = new Rc(Integer.parseInt(v[1]), Integer.parseInt(v[2]), Integer.parseInt(v[3]), Integer.parseInt(v[4]));
        }
    }
    public synchronized void step(long now, double dt) {
        if (!connected) return;
        double px = x, pz = z;
        if (motors) {
            flightTime += dt; battery = Math.max(0, battery - dt * .09);
            if (descending) { height = Math.max(0, height - dt * .65); if (height == 0) { motors = false; descending = false; } }
            else {
                if (ascending) { height = Math.min(.75, height + dt * .65); if (height >= .75) ascending = false; }
                else height = Math.max(.2, Math.min(2.2, height + rc.throttle() / 100.0 * dt));
                heading += rc.yaw() / 100.0 * dt * 90;
                double a = Math.toRadians(heading);
                x = Math.max(-bounds, Math.min(bounds, x + (rc.roll() * Math.cos(a) + rc.pitch() * Math.sin(a)) / 100.0 * dt * 1.5));
                z = Math.max(-bounds, Math.min(bounds, z + (rc.pitch() * Math.cos(a) - rc.roll() * Math.sin(a)) / 100.0 * dt * 1.5));
            }
        }
        if (dt > 0) { ve = (x - px) / dt; vn = (z - pz) / dt; } stepAt = now;
        int yaw = (int) Math.round(((heading % 360) + 540) % 360 - 180);
        listener.telemetry(new Telemetry((int) battery, (int) Math.round(height * 100), (int) flightTime, 32, now, yaw));
    }
    public boolean simulator() { return true; }
    public synchronized void close() { connected = false; rc = Rc.ZERO; }
}
