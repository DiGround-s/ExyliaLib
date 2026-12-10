package net.exylia.lib.ranks;

import net.exylia.lib.util.Condition;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * Something a rank asks for besides its cost: a permission, a placeholder condition, a playtime the plugin reads.
 *
 * <p>Asked on the player's thread, before anything is charged. Money is never a requirement here: put it in
 * {@link Rank#cost()}, which is checked and taken in one go.
 *
 * <pre>{@code
 * Rank.of("knight", "Knight")
 *         .require(Requirement.permission("ranks.knight"))
 *         .require(Requirement.condition("%statistic_mine_block% >= 500"))
 *         .require(player -> playtime.online(player.getUniqueId()) >= HOURS_10);
 * }</pre>
 *
 * @since 1.775.0
 */
@FunctionalInterface
public interface Requirement {

    /** Whether the player meets it now. */
    boolean met(@NotNull Player player);

    /** The player holds a permission. */
    static @NotNull Requirement permission(@NotNull String node) {
        return player -> player.hasPermission(node);
    }

    /**
     * A placeholder condition such as {@code %player_level% >= 30}, read by {@link Condition}; one that cannot be
     * read is not met.
     */
    static @NotNull Requirement condition(@NotNull String text) {
        Condition condition = Condition.parse(text);
        return player -> condition.test(player, false);
    }
}
