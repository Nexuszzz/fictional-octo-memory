package id.zekken.moontopia.core;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * Annex-B HEVC stream gate for Moontopia 1.0.2 (hardware-validated on c2.mtk.hevc.decoder):
 * - BEFORE the first real IDR of a session (keys == 0): strictly waits for a real IDR (never feeds orphan
 *   P-frames to MediaTek c2.mtk.hevc.decoder, which outputs 0 frames and throws IllegalStateException).
 * - AFTER the first real IDR is decoded (keys >= 1): continuity mode stays ACTIVE — if a single Wi-Fi
 *   packet drops, subsequent P-frames keep rendering smoothly via hardware error concealment while NeoClient
 *   requests a clean IDR refresh in the background!
 * - Sniffs VPS/SPS/PPS from fragment #0 and retains cached VPS/SPS/PPS across reconnects.
 */
public final class HevcStream {
    public interface Listener { void frame(Frame frame); }

    public static final class Frame {
        public final byte[] data, configuration;
        public final boolean keyframe, bootstrap;
        public final long timeUs;

        Frame(byte[] data, byte[] configuration, boolean keyframe, long timeUs) {
            this(data, configuration, keyframe, false, timeUs);
        }

        Frame(byte[] data, byte[] configuration, boolean keyframe, boolean bootstrap, long timeUs) {
            this.data = data;
            this.configuration = configuration;
            this.keyframe = keyframe;
            this.bootstrap = bootstrap;
            this.timeUs = timeUs;
        }
    }

    private byte[] vps, sps, pps;
    private volatile boolean randomAccess, keyframeNeeded, bootstrapEnabled, bootstrapActive;
    private volatile byte[] configuration;
    private volatile long keys, discontinuities, missingConfig, lastKeyAt;
    private volatile int consecutiveDiscontinuities;
    private final boolean continuityEnabled;
    private final Listener listener;
    private volatile Consumer<byte[]> configListener;
    private volatile long nalMask;
    public volatile long frames, skipped, acceptedUnits;

    public HevcStream(Listener listener) {
        this(listener, false);
    }

    public HevcStream(Listener listener, boolean continuityEnabled) {
        this.listener = listener;
        this.continuityEnabled = continuityEnabled;
    }

    public void onConfiguration(Consumer<byte[]> callback) {
        this.configListener = callback;
    }

    public boolean configured() { return configuration != null; }

    public boolean continuityEnabled() { return continuityEnabled; }

    public boolean hasReceivedKeyframe() { return keys > 0; }

    public boolean bootstrapActive() { return bootstrapActive; }

    public synchronized boolean bootstrapEnabled() { return bootstrapEnabled; }

    /**
     * Opt-in cached-CSD P-frame bootstrap (used ONLY when explicitly requested in O4 USB-C mode on infinite-GOP streams
     * that emit TRAIL_R P-frames with zero periodic IDRs). Default is strictly false.
     */
    public synchronized void setBootstrapEnabled(boolean enabled) {
        bootstrapEnabled = enabled;
        if (!enabled) {
            bootstrapActive = false;
            if (keys == 0) randomAccess = false;
        }
    }

    public synchronized byte[] exportConfiguration() {
        return configuration == null ? null : configuration.clone();
    }

    /** Seeds VPS/SPS/PPS from a prior session on the same Neo 1 without claiming a live keyframe yet. */
    public synchronized void seedConfiguration(byte[] cached) {
        if (cached == null || cached.length < 12 || configuration != null) return;
        ingestParameterSets(cached, false);
    }

    /** Clears per-session random-access/keyframe state while preserving cached VPS/SPS/PPS for fast restart. */
    public synchronized void resetSession() {
        keys = 0;
        lastKeyAt = 0;
        consecutiveDiscontinuities = 0;
        randomAccess = false;
        keyframeNeeded = true;
        bootstrapActive = false;
    }

    /** Harvests VPS/SPS/PPS directly from fragment #0 even if later fragments of a large 1080p IDR drop. */
    public synchronized void sniffParameterSets(byte[] fragment) {
        if (fragment == null || fragment.length < 6) return;
        ingestParameterSets(fragment, true);
    }

    private boolean ingestParameterSets(byte[] data, boolean notify) {
        boolean changed = false;
        for (int i = prefix(data, 0); i < data.length; ) {
            int head = i + (data[i + 2] == 1 ? 3 : 4);
            int end = prefix(data, head);
            if (head + 1 < end) {
                int type = (data[head] & 126) >>> 1;
                if (type >= 32 && type <= 34) {
                    nalMask |= 1L << type;
                    byte[] nal = Arrays.copyOfRange(data, i, end);
                    if (type == 32) { changed |= !Arrays.equals(vps, nal); vps = nal; }
                    if (type == 33) { changed |= !Arrays.equals(sps, nal); sps = nal; }
                    if (type == 34) { changed |= !Arrays.equals(pps, nal); pps = nal; }
                }
            }
            i = end;
        }
        if (changed && vps != null && sps != null && pps != null) {
            byte[] next = Duml.concat(vps, sps, pps);
            configuration = next;
            Consumer<byte[]> cb = configListener;
            if (notify && cb != null) cb.accept(next.clone());
        }
        return changed;
    }

    public synchronized void discontinuity() {
        if (continuityEnabled && keys > 0) {
            // Once MediaCodec has already decoded a real IDR reference frame, keep rendering P-frames
            // through transient Wi-Fi drops while requesting a clean IDR refresh in the background!
            if (randomAccess) {
                discontinuities++;
                consecutiveDiscontinuities++;
                keyframeNeeded = true;
            }
            return;
        }
        if (randomAccess) {
            discontinuities++;
            consecutiveDiscontinuities++;
        }
        randomAccess = false;
    }

    /** Number of video discontinuities since the most recent decoded IDR keyframe. */
    public int consecutiveDiscontinuities() { return consecutiveDiscontinuities; }

    /** Age in ms since the most recent decoded IDR keyframe, or -1 if none yet. */
    public long lastKeyAgeMs(long nowMs) { return lastKeyAt == 0 ? -1 : Math.max(0, nowMs - lastKeyAt); }

    /** True when the gate is waiting for its initial real IDR (screen has no live reference yet). */
    public boolean waiting() { return !randomAccess; }

    /** True when the pipeline wants Neo to emit a fresh IDR (initial IDR or post-drop refresh). */
    public boolean needsKeyframeRefresh() { return !randomAccess || keyframeNeeded; }

    public static List<byte[]> nals(byte[] bytes) {
        List<Integer> starts = new ArrayList<>();
        int i = 0;
        while (i + 3 < bytes.length) {
            if (bytes[i] == 0 && bytes[i + 1] == 0 && (bytes[i + 2] == 1 || (bytes[i + 2] == 0 && bytes[i + 3] == 1))) {
                starts.add(i);
                i += bytes[i + 2] == 1 ? 3 : 4;
            } else i++;
        }
        List<byte[]> result = new ArrayList<>();
        for (i = 0; i < starts.size(); i++) {
            int begin = starts.get(i), end = i + 1 < starts.size() ? starts.get(i + 1) : bytes.length;
            if (end - begin >= 5) result.add(Arrays.copyOfRange(bytes, begin, end));
        }
        return result;
    }

    public static int nalType(byte[] nal) {
        int off = nal.length > 3 && nal[2] == 1 ? 3 : 4;
        return nal.length > off + 1 ? Duml.u(nal[off]) >> 1 & 63 : -1;
    }

    private static final class Bits {
        final byte[] b;
        int at;
        Bits(byte[] b) { this.b = b; }
        int read(int n) {
            if (n < 0 || n > 31 || at + n > b.length * 8) throw new IllegalArgumentException("Truncated SPS");
            int v = 0;
            while (n-- > 0) v = (v << 1) | ((b[at / 8] >> (7 - at++ % 8)) & 1);
            return v;
        }
        void skip(int n) { if (at + n > b.length * 8) throw new IllegalArgumentException("Truncated SPS"); at += n; }
        int ue() {
            int zeros = 0;
            while (read(1) == 0) if (++zeros > 20) throw new IllegalArgumentException("SPS value too large");
            return (1 << zeros) - 1 + (zeros > 0 ? read(zeros) : 0);
        }
    }

    public static int[] dimensions(byte[] configuration) {
        try {
            for (byte[] nal : nals(configuration)) if (nalType(nal) == 33) {
                int offset = (nal[2] == 1 ? 3 : 4) + 2, zeros = 0;
                ByteArrayOutputStream rbsp = new ByteArrayOutputStream();
                for (int i = offset; i < nal.length; i++) {
                    int b = Duml.u(nal[i]);
                    if (zeros >= 2 && b == 3) { zeros = 0; continue; }
                    rbsp.write(b);
                    zeros = b == 0 ? zeros + 1 : 0;
                }
                Bits bits = new Bits(rbsp.toByteArray());
                bits.skip(4);
                int layers = bits.read(3);
                bits.skip(1 + 96);
                boolean[] profile = new boolean[layers], level = new boolean[layers];
                for (int i = 0; i < layers; i++) { profile[i] = bits.read(1) != 0; level[i] = bits.read(1) != 0; }
                if (layers > 0) bits.skip((8 - layers) * 2);
                for (int i = 0; i < layers; i++) { if (profile[i]) bits.skip(88); if (level[i]) bits.skip(8); }
                bits.ue();
                int chroma = bits.ue();
                if (chroma > 3) return null;
                boolean separate = chroma == 3 && bits.read(1) != 0;
                int width = bits.ue(), height = bits.ue();
                if (bits.read(1) != 0) {
                    int left = bits.ue(), right = bits.ue(), top = bits.ue(), bottom = bits.ue();
                    int format = separate ? 0 : chroma;
                    width -= (left + right) * (format == 1 || format == 2 ? 2 : 1);
                    height -= (top + bottom) * (format == 1 ? 2 : 1);
                }
                return width >= 16 && width <= 4096 && height >= 16 && height <= 2160 ? new int[]{width, height} : null;
            }
        } catch (IllegalArgumentException ignored) {}
        return null;
    }

    private static int prefix(byte[] b, int from) {
        for (int i = from; i + 3 < b.length; i++) {
            if (b[i] == 0 && b[i + 1] == 0 && (b[i + 2] == 1 || (b[i + 2] == 0 && b[i + 3] == 1))) return i;
        }
        return b.length;
    }

    public void accept(byte[] data, long nowMs) { accept(data, nowMs, false); }
    void acceptOwned(byte[] data, long nowMs) { accept(data, nowMs, true); }

    private void accept(byte[] data, long nowMs, boolean owned) {
        if (data.length == 0 || data.length > 4 * 1024 * 1024) return;
        Frame emit = null;
        synchronized (this) {
            acceptedUnits++;
            boolean key = false, vcl = false, changed = false;
            for (int i = prefix(data, 0); i < data.length; ) {
                int head = i + (data[i + 2] == 1 ? 3 : 4);
                int end = prefix(data, head);
                if (head + 1 < end) {
                    int type = (data[head] & 126) >>> 1;
                    nalMask |= 1L << type;
                    if (type >= 32 && type <= 34) {
                        byte[] nal = Arrays.copyOfRange(data, i, end);
                        if (type == 32) { changed |= !Arrays.equals(vps, nal); vps = nal; }
                        if (type == 33) { changed |= !Arrays.equals(sps, nal); sps = nal; }
                        if (type == 34) { changed |= !Arrays.equals(pps, nal); pps = nal; }
                    }
                    if (type < 32) vcl = true;
                    if (type >= 16 && type <= 21) key = true;
                }
                i = end;
            }
            if (changed) {
                if (!continuityEnabled) randomAccess = false;
                configuration = vps == null || sps == null || pps == null ? null : Duml.concat(vps, sps, pps);
                if (configuration != null) {
                    Consumer<byte[]> cb = configListener;
                    if (cb != null) cb.accept(configuration.clone());
                }
            }
            if (!vcl) return;
            if (key) {
                keys++;
                lastKeyAt = nowMs;
                consecutiveDiscontinuities = 0;
                keyframeNeeded = false;
                bootstrapActive = false;
            }
            if (configuration == null) {
                missingConfig++;
                skipped++;
                return;
            }
            if (!randomAccess && !key) {
                if (bootstrapEnabled && keys == 0) {
                    bootstrapActive = true;
                } else {
                    skipped++;
                    return;
                }
            }
            boolean isBootstrap = bootstrapActive && !key && keys == 0;
            randomAccess = true;
            frames++;
            emit = new Frame(owned ? data : data.clone(), configuration.clone(), key, isBootstrap, nowMs * 1000);
        }
        if (emit != null) listener.frame(emit);
    }

    public String summary() {
        StringBuilder nals = new StringBuilder();
        long mask = nalMask;
        for (int t = 0; t < 64; t++) if ((mask & (1L << t)) != 0) { if (nals.length() > 0) nals.append(','); nals.append(t); }
        return "units=" + acceptedUnits + " frames=" + frames + " skipped=" + skipped
                + " cfg=" + (vps != null ? "V" : "-") + (sps != null ? "S" : "-") + (pps != null ? "P" : "-")
                + " keys=" + keys + " missingCfg=" + missingConfig + " discontinuities=" + discontinuities
                + " lastKeyAgeMs=" + (lastKeyAt == 0 ? -1 : Math.max(0, NeoClient.now() - lastKeyAt))
                + " wait=" + waiting() + " needIdr=" + needsKeyframeRefresh()
                + " continuity=" + continuityEnabled
                + (bootstrapActive ? " bootstrap=true" : "")
                + " nals=[" + nals + "]";
    }
}
