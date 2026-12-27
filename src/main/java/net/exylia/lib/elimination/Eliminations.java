package net.exylia.lib.elimination;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Timed or permanent exclusion of a player from one plugin's game: HCF deathbans, LifeSteal eliminations,
 * hardcore losses. Since 1.752.0.
 *
 * <pre>{@code
 * PluginEliminations bans = Eliminations.of(plugin, NetworkGroups.scope(plugin, setting))
 *         .gate(PluginEliminations.Gate.ADMIT)          // keep them in a lounge instead of refusing
 *         .bypass("myplugin.deathban.bypass");
 * bans.eliminate(player.getUniqueId(), player.getName(), Duration.ofHours(1), "Slain by Bob", "Bob");
 * bans.active(uuid);                                     // memory read, any thread
 * bans.revive(uuid);
 * }</pre>
 */
public final class Eliminations {

    private static final Map<String, PluginEliminations> OPEN = new ConcurrentHashMap<>();

    private Eliminations() {
    }

    /**
     * A plugin's eliminations in one scope: the same instance for the same plugin and scope.
     *
     * @param plugin the plugin whose database holds the rows
     * @param scope  its network scope ({@code NetworkGroups.scope}), or null for one shared set
     */
    public static @NotNull PluginEliminations of(@NotNull Plugin plugin, @Nullable String scope) {
        String name = plugin.getName() + (scope == null || scope.isEmpty() ? "" : "@" + scope);
        OPEN.computeIfPresent(name, (key, open) -> open.plugin() == plugin ? open : closed(open));
        return OPEN.computeIfAbsent(name, key -> new PluginEliminations(plugin, name, scope));
    }

    /** Closes a disabled plugin's scopes; the rows stay. Called by the library. */
    public static void release(@NotNull Plugin plugin) {
        for (PluginEliminations open : OPEN.values()) if (open.plugin() == plugin) open.close();
        OPEN.values().removeIf(open -> open.plugin() == plugin);
    }

    private static PluginEliminations closed(PluginEliminations stale) {
        stale.close();
        return null;
    }
}
