package net.exylia.lib.plot;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Worlds of plots, one per player: private mines, islands, bases.
 *
 * <pre>{@code
 * Plots.define(plugin, "mines")
 *         .world("exylia_mines")
 *         .pitch(1024)
 *         .pool(16, plot -> themes.paste(plot, "quarry"))
 *         .onActive(plot -> mines.open(plot))
 *         .onDormant(plot -> mines.close(plot))
 *         .start()
 *         .thenAccept(world -> this.plots = world);
 *
 * plots.claim(player.getUniqueId()).thenAccept(plot -> teleport(player, plot));
 * }</pre>
 *
 * <p>Each plot is centred in its own region file, {@value PlotWorld#REGION_CENTRE} blocks from its
 * corner, with {@code pitch} blocks between centres: at the default 1,024 a plot writes one region
 * file and leaves the other three of its square untouched, which keeps Folia from ever merging two
 * plots into one region and makes dropping a plot's contents deleting one file. Plots are numbered
 * along a square spiral from the origin, so a plot's place is a formula of its number and two
 * owners can never be handed the same spot.
 *
 * <p>A warm pool of prepared plots waits for new owners, refilled in the background while the
 * server's tick time is under a limit; a claim with an empty pool prepares a plot on the spot.
 * A plot is <em>active</em> while somebody is inside and <em>dormant</em> a while after the last
 * one leaves. An owner away longer than {@link Builder#archiveAfter} is archived: their plot's
 * region file is deleted at the next start (on Paper; on Folia the Worlds plugin loads the world
 * before any plugin, so the files stay) and {@link PlotWorld#needsRebuild} tells the plugin to
 * build it again when they come back. A player reset ({@code Wipes}) releases their plot.
 *
 * @since 1.748.0
 */
public final class Plots {

    private Plots() {
    }

    /**
     * Starts describing a plot world.
     *
     * @param plugin the plugin that owns it, whose database keeps its plots
     * @param id     its id, unique within the plugin: {@code mines}
     * @return the builder
     */
    public static @NotNull Builder define(@NotNull Plugin plugin, @NotNull String id) {
        return new Builder(plugin, id);
    }

    /** How a plot world is laid out and kept. */
    public static final class Builder {

        final Plugin plugin;
        final String id;
        String world;
        int pitch = 1024;
        int viewDistance = 8;
        int simulationDistance = 4;
        Duration dormantAfter = Duration.ofSeconds(60);
        Duration archiveAfter = Duration.ofDays(45);
        int poolSize;
        @Nullable PlotPreparer preparer;
        double poolMspt = 40;
        int preparing = 1;
        @Nullable String scope = "server";
        Consumer<Plot> onActive = plot -> { };
        Consumer<Plot> onDormant = plot -> { };
        Consumer<Plot> onReleased = plot -> { };

        private Builder(Plugin plugin, String id) {
            this.plugin = Objects.requireNonNull(plugin, "plugin");
            this.id = Objects.requireNonNull(id, "id");
            this.world = id;
        }

        /** The world's folder and name; the plot world's id by default. */
        public @NotNull Builder world(@NotNull String name) {
            this.world = name;
            return this;
        }

        /** Blocks between plot centres: a multiple of 512, 1,024 by default. */
        public @NotNull Builder pitch(int pitch) {
            if (pitch < 512 || pitch % 512 != 0) throw new IllegalArgumentException("pitch must be a multiple of 512");
            this.pitch = pitch;
            return this;
        }

        /** The world's view and simulation distance, in chunks: 8 and 4 by default. */
        public @NotNull Builder distances(int view, int simulation) {
            this.viewDistance = view;
            this.simulationDistance = simulation;
            return this;
        }

        /** How long a plot stays active after its last visitor leaves: 60 seconds by default. */
        public @NotNull Builder dormantAfter(@NotNull Duration after) {
            this.dormantAfter = after;
            return this;
        }

        /** How long an owner may be away before their plot is archived; zero never archives. 45 days by default. */
        public @NotNull Builder archiveAfter(@NotNull Duration after) {
            this.archiveAfter = after;
            return this;
        }

        /** Keeps this many plots prepared for new owners. */
        public @NotNull Builder pool(int size, @NotNull PlotPreparer preparer) {
            this.poolSize = Math.max(0, size);
            this.preparer = preparer;
            return this;
        }

        /** The average tick time above which the pool waits, in milliseconds: 40 by default. */
        public @NotNull Builder poolMspt(double mspt) {
            this.poolMspt = mspt;
            return this;
        }

        /** How many plots the pool prepares at once: 1 by default. */
        public @NotNull Builder concurrentPreparations(int count) {
            this.preparing = Math.max(1, count);
            return this;
        }

        /**
         * Which servers share the plot table, as {@code NetworkGroups.scope} reads it: {@code server}
         * (by default, since every server has its own world), or a group for servers sharing one.
         */
        public @NotNull Builder scope(@Nullable String scope) {
            this.scope = scope;
            return this;
        }

        /** Runs on the plot's region when somebody enters a plot nobody was in. */
        public @NotNull Builder onActive(@NotNull Consumer<Plot> hook) {
            this.onActive = hook;
            return this;
        }

        /** Runs on the plot's region once the plot has been empty for {@link #dormantAfter}. */
        public @NotNull Builder onDormant(@NotNull Consumer<Plot> hook) {
            this.onDormant = hook;
            return this;
        }

        /** Runs when a plot loses its owner, before it goes back to the pool. */
        public @NotNull Builder onReleased(@NotNull Consumer<Plot> hook) {
            this.onReleased = hook;
            return this;
        }

        /**
         * Loads the plot table, drops the files of archived and released plots, loads the world and
         * starts the pool.
         *
         * @return the plot world, or a failed future when the world could not be loaded
         */
        public @NotNull CompletableFuture<PlotWorld> start() {
            return new PlotWorld(this).start();
        }
    }
}
