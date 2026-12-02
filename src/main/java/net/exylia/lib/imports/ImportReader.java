package net.exylia.lib.imports;

import org.jetbrains.annotations.NotNull;

/**
 * Reads another plugin's files or tables and says what an import would do.
 *
 * <p>Runs on a background thread, never on the server's: read files and
 * foreign databases freely, but touch nothing of the world. Write nothing
 * either — what to write goes in the plan's {@link ImportPlan.Builder#writes
 * writer}, which only runs after the admin confirms.
 *
 * <p>A missing folder or file is thrown as {@link java.nio.file.NoSuchFileException},
 * which the admin is told as "not found" rather than as a failure.
 *
 * @since 1.706.0
 */
@FunctionalInterface
public interface ImportReader {

    /**
     * Reads the source.
     *
     * @param context where the source lives
     * @return what was found and how to write it
     * @throws Exception anything that stops the read; reported to the admin
     */
    @NotNull ImportPlan read(@NotNull ImportContext context) throws Exception;
}
