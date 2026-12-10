package net.exylia.lib.ranks;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;

/**
 * Where one player stands on one {@link Ladder}: the rank they hold and the level of every layer.
 *
 * <p>Immutable, compared by value: storage compares the state it read with the one stored before writing.
 *
 * @param rank   the rank's id; empty while they hold none
 * @param layers each layer's level by id; a level of 0 is left out
 * @since 1.775.0
 */
public record RankState(@NotNull String rank, @NotNull Map<String, Long> layers) {

    /** No rank and no layers: a player who never ranked up. */
    public static final RankState EMPTY = new RankState("", Map.of());

    public RankState {
        rank = rank == null ? "" : rank.trim();
        TreeMap<String, Long> kept = new TreeMap<>();
        if (layers != null) layers.forEach((id, level) -> {
            if (id != null && !id.isBlank() && level != null && level > 0) kept.put(id.trim(), level);
        });
        layers = Collections.unmodifiableMap(kept);
    }

    public boolean hasRank() {
        return !rank.isEmpty();
    }

    /** A layer's level; 0 when they never climbed it. */
    public long level(@NotNull String layer) {
        return layers.getOrDefault(layer, 0L);
    }

    public @NotNull RankState withRank(@Nullable String id) {
        return new RankState(id, layers);
    }

    public @NotNull RankState withLevel(@NotNull String layer, long level) {
        TreeMap<String, Long> changed = new TreeMap<>(layers);
        changed.put(layer, level);
        return new RankState(rank, changed);
    }

    /** The layers as one line, {@code prestige=2,rebirth=1}; empty for none. For storage. */
    public @NotNull String layersText() {
        StringJoiner out = new StringJoiner(",");
        layers.forEach((id, level) -> out.add(id + "=" + level));
        return out.toString();
    }

    /** Reads {@link #layersText()} back; anything unreadable is left out. */
    public static @NotNull Map<String, Long> parseLayers(@Nullable String text) {
        TreeMap<String, Long> out = new TreeMap<>();
        if (text == null || text.isBlank()) return out;
        for (String part : text.split(",")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            try {
                out.put(part.substring(0, eq).trim(), Long.parseLong(part.substring(eq + 1).trim()));
            } catch (NumberFormatException ignored) {
                // A hand-edited row: skip the entry rather than lose the rest.
            }
        }
        return out;
    }
}
