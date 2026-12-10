package net.exylia.lib.elimination;

import net.exylia.lib.database.Column;
import net.exylia.lib.database.DataKind;
import net.exylia.lib.database.Id;
import net.exylia.lib.database.Index;
import net.exylia.lib.database.Owner;
import net.exylia.lib.database.Table;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.UUID;

/**
 * One player kept out of one plugin's game: a deathban, a LifeSteal elimination, a hardcore loss.
 *
 * @param id       {@code <scope>:<player>}, so a player has at most one per plugin and scope
 * @param scope    the plugin name plus its network scope, so two modes or groups never share a ban
 * @param player   who is out
 * @param name     their name when it happened, for lists
 * @param at       when it started, epoch milliseconds
 * @param until    when it ends, epoch milliseconds; {@code 0} is permanent
 * @param reason   free text the plugin shows (a death message, a killer's name)
 * @param by       who or what did it, for staff lists
 * @since 1.752.0
 */
@Table(value = "exylia_eliminations", data = DataKind.PROGRESS)
@Index(columns = {"scope"})
public record Elimination(
        @Id(length = 128) String id,
        @Column(length = 96) String scope,
        @Owner @Column UUID player,
        @Column(length = 32) String name,
        @Column long at,
        @Column long until,
        @Column(length = 256) String reason,
        @Column(length = 64) String by) {

    public boolean permanent() {
        return until <= 0;
    }

    /** Whether it still holds at {@code now}. */
    public boolean active(long now) {
        return permanent() || until > now;
    }

    /** What is left of it; {@link Duration#ZERO} once over, and for a permanent one. */
    public @NotNull Duration remaining(long now) {
        return permanent() ? Duration.ZERO : Duration.ofMillis(Math.max(0, until - now));
    }
}
