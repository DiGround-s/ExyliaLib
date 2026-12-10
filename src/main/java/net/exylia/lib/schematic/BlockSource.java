package net.exylia.lib.schematic;

import org.bukkit.block.data.BlockData;
import org.jetbrains.annotations.Nullable;

/**
 * What a box should hold, block by block, for {@link PluginSchematics#fill}.
 *
 * <p>Asked off the server threads, once for every block of the box, so it reads
 * only memory and never the world: a generator's layout, a noise function, a
 * palette. The same {@code BlockData} instance may be returned for every block
 * that shares a state.
 *
 * @since 1.744.0
 */
@FunctionalInterface
public interface BlockSource {

    /**
     * The block that belongs at a world position.
     *
     * @return the block, or {@code null} to leave whatever is there
     */
    @Nullable BlockData at(int x, int y, int z);
}
