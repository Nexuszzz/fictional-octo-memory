package id.naufal.tellotouch.voice;

import org.junit.Test;
import static org.junit.Assert.*;

public final class VoiceCommandTest {
    private static String result(String text, double... conf) {
        StringBuilder words = new StringBuilder(); String[] w = text.split(" ");
        for (int i = 0; i < Math.min(conf.length, w.length); i++) words.append(i == 0 ? "" : ",").append("{\"conf\" : ").append(conf[i]).append(", \"word\" : \"").append(w[i]).append("\"}");
        return "{\n  \"result\" : [" + words + "],\n  \"text\" : \"" + text + "\"\n}";
    }
    @Test public void exactCommandsOnly() {
        assertEquals(VoiceCommand.Action.TAKEOFF, VoiceCommand.classify(result("take off", 1, .97)));
        assertEquals(VoiceCommand.Action.LAND, VoiceCommand.classify(result("landing", .99)));
        assertEquals(VoiceCommand.Action.LAND, VoiceCommand.classify(result("land", .9)));
        assertEquals(VoiceCommand.Action.LAND, VoiceCommand.classify("{\"text\" : \"land\"}"));
        for (String other : new String[]{"[unk] take off", "take off now", "take", "off", "[unk] land", "land land", "take a photo", "", "[unk]", "landing please"})
            assertNull(other, VoiceCommand.classify(result(other, 1, 1, 1)));
        assertNull(VoiceCommand.classify(null)); assertNull(VoiceCommand.classify("{}"));
    }
    @Test public void lowConfidenceIsIgnored() {
        assertNull(VoiceCommand.classify(result("take off", 1, .6)));
        assertNull(VoiceCommand.classify(result("take off", .79, 1)));
        assertNull(VoiceCommand.classify(result("landing", .39)));
        assertEquals(VoiceCommand.Action.LAND, VoiceCommand.classify(result("landing", .47)));
        assertEquals(VoiceCommand.Action.LAND, VoiceCommand.classify(result("lending", .64)));
        assertEquals(VoiceCommand.Action.TAKEOFF, VoiceCommand.classify(result("take off", .8, .8)));
        assertEquals(0, VoiceCommand.minConfidence("{\"result\":[{\"conf\":x}],\"text\":\"land\"}"), 0);
    }
    @Test public void repeatOfSameCommandIsSuppressedButOtherPasses() {
        VoiceCommand gate = new VoiceCommand(); String up = result("take off", 1, 1), down = result("landing", 1);
        assertEquals(VoiceCommand.Action.TAKEOFF, gate.accept(up, 10_000));
        assertNull(gate.accept(up, 10_000 + VoiceCommand.REPEAT_MS - 1));
        assertEquals(VoiceCommand.Action.LAND, gate.accept(down, 10_500)); // landing is never blocked by a recent take off
        assertEquals(VoiceCommand.Action.TAKEOFF, gate.accept(up, 20_000));
        assertNull(gate.accept(result("hello", 1), 30_000));
    }
    @Test public void grammarContainsCommandsAndUnknown() {
        String g = VoiceCommand.grammar();
        assertTrue(g.startsWith("[") && g.endsWith("]"));
        assertTrue(g.contains("\"take off\"") && g.contains("\"landing\"") && g.contains("\"land\"") && g.contains("\"[unk]\""));
        assertEquals(g.length(), g.replace("\"\"", "").length());
    }
}
