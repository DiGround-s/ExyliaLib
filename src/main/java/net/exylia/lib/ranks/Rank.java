package net.exylia.lib.ranks;

import net.exylia.lib.util.reward.RewardEntry;
import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One rung of a {@link Ladder}.
 *
 * <pre>{@code
 * Rank knight = Rank.of("knight", "{highlight}Knight")
 *         .cost("", new BigDecimal("25000"))          // "" is the default currency
 *         .cost("gems", BigDecimal.TEN)
 *         .require(Requirement.permission("ranks.knight"))
 *         .commands(List.of("lp user %player_name% parent set knight"))
 *         .rewards(List.of(RewardEntry.item(snapshot).build()));
 * }</pre>
 *
 * @param id           unique within its ladder, stored as is
 * @param name         what players read, with palette tokens
 * @param cost         what reaching it takes, per currency id ({@code ""} for the default one), before layer growth
 * @param requirements what it asks for besides the cost
 * @param commands     command lines run on reaching it; a bare line runs from the console, and {@code %rank%},
 *                     {@code %rank_id%} and {@code %ladder%} are filled in
 * @param rewards      handed over through the plugin's {@code Rewards}, so a full inventory follows its overflow policy
 * @param auto         whether the ladder takes it by itself once it is affordable and met
 * @since 1.775.0
 */
public record Rank(@NotNull String id, @NotNull String name, @NotNull Map<String, BigDecimal> cost,
                   @NotNull List<Requirement> requirements, @NotNull List<String> commands,
                   @NotNull List<RewardEntry> rewards, boolean auto) {

    public Rank {
        Objects.requireNonNull(id, "id");
        name = name == null ? id : name;
        cost = Collections.unmodifiableMap(new LinkedHashMap<>(cost));
        requirements = List.copyOf(requirements);
        commands = List.copyOf(commands);
        rewards = List.copyOf(rewards);
    }

    /** A free rank with nothing to meet and nothing paid out. */
    public static @NotNull Rank of(@NotNull String id, @NotNull String name) {
        return new Rank(id, name, Map.of(), List.of(), List.of(), List.of(), false);
    }

    /** The same rank costing {@code amount} more of a currency ({@code ""} for the default one). */
    public @NotNull Rank cost(@NotNull String currency, @NotNull BigDecimal amount) {
        Map<String, BigDecimal> more = new LinkedHashMap<>(cost);
        more.merge(currency, amount, BigDecimal::add);
        return new Rank(id, name, more, requirements, commands, rewards, auto);
    }

    /** The same rank asking for one more thing. */
    public @NotNull Rank require(@NotNull Requirement requirement) {
        List<Requirement> more = new ArrayList<>(requirements);
        more.add(requirement);
        return new Rank(id, name, cost, more, commands, rewards, auto);
    }

    public @NotNull Rank commands(@NotNull List<String> lines) {
        return new Rank(id, name, cost, requirements, lines, rewards, auto);
    }

    public @NotNull Rank rewards(@NotNull List<RewardEntry> entries) {
        return new Rank(id, name, cost, requirements, commands, entries, auto);
    }

    public @NotNull Rank auto(boolean value) {
        return new Rank(id, name, cost, requirements, commands, rewards, value);
    }
}
