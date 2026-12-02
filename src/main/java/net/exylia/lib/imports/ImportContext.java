package net.exylia.lib.imports;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

/**
 * Where a source lives, handed to its {@link ImportReader}.
 *
 * @param plugin  the plugin importing (not the source)
 * @param folder  the source's folder, {@code plugins/<folder>}; may not exist
 * @param plugins the server's {@code plugins} folder, for a source keeping data elsewhere
 * @since 1.706.0
 */
public record ImportContext(@NotNull Plugin plugin, @NotNull Path folder, @NotNull Path plugins) {

    /**
     * A file under the source's folder that has to be there.
     *
     * <pre>{@code
     * YamlConfiguration config = YamlConfiguration.loadConfiguration(context.require("config.yml").toFile());
     * }</pre>
     *
     * @param first the first part of the path, such as {@code crates}
     * @param more  the rest, such as {@code vote.yml}
     * @return the path, which exists
     * @throws NoSuchFileException when it does not, so the admin is told it was not found
     */
    public @NotNull Path require(@NotNull String first, @NotNull String... more) throws NoSuchFileException {
        Path path = folder.resolve(Path.of(first, more));
        if (!Files.exists(path)) throw new NoSuchFileException(plugins.relativize(path).toString());
        return path;
    }

    /**
     * The source's folder, which has to be there.
     *
     * @return the folder
     * @throws NoSuchFileException when the source was never installed here
     */
    public @NotNull Path requireFolder() throws NoSuchFileException {
        if (!Files.isDirectory(folder)) throw new NoSuchFileException(plugins.relativize(folder).toString());
        return folder;
    }
}
