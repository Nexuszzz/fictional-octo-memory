package id.naufal.tellotouch.mission;

import id.naufal.tellotouch.core.Vgps;
import id.naufal.tellotouch.core.VgpsPilot;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns a planner route (Rencana: Lurus, Persegi, Sisir, Orbit, Titik manual, Scan) into VGPS autopilot targets.
 * Every pose of the plan becomes a target with its planned heading and height; photo steps mark photo stops.
 * Split moves (100 cm pieces of one straight leg) become pass-through points, corners and photos are stops.
 */
public final class VgpsRoute {
    /** Shared with the control screen: the last plan applied in Rencana (same process). */
    public static volatile Mission latest;
    private VgpsRoute() { }
    private record Pose(double x, double y, double heading, int height, boolean photo, String label) { }
    private static List<Pose> poses(Mission plan) {
        List<Pose> out = new ArrayList<>(); double x = 0, y = 0, heading = 0; int height = plan.altitudeCm; int n = 0;
        out.add(new Pose(0, 0, 0, height, false, "H"));
        for (Mission.Step s : plan.steps) {
            if (s.capture()) { Pose last = out.remove(out.size() - 1); out.add(new Pose(last.x, last.y, last.heading, last.height, true, s.label)); continue; }
            x = s.x; y = s.y; heading = s.heading; height = s.height;
            Pose last = out.get(out.size() - 1);
            boolean moved = Math.hypot(x - last.x, y - last.y) >= .05, turned = Math.abs(Mission.shortTurn(last.heading, heading)) >= 2;
            if (moved || turned || Math.abs(height - last.height) >= 10) out.add(new Pose(x, y, heading, height, false, "titik " + (++n)));
        }
        return out;
    }
    private static List<VgpsPilot.Target> targets(List<Pose> poses, java.util.function.Function<Pose, double[]> place) {
        List<VgpsPilot.Target> out = new ArrayList<>();
        for (int i = 0; i < poses.size(); i++) {
            Pose p = poses.get(i); double[] t = place.apply(p);
            boolean last = i == poses.size() - 1, turnNext = !last && Math.abs(Mission.shortTurn(p.heading, poses.get(i + 1).heading)) >= 2;
            boolean corner = false;
            if (i > 0 && !last) {
                Pose a = poses.get(i - 1), b = poses.get(i + 1);
                double h1 = Math.atan2(p.x - a.x, p.y - a.y), h2 = Math.atan2(b.x - p.x, b.y - p.y);
                corner = Math.hypot(p.x - a.x, p.y - a.y) > .05 && Math.hypot(b.x - p.x, b.y - p.y) > .05 && Math.abs(Mission.shortTurn(Math.toDegrees(h1), Math.toDegrees(h2))) > 20;
            }
            out.add(new VgpsPilot.Target(t[0], t[1], t[2], p.height, p.photo || last || turnNext || corner, p.photo, p.label));
        }
        return out;
    }
    /** Plan H = the drone's current position, plan +Y = its current heading (like the SDK missions). */
    public static List<VgpsPilot.Target> relative(Mission plan, double north0, double east0, double yaw0) {
        double a = Math.toRadians(yaw0), c = Math.cos(a), s = Math.sin(a);
        return targets(poses(plan), p -> new double[]{north0 + p.y * c - p.x * s, east0 + p.y * s + p.x * c, id.naufal.tellotouch.core.Vps.wrap(yaw0 + p.heading)});
    }
    /** Plan anchored on the satellite map (H + forward bearing) and placed through a VGPS sync. */
    public static List<VgpsPilot.Target> geo(Mission plan, GeoReference ref, Vgps vgps) {
        return targets(poses(plan), p -> {
            GeoReference.Coordinate g = ref.geographic(p.x, p.y); double[] v = vgps.toVps(g.latitude, g.longitude);
            return new double[]{v[0], v[1], vgps.vpsYaw(ref.bearing + p.heading)};
        });
    }
}
