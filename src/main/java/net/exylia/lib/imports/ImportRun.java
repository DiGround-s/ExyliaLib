package net.exylia.lib.imports;

import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.Callable;

/**
 * One confirmed import while it writes, handed to its {@link ImportWriter}.
 *
 * <pre>{@code
 * run.backup(crateFile);                      // before overwriting it
 * Files.writeString(crateFile, yaml);
 * run.progress(++done, total);                // shown to the admin every few seconds
 * run.wrote("Crates", created);               // a line of the result
 * run.global(() -> plugin.reloadCrates());    // on the server's thread, waited for
 * }</pre>
 *
 * <p>Every method may be called from the writer's thread.
 *
 * @since 1.706.0
 */
public interface ImportRun {

    /** The plugin importing. */
    @NotNull Plugin plugin();

    /** Who confirmed it; a player who left still answers, messages are just not shown. */
    @NotNull CommandSender sender();

    /**
     * How far the write is. Shown to the admin at most every few seconds, and
     * always when {@code done == total}.
     *
     * @param done  units written
     * @param total units to write
     */
    void progress(long done, long total);

    /**
     * Copies a file into {@code plugins/<plugin>/imports/backup/<when>/} before
     * it is overwritten. Nothing happens for a file that does not exist yet.
     *
     * @param file a file about to be overwritten
     * @return the copy, or {@code null} when there was nothing to copy
     * @throws IOException when the copy failed; stop rather than overwrite
     */
    @Nullable Path backup(@NotNull Path file) throws IOException;

    /**
     * A line of the result: {@code Crates: 12}. Lines with the same label add up.
     *
     * @param label what was written, in the server's language
     * @param count how many
     */
    void wrote(@NotNull String label, long count);

    /**
     * Something the admin should know after the import: what was kept, what to
     * check by hand. Shown under the result and written to the report.
     *
     * @param note one line, plain text
     */
    void note(@NotNull String note);

    /**
     * Runs on the server's global thread and waits for it: a reload, a world
     * read, an API that refuses other threads.
     *
     * @param work what to run
     * @throws Exception what the work threw
     */
    void global(@NotNull Runnable work) throws Exception;

    /**
     * Runs on the server's global thread and waits for its answer.
     *
     * @param work what to run
     * @param <T>  the answer's type
     * @return the answer
     * @throws Exception what the work threw
     */
    <T> T global(@NotNull Callable<T> work) throws Exception;
}
