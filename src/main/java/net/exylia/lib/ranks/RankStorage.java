package net.exylia.lib.ranks;

import net.exylia.lib.ranks.internal.TableStorage;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Where a {@link Ladder} keeps its players. The plugin's own table plugs in here, so moving a plugin onto the
 * module never moves its data; {@link #table(Plugin, String)} is a ready one for a plugin without a table.
 *
 * <p>Futures may complete on any thread. Nothing is cached here: the ladder caches online players.
 *
 * @since 1.775.0
 */
public interface RankStorage {

    /** A player's state; {@link RankState#EMPTY} when nothing is stored. */
    @NotNull CompletableFuture<RankState> load(@NotNull UUID player);

    /**
     * Writes {@code changed} only while the stored state is still {@code expected} (an absent row counts as
     * {@link RankState#EMPTY}), and answers whether it did. This is what makes two clicks, two servers or an
     * admin's edit elsewhere land exactly once: the loser is refunded.
     */
    @NotNull CompletableFuture<Boolean> replace(@NotNull UUID player, @NotNull RankState expected,
                                                @NotNull RankState changed);

    /** Writes a state whatever is stored: admin edits. */
    @NotNull CompletableFuture<Void> set(@NotNull UUID player, @NotNull RankState state);

    /**
     * Tells the ladder which player another server changed, so it reads them again; {@code null} for every
     * player. Called once when the ladder starts; closed when it closes. The default hears nothing.
     */
    default @NotNull AutoCloseable watch(@NotNull Consumer<UUID> changed) {
        return () -> { };
    }

    /**
     * A table in the plugin's own database ({@code exylia_ranks}, one row per player and ladder), shared across
     * servers like every table of that database, with player resets covered.
     *
     * @param ladder the ladder's id, which keeps several ladders apart in one table
     */
    static @NotNull RankStorage table(@NotNull Plugin plugin, @NotNull String ladder) {
        return new TableStorage(plugin, ladder);
    }
}
