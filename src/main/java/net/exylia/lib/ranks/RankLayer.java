package net.exylia.lib.ranks;

import net.exylia.lib.progression.Prestige;
import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A rebirth (prestige, ascension...) on top of a {@link Ladder}: climbing it starts the ladder and every layer
 * under it over, and keeps a level that scales the ladder's costs and boosts what the player earns.
 *
 * <p>The first layer of a ladder is climbed from the top rank; every next one needs
 * {@link Prestige.Layer#needs(long) climb.needs(level)} levels of the layer under it. {@code climb.multiplier}
 * is what each level adds to the player's {@link Ladder#multiplier multiplier}.
 *
 * <pre>{@code
 * RankLayer prestige = RankLayer.of("prestige", "Prestige").cost("", new BigDecimal("25000")).costGrowth(1.5);
 * RankLayer rebirth = RankLayer.of("rebirth", "Rebirth")
 *         .climb(new Prestige.Layer(10, 5, 0, 0, 0.25))   // 10 prestiges, 5 more each time, +25% each
 *         .max(20);
 * }</pre>
 *
 * @param id         unique within its ladder, stored as is
 * @param name       what players read
 * @param climb      what a climb needs from the layer under it (ignored for the first layer) and the multiplier
 * @param cost       paid on each climb, per currency id ({@code ""} for the default one)
 * @param max        the highest level; 0 for none
 * @param costGrowth every rank cost on the ladder is multiplied by this once per level of this layer; 1 for none
 * @param commands   command lines run on each climb; a bare line runs from the console, {@code %layer%},
 *                   {@code %layer_id%} and {@code %level%} are filled in
 * @since 1.775.0
 */
public record RankLayer(@NotNull String id, @NotNull String name, @NotNull Prestige.Layer climb,
                        @NotNull Map<String, BigDecimal> cost, long max, double costGrowth,
                        @NotNull List<String> commands) {

    public RankLayer {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(climb, "climb");
        name = name == null ? id : name;
        cost = Collections.unmodifiableMap(new LinkedHashMap<>(cost));
        commands = List.copyOf(commands);
        if (!(costGrowth > 0)) costGrowth = 1;
    }

    /** A free layer that needs one level of the layer under it, adds nothing to the multiplier and has no top. */
    public static @NotNull RankLayer of(@NotNull String id, @NotNull String name) {
        return new RankLayer(id, name, new Prestige.Layer(1, 0, 0, 0, 0), Map.of(), 0, 1, List.of());
    }

    public @NotNull RankLayer climb(@NotNull Prestige.Layer value) {
        return new RankLayer(id, name, value, cost, max, costGrowth, commands);
    }

    /** The same layer costing {@code amount} more of a currency per climb. */
    public @NotNull RankLayer cost(@NotNull String currency, @NotNull BigDecimal amount) {
        Map<String, BigDecimal> more = new LinkedHashMap<>(cost);
        more.merge(currency, amount, BigDecimal::add);
        return new RankLayer(id, name, climb, more, max, costGrowth, commands);
    }

    public @NotNull RankLayer max(long value) {
        return new RankLayer(id, name, climb, cost, value, costGrowth, commands);
    }

    public @NotNull RankLayer costGrowth(double value) {
        return new RankLayer(id, name, climb, cost, max, value, commands);
    }

    public @NotNull RankLayer commands(@NotNull List<String> lines) {
        return new RankLayer(id, name, climb, cost, max, costGrowth, lines);
    }
}
