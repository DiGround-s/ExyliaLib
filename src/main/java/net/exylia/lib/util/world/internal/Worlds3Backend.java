package net.exylia.lib.util.world.internal;

import net.exylia.lib.util.world.internal.WorldsReflection.BackendUnavailableException;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.Plugin;
import net.kyori.adventure.util.TriState;

import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * The Worlds 3.x generation ({@code net.thenextlvl.worlds.api.*}), which targets
 * Minecraft 1.21.x — including the 3.12.x line and its {@code -mc1.21.4},
 * {@code -mc1.21.8} and {@code -mc1.21.10} variants.
 *
 * <p>The entry point is {@code WorldsProvider}, published as a Bukkit service.
 * A level is configured through {@code WorldsProvider#levelBuilder(Path)} and
 * created with {@code Level#createAsync()}; deletion goes through
 * {@code LevelView#deleteAsync(World, boolean)}, whose {@code DeletionResult} is
 * collapsed into a boolean by its own {@code isSuccess()} contract (true for
 * {@code SUCCESS} and for {@code SCHEDULED}).
 *
 * <p>The void comes from the {@code Presets.THE_VOID} constant. 3.x models the
 * void as a <em>preset</em>, while 4.x models it as a flat <em>generator
 * type</em> carrying a preset: the two generations are not the same shape, which
 * is why each needs its own backend instead of one shared reflective path.
 *
 * <p>{@code WorldsProvider} also declares
 * {@code default GroupProvider groupProvider()}, returning a type from the
 * optional PerWorlds plugin. Every lookup here is therefore scoped to one exact
 * signature (see {@link WorldsReflection}); enumerating the interface's methods
 * would hard-fail with {@link NoClassDefFoundError} on a server without
 * PerWorlds.
 */
final class Worlds3Backend implements WorldsBackend {

    private static final String PROVIDER = "net.thenextlvl.worlds.api.WorldsProvider";
    private static final String PRESETS = "net.thenextlvl.worlds.api.preset.Presets";
    private static final String PRESET = "net.thenextlvl.worlds.api.preset.Preset";
    private static final String LEVEL = "net.thenextlvl.worlds.api.level.Level";
    private static final String BUILDER = "net.thenextlvl.worlds.api.level.Level$Builder";
    private static final String LEVEL_VIEW = "net.thenextlvl.worlds.api.view.LevelView";
    private static final String DELETION_RESULT = LEVEL_VIEW + "$DeletionResult";
    private static final String LEVEL_STEM = "net.thenextlvl.worlds.api.generator.LevelStem";

    private final Object provider;
    private final Object voidPreset;

    private final MethodHandle levelBuilder;
    private final MethodHandle builderKey;
    private final MethodHandle builderName;
    private final MethodHandle builderStructures;
    private final MethodHandle builderPreset;
    private final MethodHandle builderBuild;
    private final MethodHandle levelCreateAsync;

    private final MethodHandle levelView;
    private final MethodHandle deleteAsync;
    private final MethodHandle deletionIsSuccess;

    /** {@code LevelView#read(Path)} and {@code #unloadAsync}: {@code null} on a 3.x release without them. */
    private final MethodHandle read;
    private final MethodHandle unloadAsync;
    /** {@code Level.Builder#enabled(TriState)}: {@code null} on a 3.x release without it. */
    private final MethodHandle builderEnabled;
    /** Seeded creation ({@link #createSeededWorld}): {@code null} on a 3.x release without these members. */
    private final MethodHandle builderSeed;
    private final MethodHandle builderLevelStem;
    private final MethodHandle builderSpawnChunkRadius;
    private final MethodHandle builderChunkGenerator;
    private final Object netherStem;
    private final Object endStem;

    /**
     * Binds against the installed Worlds 3.x API.
     *
     * @param plugin the enabled Worlds plugin
     * @throws BackendUnavailableException when Worlds is absent, belongs to a
     *                                     different generation, or is a 3.x
     *                                     release whose signatures moved
     */
    Worlds3Backend(Plugin plugin) {
        Class<?> providerClass = WorldsReflection.require(plugin, PROVIDER);

        // 3.x publishes the provider as a Bukkit service, and the plugin
        // instance implements WorldsProvider itself. Falling back to the
        // instance covers the race an early caller can win: registration
        // happens on enable, and we may be asked before it does.
        Object resolved = loadService(providerClass);
        if (resolved == null && providerClass.isInstance(plugin)) {
            resolved = plugin;
        }
        if (resolved == null) {
            throw new BackendUnavailableException("WorldsProvider service is not registered");
        }
        this.provider = resolved;

        Class<?> presetClass = WorldsReflection.require(plugin, PRESET);
        Class<?> levelClass = WorldsReflection.require(plugin, LEVEL);
        Class<?> builderClass = WorldsReflection.require(plugin, BUILDER);
        Class<?> levelViewClass = WorldsReflection.require(plugin, LEVEL_VIEW);
        Class<?> deletionResultClass = WorldsReflection.require(plugin, DELETION_RESULT);

        this.voidPreset = WorldsReflection.staticField(
                WorldsReflection.require(plugin, PRESETS), "THE_VOID", presetClass);

        this.levelBuilder = WorldsReflection.virtual(
                providerClass, "levelBuilder", builderClass, Path.class);
        this.builderKey = WorldsReflection.virtual(builderClass, "key", builderClass, Key.class);
        this.builderName = WorldsReflection.virtual(builderClass, "name", builderClass, String.class);
        this.builderStructures = WorldsReflection.virtual(
                builderClass, "structures", builderClass, Boolean.class);
        this.builderPreset = WorldsReflection.virtual(
                builderClass, "preset", builderClass, presetClass);
        this.builderBuild = WorldsReflection.virtual(builderClass, "build", levelClass);
        this.levelCreateAsync = WorldsReflection.virtual(
                levelClass, "createAsync", CompletableFuture.class);

        this.levelView = WorldsReflection.virtual(providerClass, "levelView", levelViewClass);
        this.deleteAsync = WorldsReflection.virtual(
                levelViewClass, "deleteAsync", CompletableFuture.class, World.class, boolean.class);
        this.deletionIsSuccess = WorldsReflection.virtual(
                deletionResultClass, "isSuccess", boolean.class);

        // Optional, so a 3.x release without them still creates and deletes worlds.
        this.read = WorldsReflection.optionalVirtual(levelViewClass, "read", Optional.class, Path.class);
        this.unloadAsync = WorldsReflection.optionalVirtual(
                levelViewClass, "unloadAsync", CompletableFuture.class, World.class, boolean.class);
        this.builderEnabled = WorldsReflection.optionalVirtual(
                builderClass, "enabled", builderClass, TriState.class);

        Class<?> stemClass = optionalClass(plugin, LEVEL_STEM);
        this.builderSeed = WorldsReflection.optionalVirtual(builderClass, "seed", builderClass, Long.class);
        this.builderSpawnChunkRadius = WorldsReflection.optionalVirtual(
                builderClass, "spawnChunkRadius", builderClass, Integer.class);
        this.builderChunkGenerator = WorldsReflection.optionalVirtual(
                builderClass, "chunkGenerator", builderClass, ChunkGenerator.class);
        this.builderLevelStem = stemClass == null ? null
                : WorldsReflection.optionalVirtual(builderClass, "levelStem", builderClass, stemClass);
        this.netherStem = stemClass == null ? null : optionalConstant(stemClass, "NETHER");
        this.endStem = stemClass == null ? null : optionalConstant(stemClass, "END");
    }

    /**
     * Asks the services manager for the provider.
     *
     * <p>The cast is unchecked because the class is only known reflectively;
     * whatever comes back is of that class by the services manager's own
     * contract, and it is used only as an opaque receiver.
     */
    @SuppressWarnings("unchecked")
    private static Object loadService(Class<?> providerClass) {
        return Bukkit.getServicesManager().load((Class<Object>) providerClass);
    }

    @Override
    public String name() {
        return "Worlds 3.x";
    }

    @Override
    @SuppressWarnings("unchecked") // The API's own declared return type, erased by reflection.
    public CompletableFuture<World> createWorld(Key key, String legacyName, boolean voidWorld) {
        try {
            // 3.x resolves the level path against the server's world container,
            // so the bare folder name is the right argument. An absolute path
            // would put the level outside the container, and it would stop
            // loading on the next restart.
            Object builder = levelBuilder.invoke(provider, Path.of(legacyName));
            builder = builderKey.invoke(builder, key);
            builder = builderName.invoke(builder, legacyName);
            builder = builderStructures.invoke(builder, Boolean.FALSE);
            if (voidWorld) {
                builder = builderPreset.invoke(builder, voidPreset);
            }
            Object level = builderBuild.invoke(builder);
            return (CompletableFuture<World>) levelCreateAsync.invoke(level);
        } catch (Throwable t) {
            return CompletableFuture.failedFuture(t);
        }
    }

    @Override
    @SuppressWarnings("unchecked") // The API's own declared return type, erased by reflection.
    public CompletableFuture<Boolean> deleteWorld(World world) {
        try {
            Object view = levelView.invoke(provider);
            // schedule=true lets Worlds put the deletion off until a safe point
            // while the world is still loaded, rather than refusing outright.
            CompletableFuture<Object> future =
                    (CompletableFuture<Object>) deleteAsync.invoke(view, world, true);
            return future.thenApply(result -> {
                try {
                    return (Boolean) deletionIsSuccess.invoke(result);
                } catch (Throwable t) {
                    return Boolean.FALSE;
                }
            });
        } catch (Throwable t) {
            return CompletableFuture.failedFuture(t);
        }
    }

    @Override
    @SuppressWarnings("unchecked") // The API's own declared return types, erased by reflection.
    public CompletableFuture<World> loadWorld(Key key, String legacyName) {
        return loadWorld(key, legacyName, null);
    }

    @Override
    @SuppressWarnings("unchecked") // The API's own declared return type, erased by reflection.
    public CompletableFuture<World> loadWorld(Key key, String legacyName, ChunkGenerator generator) {
        if (generator != null && (builderChunkGenerator == null || builderEnabled == null)) {
            return CompletableFuture.failedFuture(new UnsupportedOperationException("this Worlds 3.x cannot load a level with a generator"));
        }
        if (read == null) {
            return CompletableFuture.failedFuture(new UnsupportedOperationException("this Worlds 3.x cannot read a level folder"));
        }
        try {
            Object view = levelView.invoke(provider);
            Optional<Object> read = (Optional<Object>) this.read.invoke(view, Path.of(legacyName));
            if (read.isEmpty()) {
                return CompletableFuture.failedFuture(
                        new IllegalArgumentException("'" + legacyName + "' holds no readable level.dat"));
            }
            // A copied level.dat still carries the template's key and name: both are replaced,
            // or a second copy of the same template is refused as a duplicate.
            Object builder = builderKey.invoke(read.get(), key);
            builder = builderName.invoke(builder, legacyName);
            if (builderEnabled != null) {
                // Not loaded again at the next start: a copy the caller forgot stays a folder.
                builder = builderEnabled.invoke(builder, TriState.FALSE);
            }
            if (generator != null) {
                builder = builderChunkGenerator.invoke(builder, generator);
            }
            Object level = builderBuild.invoke(builder);
            return (CompletableFuture<World>) levelCreateAsync.invoke(level);
        } catch (Throwable t) {
            return CompletableFuture.failedFuture(t);
        }
    }

    @Override
    @SuppressWarnings("unchecked") // The API's own declared return type, erased by reflection.
    public CompletableFuture<Boolean> unloadWorld(World world, boolean save) {
        if (unloadAsync == null) {
            return CompletableFuture.failedFuture(new UnsupportedOperationException("this Worlds 3.x cannot unload"));
        }
        try {
            return (CompletableFuture<Boolean>) unloadAsync.invoke(levelView.invoke(provider), world, save);
        } catch (Throwable t) {
            return CompletableFuture.failedFuture(t);
        }
    }

    @Override
    @SuppressWarnings("unchecked") // The API's own declared return type, erased by reflection.
    public CompletableFuture<World> createSeededWorld(Key key, String legacyName, long seed,
                                                      World.Environment environment, ChunkGenerator generator) {
        Object stem = switch (environment) {
            case NETHER -> netherStem;
            case THE_END -> endStem;
            default -> null;
        };
        if (builderSeed == null || builderSpawnChunkRadius == null || builderEnabled == null
                || (environment != World.Environment.NORMAL && (stem == null || builderLevelStem == null))
                || (generator != null && builderChunkGenerator == null)) {
            return CompletableFuture.failedFuture(
                    new UnsupportedOperationException("this Worlds 3.x cannot create a seeded " + environment + " world"));
        }
        try {
            Object builder = levelBuilder.invoke(provider, Path.of(legacyName));
            builder = builderKey.invoke(builder, key);
            builder = builderName.invoke(builder, legacyName);
            builder = builderSeed.invoke(builder, Long.valueOf(seed));
            builder = builderStructures.invoke(builder, Boolean.TRUE);
            builder = builderSpawnChunkRadius.invoke(builder, Integer.valueOf(0));
            builder = builderEnabled.invoke(builder, TriState.FALSE);
            if (stem != null) {
                builder = builderLevelStem.invoke(builder, stem);
            }
            if (generator != null) {
                builder = builderChunkGenerator.invoke(builder, generator);
            }
            return (CompletableFuture<World>) levelCreateAsync.invoke(builderBuild.invoke(builder));
        } catch (Throwable t) {
            return CompletableFuture.failedFuture(t);
        }
    }

    private static Class<?> optionalClass(Plugin plugin, String name) {
        try {
            return WorldsReflection.require(plugin, name);
        } catch (BackendUnavailableException e) {
            return null;
        }
    }

    private static Object optionalConstant(Class<?> owner, String name) {
        try {
            return WorldsReflection.staticField(owner, name, owner);
        } catch (BackendUnavailableException e) {
            return null;
        }
    }
}
