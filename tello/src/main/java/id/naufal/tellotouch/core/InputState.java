package id.naufal.tellotouch.core;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;

/** Sources are separate: releasing a touch cannot release a held keyboard key. */
public final class InputState {
    public enum Key { W, A, S, D, Q, E, R, F }
    private final Map<String, EnumSet<Key>> owners = new HashMap<>();
    public synchronized void set(String source, Key key, boolean held) {
        if (held) owners.computeIfAbsent(source, s -> EnumSet.noneOf(Key.class)).add(key);
        else {
            EnumSet<Key> keys = owners.get(source);
            if (keys != null) { keys.remove(key); if (keys.isEmpty()) owners.remove(source); }
        }
    }
    public synchronized void clear() { owners.clear(); }
    public synchronized boolean held(Key key) { return owners.values().stream().anyMatch(keys -> keys.contains(key)); }
    public synchronized Rc vector(int speed) {
        int x = (held(Key.D) ? 1 : 0) - (held(Key.A) ? 1 : 0);
        int z = (held(Key.W) ? 1 : 0) - (held(Key.S) ? 1 : 0);
        double norm = x != 0 && z != 0 ? 1 / Math.sqrt(2) : 1;
        return new Rc((int) Math.round(x * speed * norm), (int) Math.round(z * speed * norm),
                ((held(Key.R) ? 1 : 0) - (held(Key.F) ? 1 : 0)) * speed,
                ((held(Key.E) ? 1 : 0) - (held(Key.Q) ? 1 : 0)) * speed);
    }
}
