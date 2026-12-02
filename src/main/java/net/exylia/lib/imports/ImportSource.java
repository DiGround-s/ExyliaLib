package net.exylia.lib.imports;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Another plugin an import reads from.
 *
 * <pre>{@code
 * ImportSource.of("excellentcrates", "ExcellentCrates", reader)
 *         .icon("TRIPWIRE_HOOK")
 *         .about("Crates, rewards, keys and placed crates.");
 * }</pre>
 *
 * @param id     what {@code /<plugin>admin import <id>} takes: lower case, no spaces
 * @param name   the plugin's name as players know it
 * @param folder its folder under {@code plugins/}, usually its name
 * @param icon   the material on the sources screen
 * @param about  what it brings over, one or two short lines in the server's language
 * @param reader reads it
 * @since 1.706.0
 */
public record ImportSource(@NotNull String id, @NotNull String name, @NotNull String folder, @NotNull String icon,
                           @NotNull List<String> about, @NotNull ImportReader reader) {

    public ImportSource {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(folder, "folder");
        Objects.requireNonNull(icon, "icon");
        Objects.requireNonNull(reader, "reader");
        if (!id.matches("[a-z0-9_-]+")) {
            throw new IllegalArgumentException("An import id is lower case without spaces: " + id);
        }
        about = List.copyOf(about);
    }

    /**
     * A source whose folder is its name, drawn as a chest.
     *
     * @param id     what the command takes, such as {@code excellentcrates}
     * @param name   its name, such as {@code ExcellentCrates}; also its folder
     * @param reader reads it
     * @return the source
     */
    public static @NotNull ImportSource of(@NotNull String id, @NotNull String name, @NotNull ImportReader reader) {
        return new ImportSource(id.toLowerCase(Locale.ROOT), name, name, "CHEST", List.of(), reader);
    }

    /** The same source in another folder under {@code plugins/}. */
    public @NotNull ImportSource folder(@NotNull String folder) {
        return new ImportSource(id, name, folder, icon, about, reader);
    }

    /** The same source drawn as another material. */
    public @NotNull ImportSource icon(@NotNull String material) {
        return new ImportSource(id, name, folder, material, about, reader);
    }

    /** The same source with what it brings over, one or two short lines. */
    public @NotNull ImportSource about(@NotNull String... lines) {
        return new ImportSource(id, name, folder, icon, List.of(lines), reader);
    }
}
