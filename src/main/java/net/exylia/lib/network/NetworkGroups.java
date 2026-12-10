package net.exylia.lib.network;

import net.exylia.lib.database.PluginDatabase;
import net.exylia.lib.internal.LibrarySettings;
import net.exylia.lib.redis.Redis;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Which servers of a network share a plugin's data: every server, the servers
 * of one group, or this server alone.
 *
 * <p>A network is rarely one game. Two survival servers share their money and
 * their auction house, a boxpvp server keeps its own, and the lobby has none.
 * The group is said once per server, in ExyliaLib's {@code config.yml}
 * ({@code network-group: survival}), and every plugin reads it from here
 * instead of asking for it again.
 *
 * <p>A plugin offers the choice per thing it keeps, with the same words
 * everywhere:
 * <ul>
 *   <li>{@code default} (or blank) — this server's group; every server when it has none</li>
 *   <li>{@code global} — every server on the database</li>
 *   <li>{@code server} — this server alone, by its {@code server-id}</li>
 *   <li>any other name — that group, whatever this server's own is</li>
 * </ul>
 *
 * <pre>{@code
 * String scope = NetworkGroups.scope(plugin, settings.auctionsGroup());
 * Repository<AuctionRow> auctions = Databases.of(plugin).repository(AuctionRow.class, scope);
 * }</pre>
 *
 * <p><b>Layers</b> (1.774.0+). A server that switches between games on the
 * same group (HCF and Kitmap) keeps each game's data apart with a layer: while
 * one is set, {@link #current()} is the group with the layer after it
 * ({@code hcf_kitmap}), so every {@code default} and {@code server} scope, and
 * every plugin keying rows by its group, follows it without knowing it exists.
 * The layer is read once, at start, from ExyliaLib's {@code layer.yml}; the
 * plugin that owns it writes it with {@link #setLayer} and restarts.
 *
 * @since 1.576.0
 */
public final class NetworkGroups {

    /** Every server on the database. */
    public static final String GLOBAL = "global";
    /** This server's group, or every server when it has none. */
    public static final String DEFAULT = "default";
    /** This server alone. */
    public static final String SERVER = "server";

    private static final Logger LOG = Logger.getLogger("ExyliaLib");
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    /** Longest layer name, so a group keeps a readable part of its own in the scope. */
    private static final int LAYER_MAX = 12;
    private static volatile @Nullable File layerFile;
    private static volatile String layer = "";
    private static volatile List<String> layeredPlugins = List.of();

    private NetworkGroups() {
        throw new AssertionError("No instances.");
    }

    /**
     * This server's group, normalised the way database scopes are.
     *
     * @return the group, or an empty string when the server has none (or an unusable one, reported once)
     */
    public static @NotNull String current() {
        return withLayer(group());
    }

    /**
     * This server's group as written in ExyliaLib's {@code config.yml}, without
     * the layer: for telling servers apart on the network (heartbeats,
     * {@link #matches}), never for storage.
     *
     * @return the group, or an empty string when the server has none
     * @since 1.774.0
     */
    public static @NotNull String group() {
        return normalise(LibrarySettings.get().networkGroup(), "network-group in ExyliaLib's config.yml");
    }

    /**
     * The layer this run started with.
     *
     * @return the layer, empty when none
     * @since 1.774.0
     */
    public static @NotNull String layer() {
        return layer;
    }

    /**
     * Whether a plugin's unscoped tables follow the layer too.
     *
     * <p>Scoped data follows the layer through {@link #current()} on its own;
     * a plugin that keeps some tables unscoped (ExyliaClans keeps its clans in
     * one) is named in {@code layer.yml} by the layer's owner, and its plain
     * {@code repository(type)} becomes {@code repository(type, current())}.
     *
     * @param plugin the plugin opening a table
     * @return whether a layer is set and the plugin is named in it
     * @since 1.774.0
     */
    public static boolean layersPlainTables(@NotNull Plugin plugin) {
        return !layer.isEmpty() && layeredPlugins.contains(plugin.getName().toLowerCase(Locale.ROOT));
    }

    /**
     * Writes the layer the next start runs with. Nothing changes in this run:
     * every plugin opened its tables already, so the caller restarts.
     *
     * @param owner        the plugin that decides it, written down for admins reading the file
     * @param name         the layer, letters, digits and {@code _}, at most 12; blank for none
     * @param plainTablesOf plugins whose unscoped tables follow it too (by name)
     * @return whether the next start differs from this one, so a restart is needed
     * @throws IllegalArgumentException if the name cannot be a layer
     * @throws IllegalStateException if ExyliaLib has not started or the file cannot be written
     * @since 1.774.0
     */
    public static boolean setLayer(@NotNull Plugin owner, @Nullable String name, @NotNull Collection<String> plainTablesOf) {
        String clean = PluginDatabase.scope(name);
        if (clean.length() > LAYER_MAX) {
            throw new IllegalArgumentException("A layer is at most " + LAYER_MAX + " characters: '" + name + "'");
        }
        File file = layerFile;
        if (file == null) throw new IllegalStateException("ExyliaLib has not started: the layer cannot be written.");
        List<String> plugins = plainTablesOf.stream().map(p -> p.toLowerCase(Locale.ROOT)).sorted().toList();
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of(
                "The storage layer this server starts with (see docs/network.md, Layers).",
                "Written by " + owner.getName() + " when it switches what the server runs; read once at start.",
                "Do not edit it by hand: a wrong layer shows another game's data."));
        yaml.set("owner", owner.getName());
        yaml.set("layer", clean);
        yaml.set("plain-tables-of", plugins);
        try {
            yaml.save(file);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not write " + file + ": " + failure.getMessage(), failure);
        }
        return !clean.equals(layer) || (!clean.isEmpty() && !plugins.equals(layeredPlugins));
    }

    /**
     * Reads {@code layer.yml} from ExyliaLib's folder. Called once as the
     * library starts, before any plugin opens a table.
     *
     * @param folder ExyliaLib's data folder
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    public static void loadLayer(@NotNull File folder) {
        File file = new File(folder, "layer.yml");
        layerFile = file;
        layer = "";
        layeredPlugins = List.of();
        if (!file.isFile()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        String read = yaml.getString("layer", "");
        try {
            String clean = PluginDatabase.scope(read);
            if (clean.length() > LAYER_MAX) throw new IllegalArgumentException("too long");
            layer = clean;
        } catch (IllegalArgumentException invalid) {
            LOG.severe("[ExyliaLib] layer.yml names the layer '" + read + "', which cannot be one: running without a layer.");
            return;
        }
        layeredPlugins = yaml.getStringList("plain-tables-of").stream().map(p -> p.toLowerCase(Locale.ROOT)).toList();
        if (!layer.isEmpty()) {
            LOG.warning("[ExyliaLib] Storage layer '" + layer + "' (set by " + yaml.getString("owner", "?")
                    + "): data scoped to this server's group is kept under '" + withLayer(group()) + "'.");
        }
    }

    /** A scope with the layer after it, shortened with a hash of the group when both do not fit in 24. */
    static @NotNull String withLayer(@NotNull String base) {
        String active = layer;
        if (active.isEmpty()) return base;
        if (base.isEmpty()) return active;
        String joined = base + "_" + active;
        if (joined.length() <= 24) return joined;
        String hash = String.format("%04x", base.hashCode() & 0xffff);
        return base.substring(0, 24 - active.length() - 1 - hash.length()) + hash + "_" + active;
    }

    /**
     * Whether this server belongs to a group.
     *
     * @return whether {@link #current()} is not empty
     */
    public static boolean hasGroup() {
        return !current().isEmpty();
    }

    /**
     * The database scope a plugin's group setting names: what
     * {@code repository(type, scope)} takes.
     *
     * <p>Never throws. A name that cannot be a scope is reported once and
     * shares with every server, which is what a server had before it set one.
     *
     * @param plugin the plugin whose {@code server-id} {@code server} stands for
     * @param choice the setting: {@code default}, {@code global}, {@code server} or a group's name
     * @return the group or server the data is kept for, empty for every server
     */
    public static @NotNull String scope(@NotNull Plugin plugin, @Nullable String choice) {
        String chosen = choice == null ? "" : choice.trim();
        if (chosen.isEmpty() || chosen.equalsIgnoreCase(DEFAULT)) return current();
        if (chosen.equalsIgnoreCase(GLOBAL)) return "";
        if (chosen.equalsIgnoreCase(SERVER)) {
            return withLayer(normalise(Redis.serverId(plugin), "server-id in " + plugin.getName() + "'s database.yml"));
        }
        return normalise(chosen, "the group '" + chosen + "'");
    }

    /**
     * Whether this server is one of the places a list names.
     *
     * <p>Each entry is a group or a {@code server-id}, compared the way scopes
     * are ({@code Survival-1} is {@code survival_1}). An empty list is every
     * server. For "this exists only on survival and boxpvp".
     *
     * @param plugin where the {@code server-id} is read
     * @param where  groups and server ids; empty or {@code null} for everywhere
     * @return whether this server is in it
     */
    public static boolean matches(@NotNull Plugin plugin, @Nullable Collection<String> where) {
        if (where == null || where.isEmpty()) return true;
        String group = group();
        String server = clean(Redis.serverId(plugin));
        for (String entry : where) {
            String name = clean(entry);
            if (name.isEmpty()) continue;
            if (name.equals(server) || (!group.isEmpty() && name.equals(group))) return true;
        }
        return false;
    }

    /** A name as a scope, or empty (reported once) when it cannot be one. */
    private static String normalise(@Nullable String name, String where) {
        try {
            return PluginDatabase.scope(name);
        } catch (IllegalArgumentException invalid) {
            if (WARNED.add(where)) {
                LOG.warning("[ExyliaLib] " + where + " is '" + name + "', which is not a usable group name"
                        + " (letters, digits, - and _, at most 24). It shares with every server until it is fixed.");
            }
            return "";
        }
    }

    /** A name compared the way scopes are, without rejecting it. */
    private static String clean(@Nullable String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT).replace('-', '_');
    }
}
