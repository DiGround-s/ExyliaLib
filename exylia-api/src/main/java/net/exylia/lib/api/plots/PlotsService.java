package net.exylia.lib.api.plots;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * ExyliaPlotsCore's answer to "may this player do this here", for plugins that
 * act on blocks outside a block event.
 *
 * <pre>{@code
 * boolean plotWorld = ExyliaAPI.get(PlotsService.class)
 *         .map(plots -> plots.isPlotWorld(block.getWorld()))
 *         .orElse(false);
 * }</pre>
 *
 * <p>Asked by ExyliaLib's {@code BuildZones}. Every method is a lookup in
 * memory, safe from any thread.
 *
 * @since 1.737.0
 */
public interface PlotsService {

    /** Whether ExyliaPlotsCore owns this world (plots, roads and walls). */
    boolean isPlotWorld(@NotNull World world);

    /** Whether the player may place blocks here; outside plot worlds, {@code true}. */
    boolean canBuild(@NotNull Player player, @NotNull Location location);

    /** Whether the player may break blocks here; outside plot worlds, {@code true}. */
    boolean canBreak(@NotNull Player player, @NotNull Location location);

    /** Whether the player may use blocks and containers here; outside plot worlds, {@code true}. */
    boolean canInteract(@NotNull Player player, @NotNull Location location);
}
