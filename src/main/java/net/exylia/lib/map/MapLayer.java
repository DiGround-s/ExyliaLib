package net.exylia.lib.map;

import org.jetbrains.annotations.NotNull;

import java.util.Set;

/**
 * A named set of areas on every installed web map (BlueMap, Dynmap). Does nothing when none is installed.
 *
 * @since 1.762.0
 */
public interface MapLayer {

    /** Draws an area, or redraws it where it already is. */
    void put(@NotNull MapArea area);

    void remove(@NotNull String id);

    /** Removes every area whose id is not in {@code ids}. */
    void retain(@NotNull Set<String> ids);

    void clear();
}
