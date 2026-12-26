package id.skom.drone.share;

import static org.junit.Assert.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.*;
import okio.ByteString;
import org.json.JSONObject;
import org.junit.*;

/** CameraShare against a real WebSocket server on localhost and a pretend camera. */
public class CameraShareTest {
    private final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor();
    private final OkHttpClient http = new OkHttpClient();
    private final MockWebServer server = new MockWebServer();
    private final List<JSONObject> heard = new CopyOnWriteArrayList<>();
    private final List<ByteString> pictures = new CopyOnWriteArrayList<>();
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private volatile WebSocket out;
    private volatile boolean confirm = true, beating = true;
    private volatile long skip; // moves the clock forward
    private final Eye eye = new Eye();
    private CameraShare share;

    private final class Eye implements CameraShare.Camera {
        volatile long frame = 1, age = 50;
        volatile boolean stuck, running = true;
        final List<Integer> qualities = new CopyOnWriteArrayList<>();
        @Override public long frame() { return running ? frame++ : frame; }
        @Override public long age() { return age; }
        @Override public void picture(int quality, CameraShare.Picture r) { qualities.add(quality); if (!stuck) r.done(new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff}); }
        @Override public JSONObject state() { try { return new JSONObject().put("battery", 70); } catch (Exception e) { throw new AssertionError(e); } }
    }

    @Before public void open() throws Exception {
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest r) {
                if (!"Bearer secret".equals(r.getHeader("Authorization"))) return new MockResponse().setResponseCode(403);
                return new MockResponse().withWebSocketUpgrade(new WebSocketListener() {
                    @Override public void onOpen(WebSocket w, Response response) { out = w; }
                    @Override public void onClosing(WebSocket w, int why, String reason) { w.close(1000, null); }
                    @Override public void onMessage(WebSocket w, String text) {
                        try { heard.add(new JSONObject(text)); } catch (Exception e) { throw new AssertionError(e); }
                        if (text.contains("hello")) w.send("{\"type\":\"room\",\"code\":\"123456\",\"secret\":\"mine\"}");
                    }
                    @Override public void onMessage(WebSocket w, ByteString bytes) { pictures.add(bytes); if (confirm) w.send("{\"type\":\"got\"}"); }
                });
            }
        });
        server.start();
        share = new CameraShare(new CameraShare.Screen() {
            @Override public void asked(String text, float x, float y) { asked.add(text + "|" + x + "|" + y); }
            @Override public void changed() { }
        }, thread, () -> System.nanoTime() / 1_000_000 + skip);
        thread.submit(() -> { share.camera(eye); share.start(http, server.url("/share").toString(), "secret", "tello"); }).get();
        thread.scheduleAtFixedRate(() -> share.tick(), 10, 10, TimeUnit.MILLISECONDS);
        thread.scheduleAtFixedRate(() -> { if (beating && out != null) out.send("{\"type\":\"beat\"}"); }, 100, 100, TimeUnit.MILLISECONDS);
        await(() -> share.live());
    }
    @After public void close() throws Exception { thread.shutdownNow(); http.dispatcher().executorService().shutdownNow(); http.connectionPool().evictAll(); server.shutdown(); }

    private static void await(BooleanSupplier ok) throws Exception {
        long end = System.nanoTime() + 7_000_000_000L;
        while (!ok.getAsBoolean()) { if (System.nanoTime() > end) throw new AssertionError("timed out"); Thread.sleep(5); }
    }
    private void viewers(int n) { out.send("{\"type\":\"viewers\",\"n\":" + n + "}"); }

    @Test public void picturesAreOnlySentWhileSomebodyWatches() throws Exception {
        Thread.sleep(400);
        assertTrue(pictures.isEmpty());
        await(() -> heard.stream().anyMatch(m -> m.optString("type").equals("state") && m.optInt("battery") == 70));
        viewers(1);
        await(() -> pictures.size() >= 3);
        viewers(0);
        await(() -> share.viewers == 0);
        int sent = pictures.size(); Thread.sleep(400);
        assertTrue(pictures.size() <= sent + 1);
    }

    @Test public void aWeakNetworkSkipsPicturesInsteadOfQueueingThem() throws Exception {
        confirm = false; viewers(1);
        await(() -> pictures.size() == 2);
        Thread.sleep(600);
        assertEquals(2, pictures.size());
        skip = 900; out.send("{\"type\":\"got\"}"); // it took almost a second
        await(() -> pictures.size() == 3);
        int before = eye.qualities.get(0), after = eye.qualities.get(eye.qualities.size() - 1);
        assertTrue(before + " then " + after, after < before);
    }

    @Test public void aFrozenOrOldPictureIsNotSentAgain() throws Exception {
        viewers(1);
        await(() -> pictures.size() >= 2);
        eye.running = false; Thread.sleep(250);
        int sent = pictures.size(); Thread.sleep(400);
        assertEquals(sent, pictures.size());
        eye.running = true; eye.age = 3000; Thread.sleep(400);
        assertTrue(pictures.size() <= sent + 1);
        eye.age = 20;
        await(() -> pictures.size() > sent + 1);
    }

    @Test public void aCopyThatNeverAnswersDoesNotStopTheCamera() throws Exception {
        eye.stuck = true; viewers(1);
        await(() -> !eye.qualities.isEmpty());
        eye.stuck = false; skip = 2000;
        await(() -> !pictures.isEmpty());
    }

    @Test public void wishesOfViewersAreShownAndNothingElse() throws Exception {
        out.send("{\"type\":\"ask\",\"what\":\"left\"}");
        out.send("{\"type\":\"ask\",\"what\":\"point\",\"x\":0.25,\"y\":0.5}");
        for (String bad : List.of("{\"type\":\"ask\",\"what\":\"takeoff\"}", "{\"type\":\"ask\",\"what\":\"emergency\"}", "{\"type\":\"do\",\"id\":1,\"cmd\":\"takeoff\"}", "broken", "{}")) out.send(bad);
        out.send("{\"type\":\"ask\",\"what\":\"land\"}");
        await(() -> asked.size() >= 3); Thread.sleep(100);
        assertEquals(List.of("Penonton minta: geser kiri|-1.0|-1.0", "Penonton minta: lihat titik ini|0.25|0.5", "Penonton minta: mendarat|-1.0|-1.0"), asked);
    }

    @Test public void afterANetworkChangeItAsksForTheSameRoom() throws Exception {
        WebSocket first = out;
        thread.submit(() -> share.network(http)).get();
        await(() -> out != first && share.live() && heard.stream().filter(m -> m.optString("type").equals("hello")).count() == 2);
        JSONObject again = heard.stream().filter(m -> m.optString("type").equals("hello")).reduce((a, b) -> b).get();
        assertEquals("123456", again.optString("code")); assertEquals("mine", again.optString("secret"));
    }

    @Test public void aSilentServerIsDialledAgain() throws Exception {
        WebSocket first = out; beating = false; skip = 7000;
        await(() -> !share.live());
        beating = true; skip = 10_000;
        await(() -> out != first && share.live());
    }

    @Test public void sharingEndsWhenTheCameraIsOffForTwoMinutes() throws Exception {
        eye.age = 60_000; Thread.sleep(60); beating = false;
        skip = CameraShare.NO_CAMERA_MS + 5000;
        await(() -> !share.wanted());
        assertTrue(share.status, share.status.contains("2 menit"));
        await(() -> heard.stream().anyMatch(m -> m.optString("type").equals("stop")));
    }

    @Test public void aWrongTokenIsNotTriedForever() throws Exception {
        thread.submit(() -> share.start(http, server.url("/share").toString(), "wrong", "tello")).get();
        await(() -> !share.wanted());
        assertEquals("Server menolak token", share.status);
    }

    @Test public void onlyEncryptedAddressesAreUsed() {
        assertEquals("https://halo.example.com/share", CameraShare.address(" https://halo.example.com/control "));
        for (String bad : new String[]{null, "", "http://halo.example.com", "localhost", "halo", "a b.com", "ws://x.com"}) assertNull(bad, CameraShare.address(bad));
    }
}
