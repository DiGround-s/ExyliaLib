package net.exylia.lib.ranks;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * What a rank-up or a climb did. The ladder sends no messages: the plugin reads {@link #status()} and says it in
 * its own words.
 *
 * @param status  what happened
 * @param from    the rank held before, null for none
 * @param reached every rank taken, in order: one for a rank-up, several for a max rank-up, none for a climb
 * @param layer   the layer climbed, null for a rank-up
 * @param level   the layer's level after the climb, 0 for a rank-up
 * @param paid    what was taken, per currency id
 * @since 1.775.0
 */
public record RankResult(@NotNull Status status, @Nullable Rank from, @NotNull List<Rank> reached,
                         @Nullable RankLayer layer, long level, @NotNull Map<String, BigDecimal> paid) {

    public RankResult {
        reached = List.copyOf(reached);
        paid = Map.copyOf(paid);
    }

    /** A result that changed nothing. */
    public static @NotNull RankResult of(@NotNull Status status) {
        return new RankResult(status, null, List.of(), null, 0, Map.of());
    }

    public boolean done() {
        return status == Status.DONE;
    }

    /** The last rank reached, or null. */
    public @Nullable Rank to() {
        return reached.isEmpty() ? null : reached.get(reached.size() - 1);
    }

    public enum Status {
        /** It landed and the rewards ran. */
        DONE,
        /** The player's state is still being read. */
        LOADING,
        /** Another rank-up of theirs is on its way. */
        BUSY,
        /** There is no next rank. */
        TOP,
        /** A requirement of the next rank is not met. */
        NOT_MET,
        /** The cost is more than they hold. */
        CANNOT_AFFORD,
        /** The plugin's gate (its event) refused it. */
        CANCELLED,
        /** Another server or an admin changed them first: nothing was kept and what was paid went back. */
        CHANGED,
        /** No layer has that id. */
        UNKNOWN_LAYER,
        /** The layer needs the top rank or more of the layer under it. */
        NOT_READY,
        /** The layer is at its top level. */
        MAXED
    }
}
