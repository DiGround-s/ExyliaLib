package net.exylia.lib.api.mines;

import org.bukkit.Material;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * A read-only snapshot of one mine configured in ExyliaMines, taken when it was asked for.
 *
 * <p>Ask {@link MinesService#mines()} again for fresh numbers: a view never changes. It is cheap
 * to build, so a leaderboard or hologram may do it every second.
 *
 * @param id               the mine's id
 * @param displayName      the name as the administrator wrote it, with the server's palette tokens
 *                         and MiniMessage tags unparsed; the id when none was set
 * @param world            the mine's world, {@code null} while that world is not loaded
 * @param box              the smallest box of block positions that holds the mine; a mine cut to a
 *                         sphere or cylinder fills only part of it, see {@code volume}
 * @param composition      what a refill rolls, as percentages of the mine; unmodifiable
 * @param mined            blocks broken since the last refill
 * @param volume           blocks the mine holds
 * @param resetting        whether a refill is being written now
 * @param secondsUntilReset seconds until the mine refills as a whole, {@code -1} when it does not
 *                         (see {@link MinesService#secondsUntilReset(String)})
 * @since 3.18.0
 */
public record MineView(@NotNull String id,
                       @NotNull String displayName,
                       @Nullable World world,
                       @NotNull MineBox box,
                       @NotNull Map<Material, Double> composition,
                       long mined,
                       long volume,
                       boolean resetting,
                       long secondsUntilReset) {
}
