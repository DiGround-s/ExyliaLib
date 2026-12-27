package net.exylia.lib.ui;

import net.exylia.lib.action.Actions;
import net.exylia.lib.config.BundledFiles;
import net.exylia.lib.config.internal.BundledResources;
import net.exylia.lib.config.internal.InstalledFiles;
import net.exylia.lib.action.PluginActions;
import net.exylia.lib.debug.Debug;
import net.exylia.lib.item.Problems;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.ui.internal.BuiltInActions;
import net.exylia.lib.ui.internal.MenuComponents;
import net.exylia.lib.ui.internal.MenuLoader;
import net.exylia.lib.ui.internal.MenuReads;
import net.exylia.lib.ui.internal.MenuRuntime;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The menus belonging to one plugin.
 *
 * <p>Obtained from {@link Menus#of(Plugin)}. Compiled definitions and open
 * windows both belong to the plugin, so disabling it releases them and nothing
 * else.
 *
 * <pre>{@code
 * PluginMenus menus = Menus.of(this);
 *
 * // on enable, and again on reload
 * MenuSet files = menus.files(MyPlugin.class).owned("menus/admin").editable("menus/user");
 * files.load();
 *
 * // when somebody asks for it
 * menus.open(player, "menus/user/kits");
 * }</pre>
 *
 * @since 1.22.0
 */
public final class PluginMenus {

    private final Plugin plugin;
    private final MenuRuntime runtime;
    private final PluginActions actions;
    private final Debug debug;

    private UiSounds defaults = UiSounds.DEFAULTS;

    PluginMenus(Plugin plugin, String namespace) {
        this.plugin = plugin;
        this.runtime = MenuRuntime.of(plugin);
        this.actions = Actions.of(plugin, namespace);
        this.debug = Debug.of(plugin);
        runtime.namespace(namespace, Menus.derivedNamespace(plugin));
        // next_page, previous_page, back, close and refresh: every menu in the
        // ecosystem already writes them, and none of them are a plugin's job.
        BuiltInActions.register(actions);
    }

    /** The plugin these menus belong to. */
    public @NotNull Plugin plugin() {
        return plugin;
    }

    /**
     * Keeps this plugin's menus in chest windows whatever the player's menu style: no routed screen, no chest skin. For
     * a plugin whose owner writes each form as a menu of its own.
     *
     * @return this
     * @since 1.548.0
     */
    public @NotNull PluginMenus windowsOnly() {
        runtime.windowsOnly(true);
        return this;
    }

    /**
     * Sets what this plugin's menus sound like unless a file says otherwise.
     *
     * @param sounds the defaults
     * @return this
     */
    public @NotNull PluginMenus sounds(@NotNull UiSounds sounds) {
        this.defaults = sounds;
        return this;
    }

    // ----------------------------------------------------------------- loading

    /**
     * Compiles a menu and registers it under an id.
     *
     * <p>Do this when configuration loads, never when a player asks: reading a
     * file is the expensive half and opening a menu is the cheap one.
     *
     * <p>A part that will not compile — an action that does not exist, a
     * mistyped enchantment — becomes a dead button and a line in the console,
     * and the rest of the menu still opens. A file that does not describe a
     * menu at all throws, because guessing would hide the mistake.
     *
     * @param id     what to call it, such as {@code kits}
     * @param config the file's root section
     * @return the compiled menu
     * @throws IllegalArgumentException if the file is not a menu
     */
    public @NotNull UiDefinition load(@NotNull String id, @NotNull ConfigurationSection config) {
        return load(id, config, (where, problem) ->
                debug.warn("In menu \"" + id + "\", " + where + ": " + problem));
    }

    /**
     * Compiles a menu, reporting bad parts wherever the caller wants them.
     *
     * @param id       what to call it
     * @param config   the file's root section
     * @param problems where to report bad parts
     * @return the compiled menu
     */
    public @NotNull UiDefinition load(@NotNull String id, @NotNull ConfigurationSection config,
                                      @NotNull Problems problems) {
        UiDefinition definition = compile(id, config, problems::found);
        runtime.register(definition);
        return definition;
    }

    /**
     * The menu files this plugin ships, installed, read and registered as one: a broken file costs only its own menu.
     *
     * <pre>{@code
     * MenuSet files = menus.files(MyPlugin.class).owned("menus/admin").editable("menus/user");
     * files.load();   // on enable, and on reload
     * }</pre>
     *
     * @param anchor a class packaged with the files
     * @return a new, empty set; keep it, so a reload knows what was read before
     * @since 1.811.0
     */
    public @NotNull MenuSet files(@NotNull Class<?> anchor) {
        return new MenuSet(this, anchor);
    }

    UiDefinition compile(String id, ConfigurationSection config, MenuLoader.Problems problems) {
        return MenuLoader.load(qualify(id), MenuComponents.expand(plugin, config, problems::found),
                actions::template, defaults, problems);
    }

    /** Swaps menus in and forgets others in one write. */
    void publish(Collection<UiDefinition> compiled, Collection<String> gone) {
        runtime.publish(compiled, gone.stream().map(this::qualify).toList());
    }

    /**
     * What is wrong with a menu file, without registering anything.
     *
     * <p>Compiles the section exactly as {@link #load(String, ConfigurationSection, Problems)}
     * would, against this plugin's actions, and answers every problem that load would report:
     * a structural mistake (a size that is not a row count, an unreadable slot) and each bad
     * part (an action that does not exist, a mistyped enchantment). Nothing is registered and
     * no open menu changes, so it is safe to ask about a file before it is written.
     *
     * <pre>{@code
     * List<String> problems = Menus.of(this).check(yaml);
     * if (!problems.isEmpty()) {
     *     refuse(problems.get(0));
     * }
     * }</pre>
     *
     * <p>Call it where the plugin would load its menus (the global thread): items resolve
     * materials and actions as they compile.
     *
     * @param config the file's root section
     * @return one line per problem, {@code where: what}; empty when the menu compiles clean
     * @since 1.307.0
     */
    public @NotNull List<String> check(@NotNull ConfigurationSection config) {
        List<String> problems = new java.util.ArrayList<>();
        try {
            compile("check", config, (where, problem) -> problems.add(where + ": " + problem));
        } catch (IllegalArgumentException structural) {
            problems.add(structural.getMessage());
        }
        return problems;
    }

    /**
     * What is wrong with the text of a menu file, with the line of each problem, without registering anything.
     *
     * <p>Says more than {@link #check(ConfigurationSection)}, which no longer has the text: a syntax error, a key
     * nothing reads with the one it was probably meant to be, a key written twice, a value of the wrong kind and a
     * material that does not exist. Those are hints: the menu opens with them.
     *
     * @param yaml the file's contents
     * @return one line per problem, {@code line 7, items.back.matrial: what}; empty when the menu is clean
     * @since 1.811.0
     */
    public @NotNull List<String> check(@NotNull String yaml) {
        return MenuReads.check(plugin, yaml, config -> { }, (config, problems) -> compile("check", config, problems))
                .stream().map(LoadReport.Problem::toString).toList();
    }

    /**
     * Registers an already-compiled menu.
     *
     * @param definition the menu
     * @return this
     */
    public @NotNull PluginMenus register(@NotNull UiDefinition definition) {
        runtime.register(definition);
        return this;
    }

    /**
     * A menu this plugin registered.
     *
     * @param id what it was called
     * @return the menu, or empty
     */
    public @NotNull Optional<UiDefinition> definition(@NotNull String id) {
        return Optional.ofNullable(runtime.definition(qualify(id)));
    }

    /**
     * Forgets every registered menu of this {@linkplain #namespace() namespace}.
     * A plugin that keeps its player and staff menus under two namespaces
     * reloads one without losing the other (since 1.804.0; before, both went).
     *
     * <p>For a reload: the definitions go, and menus already on screen keep
     * working until they close. Re-registering is what a reload does next.
     */
    public void unload() {
        runtime.clearDefinitions(namespace());
    }

    /**
     * Replaces a directory in this plugin's data folder with its packaged files.
     *
     * <p>{@link #files(Class)} with {@link MenuSet#owned} does this and loads them too, one broken file at a time.
     *
     * <p>Call this during startup before loading bundled menus, so updated files
     * replace old defaults while administrator changes outside this directory
     * remain untouched.
     *
     * <pre>{@code
     * Menus.of(this).refreshBundledDirectory(MyPlugin.class, "menus/admin");
     * }</pre>
     *
     * <p>The directory is read recursively from {@code anchor}'s artifact and is
     * staged before the existing target is replaced. If extracting or replacing
     * it fails, the previous target remains in place and a warning is logged.
     *
     * @param anchor the consumer plugin class packaged with the resources
     * @param resourceDirectory a relative resource and data-folder directory
     * @return whether the packaged directory replaced the target
     * @throws IllegalArgumentException if the directory is blank, absolute, or escapes the data folder
     */
    public boolean refreshBundledDirectory(@NotNull Class<?> anchor, @NotNull String resourceDirectory) {
        Path relative = BundledResources.relative(resourceDirectory);
        Path dataFolder = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        Path target = BundledResources.inside(dataFolder, relative);

        // Remembered even when the copy fails: the folder is the jar's either way, not the owner's.
        InstalledFiles.owned(plugin, relative);
        try {
            BundledResources.replaceDirectory(anchor, List.of(relative), dataFolder, target);
            return true;
        } catch (IOException | URISyntaxException | SecurityException failure) {
            debug.warn("Could not refresh bundled directory \"" + resourceDirectory + "\": "
                    + failure.getMessage());
            return false;
        }
    }

    /**
     * Installs and updates a directory of menus a server owner may edit.
     *
     * <p>{@link #files(Class)} with {@link MenuSet#editable(String...)} does this and loads them too, one broken file
     * at a time.
     *
     * <p>The same as {@link BundledFiles#refresh(Plugin, Class, String)} for a
     * directory: missing files are written, keys new since the owner last
     * reviewed the defaults are added, and a changed default waits in
     * {@code /exylialib updates} rather than overwriting a value the owner may
     * have chosen.
     *
     * <pre>{@code
     * Menus.of(this).refreshVersionedDirectory(MyPlugin.class, "menus");
     * }</pre>
     *
     * @param anchor the consumer plugin class packaged with the resources
     * @param resourceDirectory a relative resource and data-folder directory
     * @return {@code false} when something could not be read or written, each of which has been logged
     * @throws IllegalArgumentException if the directory is blank, absolute, or escapes the data folder
     * @since 1.156.1
     */
    public boolean refreshVersionedDirectory(@NotNull Class<?> anchor, @NotNull String resourceDirectory) {
        return BundledFiles.refresh(plugin, anchor, resourceDirectory);
    }

    // ------------------------------------------------------------------ opening

    /**
     * Opens a registered menu.
     *
     * <p>Safe from any thread: the work is moved onto the one that owns the
     * player, which is what makes this correct on Folia.
     *
     * @param viewer who to show it to
     * @param id     which menu
     * @return whether there is a menu by that name
     */
    public boolean open(@NotNull Player viewer, @NotNull String id) {
        return open(viewer, id, Map.of());
    }

    /**
     * Opens a registered menu with values it is about.
     *
     * <p>The context fills placeholders everywhere the menu draws — the title,
     * every fixed slot, every row — so a menu titled {@code %kit_name%} needs
     * no resolver of its own.
     *
     * <pre>{@code
     * menus.open(player, "leaderboard", Map.of("kit_name", kit.name()));
     * }</pre>
     *
     * @param viewer  who to show it to
     * @param id      which menu
     * @param context what it is about
     * @return whether there is a menu by that name
     */
    public boolean open(@NotNull Player viewer, @NotNull String id,
                        @NotNull Map<String, Object> context) {
        UiDefinition definition = runtime.definition(qualify(id));
        if (definition == null) {
            debug.warn("Something asked to open the menu \"" + id + "\", which is not loaded.");
            return false;
        }
        open(viewer, definition, context);
        return true;
    }

    /**
     * Opens a menu that was compiled but not registered.
     *
     * @param viewer     who to show it to
     * @param definition what to show
     * @param context    what it is about
     */
    public void open(@NotNull Player viewer, @NotNull UiDefinition definition,
                     @NotNull Map<String, Object> context) {
        Map<String, Object> copy = new LinkedHashMap<>(context);
        Tasks.of(plugin).runAtEntity(viewer, () -> runtime.open(viewer, definition, copy));
    }

    /**
     * Opens a menu and hands back the session it created.
     *
     * <p>For the caller that has to fill a list right away. Must be called on
     * the thread that owns the player, since it cannot return a session it has
     * not opened yet.
     *
     * @param viewer     who to show it to
     * @param definition what to show
     * @param context    what it is about
     * @return the session
     */
    public @NotNull UiSession openNow(@NotNull Player viewer, @NotNull UiDefinition definition,
                                      @NotNull Map<String, Object> context) {
        return runtime.open(viewer, definition, new LinkedHashMap<>(context));
    }

    /**
     * Opens a menu with its lists already filled.
     *
     * <p>What the caller that fills a list right away should use instead of
     * {@link #openNow(Player, UiDefinition, Map)} followed by
     * {@link UiSession#entries(String, java.util.Collection)}: the rows are in
     * before the menu is drawn, so every list slot is rendered once rather
     * than drawn as the pagination filler and immediately painted over. Must
     * be called on the thread that owns the player.
     *
     * @param viewer     who to show it to
     * @param definition what to show
     * @param context    what it is about
     * @param sections   the rows of each list, by section id
     * @return the session
     */
    public @NotNull UiSession openNow(@NotNull Player viewer, @NotNull UiDefinition definition,
                                      @NotNull Map<String, Object> context,
                                      @NotNull Map<String, ? extends Collection<UiEntry>> sections) {
        return runtime.open(viewer, definition, new LinkedHashMap<>(context), sections);
    }

    /**
     * Opens a registered menu whose only list is filled from a lambda, asked
     * again on every timed redraw.
     *
     * <p>For a list whose members change while somebody reads it: a mine
     * created or deleted shows up without reopening the menu. Only the rows
     * that came out different are drawn again, and the reader keeps their
     * page. The menu redraws every second unless its file says otherwise.
     *
     * <p>The lambda runs on the viewer's thread once a redraw, so it builds the
     * rows from what is in memory. Safe from any thread.
     *
     * <pre>{@code
     * menus.open(player, "mine_list", Map.of(),
     *         () -> mines.all().stream().map(MineListMenu::row).toList());
     * }</pre>
     *
     * @param viewer  who to show it to
     * @param id      which menu
     * @param context what it is about
     * @param rows    reads the list's rows as they are now
     * @return whether there is a menu by that name
     * @since 1.254.0
     */
    public boolean open(@NotNull Player viewer, @NotNull String id, @NotNull Map<String, Object> context,
                        @NotNull java.util.function.Supplier<? extends Collection<UiEntry>> rows) {
        UiDefinition definition = runtime.definition(qualify(id));
        if (definition == null) {
            debug.warn("Something asked to open the menu \"" + id + "\", which is not loaded.");
            return false;
        }
        Map<String, Object> copy = new LinkedHashMap<>(context);
        Tasks.of(plugin).runAtEntity(viewer, () -> openNow(viewer, definition, copy, rows));
        return true;
    }

    /**
     * Opens a menu whose only list is filled from a lambda, and hands back the
     * session. Must be called on the thread that owns the player.
     *
     * @param viewer     who to show it to
     * @param definition what to show
     * @param context    what it is about
     * @param rows       reads the list's rows as they are now
     * @return the session
     * @see #open(Player, String, Map, java.util.function.Supplier)
     * @since 1.254.0
     */
    public @NotNull UiSession openNow(@NotNull Player viewer, @NotNull UiDefinition definition,
                                      @NotNull Map<String, Object> context,
                                      @NotNull java.util.function.Supplier<? extends Collection<UiEntry>> rows) {
        UiSection only = definition.section();
        if (only == null) {
            return openNow(viewer, definition, context);
        }
        return runtime.openFollowing(viewer, definition, new LinkedHashMap<>(context), Map.of(only.id(), rows));
    }

    // ------------------------------------------------------------------ open ones

    /**
     * The menu a player has open, if it is one of this plugin's.
     *
     * @param viewer the player
     * @return the session, or empty
     */
    public @NotNull Optional<UiSession> session(@NotNull Player viewer) {
        UiSession session = runtime.publicSessionOf(viewer);
        return Optional.ofNullable(session);
    }

    /**
     * Redraws a menu the player already has open from new values, instead of
     * opening it again.
     *
     * <p>A screen is drawn from a snapshot: its context and rows are decided
     * when it opens, so {@link UiSession#refresh()} alone redraws the old one.
     * Opening it again re-sends every slot, replays the open sound and drops a
     * reader on page two back onto page one. This writes the new snapshot into
     * the open session and redraws it, keeping the page, clamped to what still
     * exists.
     *
     * <pre>{@code
     * Map<String, Object> context = Map.of("mine_id", mine.id());
     * if (!menus.update(player, "mine_levels", context, rows)) {
     *     menus.openNow(player, definition, context, Map.of(UiSection.MAIN, rows));
     * }
     * }</pre>
     *
     * <p>Only the slots that read something that changed are rendered: a
     * countdown shown on one card costs that card, not the menu. What a slot
     * shows for reasons no value names is not looked at again; ask for it with
     * {@link UiSession#invalidateSlot(int)} or {@link UiSession#refresh()}.
     *
     * <p>Call it on the thread that owns the player. From any other thread the
     * redraw is moved onto that one, and the answer says whether the menu was
     * open when it was asked.
     *
     * @param viewer  who is looking
     * @param id      the menu, as it was loaded
     * @param context values to write into the session; the ones not named are kept
     * @param rows    the main list's new rows, or {@code null} to keep the ones it has
     * @return {@code false} when that menu is not the one open, and nothing was
     *         touched: the caller's cue to open it
     * @since 1.253.0
     */
    public boolean update(@NotNull Player viewer, @NotNull String id,
                          @NotNull Map<String, ?> context, @Nullable Collection<UiEntry> rows) {
        String menuId = qualify(id);
        if (Tasks.of(plugin).isOwnedBy(viewer)) {
            return update(session(viewer).orElse(null), menuId, context, rows);
        }
        if (session(viewer).filter(open -> open.menuId().equals(menuId)).isEmpty()) {
            return false;
        }
        Map<String, ?> values = new LinkedHashMap<>(context);
        List<UiEntry> held = rows == null ? null : List.copyOf(rows);
        Tasks.of(plugin).runAtEntity(viewer, () -> update(session(viewer).orElse(null), menuId, values, held));
        return true;
    }

    /**
     * Redraws an open menu with no list from new values.
     *
     * @param viewer  who is looking
     * @param id      the menu, as it was loaded
     * @param context values to write into the session
     * @return {@code false} when that menu is not the one open
     * @see #update(Player, String, Map, Collection)
     * @since 1.253.0
     */
    public boolean update(@NotNull Player viewer, @NotNull String id, @NotNull Map<String, ?> context) {
        return update(viewer, id, context, null);
    }

    /** The decision behind {@link #update(Player, String, Map, Collection)}, against any session. */
    static boolean update(@Nullable UiSession session, String menuId,
                          Map<String, ?> context, @Nullable Collection<UiEntry> rows) {
        // Equal, not a suffix: "mines:levels" must not answer for "mines:mine_levels".
        if (session == null || !session.menuId().equals(menuId)) {
            return false;
        }
        if (MenuRuntime.update(session, context, rows)) {
            return true;
        }
        context.forEach(session::context);
        if (rows != null) {
            session.entries(rows);
        }
        session.refresh();
        return true;
    }

    /**
     * Every menu of this plugin that somebody has open right now.
     *
     * <p>What a timer that redraws open screens should walk. Asking every player
     * on the server whether they have something open is the same answer for far
     * more work, and it grows with the player count rather than with the number
     * of menus actually on screen.
     *
     * @return the open sessions, empty when nobody has one
     */
    public @NotNull List<UiSession> sessions() {
        return runtime.publicSessions();
    }

    /**
     * Takes a player back to the menu they came from.
     *
     * @param viewer the player
     * @return whether there was anywhere to go
     */
    public boolean back(@NotNull Player viewer) {
        return runtime.back(viewer);
    }

    /**
     * What a player left behind in a menu the last time they closed it.
     *
     * <p>The page of each list is put back on its own. This is for the rest of
     * where they were — the tab that was open, and anything else the menu
     * marked with {@link UiSession#remember(String...)}. Read it before
     * opening, because which tab was open decides which rows the menu builds:
     *
     * <pre>{@code
     * Object tab = menus.remembered(player, "effects").get("category");
     * }</pre>
     *
     * <p>Reading does not consume it, and nothing is put back behind the
     * caller's back: what to do with it is the menu's decision.
     *
     * @param viewer who is about to open it
     * @param menuId the menu
     * @return what they left, empty when there is nothing worth putting back
     * @since 1.84.4
     */
    public @NotNull Map<String, Object> remembered(@NotNull Player viewer, @NotNull String menuId) {
        return runtime.remembered(viewer, qualify(menuId));
    }

    /** Forgets where a player has been, so back has nowhere to go. */
    public void clearHistory(@NotNull Player viewer) {
        runtime.clearHistory(viewer);
    }

    /**
     * Closes whatever menu a player has open, if it is one of this plugin's.
     *
     * @param viewer the player
     */
    public void close(@NotNull Player viewer) {
        session(viewer).ifPresent(UiSession::close);
    }

    /** Qualifies a short id with this plugin's namespace, for readable logs. */
    private String qualify(String id) {
        return id.indexOf(':') >= 0 ? id : actions.namespace() + ':' + id;
    }

    /** The definitions this plugin registered, for diagnostics. */
    public @NotNull Map<String, UiDefinition> definitions() {
        return runtime.definitions();
    }

    /** The action namespace these menus compile against. */
    public @NotNull String namespace() {
        return actions.namespace();
    }

    /** The runtime, for the library's own lifecycle. Not part of the API. */
    @org.jetbrains.annotations.ApiStatus.Internal
    public @Nullable MenuRuntime runtime() {
        return runtime;
    }
}
