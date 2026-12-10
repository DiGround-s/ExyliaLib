package net.exylia.lib.mappack;

import com.google.gson.JsonObject;
import net.exylia.lib.schematic.PluginSchematics;
import net.exylia.lib.schematic.SchematicResult;
import net.exylia.lib.schematic.Schematics;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.util.world.Worlds;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * Ready-made maps carried inside plugin jars, installed by themselves.
 *
 * <p>A jar carries {@code <root>pack.yml} and {@code <root>maps/<map>.schem}
 * plus {@code <map>.json} (see {@link MapPack}). Each map not installed before
 * is pasted into its own slot of one void world, and the consumer turns the
 * pasted map into whatever it plays on (an event configuration, an arena
 * template). What was installed is remembered in a state file, so a map an
 * admin deleted is not brought back.
 *
 * <pre>{@code
 * MapPacks packs = MapPacks.of(this)
 *         .root("exylia-bedwars-pack/")                     // where packs live in jars
 *         .world("bedwars_maps", Key.key("exyliabedwars", "maps"))
 *         .installer(map -> {                                // global thread
 *             arenas.register(templateOf(map));
 *             return CompletableFuture.completedFuture(true);
 *         })
 *         .build();
 *
 * // Once the server has loaded:
 * packs.install(null, false).thenAccept(report ->
 *         getLogger().info(report.installed().size() + " maps installed"));
 * packs.installed().forEach(map -> arenas.register(templateOf(map)));   // every start
 * }</pre>
 *
 * <h2>Threads</h2>
 * Installs run one at a time, off the server threads, except the installer,
 * which is called on the global thread (the main thread on Paper). Every
 * future completes; a failing map is reported and the next one still runs.
 *
 * @since 1.745.0
 */
public final class MapPacks {

    private final Plugin plugin;
    private final String root;
    private final boolean ownJarOnly;
    private final File stateFile;
    private final String worldName;
    private final Key worldKey;
    private final int spacing;
    private final int baseY;
    private final BiFunction<MapPack, String, List<String>> ids;
    private final Predicate<String> exists;
    private final Function<PackedMap, CompletableFuture<Boolean>> installer;
    private final PluginSchematics schematics;
    private final YamlConfiguration state;
    private CompletableFuture<?> queue = CompletableFuture.completedFuture(null);

    private MapPacks(Builder builder) {
        this.plugin = builder.plugin;
        this.root = builder.root;
        this.ownJarOnly = builder.ownJarOnly;
        this.stateFile = new File(plugin.getDataFolder(), builder.stateFile);
        this.worldName = builder.worldName;
        this.worldKey = builder.worldKey;
        this.spacing = builder.spacing;
        this.baseY = builder.baseY;
        this.ids = builder.ids;
        this.exists = builder.exists;
        this.installer = builder.installer;
        this.schematics = Schematics.of(plugin);
        this.state = YamlConfiguration.loadConfiguration(stateFile);
    }

    /**
     * Starts describing where a plugin's map packs live and how they install.
     *
     * @param plugin the consumer: owns the state file, the schematics and the world
     * @return a builder
     */
    public static @NotNull Builder of(@NotNull Plugin plugin) {
        return new Builder(plugin);
    }

    /** What one {@link #install} run did. */
    public record Report(@NotNull List<String> installed, @NotNull Map<String, String> failed) {

        /** Ids attempted: installed and failed. */
        public int attempted() {
            return installed.size() + failed.size();
        }
    }

    // ------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------

    /** Every pack found: this plugin's own, or every enabled plugin's, per the builder. */
    public @NotNull List<MapPack> packs() {
        List<MapPack> found = new ArrayList<>();
        for (Plugin candidate : ownJarOnly ? List.of(plugin) : List.of(Bukkit.getPluginManager().getPlugins())) {
            if (!candidate.isEnabled() && candidate != plugin) {
                continue;
            }
            try (InputStream in = candidate.getResource(root + "pack.yml")) {
                if (in != null) {
                    found.add(new MapPack(candidate, root, YamlConfiguration.loadConfiguration(
                            new InputStreamReader(in, StandardCharsets.UTF_8))));
                }
            } catch (IOException | RuntimeException failure) {
                plugin.getLogger().log(Level.WARNING, "Map pack in " + candidate.getName() + " could not be read", failure);
            }
        }
        return found;
    }

    /** The install ids every pack offers, in install order. */
    public @NotNull List<String> ids() {
        List<String> all = new ArrayList<>();
        for (MapPack pack : packs()) {
            for (String map : pack.maps()) {
                all.addAll(ids.apply(pack, map));
            }
        }
        return all;
    }

    /**
     * The ids an {@link #install} with the same arguments would install.
     *
     * @param only    one id, or {@code null} for every map
     * @param replace whether ids installed before are installed again
     * @return the ids, in install order
     */
    public @NotNull List<String> pending(@Nullable String only, boolean replace) {
        List<String> out = new ArrayList<>();
        for (Job job : jobs(packs(), only, replace)) {
            out.add(job.id);
        }
        return out;
    }

    /** Whether an id was installed and recorded. */
    public synchronized boolean isInstalled(@NotNull String id) {
        return state.isConfigurationSection("installed." + id);
    }

    /** Whether any map was ever installed: the world is worth loading even when every pack is gone. */
    public synchronized boolean anyInstalled() {
        return state.isConfigurationSection("installed");
    }

    /**
     * Every recorded map whose pack is still present, as it stands in the
     * world: what a consumer registers again on each start. The world must be
     * loaded ({@link #world()}).
     */
    public @NotNull List<PackedMap> installed() {
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return List.of();
        }
        List<PackedMap> out = new ArrayList<>();
        for (MapPack pack : packs()) {
            for (String map : pack.maps()) {
                for (String id : ids.apply(pack, map)) {
                    if (!isInstalled(id)) {
                        continue;
                    }
                    try {
                        out.add(new PackedMap(pack, map, id, schematicName(map), origin(world, slot(id)), pack.meta(map)));
                    } catch (IOException failure) {
                        plugin.getLogger().log(Level.WARNING, "Installed map '" + id + "' could not be read", failure);
                    }
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Installing
    // ------------------------------------------------------------------

    /** Loads (or creates) the void world maps are pasted into, with quiet rules; completes with {@code null} when it cannot. */
    public @NotNull CompletableFuture<World> world() {
        return Worlds.persistentVoid(plugin, worldKey, worldName).thenCompose(world -> {
            if (world == null) {
                plugin.getLogger().severe("Map pack world '" + worldName + "' could not be loaded");
                return CompletableFuture.completedFuture(null);
            }
            CompletableFuture<World> ready = new CompletableFuture<>();
            Tasks.of(plugin).execute(() -> {
                quietRules(world);
                ready.complete(world);
            });
            return ready;
        });
    }

    /**
     * Installs maps: pastes each into its slot, hands it to the installer, and
     * records it when the installer says it worked.
     *
     * @param only    one id, or {@code null} for every map
     * @param replace whether ids installed before (or that {@code exists} knows) are pasted and handed over again
     * @return what was installed and what failed, with the reason
     */
    public synchronized @NotNull CompletableFuture<Report> install(@Nullable String only, boolean replace) {
        List<String> installed = new ArrayList<>();
        Map<String, String> failed = new LinkedHashMap<>();
        CompletableFuture<Report> report = new CompletableFuture<>();
        // The jobs are worked out once the run before has finished, so two
        // runs queued back to back never install the same map twice.
        queue = queue.handle((ignored, failure) -> null).thenCompose(ignored -> {
            List<Job> jobs = jobs(packs(), only, replace);
            if (jobs.isEmpty()) {
                return CompletableFuture.completedFuture(null);
            }
            return world().thenCompose(world -> {
                if (world == null) {
                    for (Job job : jobs) {
                        failed.put(job.id, "the world '" + worldName + "' could not be loaded");
                    }
                    return CompletableFuture.completedFuture(null);
                }
                CompletableFuture<?> chain = CompletableFuture.completedFuture(null);
                for (Job job : jobs) {
                    chain = chain.thenCompose(ignored2 -> installOne(world, job).handle((ok, failure) -> {
                        if (failure == null && Boolean.TRUE.equals(ok)) {
                            installed.add(job.id);
                        } else {
                            String why = failure == null ? "the installer refused it"
                                    : String.valueOf(rootCause(failure).getMessage());
                            failed.put(job.id, why);
                            plugin.getLogger().warning("Map '" + job.id + "' failed to install: " + why);
                        }
                        return null;
                    }));
                }
                return chain;
            });
        }).whenComplete((ignored, failure) -> report.complete(new Report(List.copyOf(installed), Map.copyOf(failed))));
        return report;
    }

    private CompletableFuture<Boolean> installOne(World world, Job job) {
        String schematic = schematicName(job.map);
        JsonObject meta;
        try {
            meta = job.pack.meta(job.map);
            Path temp = Files.createTempFile("exylia-pack-", ".schem");
            try (InputStream in = job.pack.schematic(job.map)) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
                schematics.install(schematic, temp);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException | RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        Location origin = origin(world, slot(job.id));
        return schematics.paste(schematic, origin).thenCompose((SchematicResult pasted) -> {
            if (!pasted.isSuccess()) {
                return CompletableFuture.failedFuture(new IllegalStateException("paste: " + pasted.outcome()));
            }
            PackedMap map = new PackedMap(job.pack, job.map, job.id, schematic, origin, meta);
            CompletableFuture<Boolean> handed = new CompletableFuture<>();
            Tasks.of(plugin).run(() -> {
                try {
                    installer.apply(map).whenComplete((ok, failure) -> {
                        if (failure != null) {
                            handed.completeExceptionally(failure);
                            return;
                        }
                        if (Boolean.TRUE.equals(ok)) {
                            record(job);
                        }
                        handed.complete(ok);
                    });
                } catch (RuntimeException failure) {
                    handed.completeExceptionally(failure);
                }
            });
            return handed;
        });
    }

    // ------------------------------------------------------------------
    // State
    // ------------------------------------------------------------------

    List<Job> jobs(List<MapPack> packs, @Nullable String only, boolean replace) {
        List<Job> jobs = new ArrayList<>();
        for (MapPack pack : packs) {
            for (String map : pack.maps()) {
                for (String id : ids.apply(pack, map)) {
                    if (only != null && !only.equalsIgnoreCase(id)) {
                        continue;
                    }
                    if (!replace && (isInstalled(id) || exists.test(id))) {
                        continue;
                    }
                    jobs.add(new Job(pack, map, id));
                }
            }
        }
        return jobs;
    }

    /** The slot an id is pasted into: kept once given, so a reinstall lands on the same place. */
    synchronized int slot(String id) {
        String path = "installed." + id + ".slot";
        if (state.isInt(path)) {
            return state.getInt(path);
        }
        int slot = state.getInt("next-slot", 0);
        state.set("next-slot", slot + 1);
        state.set(path, slot);
        save();
        return slot;
    }

    private synchronized void record(Job job) {
        state.set("installed." + job.id + ".pack", job.pack.id());
        state.set("installed." + job.id + ".map", job.map);
        save();
    }

    private void save() {
        try {
            state.save(stateFile);
        } catch (IOException failure) {
            plugin.getLogger().log(Level.SEVERE, "Could not save " + stateFile.getName(), failure);
        }
    }

    private Location origin(World world, int slot) {
        return new Location(world, (double) slot * spacing, baseY, 0);
    }

    private static String schematicName(String map) {
        return "pack_" + map;
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause;
    }

    /**
     * The rules of a world that only holds maps: no mobs, weather, fire,
     * griefing or time passing, nothing kept loaded around its spawn.
     *
     * @param world the world
     */
    public static void quietRules(@NotNull World world) {
        @SuppressWarnings("unchecked")
        GameRule<Integer> spawnRadius = (GameRule<Integer>) GameRule.getByName("spawnChunkRadius");
        if (spawnRadius != null) {
            world.setGameRule(spawnRadius, 0);
        }
        world.setDifficulty(Difficulty.NORMAL);
        world.setSpawnFlags(false, false);
        world.setTime(6000);
        world.setStorm(false);
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setGameRule(GameRule.DO_FIRE_TICK, false);
        world.setGameRule(GameRule.MOB_GRIEFING, false);
        world.setGameRule(GameRule.RANDOM_TICK_SPEED, 0);
        world.setGameRule(GameRule.DO_INSOMNIA, false);
        world.setGameRule(GameRule.DO_PATROL_SPAWNING, false);
        world.setGameRule(GameRule.DO_TRADER_SPAWNING, false);
        world.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
        world.setGameRule(GameRule.SHOW_DEATH_MESSAGES, false);
    }

    record Job(MapPack pack, String map, String id) {
    }

    /** Describes a plugin's map packs; {@link #root}, {@link #world} and {@link #installer} are required. */
    public static final class Builder {

        private final Plugin plugin;
        private String root;
        private boolean ownJarOnly;
        private String stateFile = "map-packs.yml";
        private String worldName;
        private Key worldKey;
        private int spacing = 512;
        private int baseY = 64;
        private BiFunction<MapPack, String, List<String>> ids = (pack, map) -> List.of(map);
        private Predicate<String> exists = id -> false;
        private Function<PackedMap, CompletableFuture<Boolean>> installer;

        private Builder(Plugin plugin) {
            this.plugin = Objects.requireNonNull(plugin, "plugin");
        }

        /** The folder inside jars that holds {@code pack.yml} and {@code maps/}; a trailing {@code /} is added. */
        public @NotNull Builder root(@NotNull String root) {
            this.root = root.endsWith("/") ? root : root + "/";
            return this;
        }

        /** Read packs from this plugin's own jar only, not from every enabled plugin (the default). */
        public @NotNull Builder ownJarOnly() {
            this.ownJarOnly = true;
            return this;
        }

        /** The state file in the plugin's data folder; {@code map-packs.yml} by default. */
        public @NotNull Builder stateFile(@NotNull String fileName) {
            this.stateFile = Objects.requireNonNull(fileName, "fileName");
            return this;
        }

        /** The void world maps are pasted into, loaded or created through lib {@code Worlds}. */
        public @NotNull Builder world(@NotNull String name, @NotNull Key key) {
            this.worldName = Objects.requireNonNull(name, "name");
            this.worldKey = Objects.requireNonNull(key, "key");
            return this;
        }

        /** Blocks between two slots along X (512 by default) and the paste height (64). */
        public @NotNull Builder layout(int spacing, int baseY) {
            if (spacing < 16) {
                throw new IllegalArgumentException("spacing must be at least 16");
            }
            this.spacing = spacing;
            this.baseY = baseY;
            return this;
        }

        /** The install ids one map gives (a map and its team variant, say); the map name alone by default. */
        public @NotNull Builder ids(@NotNull BiFunction<MapPack, String, List<String>> ids) {
            this.ids = Objects.requireNonNull(ids, "ids");
            return this;
        }

        /** Ids the plugin already has on its own, skipped unless replacing; none by default. */
        public @NotNull Builder exists(@NotNull Predicate<String> exists) {
            this.exists = Objects.requireNonNull(exists, "exists");
            return this;
        }

        /**
         * Turns a pasted map into what the plugin plays on. Called on the
         * global thread; complete with {@code true} to record the map as
         * installed, {@code false} or exceptionally to report it failed.
         */
        public @NotNull Builder installer(@NotNull Function<PackedMap, CompletableFuture<Boolean>> installer) {
            this.installer = Objects.requireNonNull(installer, "installer");
            return this;
        }

        /** The packs, ready to install. */
        public @NotNull MapPacks build() {
            if (root == null || worldName == null || installer == null) {
                throw new IllegalStateException("root, world and installer are required");
            }
            return new MapPacks(this);
        }
    }
}
