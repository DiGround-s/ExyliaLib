package net.exylia.lib.util.world.internal;

import net.kyori.adventure.key.Key;
import org.bukkit.World;
import org.bukkit.generator.ChunkGenerator;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;

/**
 * Version-specific adapter over the Worlds plugin (net.thenextlvl.worlds).
 *
 * <p>Each implementation binds reflectively against exactly one API generation
 * and resolves every member it needs once, while it is being constructed. A
 * backend that cannot resolve a mandatory member refuses to construct, so a
 * backend that exists is always fully usable: the caller never discovers a
 * missing method halfway through building a world.
 *
 * <p>Implementations are immutable and safe from any thread.
 */
public interface WorldsBackend {

    /**
     * Returns a short human-readable name of the bound API generation, such as
     * {@code "Worlds 4.x"}. Diagnostics only.
     *
     * @return the backend name
     */
    String name();

    /**
     * Creates a level through the Worlds plugin.
     *
     * @param key        the namespaced key identifying the level
     * @param legacyName the legacy world folder/name to expose the level under
     * @param voidWorld  whether to force a structure-less void preset. When
     *                   {@code false} the caller is expected to apply its own
     *                   chunk generator or biome provider after creation.
     * @return a future, never {@code null} itself; it may complete with
     *         {@code null} when the plugin declined the creation
     */
    CompletableFuture<World> createWorld(Key key, String legacyName, boolean voidWorld);

    /**
     * Deletes a world through the Worlds plugin.
     *
     * @param world the world to delete
     * @return a future completing with {@code true} on success
     */
    CompletableFuture<Boolean> deleteWorld(World world);

    /**
     * Loads an existing level from its folder, reading its own level data, under
     * a new key and name. The level is not loaded again on the next start.
     *
     * @param key        the namespaced key to register the level under
     * @param legacyName the world folder (relative to the world container) and name
     * @return a future completing with the world; fails when the generation
     *         cannot load existing folders or the folder is not a level
     */
    CompletableFuture<World> loadWorld(Key key, String legacyName);

    /**
     * Reads an existing level folder with a chunk generator of the caller's,
     * not loaded again on the next start (the caller loads it on every start,
     * so the generator is never missing when new chunks are made).
     *
     * @param key        the namespaced key to register the level under
     * @param legacyName the world folder and name
     * @param generator  the generator for the chunks it has not made yet
     * @return a future completing with the world; fails when this generation
     *         cannot apply a generator to a level it reads
     */
    default CompletableFuture<World> loadWorld(Key key, String legacyName, ChunkGenerator generator) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException(name() + " cannot load a level with a generator"));
    }

    /**
     * Unloads a world through the Worlds plugin, on the thread it requires.
     *
     * @param world the world, with no players left in it
     * @param save  whether to save its chunks first
     * @return a future completing with {@code true} when it was unloaded
     */
    CompletableFuture<Boolean> unloadWorld(World world, boolean save);

    /**
     * Creates a vanilla-terrain level from a seed, not loaded again on the
     * next start, with no spawn chunks kept.
     *
     * @param key         the namespaced key identifying the level
     * @param legacyName  the world folder and name
     * @param seed        the seed
     * @param environment the dimension to generate
     * @param generator   a chunk generator to apply, or {@code null} for vanilla
     * @return a future completing with the world; fails when this generation
     *         cannot create seeded levels
     */
    default CompletableFuture<World> createSeededWorld(Key key, String legacyName, long seed,
                                                       World.Environment environment,
                                                       @Nullable ChunkGenerator generator) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException(name() + " cannot create seeded worlds"));
    }
}
