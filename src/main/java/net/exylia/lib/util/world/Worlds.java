package net.exylia.lib.util.world;

import net.exylia.lib.util.world.internal.WorldsBackend;
import net.exylia.lib.util.world.internal.WorldsBackendDetector;
import net.kyori.adventure.key.Key;
import net.exylia.lib.platform.Platform;
import net.exylia.lib.task.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;
import net.kyori.adventure.util.TriState;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.GameRule;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import java.util.logging.Logger;

/**
 * Entry point of the world module: creating and deleting worlds through the
 * Worlds plugin (net.thenextlvl.worlds).
 *
 * <pre>{@code
 * if (Worlds.isAvailable()) {
 *     Worlds.create(Key.key("myplugin", "arena"), "arena_1").thenAccept(world -> {
 *         if (world == null) {
 *             return; // the plugin declined; fall back to a vanilla path
 *         }
 *         // the world is loaded and ready
 *     });
 * }
 * }</pre>
 *
 * <h2>Why not {@code WorldCreator}</h2>
 * On Folia, Bukkit's own {@link org.bukkit.WorldCreator} cannot be driven safely
 * from an arbitrary thread. Worlds can, so a plugin that has to build a world at
 * runtime asks here and stops caring which platform it is on.
 *
 * <h2>Which Worlds</h2>
 * Worlds ships one API generation per Minecraft line, and the generations are
 * neither source- nor binary-compatible with each other:
 *
 * <table border="1">
 *   <caption>Supported generations</caption>
 *   <tr><th>Worlds</th><th>Minecraft</th><th>API root</th><th>Notes</th></tr>
 *   <tr><td>3.12.x</td><td>1.21.4 – 1.21.11</td><td>{@code net.thenextlvl.worlds.api}</td>
 *       <td>Java 21 bytecode; {@code WorldsProvider} service</td></tr>
 *   <tr><td>4.0.0</td><td>26.1.2</td><td>{@code net.thenextlvl.worlds}</td>
 *       <td>Java 25 bytecode; no {@code legacyName}</td></tr>
 *   <tr><td>4.1.0 – 4.4.0</td><td>26.1.2 / 26.2</td><td>{@code net.thenextlvl.worlds}</td>
 *       <td>Java 25 bytecode; full support</td></tr>
 * </table>
 *
 * <p>4.x is published as Java 25 bytecode while this library targets Java 21, so
 * it cannot go on the compile classpath at all. Both generations are bound
 * reflectively instead, and the right one is probed once at first use: the
 * backend that binds every member it needs wins. A Worlds release that renamed a
 * method is turned away during that probe rather than blowing up mid-creation,
 * and the caller simply sees no backend.
 *
 * <h2>What happens without Worlds</h2>
 * Nothing throws. {@link #isAvailable()} is {@code false},
 * {@link #backendName()} is {@code "none"}, {@link #create} completes with
 * {@code null} and {@link #delete} with {@code false}, so a caller can fall back
 * to a vanilla Bukkit path. Ask {@link #isAvailable()} up front to choose that
 * path rather than reading a {@code null} as an answer: it tells "Worlds is not
 * usable here" apart from "Worlds tried and refused this particular world".
 *
 * <h2>Threading</h2>
 * Every method here is safe from any thread, and none of them blocks. The
 * returned futures complete on whichever thread the Worlds plugin finishes on,
 * so a caller that then touches the game hops back through
 * {@code Tasks.of(plugin).runAtLocation(...)} first.
 *
 * @since 1.36.0
 */
public final class Worlds {

    private static final Logger LOGGER = Logger.getLogger("ExyliaLib");

    /** A flat world of one layer of air over the void biome: nothing generates. */
    private static final String VOID_LAYERS =
            "{\"layers\":[{\"block\":\"minecraft:air\",\"height\":1}],\"biome\":\"minecraft:the_void\"}";

    private Worlds() {
        throw new AssertionError("No instances.");
    }

    /**
     * Keeps no spawn chunks loaded in {@code world}. Minecraft 1.21.9 removed spawn chunks and the
     * {@code spawnChunkRadius} rule with them, so there this does nothing; never write
     * {@code GameRule.SPAWN_CHUNK_RADIUS} directly, it throws {@code NoSuchFieldError} on those servers.
     */
    @SuppressWarnings("unchecked")
    public static void noSpawnChunks(@NotNull World world) {
        GameRule<Integer> rule = net.exylia.lib.platform.Constants.named(GameRule.class, "SPAWN_CHUNK_RADIUS");
        if (rule != null) world.setGameRule(rule, 0);
    }

    /**
     * Returns whether a compatible Worlds version is installed and bound.
     *
     * <p>The first call probes; later ones read the remembered answer, negative
     * answers included.
     *
     * @return {@code true} when world operations will go through the plugin
     */
    public static boolean isAvailable() {
        return WorldsBackendDetector.backend() != null;
    }

    /**
     * Returns the bound API generation, for diagnostics.
     *
     * @return {@code "Worlds 4.x"}, {@code "Worlds 4.0.x"}, {@code "Worlds 3.x"},
     *         or {@code "none"} when nothing is bound
     */
    public static @NotNull String backendName() {
        WorldsBackend backend = WorldsBackendDetector.backend();
        return backend != null ? backend.name() : "none";
    }

    /**
     * Creates a world under {@code name}, with no terrain and no structures.
     *
     * <p>The same as {@code create(key, name, true)}.
     *
     * @param key  the namespaced key identifying the level, e.g.
     *             {@code myplugin:autoworld}
     * @param name the legacy world folder and name to expose the level under
     * @return a future completing with the world, or with {@code null} when no
     *         compatible Worlds is installed or the creation failed; the failure
     *         is logged rather than thrown
     */
    public static @NotNull CompletableFuture<World> create(@NotNull Key key, @NotNull String name) {
        return create(key, name, true);
    }

    /**
     * Creates a world under {@code name}.
     *
     * @param key       the namespaced key identifying the level, e.g.
     *                  {@code myplugin:autoworld}
     * @param name      the legacy world folder and name to expose the level under
     * @param voidWorld whether to force the void preset (no terrain, no
     *                  structures). Pass {@code false} to apply your own chunk
     *                  generator or biome provider after creation instead.
     * @return a future completing with the world, or with {@code null} when no
     *         compatible Worlds is installed or the creation failed; the failure
     *         is logged rather than thrown
     */
    public static @NotNull CompletableFuture<World> create(@NotNull Key key,
                                                           @NotNull String name,
                                                           boolean voidWorld) {
        WorldsBackend backend = WorldsBackendDetector.backend();
        if (backend == null) {
            return CompletableFuture.completedFuture(null);
        }
        return backend.createWorld(key, name, voidWorld)
                .exceptionally(t -> {
                    LOGGER.warning("[Worlds] " + backend.name() + " failed to create '"
                            + name + "': " + rootCause(t));
                    return null;
                });
    }

    /**
     * Creates a vanilla-terrain world from a seed, for a plugin that generates
     * a world, works on it and then saves, copies or throws it away (map
     * factories). No spawn chunks are kept and nothing loads it again on the
     * next start.
     *
     * <p>On Paper through {@link WorldCreator} on the server thread; on Folia,
     * where that is not possible, through the Worlds plugin (Worlds 3.x; the
     * future completes with {@code null} without it, or on a generation that
     * cannot create seeded worlds). The future completes on whichever thread
     * finished the creation: hop to the owning region before touching blocks.
     *
     * @param plugin      the plugin asking, whose scheduler creates the world on Paper
     * @param key         the namespaced key identifying the level on Folia
     * @param name        the world folder and name
     * @param seed        the seed
     * @param environment the dimension to generate
     * @param generator   a chunk generator to apply (for example one that only
     *                    fixes the spawn point), or {@code null} for vanilla
     * @return a future completing with the world, or with {@code null} when it
     *         could not be created; the failure is logged
     * @since 1.719.0
     */
    public static @NotNull CompletableFuture<World> create(@NotNull Plugin plugin,
                                                           @NotNull Key key,
                                                           @NotNull String name,
                                                           long seed,
                                                           World.@NotNull Environment environment,
                                                           @Nullable ChunkGenerator generator) {
        if (Platform.isFolia()) {
            WorldsBackend backend = WorldsBackendDetector.backend();
            if (backend == null) {
                LOGGER.warning("[Worlds] Cannot create '" + name + "' on Folia without the Worlds plugin");
                return CompletableFuture.completedFuture(null);
            }
            return backend.createSeededWorld(key, name, seed, environment, generator).exceptionally(t -> {
                LOGGER.warning("[Worlds] " + backend.name() + " failed to create '" + name + "': " + rootCause(t));
                return null;
            });
        }
        CompletableFuture<World> out = new CompletableFuture<>();
        Tasks.of(plugin).run(() -> {
            try {
                WorldCreator creator = new WorldCreator(name).seed(seed).environment(environment)
                        .keepSpawnLoaded(TriState.FALSE);
                if (generator != null) {
                    creator.generator(generator);
                }
                World world = creator.createWorld();
                if (world == null) {
                    LOGGER.warning("[Worlds] Could not create '" + name + "'");
                } else {
                    noSpawnChunks(world);
                }
                out.complete(world);
            } catch (RuntimeException e) {
                LOGGER.warning("[Worlds] Could not create '" + name + "': " + e);
                out.complete(null);
            }
        });
        return out;
    }

    /**
     * A void world a plugin keeps across restarts: the loaded one, the one an
     * earlier run left on disk, or a new empty one.
     *
     * <p>Call it on every start. Bukkit loads only the worlds it was told about,
     * so a world made at runtime is back after a restart only once somebody asks
     * for it again; this is that ask. On Paper it goes through
     * {@link WorldCreator} on the server thread (reading the folder when there is
     * one, so nothing in it is regenerated); on Folia, where that is not
     * possible, through {@link #create(Key, String)}, whose backend keeps and
     * reloads its own worlds.
     *
     * <p>No game rules are set: the caller decides what its world allows.
     *
     * @param plugin the plugin asking, whose scheduler creates the world on Paper
     * @param key    the namespaced key identifying the level on Folia
     * @param name   the world folder and name
     * @return a future completing with the world, or with {@code null} when it
     *         could not be loaded or created; the failure is logged
     * @since 1.714.0
     */
    public static @NotNull CompletableFuture<World> persistentVoid(@NotNull Plugin plugin,
                                                                   @NotNull Key key,
                                                                   @NotNull String name) {
        World loaded = Bukkit.getWorld(name);
        if (loaded != null) {
            return CompletableFuture.completedFuture(loaded);
        }
        if (Platform.isFolia()) {
            return create(key, name, true);
        }
        CompletableFuture<World> out = new CompletableFuture<>();
        Tasks.of(plugin).run(() -> {
            try {
                World world = Bukkit.getWorld(name);
                if (world == null) {
                    world = new WorldCreator(name)
                            .environment(World.Environment.NORMAL)
                            .type(WorldType.FLAT)
                            .generateStructures(false)
                            .generatorSettings(VOID_LAYERS)
                            .createWorld();
                }
                if (world == null) {
                    LOGGER.warning("[Worlds] Could not load or create '" + name + "'");
                }
                out.complete(world);
            } catch (RuntimeException e) {
                LOGGER.warning("[Worlds] Could not load or create '" + name + "': " + e);
                out.complete(null);
            }
        });
        return out;
    }

    /**
     * A world drawn by the caller's own generator and kept across restarts:
     * the loaded one, the one an earlier run left on disk, or a new one.
     *
     * <p>Call it on every start, before players can reach the world. Chunks the
     * world already has are read from disk; only new chunks ask the generator,
     * which is why the generator must be handed over every time.
     *
     * <ul>
     *   <li><b>Paper:</b> {@link WorldCreator} with the generator on the server
     *       thread, no structures, no spawn chunks kept.</li>
     *   <li><b>Folia:</b> the Worlds plugin (3.x), the level marked not to load by
     *       itself on the next start, so Worlds never makes chunks without this
     *       generator. Without Worlds, or on a generation without these members
     *       (4.x), it logs and completes with {@code null}.</li>
     * </ul>
     *
     * <p>No game rules are set: the caller decides what its world allows.
     *
     * @param plugin    the plugin asking, whose scheduler creates the world on Paper
     * @param key       the namespaced key identifying the level on Folia
     * @param name      the world folder and name
     * @param generator the generator of every chunk the world does not have yet
     * @return a future completing with the world, or with {@code null} when it
     *         could not be loaded or created; the failure is logged
     * @since 1.737.0
     */
    public static @NotNull CompletableFuture<World> persistent(@NotNull Plugin plugin,
                                                               @NotNull Key key,
                                                               @NotNull String name,
                                                               @NotNull ChunkGenerator generator) {
        World loaded = Bukkit.getWorld(name);
        if (loaded != null) {
            return CompletableFuture.completedFuture(loaded);
        }
        if (Platform.isFolia()) {
            WorldsBackend backend = WorldsBackendDetector.backend();
            if (backend == null) {
                LOGGER.warning("[Worlds] Cannot load or create '" + name + "' on Folia without the Worlds plugin");
                return CompletableFuture.completedFuture(null);
            }
            boolean exists = Files.isRegularFile(Bukkit.getWorldContainer().toPath().resolve(name).resolve("level.dat"));
            CompletableFuture<World> made = exists
                    ? backend.loadWorld(key, name, generator)
                    : backend.createSeededWorld(key, name, 0L, World.Environment.NORMAL, generator);
            return made.exceptionally(t -> {
                LOGGER.warning("[Worlds] " + backend.name() + " failed to load or create '" + name + "': " + rootCause(t));
                return null;
            });
        }
        CompletableFuture<World> out = new CompletableFuture<>();
        Tasks.of(plugin).run(() -> {
            try {
                World world = Bukkit.getWorld(name);
                if (world == null) {
                    world = new WorldCreator(name)
                            .environment(World.Environment.NORMAL)
                            .generator(generator)
                            .generateStructures(false)
                            .keepSpawnLoaded(TriState.FALSE)
                            .createWorld();
                }
                if (world == null) {
                    LOGGER.warning("[Worlds] Could not load or create '" + name + "'");
                }
                out.complete(world);
            } catch (RuntimeException e) {
                LOGGER.warning("[Worlds] Could not load or create '" + name + "': " + e);
                out.complete(null);
            }
        });
        return out;
    }

    /**
     * Copies a world folder to {@code <world container>/<name>}, ready for
     * {@link #load}: everything but {@code session.lock} and {@code uid.dat}, so
     * the copy is a level of its own that the server accepts next to the source.
     *
     * <p>Blocking file I/O: call it from an async task, never a server thread.
     *
     * @param source the folder to copy, holding {@code level.dat}
     * @param name   the new world's folder and name
     * @return the new folder
     * @throws IOException when the copy fails or {@code name} already exists; a
     *                     half-written copy is removed
     * @since 1.715.0
     */
    public static @NotNull Path copy(@NotNull Path source, @NotNull String name) throws IOException {
        Path target = Bukkit.getWorldContainer().toPath().resolve(name);
        if (Files.exists(target)) {
            throw new IOException("'" + name + "' already exists");
        }
        try (Stream<Path> paths = Files.walk(source)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                String file = path.getFileName().toString();
                if (file.equals("session.lock") || file.equals("uid.dat")) {
                    continue;
                }
                Path to = target.resolve(source.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(to);
                } else {
                    Files.copy(path, to);
                }
            }
        } catch (IOException | RuntimeException e) {
            TemporaryWorld.deleteFolder(target);
            throw e;
        }
        return target;
    }

    /**
     * Loads the existing world in {@code <world container>/<name>}, with its own
     * terrain, seed and generator read from its {@code level.dat}: nothing in
     * it is regenerated. Already loaded, it is returned as is.
     *
     * <p>On Paper it goes through {@link WorldCreator} on the server thread; on
     * Folia through the Worlds plugin, which then does not load it again at the
     * next start (a copy left behind by a crash stays a folder). Spawn chunks
     * follow the level's own {@code spawnChunkRadius} game rule, so a template
     * saved with it at 0 loads with none. A Nether or End world saved by Paper
     * (its terrain under {@code DIM-1/} or {@code DIM1/}) loads as that
     * dimension (1.716.0).
     *
     * <p>Minecraft 1.21.x only: 26.x keeps worlds under {@code dimensions/}, a
     * layout this does not handle yet (Worlds 4.x completes with {@code null}).
     *
     * @param plugin the plugin asking, whose scheduler loads the world on Paper
     * @param key    the key to register the world under (Folia); unique per copy
     * @param name   the world folder and name
     * @return a future completing with the world, or with {@code null} when it
     *         could not be loaded; the failure is logged
     * @since 1.715.0
     */
    public static @NotNull CompletableFuture<World> load(@NotNull Plugin plugin,
                                                         @NotNull Key key,
                                                         @NotNull String name) {
        World loaded = Bukkit.getWorld(name);
        if (loaded != null) {
            return CompletableFuture.completedFuture(loaded);
        }
        if (Platform.isFolia()) {
            WorldsBackend backend = WorldsBackendDetector.backend();
            if (backend == null) {
                LOGGER.warning("[Worlds] Cannot load '" + name + "' on Folia without the Worlds plugin");
                return CompletableFuture.completedFuture(null);
            }
            return backend.loadWorld(key, name).exceptionally(t -> {
                LOGGER.warning("[Worlds] " + backend.name() + " failed to load '" + name + "': " + rootCause(t));
                return null;
            });
        }
        CompletableFuture<World> out = new CompletableFuture<>();
        Tasks.of(plugin).run(() -> {
            try {
                World world = Bukkit.getWorld(name);
                if (world == null) {
                    Path folder = Bukkit.getWorldContainer().toPath().resolve(name);
                    if (!Files.isRegularFile(folder.resolve("level.dat"))) {
                        throw new IllegalArgumentException("no level.dat in '" + name + "'");
                    }
                    world = new WorldCreator(name, new NamespacedKey(key.namespace(), key.value()))
                            .environment(environmentOf(folder)).createWorld();
                }
                out.complete(world);
            } catch (RuntimeException e) {
                LOGGER.warning("[Worlds] Could not load '" + name + "': " + e);
                out.complete(null);
            }
        });
        return out;
    }

    /** The dimension a Paper world folder was saved as: its terrain sits under {@code DIM-1/} or {@code DIM1/}. */
    private static World.Environment environmentOf(Path folder) {
        if (Files.isDirectory(folder.resolve("DIM-1"))) return World.Environment.NETHER;
        if (Files.isDirectory(folder.resolve("DIM1"))) return World.Environment.THE_END;
        return World.Environment.NORMAL;
    }

    /**
     * Unloads a world, on the thread the platform requires (the server thread on
     * Paper, the Worlds plugin on Folia). Move its players out first: a world
     * with players in it is never unloaded.
     *
     * @param plugin the plugin asking, whose scheduler unloads the world on Paper
     * @param world  the world
     * @param save   whether to save it first
     * @return a future completing with {@code true} when it was unloaded; a
     *         failure is logged and completes with {@code false}
     * @since 1.715.0
     */
    public static @NotNull CompletableFuture<Boolean> unload(@NotNull Plugin plugin,
                                                             @NotNull World world,
                                                             boolean save) {
        if (Platform.isFolia()) {
            WorldsBackend backend = WorldsBackendDetector.backend();
            if (backend == null) {
                return CompletableFuture.completedFuture(false);
            }
            return backend.unloadWorld(world, save).exceptionally(t -> {
                LOGGER.warning("[Worlds] " + backend.name() + " failed to unload '" + world.getName() + "': " + rootCause(t));
                return false;
            });
        }
        CompletableFuture<Boolean> out = new CompletableFuture<>();
        Tasks.of(plugin).run(() -> {
            try {
                out.complete(Bukkit.unloadWorld(world, save));
            } catch (RuntimeException e) {
                LOGGER.warning("[Worlds] Could not unload '" + world.getName() + "': " + e);
                out.complete(false);
            }
        });
        return out;
    }

    /**
     * Throws a world away now: unloads it without saving, then deletes its
     * folder off the server thread. For copies made with {@link #copy} and
     * loaded with {@link #load}. Unlike {@link #delete}, which Worlds may put
     * off until the server stops, the folder is gone when the future completes.
     *
     * @param plugin the plugin asking
     * @param world  the world, with no players left in it
     * @return a future completing with {@code true} when it was unloaded and
     *         deleted, {@code false} when the unload was refused (the folder is
     *         then kept)
     * @since 1.715.0
     */
    public static @NotNull CompletableFuture<Boolean> discard(@NotNull Plugin plugin, @NotNull World world) {
        Path folder = world.getWorldFolder().toPath();
        return unload(plugin, world, false).thenCompose(unloaded -> {
            if (!unloaded) {
                return CompletableFuture.completedFuture(false);
            }
            CompletableFuture<Boolean> out = new CompletableFuture<>();
            Tasks.of(plugin).runAsync(() -> {
                TemporaryWorld.deleteFolder(folder);
                out.complete(!Files.exists(folder));
            });
            return out;
        });
    }

    /**
     * Deletes a world.
     *
     * @param world the world to delete
     * @return a future completing with {@code true} on success, or with
     *         {@code false} when no compatible Worlds is installed or the
     *         deletion failed; the failure is logged rather than thrown
     */
    public static @NotNull CompletableFuture<Boolean> delete(@NotNull World world) {
        WorldsBackend backend = WorldsBackendDetector.backend();
        if (backend == null) {
            return CompletableFuture.completedFuture(false);
        }
        return backend.deleteWorld(world)
                .exceptionally(t -> {
                    LOGGER.warning("[Worlds] " + backend.name() + " failed to delete '"
                            + world.getName() + "': " + rootCause(t));
                    return false;
                });
    }

    /**
     * Unwraps the future's own wrapper, so the logged line names the real
     * failure rather than a generic {@code CompletionException}.
     */
    private static String rootCause(Throwable t) {
        Throwable cause = t;
        while (cause.getCause() != null && cause != cause.getCause()) {
            cause = cause.getCause();
        }
        return cause.toString();
    }
}
