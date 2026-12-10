package net.exylia.lib.api.mines;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * One mine opened at runtime by another plugin: a private mine on a player's plot.
 *
 * <p>Breaks inside it go through the same path as any mine of the server, so its
 * {@link net.exylia.lib.api.mines.event.MineBlockBreakEvent} and
 * {@link net.exylia.lib.api.mines.event.MineBlockDropEvent} name {@link #id()}, its drops follow
 * the server's mine settings and other plugins (enchants, autosell) work in it unchanged. Nothing
 * of it is saved: the plugin that opened it keeps whatever it wants back after a restart.
 *
 * <p>A reset writes only the positions mined since the last one, unless the box or the
 * composition changed, which makes the next reset a full one.
 *
 * @since 3.12.0
 */
public interface MineInstance {

    @NotNull String id();

    @NotNull World world();

    /** The blocks that are mined. */
    @NotNull MineBox box();

    /** A new box; the next reset fills it whole. */
    void resize(@NotNull MineBox box);

    /** The blocks a reset rolls, with their weights. */
    @NotNull Map<Material, Double> composition();

    /** New blocks for the next reset, which fills the whole box. */
    void composition(@NotNull Map<Material, Double> weights);

    /** The share of the box mined (0 to 1) that resets it by itself; 0 never does. */
    void resetAt(double share);

    /** Where players inside are lifted to before a refill; {@code null} lifts them straight up. */
    void top(@Nullable Location location);

    /** Blocks mined since the last reset. */
    long mined();

    /** Blocks in the box. */
    long volume();

    /** Whether a refill is being written now. */
    boolean resetting();

    /** When the last refill finished, epoch milliseconds; 0 before the first. */
    long lastReset();

    /**
     * Refills the mine: the mined positions only, or the whole box after a change.
     *
     * @return completes when every block is written; at once when a refill is already running
     */
    @NotNull CompletableFuture<Void> reset();

    /** Refills the whole box. */
    @NotNull CompletableFuture<Void> fill();

    /** Marks a position as mined without breaking it here, for blocks another plugin cleared. */
    void markMined(int x, int y, int z);

    /** Stops answering breaks and forgets the mine. The blocks stay as they are. */
    void close();

    /** Whether it is still open. */
    boolean isOpen();
}
