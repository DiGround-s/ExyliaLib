package net.exylia.lib.api.capture;

import org.jetbrains.annotations.NotNull;

/**
 * A box in a world, given by two block corners that are both inside it.
 *
 * <p>The corners may come in any order: {@code (0, 64, 0)} to {@code (4, 68, 4)}
 * is a five-block cube, the same as the reverse.
 *
 * @param world the world's name
 * @param x1    one corner's block x
 * @param y1    one corner's block y
 * @param z1    one corner's block z
 * @param x2    the other corner's block x
 * @param y2    the other corner's block y
 * @param z2    the other corner's block z
 * @since 3.16.0
 */
public record CaptureBox(@NotNull String world,
                         int x1, int y1, int z1,
                         int x2, int y2, int z2) {
}
