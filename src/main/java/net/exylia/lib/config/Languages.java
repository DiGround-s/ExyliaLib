package net.exylia.lib.config;

import net.exylia.lib.config.internal.BundledResources;
import net.exylia.lib.config.internal.DefaultsMerge;
import net.exylia.lib.config.internal.InstalledFiles;
import net.exylia.lib.config.internal.YamlLines;
import net.exylia.lib.debug.Debug;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * The language a plugin's menus and messages are written in.
 *
 * <p>Each language is a folder of complete files under {@code lang/} in the
 * data folder, chosen by the {@code language} key of the plugin's
 * {@code config.yml}:
 *
 * <pre>
 * plugins/MyPlugin/config.yml          language: es
 * plugins/MyPlugin/lang/es/messages.yml
 * plugins/MyPlugin/lang/es/menus/...
 * </pre>
 *
 * <p>The server's language is set once, in ExyliaLib's own {@code config.yml};
 * a plugin whose {@code language} is {@code default} — what a fresh install
 * writes — follows it, and any other value sets that plugin alone.
 *
 * <p>A plugin packages its files the same way, under {@code lang/<code>/} in the
 * jar. English is the base every other language is laid over, so a file or a
 * key not translated yet still arrives, in English. A code nothing is packaged
 * for — {@code custom}, or one an owner invented — is simply English to start
 * from, and the owner's to rewrite.
 *
 * <pre>{@code
 * Configs.define(this, "config", Settings.class)          // declares String language, Languages.DEFAULT
 *         .version(4).migration(3, Languages.ADOPT_EXISTING).load();
 * Configs.define(this, "messages", Messages.class).translated().load();
 * Languages.refresh(this, MyPlugin.class, "menus");
 * File main = Languages.file(this, "menus/main.yml");
 * }</pre>
 *
 * <p><b>Servers that ran the plugin before it was translated</b> keep what they
 * edited: the first time a translated file is asked for, the one at its old
 * place ({@code menus/}, {@code messages.yml}) moves to {@code lang/custom/},
 * reviewed defaults included, and {@link #ADOPT_EXISTING} points the existing
 * {@code config.yml} at it. A fresh install has neither and starts in English.
 *
 * <p>{@code config.yml} is read straight from disk every time, so it has to be
 * loaded before the files that follow it, and a reload picks up a changed
 * language without a restart.
 *
 * <p>A catalogue (a plugin's jobs, kits or items) works the same way: {@code items/<id>.yml} holds the whole
 * entry, {@code lang/<code>/items/<id>.yml} only its text, and {@link #refresh} installs the two laid together.
 * A plugin that moves a catalogue here after it already had a language calls {@link #adoptCatalogue} first.
 *
 * <p><b>Overlays</b> (1.779.0) are a named variant of the wording, such as a clans plugin that says town instead of
 * clan: {@code lang/<code>/overlays/<name>/} holds only the keys it rewrites, and while {@link #overlay} has it on,
 * every translated file is read as the base file with those keys laid on top. See {@code docs/config.md}.
 *
 * @since 1.214.0
 */
public final class Languages {

    /** The key in {@code config.yml} that names the language. */
    public static final String KEY = "language";

    /** The language every other is laid over, and the one a fresh install uses. */
    public static final String ENGLISH = "en";

    /** A plugin's language that follows ExyliaLib's, and what a fresh install writes. */
    public static final String DEFAULT = "default";

    /** Where the files of a server that predates translations are moved. */
    public static final String CUSTOM = "custom";

    /**
     * The config migration that keeps a server on the files it already had.
     *
     * <p>Register it on {@code config.yml} at the version that introduces the
     * {@code language} key: it runs only for a file written before that, which
     * is exactly a server that already ran the plugin.
     */
    public static final Migration ADOPT_EXISTING = data -> {
        if (!data.contains(KEY)) {
            data.set(KEY, CUSTOM);
        }
    };

    private static final String FOLDER = "lang";
    private static final String LIBRARY = "ExyliaLib";
    private static final Pattern CODE = Pattern.compile("[a-z0-9_-]{1,32}");

    /** Languages set from code, by plugin name, ahead of any {@code config.yml}. */
    private static final Map<String, String> CHOSEN = new ConcurrentHashMap<>();

    /** Each {@code config.yml}'s language, with the date and size it was read at, so it is parsed only when it changes. */
    private static final Map<File, ReadCode> READ = new ConcurrentHashMap<>();

    private record ReadCode(long modified, long size, String code) {
    }

    private static final String OVERLAYS = "overlays";

    /** The overlays each plugin has on, by plugin name, in the order turned on, each with the language it was installed in. */
    private static final Map<String, Map<String, String>> ACTIVE = new ConcurrentHashMap<>();

    private Languages() {
    }

    /**
     * Sets a plugin's language from code, for a plugin that keeps its settings
     * somewhere other than {@code config.yml}, such as a database.
     *
     * <p>Wins over the plugin's {@code config.yml}; {@link #DEFAULT} or
     * {@code null} goes back to reading it. Reload the plugin's files after
     * calling this so they are read in the new language.
     *
     * @param plugin the plugin
     * @param code   a language code such as {@code es}, or {@code null}
     * @since 1.237.0
     */
    public static void use(@NotNull Plugin plugin, @Nullable String code) {
        String clean = code == null ? DEFAULT : code.trim().toLowerCase(Locale.ROOT);
        if (clean.equals(DEFAULT) || !CODE.matcher(clean).matches()) {
            CHOSEN.remove(plugin.getName());
        } else {
            CHOSEN.put(plugin.getName(), clean);
        }
    }

    /**
     * The language a plugin speaks.
     *
     * <p>What its {@code config.yml} names; {@code default}, or no value at
     * all, means the one ExyliaLib's {@code config.yml} names, and English when
     * that names none either.
     *
     * @param plugin the plugin
     * @return a lower-case code such as {@code en}, {@code es} or {@code custom}
     */
    public static @NotNull String code(@NotNull Plugin plugin) {
        String chosen = CHOSEN.get(plugin.getName());
        if (chosen != null) {
            return chosen;
        }
        String own = read(plugin, plugin.getDataFolder());
        if (!own.equals(DEFAULT)) {
            return own;
        }
        // The library's folder sits next to every plugin's.
        File library = new File(plugin.getDataFolder().getParentFile(), LIBRARY);
        String shared = plugin.getName().equals(LIBRARY) ? DEFAULT : read(plugin, library);
        return shared.equals(DEFAULT) ? ENGLISH : shared;
    }

    /** The language one data folder's {@code config.yml} names, or {@link #DEFAULT}. */
    private static String read(Plugin plugin, File dataFolder) {
        File config = new File(dataFolder, "config.yml");
        if (!config.isFile()) {
            return DEFAULT;
        }
        long modified = config.lastModified();
        long size = config.length();
        ReadCode known = READ.get(config);
        if (known != null && known.modified() == modified && known.size() == size) {
            return known.code();
        }
        String code = parse(plugin, dataFolder, config);
        READ.put(config, new ReadCode(modified, size, code));
        return code;
    }

    private static String parse(Plugin plugin, File dataFolder, File config) {
        String raw = YamlConfiguration.loadConfiguration(config).getString(KEY, DEFAULT);
        String code = raw.trim().toLowerCase(Locale.ROOT);
        if (!CODE.matcher(code).matches()) {
            Debug.of(plugin).warn("language \"" + raw + "\" in " + dataFolder.getName()
                    + "/config.yml is not a language code (letters, digits, - and _), so it is ignored.");
            return DEFAULT;
        }
        return code;
    }

    /**
     * Where a translated file lives, relative to the data folder.
     *
     * <p>Moves the file from its place before translations into
     * {@code lang/custom/} first, if it is still there.
     *
     * @param plugin   the plugin
     * @param resource the path inside a language folder, such as {@code menus/main.yml}
     * @return {@code lang/<code>/<resource>}
     */
    public static @NotNull String path(@NotNull Plugin plugin, @NotNull String resource) {
        Path relative = BundledResources.relative(resource);
        adopt(plugin, relative);
        return FOLDER + "/" + code(plugin) + "/" + slashed(relative);
    }

    /**
     * The file {@link #path(Plugin, String)} names.
     *
     * @param plugin   the plugin
     * @param resource the path inside a language folder
     * @return the file in the data folder, which may not exist
     */
    public static @NotNull File file(@NotNull Plugin plugin, @NotNull String resource) {
        return new File(plugin.getDataFolder(), path(plugin, resource));
    }

    /**
     * Installs and updates a translated file or directory the owner may edit.
     *
     * <p>{@link BundledFiles#refresh(Plugin, Class, String)} for the current
     * language: missing files are written, new keys added, and a changed default
     * waits in {@code /exylialib updates}.
     *
     * @param plugin   the plugin
     * @param anchor   a class packaged with the resources
     * @param resource the path inside a language folder, the same in the jar and on disk
     * @return {@code false} when something could not be read or written, each of which is logged
     */
    public static boolean refresh(@NotNull Plugin plugin, @NotNull Class<?> anchor, @NotNull String resource) {
        Path target = Path.of(path(plugin, resource));
        return BundledFiles.refresh(plugin, anchor, layers(plugin, resource), target, resource);
    }

    /**
     * Replaces a translated directory with its packaged files, dropping edits.
     *
     * <p>For screens the plugin owns rather than the server owner, such as
     * admin menus, which are rewritten from the jar on every start.
     *
     * @param plugin   the plugin
     * @param anchor   a class packaged with the resources
     * @param resource the directory inside a language folder
     * @return whether the directory was replaced; a failure is logged and leaves the old one
     */
    public static boolean replace(@NotNull Plugin plugin, @NotNull Class<?> anchor, @NotNull String resource) {
        Path dataFolder = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        Path target = BundledResources.inside(dataFolder, Path.of(path(plugin, resource)));
        InstalledFiles.owned(plugin, Path.of(path(plugin, resource)));
        try {
            BundledResources.replaceDirectory(anchor, layers(plugin, resource), dataFolder, target);
            return true;
        } catch (IOException | URISyntaxException | SecurityException failure) {
            Debug.of(plugin).warn("Could not refresh bundled directory \"" + target + "\": "
                    + failure.getMessage());
            return false;
        }
    }

    // ------------------------------------------------------------------
    // Overlays
    // ------------------------------------------------------------------

    /**
     * Turns a named overlay of the plugin's wording on or off.
     *
     * <p>An overlay holds only the keys it rewrites, packaged at {@code lang/<code>/overlays/<name>/} the same
     * way as the language folders ({@code lang/en/overlays/<name>/} under every other language). Turning it on
     * installs those files for the current language like {@link #refresh} does, so the owner may edit them too.
     * While it is on, {@link #yaml}, translated configs, screen words and {@link #overlaid} read each file's base
     * and lay the overlay's keys on top: a key the overlay leaves out, an owner's edit included, comes from the
     * base. A plugin that never calls this reads exactly what it did before.
     *
     * <p>Call it on enable and on every reload, after {@code config.yml} is read and before the files that follow
     * the language; when it returns {@code true}, reload what was already read.
     *
     * @param plugin  the plugin
     * @param anchor  a class packaged with the overlay's files
     * @param name    the overlay, letters, digits, {@code -} and {@code _}, such as {@code towns}
     * @param enabled whether it is on
     * @return whether what the files read changed: it was turned on or off, or installed for a new language
     * @since 1.779.0
     */
    public static synchronized boolean overlay(@NotNull Plugin plugin, @NotNull Class<?> anchor,
                                               @NotNull String name, boolean enabled) {
        String clean = name.trim().toLowerCase(Locale.ROOT);
        if (!CODE.matcher(clean).matches()) {
            throw new IllegalArgumentException("\"" + name + "\" is not an overlay name (letters, digits, - and _)");
        }
        Map<String, String> active = new LinkedHashMap<>(ACTIVE.getOrDefault(plugin.getName(), Map.of()));
        if (!enabled) {
            boolean removed = active.remove(clean) != null;
            store(plugin, active);
            return removed;
        }
        String code = code(plugin);
        if (code.equals(active.get(clean))) {
            return false;
        }
        String resource = OVERLAYS + "/" + clean;
        if (BundledFiles.packaged(anchor, FOLDER + "/" + ENGLISH + "/" + resource)
                || BundledFiles.packaged(anchor, FOLDER + "/" + code + "/" + resource)) {
            refresh(plugin, anchor, resource);
        }
        active.put(clean, code);
        store(plugin, active);
        return true;
    }

    private static void store(Plugin plugin, Map<String, String> active) {
        if (active.isEmpty()) {
            ACTIVE.remove(plugin.getName());
        } else {
            // A fresh map each time, never changed after: readers take it without the lock.
            ACTIVE.put(plugin.getName(), java.util.Collections.unmodifiableMap(active));
        }
    }

    /**
     * The overlays a plugin has on, in the order they were turned on: a later one wins over an earlier one.
     *
     * @param plugin the plugin
     * @return the overlay names, empty for a plugin with none
     * @since 1.779.0
     */
    public static @NotNull List<String> overlays(@NotNull Plugin plugin) {
        return List.copyOf(ACTIVE.getOrDefault(plugin.getName(), Map.of()).keySet());
    }

    /**
     * The overlay files laid over a translated file, lowest first; only those that exist.
     *
     * @param plugin   the plugin
     * @param resource the path inside a language folder, such as {@code menus/main.yml}
     * @return {@code lang/<code>/overlays/<name>/<resource>} for each overlay on
     * @since 1.779.0
     */
    public static @NotNull List<File> overlayFiles(@NotNull Plugin plugin, @NotNull String resource) {
        List<String> names = overlays(plugin);
        if (names.isEmpty()) {
            return List.of();
        }
        String inner = slashed(BundledResources.relative(resource));
        File language = new File(plugin.getDataFolder(), FOLDER + "/" + code(plugin));
        List<File> files = new ArrayList<>();
        for (String name : names) {
            File file = new File(language, OVERLAYS + "/" + name + "/" + inner);
            if (file.isFile()) {
                files.add(file);
            }
        }
        return files;
    }

    /**
     * Lays the plugin's overlays for a translated file over its base, already read.
     *
     * <p>Section by section: a key the overlay holds replaces the base's, a list included (a list is one value),
     * and every other key keeps the base's. An overlay that does not parse is reported and skipped.
     *
     * @param plugin   the plugin
     * @param resource the path inside a language folder
     * @param base     the base file's contents, changed in place
     * @return {@code base}
     * @since 1.779.0
     */
    public static @NotNull YamlConfiguration overlaid(@NotNull Plugin plugin, @NotNull String resource,
                                                      @NotNull YamlConfiguration base) {
        for (File file : overlayFiles(plugin, resource)) {
            YamlConfiguration overlay = new YamlConfiguration();
            try {
                YamlLines.refuseLoops(file.toPath());
                overlay.load(file);
            } catch (IOException | InvalidConfigurationException broken) {
                Debug.of(plugin).warn("The overlay " + file.getPath() + " could not be read, so "
                        + resource + " shows without it: " + broken.getMessage());
                continue;
            }
            layOver(overlay, base);
        }
        return base;
    }

    /**
     * A translated file as the plugin reads it: the base file in its language with the overlays on top.
     *
     * <p>What a plugin reading its own YAML (menus) uses in place of
     * {@code YamlConfiguration.loadConfiguration(Languages.file(plugin, resource))}.
     *
     * @param plugin   the plugin
     * @param resource the path inside a language folder, such as {@code menus/main.yml}
     * @return the merged contents, empty when the file is missing
     * @since 1.779.0
     */
    public static @NotNull YamlConfiguration yaml(@NotNull Plugin plugin, @NotNull String resource) {
        File file = file(plugin, resource);
        try {
            YamlLines.refuseLoops(file.toPath());
        } catch (IOException unreadable) {
            // Bukkit says so below, or stays quiet about a file that is not there.
        } catch (InvalidConfigurationException loop) {
            Debug.of(plugin).warn(file.getPath() + " could not be read: " + loop.getMessage());
            return overlaid(plugin, resource, new YamlConfiguration());
        }
        return overlaid(plugin, resource, YamlConfiguration.loadConfiguration(file));
    }

    /** Copies every key of {@code from} into {@code to}, section by section; anything else replaces whole. */
    static void layOver(ConfigurationSection from, ConfigurationSection to) {
        for (String key : from.getKeys(false)) {
            Object value = from.get(key);
            if (value instanceof ConfigurationSection section) {
                ConfigurationSection target = to.getConfigurationSection(key);
                layOver(section, target != null ? target : to.createSection(key));
            } else {
                to.set(key, value);
            }
        }
    }

    /**
     * Moves a catalogue from its place before it was per language into the language the plugin is on.
     *
     * <p>For a plugin whose {@code config.yml} already names a language when its catalogue moves under
     * {@code lang/}: {@link #ADOPT_EXISTING} never runs for it, and {@link #path} alone would park the files
     * in {@code lang/custom/}, a language the server is not on, and install fresh ones in their place.
     *
     * <p>Call it before anything asks for the catalogue's path. A YAML file still equal to what the jar
     * packages is dropped, so {@link #refresh} installs it translated. Any other file moves with every edit
     * it holds; the jar's copy becomes its reviewed defaults, so the keys the owner did not change wait in
     * {@code /exylialib updates} with their translation. A file already at the new place is left for
     * {@link #path}, which moves it to {@code lang/custom/}, never over anything.
     *
     * @param plugin   the plugin
     * @param anchor   a class packaged with the resources
     * @param resource the file or directory, the same in the jar and at its old place in the data folder
     * @since 1.530.0
     */
    public static void adoptCatalogue(@NotNull Plugin plugin, @NotNull Class<?> anchor, @NotNull String resource) {
        Path dataFolder = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        Path legacy = BundledResources.inside(dataFolder, BundledResources.relative(resource));
        if (!Files.exists(legacy)) {
            return;
        }
        Path language = dataFolder.resolve(FOLDER).resolve(code(plugin));
        Path reviewed = dataFolder.resolve(BundledFiles.REVIEWED);
        try (var files = Files.walk(legacy)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                Path inner = dataFolder.relativize(file);
                Path target = language.resolve(inner);
                if (Files.exists(target)) {
                    continue;
                }
                String shipped = packagedYaml(anchor, inner);
                if (shipped != null && isSameYaml(file, shipped)) {
                    Files.delete(file);
                    Files.deleteIfExists(reviewed.resolve(inner));
                } else {
                    BundledResources.move(file, target);
                    Path review = reviewed.resolve(dataFolder.relativize(language)).resolve(inner);
                    if (Files.exists(reviewed.resolve(inner))) {
                        BundledResources.move(reviewed.resolve(inner), review);
                    } else if (shipped != null) {
                        BundledResources.write(review, shipped);
                    }
                    Debug.of(plugin).log("Moved " + slashed(inner) + " to " + slashed(dataFolder.relativize(target))
                            + " so the edits it holds are kept.");
                }
                removeEmptyParents(dataFolder, file.getParent());
            }
        } catch (IOException | SecurityException failure) {
            Debug.of(plugin).warn("Could not move " + slashed(dataFolder.relativize(legacy)) + " into "
                    + slashed(dataFolder.relativize(language)) + ": " + failure.getMessage());
        }
    }

    private static @Nullable String packagedYaml(Class<?> anchor, Path inner) throws IOException {
        String name = slashed(inner);
        if (!name.endsWith(".yml") && !name.endsWith(".yaml")) {
            return null;
        }
        try (InputStream in = BundledResources.open(anchor.getClassLoader(), name)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static boolean isSameYaml(Path file, String text) throws IOException {
        try {
            YamlConfiguration disk = DefaultsMerge.yaml();
            YamlLines.refuseLoops(file);
            disk.load(file.toFile());
            YamlConfiguration shipped = DefaultsMerge.yaml();
            shipped.loadFromString(text);
            return DefaultsMerge.same(disk, shipped);
        } catch (InvalidConfigurationException broken) {
            return false;
        }
    }

    /**
     * The packaged paths a translated resource is assembled from, lowest first.
     *
     * <p>The untranslated path comes first so a plugin whose English files still
     * sit at the root of its jar keeps working.
     */
    static List<Path> layers(Plugin plugin, String resource) {
        Path relative = BundledResources.relative(resource);
        String code = code(plugin);
        List<Path> layers = new ArrayList<>(List.of(relative, Path.of(FOLDER, ENGLISH).resolve(relative)));
        if (!code.equals(ENGLISH)) {
            layers.add(Path.of(FOLDER, code).resolve(relative));
        }
        return layers;
    }

    /**
     * Moves a file from before translations into {@code lang/custom/}.
     *
     * <p>Never over a file already there, so it can never overwrite a custom
     * translation. Its reviewed defaults move with it, or every edit would look
     * like a pending update the first time the file is compared.
     */
    private static void adopt(Plugin plugin, Path relative) {
        Path dataFolder = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        Path legacy = BundledResources.inside(dataFolder, relative);
        if (!Files.exists(legacy)) {
            return;
        }
        try {
            boolean moved = merge(legacy, dataFolder.resolve(FOLDER).resolve(CUSTOM).resolve(relative));
            for (String kind : List.of("files", "configs")) {
                Path reviewed = dataFolder.resolve(".defaults").resolve(kind);
                if (Files.exists(reviewed.resolve(relative))) {
                    merge(reviewed.resolve(relative), reviewed.resolve(FOLDER).resolve(CUSTOM).resolve(relative));
                }
            }
            removeEmptyParents(dataFolder, legacy.getParent());
            if (moved) {
                Debug.of(plugin).log("Moved " + slashed(relative) + " to " + FOLDER + "/" + CUSTOM + "/"
                        + slashed(relative) + " so the edits it holds are kept.");
            }
        } catch (IOException | SecurityException failure) {
            Debug.of(plugin).warn("Could not move " + slashed(relative) + " into " + FOLDER + "/"
                    + CUSTOM + "/: " + failure.getMessage());
        }
    }

    /**
     * Moves a file or directory to where it is adopted, file by file into a
     * directory that already exists.
     *
     * <p>A directory adopted piece by piece — {@code menus/admin} before the
     * rest of {@code menus} — still arrives whole. A file already at its new
     * place is never overwritten, and its old copy stays where it was.
     *
     * @return whether anything moved
     */
    private static boolean merge(Path from, Path to) throws IOException {
        if (Files.notExists(to)) {
            BundledResources.move(from, to);
            return true;
        }
        if (!Files.isDirectory(from) || !Files.isDirectory(to)) {
            return false;
        }
        boolean moved = false;
        try (var children = Files.list(from)) {
            for (Path child : children.toList()) {
                moved |= merge(child, to.resolve(child.getFileName().toString()));
            }
        }
        try (var left = Files.list(from)) {
            if (left.findAny().isEmpty()) {
                Files.delete(from);
            }
        }
        return moved;
    }

    private static void removeEmptyParents(Path dataFolder, Path directory) throws IOException {
        while (directory != null && !directory.equals(dataFolder) && directory.startsWith(dataFolder)) {
            try (var entries = Files.list(directory)) {
                if (entries.findAny().isPresent()) {
                    return;
                }
            }
            Files.delete(directory);
            directory = directory.getParent();
        }
    }

    private static String slashed(Path relative) {
        return relative.toString().replace('\\', '/');
    }
}
