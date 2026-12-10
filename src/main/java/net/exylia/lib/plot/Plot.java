package net.exylia.lib.plot;

import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * One plot: a square of a plot world, centred in its own region file.
 *
 * <p>A snapshot: the owner and state are those of the moment it was read. Ask the
 * {@link PlotWorld} again for the current ones.
 *
 * @param world      the plot world
 * @param index      its place on the spiral, from 0 at the origin outwards
 * @param cellX      its column on the grid
 * @param cellZ      its row on the grid
 * @param owner      who owns it, or {@code null}
 * @param state      its state
 * @param lastActive when its owner last joined, epoch milliseconds
 * @since 1.748.0
 */
public record Plot(@NotNull PlotWorld world, int index, int cellX, int cellZ, @Nullable UUID owner,
                   @NotNull PlotState state, long lastActive) {

    /** The block x of the plot's centre. */
    public int centerX() {
        return cellX * world.pitch() + PlotWorld.REGION_CENTRE;
    }

    /** The block z of the plot's centre. */
    public int centerZ() {
        return cellZ * world.pitch() + PlotWorld.REGION_CENTRE;
    }

    /** The plot's centre at a height, for scheduling on its region or measuring from it. */
    public @NotNull Location center(double y) {
        World bukkit = world.world();
        return new Location(bukkit, centerX() + 0.5, y, centerZ() + 0.5);
    }

    /** Whether a block column belongs to this plot's cell. */
    public boolean contains(int blockX, int blockZ) {
        return world.cellX(blockX) == cellX && world.cellZ(blockZ) == cellZ;
    }

    /** The plot as it is with another owner and state. */
    @NotNull Plot with(@Nullable UUID newOwner, @NotNull PlotState newState, long active) {
        return new Plot(world, index, cellX, cellZ, newOwner, newState, active);
    }
}
