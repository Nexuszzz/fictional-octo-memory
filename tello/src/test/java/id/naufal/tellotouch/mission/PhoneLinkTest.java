package id.naufal.tellotouch.mission;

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

/** PhoneLink against a real WebSocket server on localhost and a pretend drone. */
public class PhoneLinkTest {
    private final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor();
    private final OkHttpClient http = new OkHttpClient();
    private final MockWebServer server = new MockWebServer();
    private final Drone drone = new Drone();
    private final List<JSONObject> heard = new CopyOnWriteArrayList<>();
    private final List<ByteString> frames = new CopyOnWriteArrayList<>();
    private volatile WebSocket out;
    private volatile boolean beating = true;
    private PhoneLink link;
    private int id;

    /** Does what it is told after 30 ms. Everything runs on the link's thread. */
    private final class Drone implements PhoneLink.Flight {
        final List<String> flown = new CopyOnWriteArrayList<>();
        volatile boolean airborne, connected = true, stuck;
        volatile int height, battery = 80;
        volatile byte[] jpeg = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 1};
        volatile long age = 100;
        @Override public PhoneLink.State state() {
            PhoneLink.State s = new PhoneLink.State(); s.connected = connected; s.airborne = airborne; s.height = height; s.battery = battery; return s;
        }
        @Override public void run(String command, PhoneLink.Result r) {
            flown.add(command);
            if (stuck) return;
            thread.schedule(() -> { if (command.equals("takeoff")) { airborne = true; height = 80; } r.done(true, ""); }, 30, TimeUnit.MILLISECONDS);
        }
        @Override public void land(String why) { flown.add("land"); thread.schedule(() -> { airborne = false; height = 0; }, 30, TimeUnit.MILLISECONDS); }
        @Override public void picture(PhoneLink.Picture r) { r.done(jpeg, age, "no_picture"); }
        @Override public void changed() { }
    }

    @Before public void open() throws Exception {
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest r) {
                if (!"Bearer secret".equals(r.getHeader("Authorization"))) return new MockResponse().setResponseCode(403);
                return new MockResponse().withWebSocketUpgrade(new WebSocketListener() {
                    @Override public void onOpen(WebSocket w, Response response) { out = w; }
                    @Override public void onMessage(WebSocket w, String text) { try { heard.add(new JSONObject(text)); } catch (Exception e) { throw new AssertionError(e); } }
                    @Override public void onMessage(WebSocket w, ByteString bytes) { frames.add(bytes); }
                });
            }
        });
        server.start();
        link = new PhoneLink(drone, thread, () -> System.nanoTime() / 1_000_000);
        thread.submit(() -> link.connect(http, server.url("/drone").toString(), "secret")).get();
        thread.scheduleAtFixedRate(() -> link.tick(), 50, 50, TimeUnit.MILLISECONDS);
        thread.scheduleAtFixedRate(() -> { if (beating && out != null) out.send("{\"type\":\"beat\"}"); }, 100, 100, TimeUnit.MILLISECONDS);
        await(() -> link.online());
    }
    @After public void close() throws Exception { thread.shutdownNow(); http.dispatcher().executorService().shutdownNow(); http.connectionPool().evictAll(); server.shutdown(); }

    private static void await(BooleanSupplier ok) throws Exception {
        long end = System.nanoTime() + 7_000_000_000L;
        while (!ok.getAsBoolean()) { if (System.nanoTime() > end) throw new AssertionError("timed out"); Thread.sleep(5); }
    }
    private void allow() throws Exception { assertNull(thread.submit(() -> link.allow()).get()); }
    /** Sends one command and returns "ok" or the reason. */
    private String order(String command, int sentence) throws Exception {
        int mine = ++id; out.send("{\"type\":\"do\",\"id\":" + mine + ",\"cmd\":\"" + command + "\",\"say\":" + sentence + "}");
        return answer(mine);
    }
    private String answer(int wanted) throws Exception {
        JSONObject[] found = new JSONObject[1];
        await(() -> { for (JSONObject m : heard) if (m.optString("type").equals("done") && m.optInt("id") == wanted) found[0] = m; return found[0] != null; });
        return found[0].getBoolean("ok") ? "ok" : found[0].getString("why");
    }

    @Test public void nothingFliesWithoutPermission() throws Exception {
        assertEquals("not_armed", order("takeoff", 1));
        allow();
        assertEquals("ok", order("takeoff", 2));
        assertEquals(List.of("takeoff"), drone.flown);
    }
    @Test public void permissionEndsAtEveryLanding() throws Exception {
        allow(); order("takeoff", 1);
        assertEquals("ok", order("land", 2));
        assertFalse(drone.airborne);
        await(() -> !link.armed() && !link.flying());
        assertEquals("not_armed", order("takeoff", 3));
        assertEquals(List.of("takeoff", "land"), drone.flown);
    }
    @Test public void aServerThatAsksForForbiddenThingsGetsNowhere() throws Exception {
        allow(); order("takeoff", 1);
        for (String bad : new String[]{"emergency", "flip f", "forward 500", "rc 0 100 0 0", "speed 100", "up 100", "streamoff", "command", ""})
            assertNotEquals(bad, "ok", order(bad, 2));
        assertEquals(List.of("takeoff"), drone.flown);
    }
    @Test public void threeMetersPerSentenceAndFiveMetersAround() throws Exception {
        allow(); order("takeoff", 1);
        for (int i = 0; i < 3; i++) assertEquals("ok", order("forward 100", 2));
        assertEquals("too_long", order("forward 20", 2));
        assertEquals("ok", order("forward 100", 3)); assertEquals("ok", order("forward 100", 3));
        assertEquals("too_far", order("forward 20", 4));
        assertEquals("ok", order("cw 180", 5)); assertEquals("ok", order("forward 100", 5));
    }
    @Test public void aDeadServerLandsTheDroneAfterFourSeconds() throws Exception {
        allow(); order("takeoff", 1);
        long silentSince = System.nanoTime(); beating = false;
        await(() -> drone.flown.contains("land"));
        long ms = (System.nanoTime() - silentSince) / 1_000_000;
        assertTrue("landed after " + ms + " ms", ms > 3500 && ms < 4600);
        await(() -> !drone.airborne && !link.armed());
    }
    @Test public void aServerThatVanishesLandsTheDroneToo() throws Exception {
        allow(); order("takeoff", 1); beating = false; server.shutdown();
        await(() -> drone.flown.contains("land") && !drone.airborne);
    }
    @Test public void landInterruptsAStepThatNeverAnswers() throws Exception {
        allow(); order("takeoff", 1); drone.stuck = true;
        out.send("{\"type\":\"do\",\"id\":" + ++id + ",\"cmd\":\"forward 100\",\"say\":2}");
        await(() -> drone.flown.contains("forward 100"));
        assertEquals("busy", order("back 100", 3));
        out.send("{\"type\":\"do\",\"id\":" + ++id + ",\"cmd\":\"land\",\"say\":3}");
        await(() -> drone.flown.contains("land") && !drone.airborne);
        assertEquals(List.of("takeoff", "forward 100", "land"), drone.flown);
    }
    @Test public void theSameRequestIsNeverFlownTwice() throws Exception {
        allow(); order("takeoff", 1); order("forward 100", 2);
        out.send("{\"type\":\"do\",\"id\":" + id + ",\"cmd\":\"forward 100\",\"say\":2}");
        assertEquals("ok", order("cw 90", 2));
        assertEquals(List.of("takeoff", "forward 100", "cw 90"), drone.flown);
    }
    @Test public void aPictureFollowsItsDoneMessage() throws Exception {
        assertEquals("ok", order("look", 1)); await(() -> frames.size() == 1);
        assertArrayEquals(drone.jpeg, frames.get(0).toByteArray());
        drone.age = 1001; assertEquals("old_frame", order("look", 2));
        drone.jpeg = null; assertEquals("no_picture", order("look", 3));
        assertEquals(1, frames.size());
    }
    @Test public void aHandFlightIsLeftAlone() throws Exception {
        drone.airborne = true; drone.height = 80;
        assertEquals("not_armed", order("forward 100", 1)); assertEquals("not_armed", order("land", 2));
        beating = false; Thread.sleep(4600);
        assertEquals(List.of(), drone.flown);
    }
    @Test public void flyingByHandEndsThePermission() throws Exception {
        allow(); drone.airborne = true; await(() -> !link.armed());
        drone.airborne = false; assertEquals("not_armed", order("takeoff", 1));
    }
    @Test public void changingTheMobileNetworkKeepsTheFlight() throws Exception {
        allow(); order("takeoff", 1); WebSocket before = out;
        thread.submit(() -> link.network(http)).get();
        await(() -> out != before && link.online()); id = 0; heard.clear();
        assertEquals("ok", order("forward 100", 2)); assertEquals(List.of("takeoff", "forward 100"), drone.flown);
    }
    @Test public void permissionNeedsAReadyDrone() throws Exception {
        drone.battery = 29; assertNotNull(thread.submit(() -> link.allow()).get());
        drone.battery = 80; drone.connected = false; assertNotNull(thread.submit(() -> link.allow()).get());
        drone.connected = true; drone.airborne = true; assertNotNull(thread.submit(() -> link.allow()).get());
        assertFalse(link.armed());
    }
    @Test public void onlyEncryptedAddressesAreAccepted() {
        assertEquals("https://halo.example.com/drone", PhoneLink.address(" https://halo.example.com/ "));
        assertEquals("https://halo.example.com/drone", PhoneLink.address("halo.example.com"));
        for (String bad : new String[]{"", null, "http://halo.example.com", "ws://halo.example.com", "halo", "halo example.com"}) assertNull(bad, PhoneLink.address(bad));
    }
}
