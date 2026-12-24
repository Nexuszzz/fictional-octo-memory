package id.naufal.tellotouch.voice;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure decision logic for voice commands. Independent of Android and the recognizer.
 * The recognizer is constrained to a small grammar; ordinary words are included as decoys so speech that is
 * not a command is recognised as something harmless instead of being forced onto "take off" or "land".
 * A command is accepted only when the whole utterance is exactly that command, every word is confident,
 * and the same command was not accepted within {@link #REPEAT_MS}.
 */
public final class VoiceCommand {
    public enum Action { TAKEOFF, LAND }
    public static final String[] COMMANDS = {"take off", "land", "landing", "lending"};
    /** Short, common English words the small model knows; they absorb chatter and noise. */
    private static final String[] DECOYS = {
            "stop", "go", "up", "down", "left", "right", "forward", "back", "photo", "video", "picture",
            "hello", "hi", "okay", "yes", "no", "one", "two", "three", "four", "five", "the", "a", "and",
            "is", "it", "to", "you", "what", "that", "this", "on", "in", "come", "look", "turn", "fly",
            "wait", "hey", "now", "please", "make", "take", "lens", "plan", "lady",
            "tape", "cake", "coffee", "off", "of", "man", "can", "end", "ten", "sun", "son", "game"};
    /**
     * Asymmetric on purpose. A wrong take off is dangerous, so it needs high confidence.
     * A missed land is worse than an unneeded one, so landing accepts lower confidence and "lending"
     * (how "landing" is often pronounced in Indonesian); no non-command clip was ever heard as a land word.
     */
    public static final double MIN_CONFIDENCE = 0.80, MIN_LAND_CONFIDENCE = 0.40;
    private static final java.util.Set<String> LAND_WORDS = java.util.Set.of("land", "landing", "lending");
    public static final long REPEAT_MS = 3000;

    private Action last; private long lastAt = Long.MIN_VALUE / 2;

    /** JSON array for {@code new Recognizer(model, rate, grammar)}. */
    public static String grammar() {
        StringBuilder out = new StringBuilder("[");
        for (String c : COMMANDS) out.append('"').append(c).append("\",");
        for (String d : DECOYS) out.append('"').append(d).append("\",");
        return out.append("\"[unk]\"]").toString();
    }

    private static final Pattern TEXT = Pattern.compile("\"text\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern CONF = Pattern.compile("\"conf\"\\s*:\\s*([^,}\\s]+)");

    /** Recognised text of a Vosk result JSON, or "" if absent. */
    public static String text(String json) {
        if (json == null) return "";
        Matcher m = TEXT.matcher(json); return m.find() ? m.group(1).trim().toLowerCase(Locale.ROOT) : "";
    }
    /** Lowest word confidence in a Vosk result JSON (words enabled), or 1 when the result carries none. */
    public static double minConfidence(String json) {
        if (json == null) return 0;
        Matcher m = CONF.matcher(json); double min = 1; boolean any = false;
        while (m.find()) { any = true; try { min = Math.min(min, Double.parseDouble(m.group(1))); } catch (NumberFormatException e) { return 0; } }
        return any ? min : 1;
    }
    /** Stateless classification of one final result. */
    public static Action classify(String json) {
        String text = text(json);
        Action action = text.equals("take off") ? Action.TAKEOFF : LAND_WORDS.contains(text) ? Action.LAND : null;
        if (action == null) return null;
        return minConfidence(json) >= (action == Action.LAND ? MIN_LAND_CONFIDENCE : MIN_CONFIDENCE) ? action : null;
    }
    /** Classify and suppress an immediate repeat of the same command (echo, or the user repeating it). */
    public synchronized Action accept(String json, long nowMs) {
        Action action = classify(json);
        if (action == null) return null;
        if (action == last && nowMs - lastAt < REPEAT_MS) return null;
        last = action; lastAt = nowMs; return action;
    }
}
