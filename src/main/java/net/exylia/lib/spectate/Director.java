package net.exylia.lib.spectate;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The auto-director's choice, free of the server: who has the best moment now, and whether a viewer is cut to them.
 *
 * <p>A cut happens only when the best subject scores more than the current one, and the current one has been held
 * at least {@code hold}, unless the new score is at least double the current one. Ties keep the current subject.
 */
final class Director {

    private record Moment(int score, long until) {
    }

    private final Map<UUID, Moment> moments = new ConcurrentHashMap<>();

    /** Records a moment; a weaker one does not replace a stronger one still live. */
    void report(@NotNull UUID subject, int score, long until, long now) {
        moments.merge(subject, new Moment(score, until),
                (old, fresh) -> old.until() > now && old.score() > fresh.score() ? old : fresh);
    }

    /** The subject's live score, 0 when nothing is happening. */
    int score(@Nullable UUID subject, long now) {
        if (subject == null) return 0;
        Moment moment = moments.get(subject);
        return moment == null || moment.until() <= now ? 0 : moment.score();
    }

    void purge(long now) {
        moments.values().removeIf(moment -> moment.until() <= now);
    }

    void forget(@NotNull UUID subject) {
        moments.remove(subject);
    }

    /**
     * Who a viewer should watch now.
     *
     * @param current    who they watch, or {@code null}
     * @param heldMillis how long they have watched {@code current}
     * @param candidates who may be watched, in the game's order
     * @return the subject to watch, or {@code null} when there are no candidates
     */
    @Nullable UUID choose(@Nullable UUID current, long heldMillis, @NotNull List<UUID> candidates, long holdMillis, long now) {
        if (candidates.isEmpty()) return null;
        if (current != null && !candidates.contains(current)) current = null;
        UUID best = null;
        int bestScore = 0;
        for (UUID candidate : candidates) {
            int score = score(candidate, now);
            if (score > bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        if (best == null) return current != null ? current : candidates.get(0);
        if (current == null) return best;
        int currentScore = score(current, now);
        if (bestScore <= currentScore) return current;
        return heldMillis >= holdMillis || bestScore >= 2 * currentScore ? best : current;
    }
}
