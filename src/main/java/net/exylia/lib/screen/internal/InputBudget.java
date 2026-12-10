package net.exylia.lib.screen.internal;

/**
 * How many clicks, scrolls and key presses one viewer's screen acts on. A token bucket: a burst of {@link #BURST}
 * and {@link #PER_SECOND} a second after it, more than any hand clicks, so a fast player never meets it. Past it the
 * input is dropped silently: no handler, no sound, no render. These packets are cancelled in the decoder, so the
 * server's own packet limiter never counts them; without this a modified client could run a screen's handler and a
 * render thousands of times a second.
 */
final class InputBudget {

    static final int BURST = 20;
    static final int PER_SECOND = 20;
    private static final long NANOS_PER_TOKEN = 1_000_000_000L / PER_SECOND;

    private long tokens = BURST;
    private long refilledAt;
    private boolean started;

    /** Whether an input that arrived at {@code now} (nanos) is acted on; takes a token when it is. */
    synchronized boolean take(long now) {
        if (!started) {
            started = true;
            refilledAt = now;
        }
        long earned = (now - refilledAt) / NANOS_PER_TOKEN;
        if (earned > 0) {
            tokens = Math.min(BURST, tokens + earned);
            refilledAt = tokens == BURST ? now : refilledAt + earned * NANOS_PER_TOKEN;
        }
        if (tokens == 0) return false;
        tokens--;
        return true;
    }
}
