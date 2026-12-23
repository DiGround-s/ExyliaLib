package net.exylia.lib.elimination;

import net.exylia.lib.database.Databases;
import net.exylia.lib.database.Repository;
import net.exylia.lib.debug.Debug;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.Permissible;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * One plugin's eliminations in one scope. Built by {@link Eliminations#of(Plugin, String)}.
 *
 * <p>The rows live in the plugin's database; the players on this server are held in memory, read at login,
 * so {@link #active(UUID)} is safe on any hot path. A ban that runs out is lifted on the next read.
 *
 * @since 1.752.0
 */
public final class PluginEliminations implements Listener {

    /** What happens at the door to a player who is out. */
    public enum Gate {
        /** Refused at login with the plugin's screen. */
        REFUSE,
        /** Let in; the plugin keeps them somewhere (a lounge, spectator) and reads {@link #active}. */
        ADMIT
    }

    private final Plugin plugin;
    private final String scope;
    private final Repository<Elimination> rows;
    private final Debug debug;
    private final Map<UUID, Elimination> online = new ConcurrentHashMap<>();
    private final List<Consumer<Elimination>> eliminated = new CopyOnWriteArrayList<>();
    private final List<Consumer<Elimination>> revived = new CopyOnWriteArrayList<>();
    private volatile Gate gate = Gate.REFUSE;
    private volatile @Nullable String bypass;
    private volatile Function<Elimination, Component> screen =
            elimination -> Component.text("You are out until the next season.");

    PluginEliminations(@NotNull Plugin plugin, @NotNull String scope, @Nullable String databaseScope) {
        this.plugin = plugin;
        this.scope = scope;
        this.rows = Databases.of(plugin).repository(Elimination.class, databaseScope);
        this.debug = Debug.of(plugin);
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    /** How players who are out are treated at login. {@link Gate#REFUSE} by default. */
    public @NotNull PluginEliminations gate(@NotNull Gate gate) {
        this.gate = gate;
        return this;
    }

    /** The disconnect screen of a refused login. */
    public @NotNull PluginEliminations screen(@NotNull Function<Elimination, Component> screen) {
        this.screen = screen;
        return this;
    }

    /** A permission that walks past every elimination of this scope. */
    public @NotNull PluginEliminations bypass(@Nullable String permission) {
        this.bypass = permission;
        return this;
    }

    public void onEliminate(@NotNull Consumer<Elimination> listener) {
        eliminated.add(listener);
    }

    public void onRevive(@NotNull Consumer<Elimination> listener) {
        revived.add(listener);
    }

    /** Whether someone with this permission set is never kept out. */
    public boolean exempt(@NotNull Permissible who) {
        String permission = bypass;
        return permission != null && who.hasPermission(permission);
    }

    /**
     * Puts a player out. {@code length} null is permanent. A second elimination replaces the first.
     */
    public @NotNull CompletableFuture<Elimination> eliminate(@NotNull UUID player, @NotNull String name,
                                                             @Nullable Duration length, @NotNull String reason,
                                                             @NotNull String by) {
        long now = System.currentTimeMillis();
        Elimination row = new Elimination(key(player), scope, player, name, now,
                length == null ? 0 : now + Math.max(1, length.toMillis()), trim(reason, 256), trim(by, 64));
        if (Bukkit.getPlayer(player) != null) online.put(player, row);
        return rows.save(row).thenApply(saved -> {
            eliminated.forEach(listener -> listener.accept(row));
            return row;
        });
    }

    /** Lifts a player's elimination. Completes {@code false} when they were not out. */
    public @NotNull CompletableFuture<Boolean> revive(@NotNull UUID player) {
        Elimination known = online.remove(player);
        return rows.find(key(player)).thenCompose(found -> {
            Elimination row = found.orElse(known);
            if (row == null) return CompletableFuture.completedFuture(false);
            return rows.delete(key(player)).thenApply(deleted -> {
                revived.forEach(listener -> listener.accept(row));
                return true;
            });
        });
    }

    /** The elimination of a player on this server, from memory. Empty once it ran out. */
    public @NotNull Optional<Elimination> active(@NotNull UUID player) {
        Elimination row = online.get(player);
        if (row == null) return Optional.empty();
        if (row.active(System.currentTimeMillis())) return Optional.of(row);
        online.remove(player, row);
        rows.delete(row.id());
        revived.forEach(listener -> listener.accept(row));
        return Optional.empty();
    }

    /** Reads a player's elimination from the database, wherever they are. */
    public @NotNull CompletableFuture<Optional<Elimination>> lookup(@NotNull UUID player) {
        return rows.find(key(player)).thenApply(found -> found.filter(row -> row.active(System.currentTimeMillis())));
    }

    /** Every elimination of this scope still in force, for a staff list. */
    public @NotNull CompletableFuture<List<Elimination>> all() {
        long now = System.currentTimeMillis();
        return rows.where("scope", scope).find()
                .thenApply(found -> found.stream().filter(row -> row.active(now)).toList());
    }

    /** Stops listening; the rows stay. Called when the plugin disables. */
    public void close() {
        HandlerList.unregisterAll(this);
        online.clear();
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        Optional<Elimination> found;
        try {
            found = rows.find(key(event.getUniqueId())).get(3, TimeUnit.SECONDS);
        } catch (Exception failure) {
            debug.warn("Eliminations: could not read " + event.getName() + " at login; letting them in.");
            return;
        }
        if (found.isEmpty()) {
            online.remove(event.getUniqueId());
            return;
        }
        Elimination row = found.get();
        if (!row.active(System.currentTimeMillis())) {
            online.remove(event.getUniqueId());
            rows.delete(row.id());
            revived.forEach(listener -> listener.accept(row));
            return;
        }
        if (gate == Gate.REFUSE && !Bukkit.getOfflinePlayer(event.getUniqueId()).isOp() && !exemptOffline(event.getUniqueId())) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, screen.apply(row));
            return;
        }
        online.put(event.getUniqueId(), row);
    }

    /** Last: a combat log puts its player out while the quit is being handled, and that row would stay here for good. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        online.remove(event.getPlayer().getUniqueId());
    }

    private boolean exemptOffline(UUID player) {
        // Permissions are not loaded before login: only a player already online here can be asked.
        var online = Bukkit.getPlayer(player);
        return online != null && exempt(online);
    }

    private String key(UUID player) {
        return scope + ":" + player;
    }

    private static String trim(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length);
    }

    Plugin plugin() {
        return plugin;
    }
}
