package net.exylia.lib.ui;

import net.exylia.lib.config.Languages;
import net.exylia.lib.config.internal.BundledResources;
import net.exylia.lib.debug.Debug;
import net.exylia.lib.ui.internal.MenuReads;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * The menu files a plugin ships: installed, read and registered in one call, and again on every reload.
 *
 * <pre>{@code
 * MenuSet files = menus.files(MyPlugin.class)
 *         .owned("menus/admin")          // rewritten from the jar on every load
 *         .editable("menus/user");       // the owner's to edit
 * files.load();                          // on enable, and on reload
 * }</pre>
 *
 * <p>Every {@code .yml} the jar ships under those folders is a menu, so there is no list of ids to keep: the id is
 * the path inside the language folder without the extension, relative to {@link #root}. A file that does not parse,
 * is empty or does not describe a menu costs only itself: the version read before stays, or on a first load the
 * jar's own, and the console names the file, the line and the key. The file itself is never changed. A menu no
 * longer listed is forgotten, and menus on screen keep the version they opened with.
 *
 * <p>When the jar cannot be listed, as after replacing it on a running server, the menus already on disk are read
 * and the report is not {@link LoadReport#ok() ok}: it has one more entry, named after the folder, with the reason.
 *
 * <p>Menus registered in any other way are not touched, so an id has one owner: when two sets list the same one,
 * the last to load is opened, and the one that stops listing it takes it away from both. Never call
 * {@link PluginMenus#unload()} before {@link #load()}: it throws away the versions a broken file falls back to.
 *
 * <p>Since a broken file of the owner's may open the jar's version, a button they removed can be back until they fix
 * it: what a button may do is decided by its action's permission, never by the button being absent.
 *
 * <p>Keep one instance. Call {@link #load()} on the global thread, once the plugin's actions are registered; the new
 * versions are swapped in at once, so a region opening a menu meanwhile always finds one.
 *
 * @since 1.811.0
 */
public final class MenuSet {

    private final PluginMenus menus;
    private final Class<?> anchor;
    private final Plugin plugin;
    private final Debug debug;

    private final List<String> owned = new ArrayList<>();
    private final List<Supplier<? extends Collection<String>>> editable = new ArrayList<>();
    private final List<Supplier<? extends Collection<String>>> except = new ArrayList<>();
    private final Map<String, Consumer<ConfigurationSection>> prepared = new HashMap<>();
    private String root = "";

    /** What this set answers for, by id, with the path each comes from. */
    private Map<String, String> listed = Map.of();
    private String language;
    private volatile LoadReport report;

    MenuSet(PluginMenus menus, Class<?> anchor) {
        this.menus = menus;
        this.anchor = anchor;
        this.plugin = menus.plugin();
        this.debug = Debug.of(plugin);
        this.report = new LoadReport(plugin.getName(), "", List.of(), 0);
    }

    /** The folder ids are written from: with {@code menus}, {@code menus/user/shop.yml} is {@code user/shop}. */
    public @NotNull MenuSet root(@NotNull String folder) {
        root = folder.endsWith("/") ? folder : folder + "/";
        return this;
    }

    /** Folders rewritten from the jar on every load, such as the staff menus. */
    public @NotNull MenuSet owned(@NotNull String... folders) {
        owned.addAll(Arrays.asList(folders));
        return this;
    }

    /** Folders, or single files, installed once and then the server owner's, as {@link Languages#refresh} does. */
    public @NotNull MenuSet editable(@NotNull String... paths) {
        List<String> fixed = List.of(paths);
        return editable(() -> fixed);
    }

    /** The same, asked again on every load: the menus of the modules running now. */
    public @NotNull MenuSet editable(@NotNull Supplier<? extends Collection<String>> paths) {
        editable.add(paths);
        return this;
    }

    /** Ids under those folders that are not menus: installed, never compiled. */
    public @NotNull MenuSet except(@NotNull String... ids) {
        List<String> fixed = List.of(ids);
        return except(() -> fixed);
    }

    /** The same, asked again on every load: menus whose actions nobody registered, as of a module that is off. */
    public @NotNull MenuSet except(@NotNull Supplier<? extends Collection<String>> ids) {
        except.add(ids);
        return this;
    }

    /** Changes a menu's contents in memory before it compiles, such as a click its file does not write. */
    public @NotNull MenuSet prepare(@NotNull String id, @NotNull Consumer<ConfigurationSection> change) {
        prepared.merge(id, change, Consumer::andThen);
        return this;
    }

    /** Installs, reads and registers every menu, and says how it went; the console already knows. */
    public synchronized @NotNull LoadReport load() {
        long started = System.nanoTime();
        List<String> theirs = editable.stream().flatMap(paths -> paths.get().stream()).distinct().toList();
        // The jar's folders first: a parent folder refreshed before them would offer the owner their changes.
        owned.forEach(folder -> Languages.replace(plugin, anchor, folder));
        theirs.forEach(path -> Languages.refresh(plugin, anchor, path));

        Map<String, Shipped> shipped = new TreeMap<>();
        Map<String, String> clashes = new HashMap<>();
        List<LoadReport.Entry> unlisted = new ArrayList<>();
        for (String path : Stream.concat(owned.stream(), theirs.stream()).toList()) {
            String failure = list(path, shipped, clashes);
            if (failure == null) continue;
            unlisted.add(new LoadReport.Entry(path, Languages.path(plugin, path), LoadReport.State.MISSING,
                    new LoadReport.Problem(0, "", "could not be listed from the jar: " + failure), List.of()));
            onDisk(path, shipped, clashes);
        }
        except.forEach(ids -> ids.get().forEach(shipped::remove));

        Map<String, UiDefinition> compiled = new HashMap<>();
        List<LoadReport.Entry> entries = new ArrayList<>();
        shipped.forEach((id, file) -> entries.add(clash(read(id, file, compiled), clashes.get(id))));

        Map<String, String> now = new HashMap<>();
        shipped.forEach((id, file) -> now.put(id, file.resource()));
        Set<String> gone = new HashSet<>(listed.keySet());
        gone.removeAll(now.keySet());
        menus.publish(compiled.values(), gone);
        listed = now;
        language = Languages.code(plugin);
        tell(entries);
        entries.addAll(unlisted);
        report = new LoadReport(plugin.getName(), language, entries, (System.nanoTime() - started) / 1_000_000);
        return report;
    }

    /** What the last {@link #load()} did. */
    public @NotNull LoadReport report() {
        return report;
    }

    /** Every menu of this set, in order, those that could not be registered included. */
    public synchronized @NotNull List<String> ids() {
        return listed.keySet().stream().sorted().toList();
    }

    // ------------------------------------------------------------------

    /** A menu the jar ships: its path inside a language folder, no extension, and its text in the language in force. */
    private record Shipped(String resource, String text) {
    }

    /** The disk's version, else the one read before, else the jar's. */
    private LoadReport.Entry read(String id, Shipped shipped, Map<String, UiDefinition> into) {
        String resource = shipped.resource() + ".yml";
        String path = Languages.path(plugin, resource);
        String text;
        try {
            File file = new File(plugin.getDataFolder(), path);
            if (!file.isFile()) throw new IOException(file.exists() ? "is a folder, not a file" : "the file is missing");
            // Not readString, which refuses a file saved in another encoding that opened until today.
            text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            return fallback(id, path, shipped, new LoadReport.Problem(0, "", String.valueOf(unreadable.getMessage())), into);
        }
        List<LoadReport.Problem> found = null;
        try {
            boolean[] clean = {true};
            YamlConfiguration config = MenuReads.parse(text);
            lay(id, resource, config);
            into.put(id, menus.compile(id, config, (where, problem) -> clean[0] = false));
            // A file as the jar ships it holds no mistake of the owner's, so it is not read twice to look for one.
            if (clean[0] && text.equals(shipped.text())) found = List.of();
        } catch (InvalidConfigurationException | RuntimeException | StackOverflowError | LinkageError broken) {
            return fallback(id, path, shipped, diagnose(id, resource, text).stream().findFirst()
                    .orElseGet(() -> new LoadReport.Problem(0, "", String.valueOf(broken.getMessage()))), into);
        }
        return new LoadReport.Entry(id, path, LoadReport.State.LOADED, null,
                found != null ? found : diagnose(id, resource, text));
    }

    private List<LoadReport.Problem> diagnose(String id, String resource, String text) {
        return MenuReads.check(plugin, text, config -> lay(id, resource, config),
                (config, problems) -> menus.compile(id, config, problems));
    }

    private LoadReport.Entry fallback(String id, String path, Shipped shipped, LoadReport.Problem error,
                                      Map<String, UiDefinition> into) {
        // What is in memory is in the language it was read in, so after a change of language the jar's words go first.
        boolean before = listed.containsKey(id) && menus.definition(id).isPresent();
        LoadReport.State state = before ? LoadReport.State.KEPT : LoadReport.State.MISSING;
        if (!before || !Languages.code(plugin).equals(language)) {
            // Without the overlays last: they are the owner's files too, and may be what is broken.
            for (boolean overlaid : new boolean[]{true, false}) {
                try {
                    YamlConfiguration config = MenuReads.parse(shipped.text());
                    if (overlaid) lay(id, shipped.resource() + ".yml", config);
                    else change(id, config);
                    into.put(id, menus.compile(id, config, (where, problem) -> { }));
                    state = LoadReport.State.BUNDLED;
                    break;
                } catch (InvalidConfigurationException | RuntimeException | StackOverflowError | LinkageError alsoBroken) {
                    // The owner's error is the one to report.
                }
            }
        }
        return new LoadReport.Entry(id, path, state, error, List.of());
    }

    private void lay(String id, String resource, YamlConfiguration config) {
        Languages.overlaid(plugin, resource, config);
        change(id, config);
    }

    private void change(String id, ConfigurationSection config) {
        Consumer<ConfigurationSection> change = prepared.get(id);
        if (change != null) change.accept(config);
    }

    /** Lists what the jar ships at a path in the language in force, English under it. Why it could not, or {@code null}. */
    private String list(String path, Map<String, Shipped> into, Map<String, String> clashes) {
        Path relative = BundledResources.relative(path);
        String code = Languages.code(plugin);
        List<Path> layers = Stream.of(relative, Path.of("lang", Languages.ENGLISH).resolve(relative), Path.of("lang", code).resolve(relative))
                .distinct().toList();
        Path staging = null;
        try {
            Path folder = Files.createDirectories(plugin.getDataFolder().toPath());
            staging = Files.createTempDirectory(folder, ".menus-");
            boolean single = BundledResources.extractLayers(anchor, layers, staging);
            try (Stream<Path> files = Files.walk(staging)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    String name = (single ? relative : relative.resolve(staging.relativize(file))).toString().replace('\\', '/');
                    if (!name.endsWith(".yml")) continue;
                    String resource = name.substring(0, name.length() - 4);
                    // Not readString: one file in another encoding would end the list there.
                    put(resource, new String(Files.readAllBytes(file), StandardCharsets.UTF_8), into, clashes);
                }
            }
            return null;
        } catch (IOException | URISyntaxException | SecurityException failure) {
            debug.error("The menus of \"" + path + "\" could not be listed from the jar, so those already on disk are read as they are: "
                    + failure.getMessage());
            return String.valueOf(failure.getMessage());
        } finally {
            BundledResources.deleteTree(staging);
        }
    }

    /** The menus of a path the jar did not list: the ones known from before and the files there are. */
    private void onDisk(String path, Map<String, Shipped> into, Map<String, String> clashes) {
        String folder = BundledResources.relative(path).toString().replace('\\', '/');
        Set<String> resources = new LinkedHashSet<>(listed.values().stream()
                .filter(resource -> (resource + ".yml").equals(folder) || resource.startsWith(folder + "/")).toList());
        Path place = Languages.file(plugin, path).toPath();
        try (Stream<Path> files = Files.walk(place)) {
            files.filter(Files::isRegularFile).sorted().map(file -> file.equals(place) ? folder
                            : folder + "/" + place.relativize(file).toString().replace('\\', '/'))
                    .filter(name -> name.endsWith(".yml"))
                    .forEach(name -> resources.add(name.substring(0, name.length() - 4)));
        } catch (IOException | UncheckedIOException none) {
            // Nothing was ever installed there; that the jar was not listed is already told.
        }
        // The jar's own text is unknown, so a broken file has only the version in use to fall back to.
        resources.forEach(resource -> put(resource, "", into, clashes));
    }

    private void put(String resource, String text, Map<String, Shipped> into, Map<String, String> clashes) {
        String id = resource.startsWith(root) ? resource.substring(root.length()) : resource;
        Shipped other = into.put(id, new Shipped(resource, text));
        if (other != null && !other.resource().equals(resource)) clashes.put(id, other.resource());
    }

    private static LoadReport.Entry clash(LoadReport.Entry entry, String other) {
        if (other == null) return entry;
        List<LoadReport.Problem> warnings = new ArrayList<>(entry.warnings());
        warnings.add(new LoadReport.Problem(0, "", "has the id of " + other + ".yml too, which is not used"));
        return new LoadReport.Entry(entry.id(), entry.file(), entry.state(), entry.error(), warnings);
    }

    private void tell(List<LoadReport.Entry> entries) {
        for (LoadReport.Entry entry : entries) {
            String menu = "Menu \"" + entry.id() + "\" of " + plugin.getName() + " (" + language + "), " + entry.file();
            entry.warnings().forEach(warning -> debug.warn(menu + ", " + warning));
            if (entry.error() == null) continue;
            debug.error(menu + ", " + entry.error() + ". " + switch (entry.state()) {
                case KEPT -> "The version in use stays";
                case BUNDLED -> "The plugin's own version opens instead";
                default -> "The menu does not open";
            } + " until the file is fixed and reloaded.");
        }
    }
}
