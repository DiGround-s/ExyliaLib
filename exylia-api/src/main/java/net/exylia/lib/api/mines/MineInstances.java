package net.exylia.lib.api.mines;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * Mines other plugins open and close while the server runs, without a row in ExyliaMines' table
 * or a line in its admin screens: a private mine per player, opened while somebody is near it.
 *
 * <pre>{@code
 * ExyliaAPI.get(MinesService.class).map(MinesService::instances).ifPresent(instances -> {
 *     MineInstance mine = instances.open("pmine_42", world, box, Map.of(Material.STONE, 80.0, Material.COAL_ORE, 20.0));
 *     mine.resetAt(0.7);
 *     mine.fill();
 * });
 * }</pre>
 *
 * @since 3.12.0
 */
public interface MineInstances {

    /**
     * Opens a mine. An id already open is closed first.
     *
     * @param id          unique among this server's mines; letters, digits and underscores
     * @param world       its world
     * @param box         the blocks that are mined
     * @param composition the blocks a reset rolls, with their weights
     * @return the open mine, answering breaks at once; its blocks are not written until a reset
     */
    @NotNull MineInstance open(@NotNull String id, @NotNull World world, @NotNull MineBox box,
                               @NotNull Map<Material, Double> composition);

    @NotNull Optional<MineInstance> get(@NotNull String id);

    /** The open instance whose box holds a spot. */
    @NotNull Optional<MineInstance> at(@NotNull Location location);

    @NotNull Collection<MineInstance> all();
}
