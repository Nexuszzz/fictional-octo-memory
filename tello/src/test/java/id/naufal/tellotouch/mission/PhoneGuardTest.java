package id.naufal.tellotouch.mission;

import static org.junit.Assert.*;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.Test;

/** The same case file as bridge/tests/test_guard.py: the phone and the server must never disagree. */
public class PhoneGuardTest {
    private static List<String[]> rows(String kind) throws Exception {
        List<String[]> out = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(PhoneGuardTest.class.getResourceAsStream("/phone_guard_cases.txt"), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) {
                String[] p = line.split("\\|");
                for (int i = 0; i < p.length; i++) p[i] = p[i].trim();
                if (p[0].equals(kind)) out.add(p);
            }
        }
        return out;
    }
    private static PhoneGuard.Pose pose(String[] p) {
        return new PhoneGuard.Pose(p[1].equals("air"), Integer.parseInt(p[2]), Integer.parseInt(p[3]), Double.parseDouble(p[4]), Double.parseDouble(p[5]), Integer.parseInt(p[6]));
    }
    @Test public void answersEverySharedCase() throws Exception {
        List<String[]> rows = rows("check"); assertTrue(rows.size() > 40);
        for (String[] p : rows) assertEquals(String.join(" | ", p), p[9], PhoneGuard.check(p[8], pose(p), Integer.parseInt(p[7])));
    }
    @Test public void movesLikeTheServer() throws Exception {
        List<String[]> rows = rows("move"); assertTrue(rows.size() >= 10);
        for (String[] p : rows) {
            PhoneGuard.Pose after = PhoneGuard.move(p[7], pose(p));
            assertEquals(String.join(" | ", p), p[8] + " " + p[9] + " " + p[10] + " " + p[11],
                    after.height + " " + Math.round(after.x) + " " + Math.round(after.y) + " " + after.heading);
        }
    }
    @Test public void onlySendsWhatTheTelloClientAccepts() throws Exception {
        for (String[] p : rows("check")) if (p[9].equals("ok") && !p[8].equals("look")) assertTrue(p[8], TelloClient.valid(p[8]));
    }
    @Test public void nullIsRefused() { assertEquals("unknown", PhoneGuard.check(null, new PhoneGuard.Pose(true, 90, 80, 0, 0, 0), 0)); }
}
