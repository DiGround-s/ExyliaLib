package net.exylia.lib.config.internal;

import net.exylia.lib.config.ConfigFile;
import net.exylia.lib.config.ConfigIssue;
import net.exylia.lib.config.Configs;
import net.exylia.lib.config.Languages;
import net.exylia.lib.config.Migration;
import net.exylia.lib.config.Schema;
import net.exylia.lib.task.Tasks;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.logging.Level;

/**
 * The working parts of a config file: read, bind, migrate, write.
 *
 * <p>Loading follows a fixed order, and each step exists for a reason:
 * <ol>
 *   <li><b>read</b> the file, falling back to defaults if it is unreadable;</li>
 *   <li><b>migrate</b> it to the current layout, so old keys are carried over
 *       before anything looks for them;</li>
 *   <li><b>bind</b> it to the record, reporting rather than throwing;</li>
 *   <li><b>write</b> it back when keys were added, so the file always shows the
 *       full set of options.</li>
 * </ol>
 *
 * @param <T> the schema record type
 */
public final class ConfigFileImpl<T> implements ConfigFile<T> {

    /** Key holding the layout version. Leading dot-free name, written first. */
    private static final String VERSION_KEY = "config-version";

    private final Plugin plugin;
    private final String name;
    private final Class<T> schemaType;
    private final SchemaNode schema;
    /** Taken once: the analysis behind it is cached, and the copy is a value. */
    private final Schema projection;
    private final int currentVersion;
    private final Map<Integer, Migration> migrations;
    private final boolean translated;
    /** Whether the defaults come from the packaged language file while the file stays in place. */
    private final boolean localizedDefaults;
    /** Where the file is, which moves with the language of a translated file. */
    private volatile File file;
    /** The file's path without extension, relative to the data folder. */
    private volatile String path;
    /** The defaults in the language they were last built for. */
    private volatile String defaultsLanguage;
    private volatile T translatedDefaults;
    /** Whether the last load hit a migration step that threw. */
    private boolean migrationFailed;
    private final List<Consumer<T>> listeners = new CopyOnWriteArrayList<>();

    /** Published atomically on reload; readers never see a half-applied config. */
    private volatile T values;
    /**
     * The values as the file holds them, without the language overlays laid over {@link #values}
     * ({@link Languages#overlay}); the same object when none applies. Writes render these, so an overlay's text
     * never lands in the base file.
     */
    private volatile T stored;
    private volatile List<ConfigIssue> issues = List.of();

    /**
     * Held while the file is read or written, so a write queued by
     * {@link #updateAsync} never lands between two others or under a reload.
     * Always taken before {@code this}, never after.
     */
    private final Object disk = new Object();
    /** The write {@link #updateAsync} queued and that has not started; guarded by {@code this}. */
    private CompletableFuture<Void> queued;

    public ConfigFileImpl(Plugin plugin, String name, Class<T> schemaType,
                          int currentVersion, Map<Integer, Migration> migrations, boolean translated) {
        this(plugin, name, schemaType, currentVersion, migrations, translated, false);
    }

    public ConfigFileImpl(Plugin plugin, String name, Class<T> schemaType, int currentVersion,
                          Map<Integer, Migration> migrations, boolean translated, boolean localizedDefaults) {
        this.plugin = plugin;
        this.name = name;
        this.schemaType = schemaType;
        this.schema = SchemaCache.of(schemaType, plugin.getName());
        this.projection = SchemaProjection.of(schemaType, plugin.getName());
        this.currentVersion = currentVersion;
        this.migrations = migrations;
        this.translated = translated;
        this.localizedDefaults = localizedDefaults;
        locate();
        this.values = defaults();
        this.stored = values;
    }

    /** Reads the file for the first time, creating it when absent. */
    public void initialLoad() {
        List<ConfigIssue> found = load();
        logIssues(found);
    }

    @Override
    public @NotNull T get() {
        return values;
    }

    @Override
    public @NotNull List<ConfigIssue> reload() {
        List<ConfigIssue> found;
        synchronized (disk) {
            // Both locks: a change queued between the flush and the read would
            // be overwritten by the file and then written back without itself.
            synchronized (this) {
                flushPending();
                found = load();
            }
        }
        logIssues(found);

        T snapshot = values;
        for (Consumer<T> listener : listeners) {
            try {
                listener.accept(snapshot);
            } catch (Throwable throwable) {
                plugin.getLogger().log(Level.SEVERE,
                        "A reload listener for " + name + ".yml threw an exception", throwable);
            }
        }
        return found;
    }

    @Override
    public void onReload(@NotNull Consumer<T> listener) {
        listeners.add(listener);
    }

    @Override
    public void save() {
        CompletableFuture<Void> covered;
        synchronized (disk) {
            synchronized (this) {
                covered = queued;
                queued = null;
            }
            writeValues();
        }
        // The values just written include whatever the queued write was for.
        if (covered != null) {
            covered.complete(null);
        }
    }

    private void writeValues() {
        YamlConfiguration yaml = readFile(new ArrayList<>());
        if (yaml == null) {
            plugin.getLogger().warning("Not saving " + name + ".yml: it could not be read, "
                    + "and overwriting it would discard whatever is in there.");
            return;
        }
        render(yaml, stored);
        writeFile(yaml);
    }

    /** Writes the schema into the YAML tree, including the file header. */
    private void render(YamlConfiguration yaml, T snapshot) {
        Binder.write(yaml, schema, snapshot, defaults(), "");
        // Removed before it is written so it lands last. A migration sets it
        // while rewriting, and Bukkit keeps a key where it first appeared, so
        // without this a migrated file opens with its own bookkeeping.
        yaml.set(VERSION_KEY, null);
        yaml.set(VERSION_KEY, currentVersion);
        // The leading null renders as a blank line, separating this bookkeeping
        // key from the settings that matter to the reader.
        yaml.setComments(VERSION_KEY, java.util.Arrays.asList(
                null,
                "Layout version of this file. ExyliaLib uses it to upgrade the file automatically.",
                "Do not edit."));

        List<String> header = Binder.header(schema);
        if (!header.isEmpty()) {
            yaml.options().setHeader(header);
        }
    }

    @Override
    public void update(@NotNull UnaryOperator<T> change) {
        synchronized (disk) {
            synchronized (this) {
                apply(change);
            }
            save();
        }
    }

    @Override
    public @NotNull CompletableFuture<Void> updateAsync(@NotNull UnaryOperator<T> change) {
        CompletableFuture<Void> write;
        synchronized (this) {
            apply(change);
            if (queued != null) {
                // Not started yet, and it writes the values as they are when it does.
                return queued;
            }
            write = new CompletableFuture<>();
            queued = write;
        }
        if (!plugin.isEnabled() || !schedule(write)) {
            write(write);
        }
        return write;
    }

    /** Applies a change to the values read and, when an overlay sits over them, to the values the file holds. */
    private void apply(UnaryOperator<T> change) {
        boolean layered = stored != values;
        values = change.apply(values);
        stored = layered ? change.apply(stored) : values;
    }

    /** Hands a queued write to the plugin's async scheduler; false when it refuses. */
    private boolean schedule(CompletableFuture<Void> write) {
        try {
            Tasks.of(plugin).runAsync(() -> write(write));
            return true;
        } catch (RuntimeException refused) {
            return false;
        }
    }

    /** Writes the current values for a queued write, unless another write already covered it. */
    private void write(CompletableFuture<Void> write) {
        synchronized (disk) {
            synchronized (this) {
                if (queued != write) {
                    return;
                }
                queued = null;
            }
            try {
                writeValues();
            } catch (RuntimeException failure) {
                write.completeExceptionally(failure);
                throw failure;
            }
        }
        write.complete(null);
    }

    /**
     * Writes a change {@link #updateAsync} queued, now, on this thread.
     *
     * <p>Called before the file is read again and when the plugin lets go of
     * its files, so a queued change is never lost or overwritten.
     */
    public void flushPending() {
        CompletableFuture<Void> write;
        synchronized (this) {
            write = queued;
        }
        if (write != null) {
            write(write);
        }
    }

    @Override
    public @NotNull List<ConfigIssue> set(@NotNull String key, @Nullable Object value) {
        synchronized (disk) {
            flushPending();
            synchronized (this) {
                YamlConfiguration yaml = readFile(new ArrayList<>());
                if (yaml == null) {
                    plugin.getLogger().warning("Not setting " + key + " in " + name + ".yml: it could not be read, "
                            + "and overwriting it would discard whatever is in there.");
                    return List.of();
                }
                render(yaml, stored);
                // As the loader writes it: a Duration or a record handed to Bukkit raw
                // comes out under a global YAML tag the next load refuses.
                yaml.set(key, Binder.serialise(value));
                writeFile(yaml);
            }
        }
        return reload();
    }

    @Override
    public @NotNull List<ConfigIssue> issues() {
        return issues;
    }

    @Override
    public @NotNull String name() {
        return name;
    }

    @Override
    public @NotNull Schema schema() {
        return projection;
    }

    /**
     * Returns whether this file belongs to the given load of its plugin.
     *
     * <p>Compared by identity on purpose: {@code Plugin.equals} is final and
     * compares names, so the two loads a reload tool leaves alive at once look
     * equal to it. Telling them apart is the entire point of the check.
     */
    public boolean ownedBy(Plugin other) {
        return plugin == other;
    }

    /** The file's path relative to the data folder, slash-separated and without {@code .yml}. */
    public String path() {
        return path;
    }

    /** Whether the file lives in the plugin's language folder ({@code lang/<code>/}). */
    public boolean translated() {
        return translated;
    }

    /** Returns the owning plugin, which identifies one load of it. */
    public Plugin owner() {
        return plugin;
    }

    /** Returns the record type this file was declared with. */
    public Class<T> schemaType() {
        return schemaType;
    }

    /** Returns the owning plugin's name. */
    public String pluginName() {
        return plugin.getName();
    }

    // ------------------------------------------------------------------
    // Loading
    // ------------------------------------------------------------------

    /**
     * Takes the values another file's migration moved into this one.
     *
     * <p>Compared with the English defaults so an untouched default never
     * overwrites a translation.
     */
    private boolean receiveMoved(YamlConfiguration yaml) {
        if (!MovedValues.waiting(plugin.getName(), name)) {
            return false;
        }
        YamlConfiguration english = new YamlConfiguration();
        Binder.write(english, schema, recordDefaults(), recordDefaults(), "");
        return MovedValues.deliver(plugin.getName(), name, yaml, english);
    }

    /** Whether values moved from another file are waiting for this one. */
    public boolean awaitsMoved() {
        return MovedValues.waiting(plugin.getName(), name);
    }

    /** Finds the file, which for a translated one depends on {@code config.yml}. */
    private void locate() {
        String located = translated
                ? Languages.path(plugin, name + ".yml").replaceFirst("\\.yml$", "")
                : name;
        path = located;
        file = new File(plugin.getDataFolder(), located.replace('/', File.separatorChar) + ".yml");
    }

    private List<ConfigIssue> load() {
        locate();
        List<ConfigIssue> found = new ArrayList<>();
        boolean existed = file.exists();

        YamlConfiguration yaml = readFile(found);
        if (yaml == null) {
            // Unreadable file. Keep whatever is already live rather than
            // reverting a running server to defaults behind the owner's back.
            issues = List.copyOf(found);
            return issues;
        }

        migrationFailed = false;
        boolean migrated = existed && migrate(yaml, found);
        // A step that threw left the file half-way between two layouts.
        // Writing it would stamp it as upgraded and prune whatever the failed
        // step was meant to carry across, so the file stays exactly as it is
        // and the next start tries again.
        followDefaults(yaml, existed);
        boolean received = receiveMoved(yaml);

        T bound = Binder.read(yaml, schema, defaults(), "", name, found);

        // Writing back is what makes new keys appear in existing files. Only a
        // real change writes: every write re-renders the whole file, which
        // re-quotes the owner's hand edits, so a plain start leaves it alone.
        boolean addedKeys = found.stream().anyMatch(issue -> issue.type() == ConfigIssue.Type.MISSING_KEY);
        boolean prunedKeys = found.stream().anyMatch(issue -> issue.type() == ConfigIssue.Type.UNKNOWN_KEY);
        if (!migrationFailed && (!existed || migrated || received || addedKeys || prunedKeys)) {
            render(yaml, bound);
            writeFile(yaml);
        }
        stored = bound;
        values = layered(yaml, bound, found);

        issues = List.copyOf(found);
        // A migration of this file may have taken values for another one that
        // was already read, which reads them now rather than next start.
        Configs.deliverMoved(plugin);
        return issues;
    }

    /**
     * The values with the plugin's language overlays laid over the file, or {@code bound} when none applies.
     *
     * <p>Read from a copy: the file itself, and what is written back to it, stay the base.
     */
    private T layered(YamlConfiguration yaml, T bound, List<ConfigIssue> found) {
        if (!translated || Languages.overlayFiles(plugin, name + ".yml").isEmpty()) {
            return bound;
        }
        try {
            YamlConfiguration copy = new YamlConfiguration();
            copy.loadFromString(yaml.saveToString());
            Languages.overlaid(plugin, name + ".yml", copy);
            List<ConfigIssue> own = new ArrayList<>();
            T layered = Binder.read(copy, schema, defaults(), "", name, own);
            own.stream().filter(issue -> issue.type() != ConfigIssue.Type.MISSING_KEY && !found.contains(issue))
                    .forEach(found::add);
            return layered;
        } catch (InvalidConfigurationException impossible) {
            return bound;
        }
    }

    /**
     * Lists every default that changed since the owner last reviewed them in
     * {@code /exylialib updates}.
     *
     * <p>A value equal to its old default may be exactly what the owner wants,
     * so a changed default is never written here; see {@link DefaultsMerge}.
     * Nothing is added either: missing keys are the binder's, which knows that
     * a map's entries are examples written once. The reviewed defaults live in
     * {@code .defaults/configs/}.
     */
    private void followDefaults(YamlConfiguration yaml, boolean existed) {
        String fileName = path + ".yml";
        Path reviewedPath = plugin.getDataFolder().toPath().resolve(".defaults").resolve("configs").resolve(fileName);
        try {
            YamlConfiguration rendered = new YamlConfiguration();
            render(rendered, defaults());
            String shippedText = rendered.saveToString();
            if (!existed) {
                BundledResources.write(reviewedPath, shippedText);
                DefaultUpdates.forget(plugin, fileName);
                return;
            }

            YamlConfiguration shipped = DefaultsMerge.yaml();
            shipped.loadFromString(shippedText);
            YamlConfiguration reviewed = null;
            if (Files.exists(reviewedPath)) {
                reviewed = DefaultsMerge.yaml();
                reviewed.load(reviewedPath.toFile());
            }
            YamlConfiguration copy = new YamlConfiguration();
            copy.loadFromString(yaml.saveToString());
            DefaultsMerge.Result result = DefaultsMerge.merge(copy, reviewed, shipped);
            BundledResources.write(reviewedPath, result.reviewed().saveToString());
            DefaultUpdates.track(plugin, fileName, file.toPath(), reviewedPath, shippedText,
                    this::reload, result.pending().stream()
                            // The binder already writes every missing key of a config.
                            .filter(change -> change.kind() != DefaultsMerge.Kind.ADDED)
                            .toList());
        } catch (IOException | InvalidConfigurationException failure) {
            plugin.getLogger().log(Level.WARNING, "Could not compare " + fileName + " with its defaults", failure);
        }
    }

    private YamlConfiguration readFile(List<ConfigIssue> found) {
        if (!file.exists()) {
            return new YamlConfiguration();
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
            return yaml;
        } catch (IOException | InvalidConfigurationException exception) {
            found.add(new ConfigIssue(ConfigIssue.Type.BROKEN_FILE, name,
                    "could not be read (" + exception.getMessage()
                            + "). The file was left untouched and previous values are still in use.",
                    name));
            return null;
        }
    }

    private boolean migrate(YamlConfiguration yaml, List<ConfigIssue> found) {
        // A file with no marker predates versioning, so it starts at 1.
        int fileVersion = yaml.getInt(VERSION_KEY, 1);
        if (fileVersion >= currentVersion) {
            return false;
        }

        boolean changed = false;
        for (int version = fileVersion; version < currentVersion; version++) {
            Migration migration = migrations.get(version);
            if (migration == null) {
                continue;
            }
            try {
                migration.apply(new YamlMutableConfig(yaml));
                changed = true;
                plugin.getLogger().info("Migrated " + name + ".yml from version "
                        + version + " to " + (version + 1) + ".");
            } catch (Throwable throwable) {
                found.add(new ConfigIssue(ConfigIssue.Type.INVALID_VALUE, name,
                        "migration from version " + version + " failed: " + throwable.getMessage(), name));
                plugin.getLogger().log(Level.SEVERE,
                        "Migration of " + name + ".yml from version " + version + " failed; the file was "
                                + "left as it is and the migration runs again on the next start", throwable);
                migrationFailed = true;
                return true;
            }
        }

        yaml.set(VERSION_KEY, currentVersion);
        return changed || fileVersion != currentVersion;
    }

    /**
     * Writes through a temporary file and moves it into place.
     *
     * <p>A crash or a full disk halfway through a direct write leaves a
     * truncated config, which is worse than not writing at all. Moving a
     * finished file is atomic on every platform we target.
     */
    private void writeFile(YamlConfiguration yaml) {
        try {
            Path target = file.toPath();
            Files.createDirectories(target.getParent());

            Path temporary = Files.createTempFile(target.getParent(), file.getName(), ".tmp");
            // SnakeYAML folds any string past 80 columns onto several lines,
            // which is most lore. Never fold.
            yaml.options().width(Integer.MAX_VALUE);
            Files.writeString(temporary, yaml.saveToString(), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, target,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Could not write " + name + ".yml", exception);
        }
    }

    /**
     * The defaults in the file's language.
     *
     * <p>The record holds English. A translation packaged at
     * {@code lang/<code>/<name>.yml} is read over it, so a key it does not
     * translate keeps the English default.
     */
    @Override
    public @NotNull T defaults() {
        if (!translated && !localizedDefaults) {
            return recordDefaults();
        }
        String language = Languages.code(plugin);
        T cached = translatedDefaults;
        if (cached != null && language.equals(defaultsLanguage)) {
            return cached;
        }
        T base = recordDefaults();
        T built = base;
        ClassLoader loader = schemaType.getClassLoader();
        String resource = "lang/" + language + "/" + name + ".yml";
        try (var input = BundledResources.open(loader, resource)) {
            if (input != null) {
                YamlConfiguration packaged = new YamlConfiguration();
                packaged.loadFromString(new String(input.readAllBytes(), StandardCharsets.UTF_8));
                if (localizedDefaults && !translated) {
                    // The language file holds only some keys. Binding it alone
                    // would drop every map entry it does not list, so it is
                    // laid over the English defaults first.
                    YamlConfiguration english = new YamlConfiguration();
                    Binder.write(english, schema, base, base, "");
                    overlay(packaged, english);
                    packaged = english;
                }
                built = Binder.read(packaged, schema, base, "", resource, new ArrayList<>());
            }
        } catch (IOException | InvalidConfigurationException failure) {
            plugin.getLogger().log(Level.WARNING, "Could not read the packaged " + resource
                    + ", so " + name + ".yml uses its English defaults", failure);
        }
        translatedDefaults = built;
        defaultsLanguage = language;
        return built;
    }

    /** Copies every key of {@code from} into {@code to}, section by section. */
    private static void overlay(ConfigurationSection from, ConfigurationSection to) {
        for (String key : from.getKeys(false)) {
            Object value = from.get(key);
            if (value instanceof ConfigurationSection section) {
                ConfigurationSection target = to.getConfigurationSection(key);
                overlay(section, target != null ? target : to.createSection(key));
            } else {
                to.set(key, value);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private T recordDefaults() {
        // A record is immutable and its no-argument constructor is the code's defaults: build it once,
        // since settings screens read the defaults of every card every second.
        T cached = builtDefaults;
        if (cached != null) return cached;
        cached = buildRecordDefaults();
        builtDefaults = cached;
        return cached;
    }

    private volatile T builtDefaults;

    private T buildRecordDefaults() {
        try {
            var constructor = schemaType.getDeclaredConstructor();
            constructor.setAccessible(true);
            return (T) constructor.newInstance();
        } catch (NoSuchMethodException | InstantiationException | IllegalAccessException exception) {
            throw new IllegalStateException(
                    "Could not build the defaults of " + schemaType.getSimpleName(), exception);
        } catch (InvocationTargetException exception) {
            throw new IllegalStateException(
                    "The no-argument constructor of " + schemaType.getSimpleName() + " threw an exception",
                    exception.getCause());
        }
    }

    private void logIssues(List<ConfigIssue> found) {
        for (ConfigIssue issue : found) {
            switch (issue.type()) {
                case INVALID_VALUE, BROKEN_FILE ->
                        plugin.getLogger().warning(issue.describe());
                case UNKNOWN_KEY ->
                        plugin.getLogger().info(issue.describe());
                case MISSING_KEY -> {
                    // Expected on upgrades: the key is written back automatically.
                }
            }
        }
    }

    /** Exposed for tests: the file this config reads and writes. */
    public File file() {
        return file;
    }

    /** Exposed for tests: the section a migration would see. */
    ConfigurationSection rawForTesting() {
        return readFile(new ArrayList<>());
    }
}
