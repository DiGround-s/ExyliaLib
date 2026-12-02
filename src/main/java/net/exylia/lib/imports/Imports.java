package net.exylia.lib.imports;

import net.exylia.lib.imports.internal.ImportRuntime;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Bringing a server over from another plugin: what a plugin's migration is
 * built on.
 *
 * <p>A plugin registers its sources once, each with a reader that says what an
 * import would do. The library owns everything around it: the sources screen,
 * the preview the admin confirms, one import at a time, reading and writing off
 * the server's thread, progress, backups, a report file, the audit log line and
 * the chat messages, all in the server's language.
 *
 * <pre>{@code
 * Imports imports = Imports.of(this)
 *         .permission("exyliacrates.admin")
 *         .back(player -> adminHub.open(player))
 *         .source(ImportSource.of("excellentcrates", "ExcellentCrates", ExcellentCrates::read)
 *                 .icon("TRIPWIRE_HOOK").about(words.excellentAbout()));
 *
 * // The admin hub's Migration card:
 * imports.open(player);
 *
 * // /cratesadmin import <source> [-dry|-confirm], in the plugin's own Lamp class:
 * @Subcommand("import")
 * public void importFrom(BukkitCommandActor actor, @Single @Suggest({"excellentcrates"}) String source,
 *                        @Optional @Single @Suggest({"-dry", "-confirm"}) String option) {
 *     Imports.of(plugin).command(actor.sender(), source, option);
 * }
 * }</pre>
 *
 * <p>What happens on {@link #command}: alone, a player gets the preview
 * screen and the console a printed preview; {@code -dry} only prints it;
 * {@code -confirm} imports at once. On the screen the admin confirms through
 * the library's confirm input. Every read writes
 * {@code plugins/<plugin>/imports/<source>.txt}, the full list of what was
 * found and what was left out.
 *
 * <p>Thread-safe; call from any thread. Released when the plugin disables.
 *
 * @since 1.706.0
 */
public final class Imports {

    /** What a run does once the source is read. */
    public enum Mode {
        /** The preview screen for a player, the printed preview for the console. */
        PREVIEW,
        /** Only the printed preview, for a player too. */
        DRY,
        /** Imports at once, without asking. */
        CONFIRMED
    }

    private final ImportRuntime runtime;

    private Imports(ImportRuntime runtime) {
        this.runtime = runtime;
    }

    /**
     * The plugin's imports, made on first use.
     *
     * @param plugin the plugin importing
     * @return its imports; the same one every call until it disables
     */
    public static @NotNull Imports of(@NotNull Plugin plugin) {
        return new Imports(ImportRuntime.of(Objects.requireNonNull(plugin, "plugin")));
    }

    /**
     * Who may open the screens and run imports. Without it, only operators and
     * the console may.
     *
     * @param node the plugin's admin permission
     * @return this
     */
    public @NotNull Imports permission(@NotNull String node) {
        runtime.permission(Objects.requireNonNull(node, "node"));
        return this;
    }

    /**
     * The admin command's root, for the hints in chat ({@code /cratesadmin import …}).
     * Defaults to the plugin's name without {@code Exylia}, lower case, plus {@code admin}.
     *
     * @param root such as {@code cratesadmin}, without the slash
     * @return this
     */
    public @NotNull Imports commandRoot(@NotNull String root) {
        runtime.root(Objects.requireNonNull(root, "root"));
        return this;
    }

    /**
     * Where the sources screen's Back goes; without it the screen has no Back.
     *
     * @param back opens the plugin's admin hub, on the player's thread
     * @return this
     */
    public @NotNull Imports back(@NotNull Consumer<Player> back) {
        runtime.back(Objects.requireNonNull(back, "back"));
        return this;
    }

    /**
     * Adds a source, or replaces the one with the same id (a reload).
     *
     * @param source the source
     * @return this
     */
    public @NotNull Imports source(@NotNull ImportSource source) {
        runtime.source(Objects.requireNonNull(source, "source"));
        return this;
    }

    /** The sources, in the order they were added. */
    public @NotNull List<ImportSource> sources() {
        return runtime.sources();
    }

    /** The sources' ids, for a command's suggestions. */
    public @NotNull List<String> ids() {
        return runtime.sources().stream().map(ImportSource::id).toList();
    }

    /**
     * Opens the sources screen: every source, found or not, a click away from
     * its preview.
     *
     * @param player an admin; any thread
     */
    public void open(@NotNull Player player) {
        runtime.open(player);
    }

    /**
     * {@code /<plugin>admin import <source> [-dry|-confirm]}: checks the
     * permission, the source and the option, and answers in chat when one is
     * wrong. {@code --dry} and {@code --confirm} are read too.
     *
     * @param sender who typed it
     * @param source the source's id or name
     * @param option {@code -dry}, {@code -confirm} or {@code null}
     */
    public void command(@NotNull CommandSender sender, @NotNull String source, @Nullable String option) {
        runtime.command(sender, source, option);
    }

    /**
     * Reads a source and does what {@code mode} says. Answers in chat when
     * another import is running or the source is unknown.
     *
     * @param sender who asked
     * @param source the source's id
     * @param mode   what to do once it is read
     */
    public void run(@NotNull CommandSender sender, @NotNull String source, @NotNull Mode mode) {
        runtime.run(sender, source, mode);
    }

    /**
     * Whether a source was imported here before, and when.
     *
     * @param source the source's id
     * @return epoch milliseconds of the last import, or {@code -1} if never
     */
    public long importedAt(@NotNull String source) {
        return runtime.importedAt(source);
    }

    /**
     * Forgets the plugin's sources. Called by the library when the plugin disables.
     *
     * @param plugin the plugin
     */
    public static void release(@NotNull Plugin plugin) {
        ImportRuntime.release(plugin);
    }
}
