package net.exylia.lib.schedule.internal;

import org.jetbrains.annotations.NotNull;

/**
 * When a schedule's pre-start warnings go off.
 *
 * <p>Pure arithmetic, like {@link NextFire}. A slot remembers one number, the
 * moment up to which its warnings are settled ({@code warnedThrough}): a
 * warning whose moment is at or before it has either been sent or was already
 * past when the slot was made, so it is never sent. That single number is what
 * makes a reload safe — the slot that replaces an unchanged one inherits it —
 * and what keeps an occurrence that is already four minutes away from sending
 * its ten- and five-minute warnings late.
 *
 * <p>Offsets are milliseconds before the start, sorted largest first, so the
 * moments they name are in ascending order.
 *
 * @since 1.772.0
 */
public final class Warnings {

    private Warnings() {
        throw new AssertionError("No instances.");
    }

    /**
     * The next warning still to send for an occurrence.
     *
     * @param occurrence    when it starts, epoch millis; {@link Long#MAX_VALUE} for never
     * @param warnedThrough the moment up to which warnings are settled
     * @param offsets       millis before the start, largest first
     * @return the moment of the next warning, or {@link Long#MAX_VALUE} for none
     */
    public static long next(long occurrence, long warnedThrough, long @NotNull [] offsets) {
        if (occurrence == Long.MAX_VALUE) return Long.MAX_VALUE;
        for (long offset : offsets) {
            long at = occurrence - offset;
            if (at > warnedThrough) return at;
        }
        return Long.MAX_VALUE;
    }

    /**
     * Which warning is due now.
     *
     * <p>When several are due at once — a stalled server, a reload that kept an
     * unsent one — only the one nearest the start is answered: telling players
     * "ten minutes" and "five minutes" in the same second is noise.
     *
     * @param occurrence    when it starts, epoch millis
     * @param warnedThrough the moment up to which warnings are settled
     * @param now           the clock
     * @param offsets       millis before the start, largest first
     * @return the index of the offset to send, or {@code -1} for none
     */
    public static int due(long occurrence, long warnedThrough, long now, long @NotNull [] offsets) {
        if (occurrence == Long.MAX_VALUE) return -1;
        int due = -1;
        for (int index = 0; index < offsets.length; index++) {
            long at = occurrence - offsets[index];
            if (at > warnedThrough && at <= now) due = index;
        }
        return due;
    }
}
