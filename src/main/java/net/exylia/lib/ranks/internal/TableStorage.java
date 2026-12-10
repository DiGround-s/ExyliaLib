package net.exylia.lib.ranks.internal;

import net.exylia.lib.database.Databases;
import net.exylia.lib.database.PluginDatabase;
import net.exylia.lib.database.Repository;
import net.exylia.lib.ranks.RankState;
import net.exylia.lib.ranks.RankStorage;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** {@link RankStorage#table}: one {@link RankRow} per player and ladder. */
@ApiStatus.Internal
public final class TableStorage implements RankStorage {

    private final PluginDatabase database;
    private final Repository<RankRow> rows;
    private final String ladder;

    public TableStorage(Plugin plugin, String ladder) {
        this.database = Databases.of(plugin);
        this.rows = database.repository(RankRow.class);
        this.ladder = ladder;
    }

    private String key(UUID player) {
        return player + ":" + ladder;
    }

    private RankRow row(UUID player, RankState state) {
        return new RankRow(key(player), player.toString(), ladder, encode(state));
    }

    /** {@code rank|layers}: a rank id never holds a bar, and layers never do. */
    public static String encode(RankState state) {
        return state.rank() + "|" + state.layersText();
    }

    public static RankState decode(String text) {
        if (text == null || text.isEmpty()) return RankState.EMPTY;
        int bar = text.indexOf('|');
        if (bar < 0) return new RankState(text, java.util.Map.of());
        return new RankState(text.substring(0, bar), RankState.parseLayers(text.substring(bar + 1)));
    }

    @Override
    public @NotNull CompletableFuture<RankState> load(@NotNull UUID player) {
        return rows.find(key(player)).thenApply(found -> found.map(row -> decode(row.state())).orElse(RankState.EMPTY));
    }

    @Override
    public @NotNull CompletableFuture<Boolean> replace(@NotNull UUID player, @NotNull RankState expected,
                                                       @NotNull RankState changed) {
        // updateIf never creates a row: a player who never ranked up gets one holding what was expected,
        // which an existing row ignores.
        return rows.insertIfAbsent(row(player, RankState.EMPTY))
                .thenCompose(created -> rows.updateIf(row(player, changed), "state", encode(expected)));
    }

    @Override
    public @NotNull CompletableFuture<Void> set(@NotNull UUID player, @NotNull RankState state) {
        return rows.save(row(player, state));
    }

    @Override
    public @NotNull AutoCloseable watch(@NotNull Consumer<UUID> changed) {
        var subscription = database.onRemoteChange(RankRow.class, change -> {
            if (change.wholeTable() || change.id() == null) {
                changed.accept(null);
                return;
            }
            String id = String.valueOf(change.id());
            if (!id.endsWith(":" + ladder)) return;
            try {
                changed.accept(UUID.fromString(id.substring(0, id.indexOf(':'))));
            } catch (IllegalArgumentException notOurs) {
                // Not a row this storage wrote.
            }
        });
        return subscription::close;
    }
}
