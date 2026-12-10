package net.exylia.lib.api.warzone;

import net.exylia.lib.api.ExyliaAPI;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Supply drops and ore regeneration in ExyliaWarzone.
 *
 * <pre>{@code
 * ExyliaAPI.get(WarzoneService.class).ifPresent(wz -> wz.startDrop(null, null));
 * }</pre>
 *
 * <p>Registered with Bukkit's {@link org.bukkit.plugin.ServicesManager} when
 * ExyliaWarzone enables. Reach it through {@link ExyliaAPI#get(Class)}.
 *
 * @since 3.17.0
 */
public interface WarzoneService {

    /**
     * Starts a supply drop now.
     *
     * @param tierId which tier, or {@code null} for one rolled by weight
     * @param at     the block it lands on, or {@code null} for a random spot in
     *               one of the warzone's envoy areas
     * @return completes with whether a drop started ({@code false} for an unknown
     *         tier, no envoy area, too many drops running or the module off)
     */
    @NotNull CompletableFuture<Boolean> startDrop(@Nullable String tierId, @Nullable Location at);

    /**
     * Defines a box that refills its mined blocks on an interval.
     *
     * <p>Idempotent by {@code (owner, id)}: the same definition again changes
     * nothing, a different one replaces the old. Zones live in memory, so the
     * owner defines them again each time it enables. Every {@code interval}, and
     * only while no player stands inside, each block of the box that was solid when
     * the zone was first seen and is air now becomes a material picked by weight.
     * Chunks that are not loaded wait for their turn.
     *
     * @param owner       the calling plugin's name
     * @param id          the zone's id, unique within the owner
     * @param oreWeights  materials (blocks) and their relative weights, at least one
     * @param interval    time between refills, at least one second
     * @return {@code true} when the zone is defined, {@code false} for an invalid
     *         argument
     */
    boolean defineRegenZone(@NotNull String owner, @NotNull String id, @NotNull World world,
                            int x1, int y1, int z1, int x2, int y2, int z2,
                            @NotNull Map<Material, Integer> oreWeights, @NotNull Duration interval);

    /**
     * Removes a zone defined by {@code owner}.
     *
     * @return {@code true} when it existed
     */
    boolean removeRegenZone(@NotNull String owner, @NotNull String id);
}
