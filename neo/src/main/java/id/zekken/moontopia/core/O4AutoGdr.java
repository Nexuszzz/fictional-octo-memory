package id.zekken.moontopia.core;

/**
 * Bounded per-session Auto-GDR controller for O4 RC-N3 USB-C video.
 *
 * Waits a brief grace window (DELAY_MS) after the first live O4 video packet so an instant real IDR
 * still goes straight to the hardware HEVC decoder. If no IDR arrives within DELAY_MS and a validated
 * VPS/SPS/PPS configuration is available, triggers software GDR once per session. Automatically yields
 * if the user manually turns GDR off or if the decoder reports a bootstrap failure.
 */
public final class O4AutoGdr {
    public static final int DELAY_MS = 350;
    public static final int STALE_VIDEO_MS = 1000;

    private boolean enabled = true;
    private boolean suppressed;
    private boolean failed;
    private boolean triggered;

    public synchronized boolean isEnabled() { return enabled; }

    public synchronized void setEnabled(boolean on) {
        enabled = on;
        if (on) {
            suppressed = false;
            if (!failed) triggered = false;
        }
    }

    /** Resets per-session guards on USB attach/detach or mode switch while keeping user preference. */
    public synchronized void resetSession() {
        suppressed = false;
        failed = false;
        triggered = false;
    }

    /** Records an explicit manual toggle from the UI so Auto-GDR never fights user intent. */
    public synchronized void onManualBootstrap(boolean on) {
        if (on) {
            suppressed = false;
            failed = false;
            triggered = true;
        } else {
            suppressed = true;
        }
    }

    /** Prevents retry loops for the remainder of this USB session if GDR fails on this device. */
    public synchronized void onBootstrapFailed() {
        failed = true;
    }

    public synchronized boolean shouldTrigger(long now, long firstVideoAt, long lastVideoAt,
                                              boolean hasConfig, boolean hasKeyframe, boolean bootstrapActive) {
        if (!enabled || suppressed || failed || triggered) return false;
        if (!hasConfig || hasKeyframe || bootstrapActive) return false;
        if (firstVideoAt <= 0 || lastVideoAt <= 0) return false;
        if (now - firstVideoAt < DELAY_MS || now - lastVideoAt > STALE_VIDEO_MS) return false;
        triggered = true;
        return true;
    }

    public synchronized String summary() {
        StringBuilder sb = new StringBuilder(enabled ? "autoGdr=on" : "autoGdr=off");
        if (triggered) sb.append("/triggered");
        if (suppressed) sb.append("/suppressed");
        if (failed) sb.append("/failed");
        return sb.toString();
    }
}
