package net.exylia.lib.imports;

import org.jetbrains.annotations.NotNull;

/**
 * Writes what a plan read, once the admin confirmed it.
 *
 * <p>Runs on a background thread and may block: write rows, files, wait on a
 * future. Hop to the server's thread through {@link ImportRun#global(Runnable)}
 * for anything that touches the world or reloads the plugin.
 *
 * <p>An import has to be safe to run twice: a second run changes nothing, or
 * only what changed in the source since. Keep what is already here (a higher
 * level, a crate with the same id) unless the admin was told in the preview
 * that it is replaced, and back up every file before overwriting it with
 * {@link ImportRun#backup}.
 *
 * @since 1.706.0
 */
@FunctionalInterface
public interface ImportWriter {

    /**
     * Writes the import.
     *
     * @param run progress, backups and the result lines
     * @throws Exception anything that stopped the write; reported to the admin
     */
    void write(@NotNull ImportRun run) throws Exception;
}
