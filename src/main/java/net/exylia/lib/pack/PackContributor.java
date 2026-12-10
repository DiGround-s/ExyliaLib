package net.exylia.lib.pack;

import org.jetbrains.annotations.NotNull;

/**
 * Something a system puts in the library's resource pack: model items, pictures, backgrounds. Called off the main
 * thread each time the pack is built, so it reads what it already holds in memory and writes it out.
 *
 * <p>Write the same files for the same content: the pack's hash, and so whether players are sent it again, depends
 * on it.
 *
 * @since 1.764.0
 */
@FunctionalInterface
public interface PackContributor {

    /** Writes this contributor's files and assets. */
    void write(@NotNull PackOutput out);
}
