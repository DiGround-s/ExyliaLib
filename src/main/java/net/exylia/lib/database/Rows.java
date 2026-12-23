package net.exylia.lib.database;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * What to do with a write that failed without saying whether it landed.
 *
 * <h2>Why a failed save is not the same as a save that did not happen</h2>
 * A timeout can arrive after the row committed. A caller that reads "failed" as
 * "the row is not there" and hands the contents back to their owner has then
 * handed over a stack the database is also holding — which is the shape of
 * every duplication bug that survives a code review, because the happy path and
 * the obvious failure path are both correct and only the third one is wrong.
 *
 * <p>So a row that holds items nobody else can see — a market listing, a grave, a vault —
 * is <em>removed</em> before its contents go back, and they only go back once
 * that removal answered. A removal that cannot be made either leaves the row
 * with the items in it, which is recoverable, or leaves the caller holding them,
 * which is not.
 *
 * <p>Moved here from ExyliaMarket and ExyliaSurvivalCore, which kept identical copies
 * (guide: {@code docs/database.md}, "Writes that may have landed").
 */
public final class Rows {

    /** How a row's first write ended. */
    public enum Written {
        /** The row is there. */
        YES,
        /** Nothing was written, and what the row would have held is the caller's to hand back. */
        NO,
        /** The write may have landed and could not be undone; nothing is handed back. */
        UNKNOWN
    }

    /** How many times a row is read again before the database is taken to be out of reach. */
    private static final int READ_BACK_ATTEMPTS = 5;

    private Rows() {
        throw new AssertionError("No instances.");
    }

    /**
     * Makes sure a row a failed save may have left behind is not there.
     *
     * <p>The delete answering at all is the proof: it removed the row this save
     * left, or there was none to remove because the save never landed. Only a
     * delete that could not be made leaves the question open.
     *
     * <p>What it cannot tell apart is a row that was never written from one
     * another server claimed in the moment between the two calls — the same
     * residual race a claim that reads then deletes accepts, and one that needs a
     * database failure and a buyer in the same handful of milliseconds.
     *
     * @param plugin whose console reports a removal that could not be made
     * @param repo where the row would be
     * @param id   which row
     * @param what what to call it in the console when it cannot be removed
     * @return {@link Written#NO} once the row is definitely gone, and so
     *         whatever it held is the caller's to hand back; {@link Written#UNKNOWN}
     *         while that cannot be said
     */
    public static @NotNull CompletableFuture<Written> discard(@NotNull Plugin plugin, @NotNull Repository<?> repo,
                                                             @NotNull Object id, @NotNull String what) {
        return repo.delete(id).handle((removed, failure) -> {
            if (failure == null) return Written.NO;
            plugin.getLogger().log(Level.SEVERE, "Could not remove " + what + " " + id
                    + " after its write failed, so whether it holds anything is unknown;"
                    + " nothing is handed back until it is.", failure);
            return Written.UNKNOWN;
        });
    }

    /**
     * Reads a row a failed write may have changed, a second apart, until the
     * database answers or the attempts run out.
     *
     * <p>For a caller still holding the row's lock, so that what it reads is
     * what its own write did or did not leave.
     *
     * @param repo where the row is
     * @param id   which row
     * @return completes with the row, or exceptionally once every attempt failed
     */
    public static <T> @NotNull CompletableFuture<Optional<T>> readBack(@NotNull Repository<T> repo, @NotNull Object id) {
        return readBack(repo, id, 1, 1000);
    }

    static <T> CompletableFuture<Optional<T>> readBack(Repository<T> repo, Object id, int attempt, long delayMillis) {
        CompletableFuture<Optional<T>> answer = new CompletableFuture<>();
        // Past every cache: a copy from before the write says it never landed.
        repo.findFresh(id).whenComplete((row, failure) -> {
            if (failure == null) {
                answer.complete(row);
                return;
            }
            if (attempt >= READ_BACK_ATTEMPTS) {
                answer.completeExceptionally(failure);
                return;
            }
            CompletableFuture.delayedExecutor(delayMillis, TimeUnit.MILLISECONDS).execute(() ->
                    readBack(repo, id, attempt + 1, delayMillis).whenComplete((again, failed) -> {
                        if (failed == null) answer.complete(again);
                        else answer.completeExceptionally(failed);
                    }));
        });
        return answer;
    }
}
