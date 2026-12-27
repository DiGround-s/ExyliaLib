package net.exylia.lib.ui;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * What one load of a {@link MenuSet} did, menu by menu. To be read: only the library creates one, and a later version
 * may add components to it.
 *
 * @param plugin   whose menus
 * @param language the language they were read in
 * @param entries  one per menu, in id order, then one per folder the jar could not list, with the folder as its id
 * @param millis   how long it took
 * @since 1.811.0
 */
public record LoadReport(@NotNull String plugin, @NotNull String language, @NotNull List<Entry> entries, long millis) {

    public LoadReport {
        entries = List.copyOf(entries);
    }

    /** What a menu shows after the load. */
    public enum State {
        /** The file on disk. */
        LOADED,
        /** The file is broken: the version in use stays, the last that could be read. */
        KEPT,
        /** The file is broken and nothing was read before in this language: the plugin's own version. */
        BUNDLED,
        /** Nothing could be registered: the menu does not open. */
        MISSING
    }

    /**
     * One thing wrong in a file.
     *
     * @param line    the line of the file, from 1, or 0 when it has none
     * @param key     the dotted key it is about, such as {@code items.back.material}, or empty for the whole file
     * @param message what is wrong, written for whoever edits the file
     */
    public record Problem(int line, @NotNull String key, @NotNull String message) {

        /** {@code line 12, items.back.matrial: nothing reads this key; did you mean "material"?} */
        @Override
        public @NotNull String toString() {
            String where = (line > 0 ? "line " + line : "") + (line > 0 && !key.isEmpty() ? ", " : "") + key;
            return where.isEmpty() ? message : where + ": " + message;
        }
    }

    /**
     * One menu.
     *
     * @param id       the menu, as it is opened
     * @param file     its path inside the plugin's folder
     * @param state    what it shows now
     * @param error    why the file was not used, or {@code null}
     * @param warnings parts of a menu that did load that do nothing, or not what they seem
     */
    public record Entry(@NotNull String id, @NotNull String file, @NotNull State state,
                        @Nullable Problem error, @NotNull List<Problem> warnings) {

        public Entry {
            warnings = List.copyOf(warnings);
        }
    }

    /** Whether every menu shows its own file. */
    public boolean ok() {
        return broken().isEmpty();
    }

    /** The menus whose file was not used. */
    public @NotNull List<Entry> broken() {
        return entries.stream().filter(entry -> entry.state() != State.LOADED).toList();
    }

    /** The files not used, with the line to look at: {@code lang/en/menus/shop.yml:12}. What a reload answers. */
    public @NotNull List<String> problems() {
        return broken().stream().map(entry -> entry.file()
                + (entry.error() == null || entry.error().line() == 0 ? "" : ":" + entry.error().line())).toList();
    }

    /** One line for a command or the console: {@code Loaded 71/72 menus in 40ms, broken: shop (kept)}. */
    public @NotNull String describe() {
        List<Entry> broken = broken();
        String count = broken.isEmpty() ? "" + entries.size() : (entries.size() - broken.size()) + "/" + entries.size();
        return "Loaded " + count + " menus in " + millis + "ms" + (broken.isEmpty() ? "" : ", broken: " + broken.stream()
                .map(entry -> entry.id() + " (" + entry.state().name().toLowerCase(Locale.ROOT) + ")")
                .collect(Collectors.joining(", ")));
    }
}
