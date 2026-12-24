package id.naufal.tellotouch.mission;

import java.util.*;

/** Local takeoff frame: X right, Y forward, clockwise yaw from +Y.
 * Coordinates are planned/command estimates, never GPS or measured aircraft poses. */
public final class Mission {
    public static final class Point {
        public final double x, y;
        public Point(double x, double y) { this.x = x; this.y = y; }
        public double distance(Point other) { return Math.hypot(x - other.x, y - other.y); }
    }
    public static final class Step {
        public final String command, label;
        public final double x, y, heading;
        public final int height;
        public Step(String command, String label, double x, double y, double heading, int height) {
            this.command = command; this.label = label; this.x = x; this.y = y; this.heading = heading; this.height = height;
        }
        public boolean capture() { return command.equals("PHOTO"); }
    }
    public final String name;
    public final List<Point> points;
    public final List<Step> steps;
    public final int altitudeCm, speed;
    public final double distanceMeters;
    public final int durationSeconds, photos;
    /** Non-null for "Scan 3D" plans: the profile the laptop should use. */
    public ScanMode scanMode;
    private Mission(String name, List<Point> points, List<Step> steps, int altitude, int speed, double distance) {
        this.name = name; this.points = Collections.unmodifiableList(points); this.steps = Collections.unmodifiableList(steps);
        this.altitudeCm = altitude; this.speed = speed; this.distanceMeters = distance;
        photos = (int) steps.stream().filter(Step::capture).count();
        long turns = steps.stream().filter(s -> s.command.startsWith("cw ") || s.command.startsWith("ccw ")).count();
        durationSeconds = (int) Math.ceil(distance * 100 / speed + photos * 2.5 + turns * 2 + 25);
        if (distance > 90 || durationSeconds > 480) throw new IllegalArgumentException("Rute terlalu panjang. Perkecil area atau tambah jarak antar jalur.");
    }
    public static Mission grid(double width, double depth, double spacing, int altitude, int speed) {
        validate(width, 1, 8, "Lebar"); validate(depth, 1, 8, "Panjang"); validate(spacing, .5, 3, "Jarak jalur");
        int rows = (int) Math.ceil(depth / spacing);
        List<Point> p = new ArrayList<>(); p.add(new Point(0, 0));
        for (int row = 0; row <= rows; row++) {
            double y = depth * row / rows, end = row % 2 == 0 ? width : 0;
            Point last = p.get(p.size() - 1);
            if (Math.abs(last.y - y) >= .19) p.add(new Point(last.x, y));
            p.add(new Point(end, y));
        }
        p.add(new Point(0, 0));
        return build("Sisir area", p, altitude, speed, null);
    }
    public static Mission orbit(double radius, int altitude, int speed) {
        validate(radius, 1, 3, "Radius");
        List<Point> p = new ArrayList<>();
        for (int n = 0; n <= 20; n++) {
            double angle = 2 * Math.PI * n / 20;
            p.add(new Point(radius * Math.sin(angle), radius * (1 - Math.cos(angle))));
        }
        return build("Orbit objek", p, altitude, speed, new Point(0, radius));
    }
    public static Mission custom(List<Point> supplied, int altitude, int speed) {
        if (supplied == null || supplied.size() < 2 || supplied.size() > 30) throw new IllegalArgumentException("Buat 1–29 titik setelah titik awal.");
        List<Point> p = new ArrayList<>(supplied);
        if (p.get(0).distance(new Point(0, 0)) > .001) throw new IllegalArgumentException("Rute harus berawal dari titik 0,0.");
        for (Point point : p) { validate(point.x, -6, 6, "X"); validate(point.y, -2, 8, "Y"); }
        if (p.get(p.size() - 1).distance(new Point(0, 0)) >= .2) p.add(new Point(0, 0));
        return build("Titik manual", p, altitude, speed, null);
    }
    private static Mission build(String name, List<Point> p, int altitude, int speed, Point center) {
        if (altitude < 100 || altitude > 250 || speed < 10 || speed > 50) throw new IllegalArgumentException("Ketinggian 100–250 cm, kecepatan 10–50 cm/detik.");
        List<Step> steps = new ArrayList<>(); double x = 0, y = 0, heading = 0, distance = 0;
        steps.add(new Step("PHOTO", "Foto awal", x, y, heading, altitude));
        for (int n = 1; n < p.size(); n++) {
            Point target = p.get(n); double dx = target.x - x, dy = target.y - y;
            int cm = (int) Math.round(Math.hypot(dx, dy) * 100);
            if (cm < 20) { if (cm <= 2) continue; throw new IllegalArgumentException("Jarak titik minimal 20 cm. Geser titik yang terlalu dekat."); }
            double desired = normalize(Math.toDegrees(Math.atan2(dx, dy)));
            int turn = (int) Math.round(shortTurn(heading, desired));
            if (turn != 0) {
                heading = normalize(heading + turn);
                steps.add(new Step((turn > 0 ? "cw " : "ccw ") + Math.abs(turn), "Arah menuju titik " + n, x, y, heading, altitude));
            }
            int parts = (int) Math.ceil(cm / 100.0), base = cm / parts, remainder = cm % parts;
            for (int i = 0; i < parts; i++) {
                int length = base + (i < remainder ? 1 : 0);
                x += Math.sin(Math.toRadians(heading)) * length / 100;
                y += Math.cos(Math.toRadians(heading)) * length / 100;
                distance += length / 100.0;
                steps.add(new Step("forward " + length, "Menuju titik " + n + " · " + length + " cm", x, y, heading, altitude));
            }
            if (center != null) {
                int face = (int) Math.round(shortTurn(heading, Math.toDegrees(Math.atan2(center.x - x, center.y - y))));
                if (face != 0) {
                    heading = normalize(heading + face);
                    steps.add(new Step((face > 0 ? "cw " : "ccw ") + Math.abs(face), "Hadapkan kamera ke pusat", x, y, heading, altitude));
                }
            }
            steps.add(new Step("PHOTO", "Foto titik " + n, x, y, heading, altitude));
        }
        return new Mission(name, new ArrayList<>(p), steps, altitude, speed, distance);
    }
    // ------------------------------------------------------------ lurus & kembali
    public static final double STRAIGHT_MIN_M = 1, STRAIGHT_MAX_M = 30;
    public static final int STRAIGHT_MIN_CM = 100, STRAIGHT_MAX_CM = 500;
    /**
     * Fly straight ahead (+Y) for {@code distanceM}, take a photo at the far end, return to H and land.
     * @param faceHome false: return with "back" on the same heading (no yaw, most accurate);
     *                 true: turn 180 deg and fly forward so the camera faces the pilot, then turn back to +Y.
     */
    public static Mission straight(double distanceM, int altitudeCm, int speed, boolean faceHome) {
        validate(distanceM, STRAIGHT_MIN_M, STRAIGHT_MAX_M, "Jarak lurus");
        if (altitudeCm < STRAIGHT_MIN_CM || altitudeCm > STRAIGHT_MAX_CM) throw new IllegalArgumentException("Ketinggian lurus harus 1–5 meter.");
        if (speed < 10 || speed > 50) throw new IllegalArgumentException("Kecepatan 10–50 cm/detik.");
        int cm = (int) Math.round(distanceM * 100);
        double flightSeconds = 2.0 * cm / speed + 3 * 2.5 + (faceHome ? 4 : 0) + 25;
        if (flightSeconds > 480) throw new IllegalArgumentException(String.format(java.util.Locale.US,
                "Perjalanan %.0f m pada %d cm/detik terlalu lama (%.0f dtk). Naikkan kecepatan atau kurangi jarak.", 2 * distanceM, speed, flightSeconds));
        List<Step> steps = new ArrayList<>(); double[] pose = {0, 0, 0}; // x, y, heading
        steps.add(new Step("PHOTO", "Foto awal di H", 0, 0, 0, altitudeCm));
        move(steps, pose, "forward", cm, "Lurus menjauh", altitudeCm);
        steps.add(new Step("PHOTO", "Foto di ujung " + fmt(distanceM) + " m", pose[0], pose[1], pose[2], altitudeCm));
        if (faceHome) {
            turn(steps, pose, 180, "Putar balik menghadap H", altitudeCm);
            move(steps, pose, "forward", cm, "Kembali ke H", altitudeCm);
            steps.add(new Step("PHOTO", "Foto kembali di H", pose[0], pose[1], pose[2], altitudeCm));
            turn(steps, pose, 180, "Hadapkan lagi ke +Y", altitudeCm);
        } else {
            move(steps, pose, "back", cm, "Mundur kembali ke H", altitudeCm);
            steps.add(new Step("PHOTO", "Foto kembali di H", pose[0], pose[1], pose[2], altitudeCm));
        }
        List<Point> points = List.of(new Point(0, 0), new Point(0, distanceM), new Point(0, 0));
        return new Mission("Lurus & kembali", new ArrayList<>(points), steps, altitudeCm, speed, 2 * distanceM);
    }

    // ------------------------------------------------------------ persegi (pemetaan keliling)
    public static final double SQUARE_MIN_M = 1, SQUARE_MAX_M = 20, SQUARE_MAX_DIAGONAL_M = 30, SQUARE_PHOTO_MIN_M = .5, SQUARE_PHOTO_MAX_M = 5;
    /**
     * Rectangle with H at one corner: {@code lengthM} ahead (+Y), {@code widthM} to the right (or left), back to H.
     * Photos at H, every {@code photoEveryM} along each side and at every corner (overlap for mapping).
     * @param turnAtCorners false: the nose stays at +Y and the drone slides (forward/right/back/left), so no yaw
     *                      error builds up; true: forward along each side with a 90 deg turn at each corner, so the
     *                      camera looks along the route, then a final turn back to +Y.
     */
    public static Mission square(double lengthM, double widthM, int altitudeCm, int speed, boolean toRight, boolean turnAtCorners, double photoEveryM) {
        validate(lengthM, SQUARE_MIN_M, SQUARE_MAX_M, "Panjang sisi");
        validate(widthM, SQUARE_MIN_M, SQUARE_MAX_M, "Lebar sisi");
        validate(photoEveryM, SQUARE_PHOTO_MIN_M, SQUARE_PHOTO_MAX_M, "Jarak antar foto");
        if (altitudeCm < STRAIGHT_MIN_CM || altitudeCm > STRAIGHT_MAX_CM) throw new IllegalArgumentException("Ketinggian persegi harus 1–5 meter.");
        if (speed < 10 || speed > 50) throw new IllegalArgumentException("Kecepatan 10–50 cm/detik.");
        if (Math.hypot(lengthM, widthM) > SQUARE_MAX_DIAGONAL_M) throw new IllegalArgumentException(String.format(java.util.Locale.US,
                "Sudut terjauh %.0f m dari H. Batasnya 30 m agar Wi-Fi Tello tetap tersambung.", Math.hypot(lengthM, widthM)));
        List<Step> steps = new ArrayList<>(); double[] pose = {0, 0, 0}; double side = toRight ? 1 : -1;
        List<Point> points = new ArrayList<>(List.of(new Point(0, 0), new Point(0, lengthM), new Point(side * widthM, lengthM), new Point(side * widthM, 0), new Point(0, 0)));
        steps.add(new Step("PHOTO", "Foto awal di H (sudut 1)", 0, 0, 0, altitudeCm));
        double[] sides = {lengthM, widthM, lengthM, widthM};
        String[] slide = toRight ? new String[]{"forward", "right", "back", "left"} : new String[]{"forward", "left", "back", "right"};
        for (int s = 0; s < 4; s++) {
            if (turnAtCorners && s > 0) turn(steps, pose, toRight ? 90 : -90, "Belok di sudut " + (s + 1), altitudeCm);
            int cm = (int) Math.round(sides[s] * 100), segments = (int) Math.ceil(sides[s] / photoEveryM - 1e-9);
            int base = cm / segments, rest = cm % segments;
            if (base < 20) throw new IllegalArgumentException("Jarak antar foto terlalu kecil. Minimal 20 cm per langkah.");
            for (int k = 0; k < segments; k++) {
                int length = base + (k < rest ? 1 : 0);
                move(steps, pose, turnAtCorners ? "forward" : slide[s], length, "Sisi " + (s + 1) + "/4", altitudeCm);
                boolean corner = k == segments - 1;
                steps.add(new Step("PHOTO", corner ? (s == 3 ? "Foto kembali di H" : "Foto sudut " + (s + 2)) : "Foto sisi " + (s + 1) + " · " + (k + 1) + "/" + segments, pose[0], pose[1], pose[2], altitudeCm));
            }
        }
        if (turnAtCorners) turn(steps, pose, toRight ? 90 : -90, "Hadapkan lagi ke +Y", altitudeCm);
        return new Mission("Persegi pemetaan", points, steps, altitudeCm, speed, 2 * (lengthM + widthM));
    }

    // ------------------------------------------------------------ scan 3D
    /** Scan quality profiles. The same names are sent to the laptop (Photo3D live engine). */
    public enum ScanMode {
        CEPAT("cepat", "Cepat", 12, 1, 5, 640, 80),
        SEIMBANG("seimbang", "Seimbang", 18, 1, 8, 960, 88),
        ULTRA("ultra", "Ultra", 24, 2, 10, 960, 93);
        public final String id, label; public final int stops, rings, fps, longSide, jpegQuality;
        ScanMode(String id, String label, int stops, int rings, int fps, int longSide, int jpegQuality) {
            this.id = id; this.label = label; this.stops = stops; this.rings = rings; this.fps = fps; this.longSide = longSide; this.jpegQuality = jpegQuality;
        }
        public static ScanMode of(int index) { return values()[Math.max(0, Math.min(values().length - 1, index))]; }
    }
    public static final int SCAN_RING_STEP_CM = 50;
    /**
     * Orbit an object at {@code radiusM} while ALWAYS facing it: per stop "ccw d/2", "right chord", "ccw d/2", photo.
     * Sideways motion keeps the object in view (no 90 deg turns), which is what live tracking and SfM need.
     * Start: drone at H with its nose toward the object, which stands radiusM ahead (+Y). Ultra adds a second
     * ring 50 cm higher. The route ends back at H facing the object, then lands.
     */
    public static Mission scan(ScanMode mode, double radiusM, int altitudeCm, int speed) {
        validate(radiusM, 1, 3, "Jarak ke objek");
        if (altitudeCm < 100 || altitudeCm > 250) throw new IllegalArgumentException("Ketinggian scan 1–2,5 meter.");
        int velocity = Math.max(10, Math.min(30, speed)); // slower is sharper; above 30 cm/s blur hurts reconstruction
        double delta = 360.0 / mode.stops;
        int chord = (int) Math.round(2 * radiusM * 100 * Math.sin(Math.toRadians(delta / 2)));
        if (chord < 20) throw new IllegalArgumentException("Jarak ke objek terlalu dekat untuk mode " + mode.label + ". Perbesar jarak.");
        List<Step> steps = new ArrayList<>(); List<Point> points = new ArrayList<>(); points.add(new Point(0, 0));
        double[] pose = {0, 0, 0}; int height = altitudeCm, half = (int) Math.round(delta / 2), rest = (int) Math.round(delta) - half;
        double distance = 0;
        for (int ring = 0; ring < mode.rings; ring++) {
            if (ring > 0) { height += SCAN_RING_STEP_CM; steps.add(new Step("up " + SCAN_RING_STEP_CM, "Naik ke lingkar " + (ring + 1), pose[0], pose[1], pose[2], height)); }
            steps.add(new Step("PHOTO", "Foto awal lingkar " + (ring + 1), pose[0], pose[1], pose[2], height));
            for (int n = 1; n <= mode.stops; n++) {
                // Odd delta (e.g. 15 deg): alternate 8/7 and 7/8 so the half-degree rounding cancels out.
                int a = n % 2 == 1 ? half : rest, b = n % 2 == 1 ? rest : half;
                turn(steps, pose, -a, "Hadap tangen " + n + "/" + mode.stops, height);
                move(steps, pose, "right", chord, "Geser keliling " + n + "/" + mode.stops, height);
                turn(steps, pose, -b, "Hadapkan kamera ke objek", height);
                distance += chord / 100.0;
                if (ring == 0) points.add(new Point(pose[0], pose[1]));
                steps.add(new Step("PHOTO", "Foto scan " + n + "/" + mode.stops + (mode.rings > 1 ? " · lingkar " + (ring + 1) : ""), pose[0], pose[1], pose[2], height));
            }
        }
        Mission plan = new Mission("Scan 3D " + mode.label, points, steps, altitudeCm, velocity, distance);
        plan.scanMode = mode; return plan;
    }

    /** Append a motion of {@code cm}, split into 20-100 cm SDK commands, updating pose (x right, y forward, heading cw from +Y). */
    private static void move(List<Step> steps, double[] pose, String direction, int cm, String label, int height) {
        int parts = (int) Math.ceil(cm / 100.0), base = cm / parts, remainder = cm % parts;
        double h = Math.toRadians(pose[2]), fx = Math.sin(h), fy = Math.cos(h);
        double dx = switch (direction) { case "forward" -> fx; case "back" -> -fx; case "right" -> fy; case "left" -> -fy; default -> throw new IllegalArgumentException(direction); };
        double dy = switch (direction) { case "forward" -> fy; case "back" -> -fy; case "right" -> -fx; case "left" -> fx; default -> 0; };
        for (int i = 0; i < parts; i++) {
            int length = base + (i < remainder ? 1 : 0);
            pose[0] += dx * length / 100; pose[1] += dy * length / 100;
            steps.add(new Step(direction + " " + length, label + " · " + length + " cm", pose[0], pose[1], pose[2], height));
        }
    }
    /** Positive degrees = clockwise. */
    private static void turn(List<Step> steps, double[] pose, int degrees, String label, int height) {
        if (degrees == 0) return;
        pose[2] = normalize(pose[2] + degrees);
        steps.add(new Step((degrees > 0 ? "cw " : "ccw ") + Math.abs(degrees), label, pose[0], pose[1], pose[2], height));
    }
    private static String fmt(double meters) { return meters == Math.rint(meters) ? String.valueOf((long) meters) : String.format(java.util.Locale.US, "%.1f", meters); }
    public static double normalize(double degrees) { return (degrees % 360 + 360) % 360; }
    public static double shortTurn(double from, double to) { double d = normalize(to - from); return d > 180 ? d - 360 : d; }
    private static void validate(double value, double min, double max, String label) {
        if (!Double.isFinite(value) || value < min || value > max) throw new IllegalArgumentException(label + " harus " + min + "–" + max + " meter.");
    }
}
