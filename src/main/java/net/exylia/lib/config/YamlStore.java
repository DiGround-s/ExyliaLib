package net.exylia.lib.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * A configuration file whose keys the server owner invents.
 *
 * <h2>Why some files are not records</h2>
 * Every setting a plugin has should be a {@link Configs} record, and a few
 * cannot be: a map of blocks named whatever the owner called them
 * ({@code default}, {@code vip}, {@code resource_drop}) with the same fields
 * inside, or a price per material, whichever the owner prices. A record schema
 * describes a fixed set of named keys, and the config module deletes a key no
 * record declares, so pointing it at one of these files would empty it on the
 * first boot.
 *
 * <p>So these are read by hand, confined to this class and the classes that use
 * it. The defaults are written once, when the file does not exist; what is on
 * disk after that is what the owner edited and is never overwritten, the same
 * promise {@code Configs} makes about a value somebody changed.
 *
 * <pre>{@code
 * YamlStore store = YamlStore.of(plugin);
 * store.writeDefaults("worth", List.of("Price per material."), yaml -> yaml.set("DIAMOND", 100));
 * ConfigurationSection worth = store.read("worth");
 * }</pre>
 *
 * <p>Moved here from ExyliaMarket and ExyliaSurvivalCore, which kept identical
 * copies (guide: {@code docs/config.md}, "Files with owner-made keys").
 */
public final class YamlStore {

    private final Plugin plugin;

    private YamlStore(Plugin plugin) {
        this.plugin = plugin;
    }

    /**
     * The store for files under one plugin's data folder.
     *
     * @param plugin whose data folder the names are resolved against
     * @return a stateless view, cheap to create
     */
    public static @NotNull YamlStore of(@NotNull Plugin plugin) {
        return new YamlStore(plugin);
    }

    /**
     * Reads one of these files.
     *
     * @param name the path under the data folder, without the extension
     * @return its contents, empty when the file does not exist
     */
    public @NotNull YamlConfiguration read(@NotNull String name) {
        return YamlConfiguration.loadConfiguration(file(name));
    }

    /**
     * The sections of one of these files.
     *
     * @param name the path under the data folder, without the extension
     * @param path the key the sections live under
     * @return the block, or {@code null} when the file has none
     */
    public @Nullable ConfigurationSection sections(@NotNull String name, @NotNull String path) {
        return read(name).getConfigurationSection(path);
    }

    /**
     * Writes a file's defaults, once.
     *
     * <p>Does nothing when the file already exists, which is what makes this an
     * initial write rather than something that would overwrite an owner's edits
     * at every boot.
     *
     * @param name    the path under the data folder, without the extension
     * @param header  the lines written above everything, explaining the file
     * @param written fills in the defaults
     */
    public void writeDefaults(@NotNull String name, @NotNull List<String> header,
                              @NotNull Consumer<YamlConfiguration> written) {
        File target = file(name);
        if (target.exists()) {
            return;
        }
        YamlConfiguration config = new YamlConfiguration();
        config.options().setHeader(header);
        written.accept(config);
        try {
            File parent = target.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            config.save(target);
        } catch (IOException failure) {
            plugin.getLogger().log(Level.SEVERE, "Could not write " + name + ".yml", failure);
        }
    }

    /**
     * Changes a file that already exists, and writes it only when something changed.
     *
     * <p>For carrying a shipped default that changed onto files that still hold
     * the old one: the change is expected to compare against the old default
     * and leave anything an owner edited alone.
     *
     * <p>A file that cannot be read (a typo in it) is reported and left as it is:
     * saving what could be read of it would erase the rest.
     *
     * @param name   the path under the data folder, without the extension
     * @param change applied to the file's contents; answers whether it changed them
     */
    public void update(@NotNull String name, @NotNull Predicate<YamlConfiguration> change) {
        File target = file(name);
        if (!target.exists()) {
            return;
        }
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.load(target);
        } catch (IOException | InvalidConfigurationException unreadable) {
            plugin.getLogger().log(Level.SEVERE, "Could not read " + name + ".yml, so it was left as it is", unreadable);
            return;
        }
        if (!change.test(config)) {
            return;
        }
        try {
            config.save(target);
        } catch (IOException failure) {
            plugin.getLogger().log(Level.SEVERE, "Could not update " + name + ".yml", failure);
        }
    }

    /**
     * The file a name stands for.
     *
     * @param name the path under the data folder, without the extension
     * @return the file, which may not exist yet
     */
    public @NotNull File file(@NotNull String name) {
        return new File(plugin.getDataFolder(), name + ".yml");
    }
}
