package id.naufal.tellotouch.mission;

import android.content.Context;
import android.graphics.Bitmap;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.zip.*;

/** App-private acquisition session. Planned XY are explicitly unmeasured.
 * Reconstruction uses image features, not these command coordinates as truth. */
public final class SessionStore {
    public final File directory;
    public final boolean simulation;
    public final Mission mission;
    public int photoCount;
    private long lastTelemetry;
    public SessionStore(Context context, Mission mission, boolean simulation) throws IOException {
        this.mission = mission; this.simulation = simulation;
        File parent = new File(context.getFilesDir(), "sessions");
        String id = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + "_" + UUID.randomUUID().toString().substring(0, 4);
        directory = new File(parent, id);
        if (!new File(directory, "images").mkdirs()) throw new IOException("Folder sesi tidak dapat dibuat");
        writeJson(new File(directory, "manifest.json"), manifest());
        writeJson(new File(directory, "mission.json"), planJson(mission,new SatelliteState(context)));
        event("SESSION", simulation ? "Simulasi; tidak ada foto/video Tello" : "Akuisisi Tello biasa");
    }
    private JSONObject manifest() {
        JSONObject json = new JSONObject();
        try {
            json.put("format", "skom-tello-dataset/v1").put("mode", simulation ? "SIMULATION" : "REAL")
                .put("created_at", directory.getName()).put("app_version", "SKOM DRONE 1.15.2").put("photos", photoCount)
                .put("camera", "Tello forward camera; JPEGs from decoded 960x720 video, not native 5MP stills")
                .put("coordinate_source", "planned command estimates only; not GPS, VIO or measured camera poses")
                .put("reconstruction_scale", "relative unless independently calibrated");
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        return json;
    }
    public static JSONObject planJson(Mission plan) {
        JSONObject value = new JSONObject(); JSONArray points = new JSONArray(), steps = new JSONArray();
        try {
            for (Mission.Point p : plan.points) points.put(new JSONArray().put(p.x).put(p.y));
            for (Mission.Step s : plan.steps) steps.put(new JSONObject().put("command", s.command).put("x_estimated", s.x).put("y_estimated", s.y).put("heading_estimated", s.heading).put("height_target_cm", s.height));
            value.put("format", "skom-tello-plan/v1").put("name", plan.name).put("frame", "local takeoff; X right, Y forward")
                .put("units", "meters for planned XY only").put("altitude_cm", plan.altitudeCm).put("speed_cm_s", plan.speed)
                .put("distance_m", plan.distanceMeters).put("estimated_duration_s", plan.durationSeconds).put("points", points).put("steps", steps);
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        return value;
    }
    public static JSONObject planJson(Mission plan,SatelliteState satellite){
        JSONObject value=planJson(plan);try{value.put("display_map_reference",satellite.hasHome?new JSONObject().put("latitude",satellite.homeLat).put("longitude",satellite.homeLon).put("forward_bearing_degrees",satellite.bearing).put("source","USER-DEFINED reference, NOT aircraft GPS/SLAM").put("use_as_camera_pose",false):JSONObject.NULL);}catch(JSONException impossible){throw new IllegalStateException(impossible);}return value;
    }
    private static void writeJson(File file, JSONObject json) throws IOException {
        try (Writer out = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) { out.write(json.toString()); }
    }
    public synchronized void event(String kind, String detail) {
        try {
            JSONObject row = new JSONObject().put("wall_time_ms", System.currentTimeMillis()).put("monotonic_ms", TelloClient.now()).put("kind", kind).put("detail", detail);
            append(new File(directory, "events.jsonl"), row.toString());
        } catch (IOException | JSONException ignored) { }
    }
    public synchronized void telemetry(Telemetry state) {
        if (simulation || state.receivedAt - lastTelemetry < 200) return;
        lastTelemetry = state.receivedAt;
        try {
            JSONObject row = new JSONObject().put("monotonic_ms", state.receivedAt).put("wall_time_ms", System.currentTimeMillis()).put("state", state.raw);
            append(new File(directory, "telemetry.jsonl"), row.toString());
        } catch (IOException | JSONException ignored) { }
    }
    private static void append(File file, String line) throws IOException {
        try (Writer out = new OutputStreamWriter(new FileOutputStream(file, true), StandardCharsets.UTF_8)) { out.write(line); out.write('\n'); }
    }
    public synchronized File savePhoto(Bitmap bitmap, double x, double y, double heading, Telemetry telemetry, long capturedAt) throws IOException {
        if (simulation) throw new IOException("Sesi simulasi tidak menyimpan foto Tello");
        if (photoCount >= 400 || directory.getUsableSpace() < 30 * 1024 * 1024L) throw new IOException("Batas400 foto atau ruang penyimpanan rendah");
        String name = String.format(Locale.US, "frame_%04d.jpg", photoCount + 1); File image = new File(new File(directory, "images"), name);
        try (FileOutputStream output = new FileOutputStream(image)) { if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 94, output)) throw new IOException("JPEG gagal dibuat"); }
        try {
            JSONObject row = new JSONObject().put("image", "images/" + name).put("capture_monotonic_ms", capturedAt)
                .put("wall_time_ms", System.currentTimeMillis()).put("x_command_estimate", Double.isFinite(x) ? x : JSONObject.NULL)
                .put("y_command_estimate", Double.isFinite(y) ? y : JSONObject.NULL).put("heading_command_estimate", Double.isFinite(heading) ? heading : JSONObject.NULL)
                .put("telemetry", telemetry == null ? JSONObject.NULL : telemetry.raw);
            append(new File(directory, "frames.jsonl"), row.toString());
            photoCount++; writeJson(new File(directory, "manifest.json"), manifest()); return image;
        } catch (JSONException invalid) { throw new IOException(invalid); }
    }
    public synchronized void export(OutputStream target) throws IOException {
        writeJson(new File(directory, "manifest.json"), manifest()); exportDirectory(directory, target);
    }
    public File nextVideo() { return new File(directory, "video_" + System.currentTimeMillis() + ".mp4"); }
    public static void exportDirectory(File directory, OutputStream target) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(target))) {
            File[] entries = directory.listFiles(); if (entries == null) throw new IOException("Sesi tidak ditemukan");
            for (File file : entries) {
                if (file.isFile() && !file.getName().endsWith(".part")) add(zip, file, file.getName());
                else if (file.isDirectory() && file.getName().equals("images")) {
                    File[] photos = file.listFiles(); if (photos != null) for (File photo : photos) if (photo.isFile() && photo.getName().endsWith(".jpg")) add(zip, photo, "images/" + photo.getName());
                }
            }
        }
    }
    private static void add(ZipOutputStream zip, File file, String name) throws IOException {
        zip.putNextEntry(new ZipEntry(name)); Files.copy(file.toPath(), zip); zip.closeEntry();
    }
    public static File latest(Context context) {
        File[] folders = new File(context.getFilesDir(), "sessions").listFiles(File::isDirectory);
        if (folders == null || folders.length == 0) return null;
        Arrays.sort(folders, Comparator.comparing(File::getName).reversed()); return folders[0];
    }
    public static int countPhotos(File directory) {
        File[] images = new File(directory, "images").listFiles(f -> f.isFile() && f.getName().endsWith(".jpg")); return images == null ? 0 : images.length;
    }
}
