package net.exylia.lib.season;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Seasons a plugin runs on a clock: numbered, timed, rolled over exactly once
 * across every server that shares them, with an optional final stretch.
 *
 * <pre>{@code
 * PluginSeason seasons = Seasons.of(this, "city")
 *         .scope(NetworkGroups.scope(this, settings.share()))      // default: this server
 *         .length(() -> Duration.ofDays(settings.days()))          // zero: ends only by hand
 *         .finalStretch(() -> Duration.ofHours(24))
 *         .onFinalStretch(season -> announceFinalNight(season))     // once per season, on every server
 *         .onRollover((ended, next) -> resetMyRows(ended))          // once per season, on one server
 *         .onChange(season -> boards.season("loot", season.start(), season.end()))
 *         .start();
 * }</pre>
 *
 * <p>The clock only numbers and times seasons. What a new season clears is the
 * plugin's own business ({@code onRollover}); a whole-server wipe stays with
 * {@code /exylialib wipe @season}.
 *
 * @since 1.742.0
 */
public final class Seasons {

    private Seasons() {
    }

    /** A new clock for {@code plugin}, named {@code id} (one plugin may run several). */
    public static @NotNull Builder of(@NotNull Plugin plugin, @NotNull String id) {
        return new Builder(Objects.requireNonNull(plugin, "plugin"), Objects.requireNonNull(id, "id"));
    }

    public static final class Builder {
        private final Plugin plugin;
        private final String id;
        private String scope = "server";
        private Supplier<Duration> length = () -> Duration.ofDays(14);
        private Supplier<Duration> finalStretch = () -> Duration.ZERO;
        private Consumer<Season> onFinalStretch = season -> { };
        private BiFunction<Season, Season, CompletableFuture<?>> onRollover = (a, b) -> CompletableFuture.completedFuture(null);
        private Consumer<Season> onChange = season -> { };

        private Builder(Plugin plugin, String id) {
            this.plugin = plugin;
            this.id = id;
        }

        /** Which servers share the clock: a name every server of the group gives alike. */
        public @NotNull Builder scope(@NotNull String scope) {
            this.scope = scope.isBlank() ? "server" : scope;
            return this;
        }

        /** How long a new season lasts, read when it starts; zero or negative for no end. */
        public @NotNull Builder length(@NotNull Supplier<Duration> length) {
            this.length = length;
            return this;
        }

        /** How long before the end the final stretch starts; zero for none. */
        public @NotNull Builder finalStretch(@NotNull Supplier<Duration> finalStretch) {
            this.finalStretch = finalStretch;
            return this;
        }

        /** Runs once per season on each server, off the main thread, when the final stretch starts. */
        public @NotNull Builder onFinalStretch(@NotNull Consumer<Season> handler) {
            this.onFinalStretch = handler;
            return this;
        }

        /**
         * Runs once per ended season, on the one server that rolled it over, off the main thread.
         * The new season is already stored; a failure is logged and does not undo it.
         */
        public @NotNull Builder onRollover(@NotNull BiFunction<Season, Season, CompletableFuture<?>> handler) {
            this.onRollover = handler;
            return this;
        }

        /** Runs on every server when it first reads a season and whenever it changes, off the main thread. */
        public @NotNull Builder onChange(@NotNull Consumer<Season> handler) {
            this.onChange = handler;
            return this;
        }

        /** Builds the clock and starts reading it. */
        public @NotNull PluginSeason start() {
            String key = plugin.getName().toLowerCase(java.util.Locale.ROOT) + ":" + id + ":" + scope;
            PluginSeason season = new PluginSeason(plugin, key, length, finalStretch, onFinalStretch, onRollover, onChange);
            season.start();
            return season;
        }
    }
}
