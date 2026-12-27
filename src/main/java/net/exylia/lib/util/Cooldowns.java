package net.exylia.lib.util;

import net.exylia.lib.util.internal.CooldownStore;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/**
 * Cooldowns, for anything that needs one.
 *
 * <p>The base every other cooldown in the ecosystem is built on: item
 * cooldowns, chat slow mode, ability timers. It answers one question — is this
 * key blocked for this owner, and for how much longer — and leaves everything
 * else to whoever is asking.
 *
 * <pre>{@code
 * PluginCooldowns cooldowns = Cooldowns.forPlugin(plugin);   // keys namespaced to the plugin
 * if (!cooldowns.tryStart(player, "pearl", Duration.ofSeconds(16))) {
 *     Text.of("{error}Wait %left%")
 *             .with("left", cooldowns.remainingFormatted(player, "pearl", TimeFormats.Style.PRECISE))
 *             .send(player);
 *     return;
 * }
 * }</pre>
 *
 * <h2>Cost</h2>
 * A check is two map lookups and a subtraction — no allocation, no scanning,
 * no scheduled task. Nothing is ticked down: an expiry instant is stored once
 * and compared on read, so idle cooldowns cost nothing until somebody asks.
 * Measured at about 27 ns for a running cooldown and 6 ns for a key that was
 * never set, which is the common case.
 *
 * <h2>Owners</h2>
 * Most cooldowns belong to a player, and every method has a {@link Player}
 * overload for that. Anything else — a whole server, a clan, a region — uses a
 * {@link CooldownScope}:
 *
 * <pre>{@code
 * Cooldowns.start(CooldownScope.GLOBAL, "world-boss", Duration.ofHours(4));
 * Cooldowns.start(CooldownScope.group(clanId), "war-declare", Duration.ofDays(1));
 * }</pre>
 *
 * <h2>Keys</h2>
 * Prefix keys with something that belongs to you — {@code "myplugin:pearl"} —
 * or take a {@link #forPlugin(Plugin) namespaced view}, which does it for you.
 * Two plugins using the bare key {@code "pearl"} share one cooldown, which is
 * occasionally what you want and usually a bug.
 *
 * <h2>Surviving a restart</h2>
 * Cooldowns of five minutes or more are written to disk and come back when the
 * server does. Shorter ones are not: a sixteen-second cooldown that survives a
 * restart is worth less than the disk write it costs, and by the time the
 * server is up it has expired anyway.
 *
 * <p>Writes happen off the main thread, and only for the owners whose long
 * cooldowns actually changed.
 *
 * <h2>Threading</h2>
 * Safe from any thread.
 *
 * @since 1.10.0
 */
public final class Cooldowns {

    private Cooldowns() {
        throw new AssertionError("No instances.");
    }

    /**
     * The point where a cooldown becomes worth a disk write.
     *
     * <p>Five minutes: long enough that losing it to a restart would be felt,
     * and long enough that it will still be running when the server comes back.
     */
    public static final Duration PERSIST_THRESHOLD = Duration.ofMinutes(5);

    /**
     * Scope to key to expiry, in milliseconds.
     *
     * <p>Nested rather than flat so forgetting an owner is a single removal
     * instead of a scan of every cooldown on the server.
     */
    private static final Map<CooldownScope, Map<String, Long>> COOLDOWNS
            = new ConcurrentHashMap<>();

    /** Scope to the keys started long enough to be saved, whatever is left of them. */
    private static final Map<CooldownScope, Set<String>> LONG = new ConcurrentHashMap<>();

    /** Scopes whose persistent cooldowns changed and have not been written. */
    private static final Set<CooldownScope> DIRTY = ConcurrentHashMap.newKeySet();

    /** The clock. Injectable so tests do not sleep. */
    private static volatile LongSupplier clock = System::currentTimeMillis;

    private static volatile CooldownStore store;
    private static volatile Consumer<Runnable> writer = Runnable::run;
    private static volatile Logger logger = Logger.getLogger("ExyliaLib");

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    /** Wires up persistence. Called by ExyliaLib at startup. */
    public static void init(@NotNull Plugin plugin, @NotNull Consumer<Runnable> asyncRunner) {
        logger = plugin.getLogger();
        store = new CooldownStore(
                plugin.getDataFolder().toPath().resolve("cooldowns"), logger);
        writer = asyncRunner;
    }

    // ------------------------------------------------------------------
    // Starting
    // ------------------------------------------------------------------

    /** Puts a key on cooldown for a player. */
    public static void start(@NotNull Player player, @NotNull String key,
                             @NotNull Duration duration) {
        start(CooldownScope.player(player.getUniqueId()), key, duration);
    }

    /** Puts a key on cooldown for a player. */
    public static void start(@NotNull UUID player, @NotNull String key,
                             @NotNull Duration duration) {
        start(CooldownScope.player(player), key, duration);
    }

    /** Puts a key on cooldown for any owner. */
    public static void start(@NotNull CooldownScope scope, @NotNull String key,
                             @NotNull Duration duration) {
        long millis = duration.toMillis();
        if (millis <= 0) {
            // A zero or negative cooldown is not a cooldown. Clearing rather
            // than storing keeps a stale entry from outliving its own expiry.
            clear(scope, key);
            return;
        }
        long expiry = clock.getAsLong() + millis;
        // compute, not computeIfAbsent + put: the sweep may drop an empty map in
        // between, and the cooldown would land in a map nobody holds any more.
        COOLDOWNS.compute(scope, (s, owned) -> {
            Map<String, Long> map = owned != null ? owned : new ConcurrentHashMap<>();
            map.put(key, expiry);
            return map;
        });

        if (millis >= PERSIST_THRESHOLD.toMillis()) {
            LONG.computeIfAbsent(scope, s -> ConcurrentHashMap.newKeySet()).add(key);
            markDirty(scope);
        } else if (LONG.getOrDefault(scope, Set.of()).contains(key)) {
            // Started again for less: what the file says of it no longer holds.
            LONG.get(scope).remove(key);
            markDirty(scope);
        }
    }

    /** Puts a key on cooldown for a number of seconds. */
    public static void startSeconds(@NotNull Player player, @NotNull String key, long seconds) {
        start(CooldownScope.player(player.getUniqueId()), key, Duration.ofSeconds(seconds));
    }

    /** Puts a key on cooldown for a number of ticks. */
    public static void startTicks(@NotNull Player player, @NotNull String key, long ticks) {
        start(CooldownScope.player(player.getUniqueId()), key, Duration.ofMillis(ticks * 50L));
    }

    // ------------------------------------------------------------------
    // Asking
    // ------------------------------------------------------------------

    /** Returns whether a key is still on cooldown. */
    public static boolean isActive(@NotNull Player player, @NotNull String key) {
        return remaining(CooldownScope.player(player.getUniqueId()), key) > 0;
    }

    /** Returns whether a key is still on cooldown. */
    public static boolean isActive(@NotNull UUID player, @NotNull String key) {
        return remaining(CooldownScope.player(player), key) > 0;
    }

    /** Returns whether a key is still on cooldown. */
    public static boolean isActive(@NotNull CooldownScope scope, @NotNull String key) {
        return remaining(scope, key) > 0;
    }

    /** Returns whether this owner has anything at all on cooldown. */
    public static boolean hasAny(@NotNull Player player) {
        return hasAny(CooldownScope.player(player.getUniqueId()), "");
    }

    /** Returns whether this owner has anything at all on cooldown. */
    public static boolean hasAny(@NotNull CooldownScope scope) {
        return hasAny(scope, "");
    }

    /**
     * Returns whether this owner has anything on cooldown under a key prefix.
     *
     * <p>For the caller that would otherwise ask about a hundred keys to draw
     * one line — an action bar, a scoreboard, a per-tick readout. An owner
     * holds a handful of keys at most, so this is one map lookup and a walk of
     * those; asking key by key is one lookup per key, every tick, for a player
     * who usually has nothing running.
     *
     * <pre>{@code
     * if (!Cooldowns.hasAny(player, "item:")) return; // nothing to draw
     * }</pre>
     *
     * @param keyPrefix what the key has to start with, empty for any key
     */
    public static boolean hasAny(@NotNull CooldownScope scope, @NotNull String keyPrefix) {
        Map<String, Long> owned = COOLDOWNS.get(scope);
        if (owned == null) {
            return false;
        }
        long now = clock.getAsLong();
        for (Map.Entry<String, Long> entry : owned.entrySet()) {
            if (!entry.getKey().startsWith(keyPrefix)) {
                continue;
            }
            if (entry.getValue() > now) {
                return true;
            }
            // Same as remaining(): expired entries are dropped by whoever
            // notices them, since nothing else ever scans this map.
            drop(scope, owned, entry.getKey());
        }
        return false;
    }

    /** Returns what is left, or {@link Duration#ZERO} when nothing is. */
    public static @NotNull Duration remaining(@NotNull Player player, @NotNull String key) {
        return Duration.ofMillis(remaining(CooldownScope.player(player.getUniqueId()), key));
    }

    /** Returns the milliseconds left, or {@code 0} when nothing is. */
    public static long remaining(@NotNull UUID player, @NotNull String key) {
        return remaining(CooldownScope.player(player), key);
    }

    /** Returns the milliseconds left, or {@code 0} when nothing is. */
    public static long remaining(@NotNull CooldownScope scope, @NotNull String key) {
        Map<String, Long> owned = COOLDOWNS.get(scope);
        if (owned == null) {
            return 0L;
        }
        Long expiry = owned.get(key);
        if (expiry == null) {
            return 0L;
        }
        long left = expiry - clock.getAsLong();
        if (left <= 0) {
            // Expired entries are dropped on read: nothing scans the map, so
            // this is the only moment the garbage can be noticed.
            drop(scope, owned, key);
            return 0L;
        }
        return left;
    }

    /**
     * Returns the seconds left, decimals included, or {@code 0} when nothing
     * is.
     *
     * <p>{@code 3.3}, not {@code 3} or {@code 4}. The state is kept in
     * milliseconds, so the precision was always there — this is the method
     * that stops hiding it. A countdown that ticks {@code 3, 3, 3, 2} looks
     * broken next to one that ticks {@code 3.3, 3.2, 3.1}.
     *
     * @see #remainingFormatted(Player, String) for text a player reads
     * @see #remainingWholeSeconds(Player, String) for "wait 4 seconds"
     */
    public static double remainingSeconds(@NotNull Player player, @NotNull String key) {
        return remainingSeconds(CooldownScope.player(player.getUniqueId()), key);
    }

    /** Returns the seconds left, decimals included, or {@code 0}. */
    public static double remainingSeconds(@NotNull CooldownScope scope, @NotNull String key) {
        return remaining(scope, key) / 1000.0;
    }

    /**
     * Returns the seconds left rounded up, or {@code 0} when nothing is.
     *
     * <p>For a chat message that says how long to wait. Rounded up, because
     * "1 second left" reading as {@code 0} is a lie to the player being
     * refused.
     */
    public static long remainingWholeSeconds(@NotNull Player player, @NotNull String key) {
        return remainingWholeSeconds(CooldownScope.player(player.getUniqueId()), key);
    }

    /** Returns the seconds left rounded up, or {@code 0} when nothing is. */
    public static long remainingWholeSeconds(@NotNull CooldownScope scope,
                                             @NotNull String key) {
        return (remaining(scope, key) + 999L) / 1000L;
    }

    /**
     * Returns what is left, written the way a player should read it.
     *
     * <pre>{@code
     * Cooldowns.remainingFormatted(player, "myplugin:pearl");   // "3.3", "42", "1:35"
     * }</pre>
     *
     * <p>Uses {@link TimeFormats.Style#AUTO}: tenths under ten seconds, whole
     * seconds up to a minute, and a clock past that. One implementation for
     * the whole library, so this reads the same as a boss bar counting down
     * the same cooldown.
     */
    public static @NotNull String remainingFormatted(@NotNull Player player,
                                                     @NotNull String key) {
        return remainingFormatted(CooldownScope.player(player.getUniqueId()), key,
                TimeFormats.Style.AUTO);
    }

    /** Returns what is left, written in the given style. */
    public static @NotNull String remainingFormatted(@NotNull Player player,
                                                     @NotNull String key,
                                                     @NotNull TimeFormats.Style style) {
        return remainingFormatted(CooldownScope.player(player.getUniqueId()), key, style);
    }

    /** Returns what is left, written in the given style. */
    public static @NotNull String remainingFormatted(@NotNull CooldownScope scope,
                                                     @NotNull String key,
                                                     @NotNull TimeFormats.Style style) {
        return TimeFormats.render(remainingSeconds(scope, key), style);
    }

    /**
     * Starts the cooldown and returns whether it was free to begin with.
     *
     * <p>The whole guard in one call, which is how it is almost always used:
     *
     * <pre>{@code
     * if (!Cooldowns.tryStart(player, "pearl", Duration.ofSeconds(16))) {
     *     return; // still on cooldown
     * }
     * }</pre>
     *
     * @return {@code true} when the cooldown was not running and has now been
     *         started, {@code false} when it was already going
     */
    public static boolean tryStart(@NotNull Player player, @NotNull String key,
                                   @NotNull Duration duration) {
        return tryStart(CooldownScope.player(player.getUniqueId()), key, duration);
    }

    /** Starts the cooldown and returns whether it was free to begin with. */
    public static boolean tryStart(@NotNull CooldownScope scope, @NotNull String key,
                                   @NotNull Duration duration) {
        if (remaining(scope, key) > 0) {
            return false;
        }
        start(scope, key, duration);
        return true;
    }

    // ------------------------------------------------------------------
    // Clearing
    // ------------------------------------------------------------------

    /** Ends one cooldown early. */
    public static void clear(@NotNull Player player, @NotNull String key) {
        clear(CooldownScope.player(player.getUniqueId()), key);
    }

    /** Ends one cooldown early. */
    public static void clear(@NotNull UUID player, @NotNull String key) {
        clear(CooldownScope.player(player), key);
    }

    /** Ends one cooldown early. */
    public static void clear(@NotNull CooldownScope scope, @NotNull String key) {
        Map<String, Long> owned = COOLDOWNS.get(scope);
        if (owned != null && owned.containsKey(key)) {
            drop(scope, owned, key);
        }
    }

    /** Ends every cooldown a player has. */
    public static void clearAll(@NotNull Player player) {
        clearAll(CooldownScope.player(player.getUniqueId()));
    }

    /** Ends every cooldown an owner has. */
    public static void clearAll(@NotNull CooldownScope scope) {
        LONG.remove(scope);
        if (COOLDOWNS.remove(scope) != null) {
            markDirty(scope);
        }
    }

    /**
     * Writes a player's long cooldowns and forgets them.
     *
     * <p>Called when they leave.
     */
    public static void forget(@NotNull UUID player) {
        CooldownScope scope = CooldownScope.player(player);
        flush(scope);
        COOLDOWNS.remove(scope);
        LONG.remove(scope);
    }

    /** Forgets everybody, writing whatever is pending first. */
    public static void clearEverything() {
        flushAll();
        COOLDOWNS.clear();
        LONG.clear();
        DIRTY.clear();
    }

    // ------------------------------------------------------------------
    // Persistence
    // ------------------------------------------------------------------

    /**
     * Loads an owner's saved cooldowns back into memory.
     *
     * <p>Called when a player joins. Reads the file on the calling thread, so
     * callers should hand this to an async task.
     */
    public static void load(@NotNull CooldownScope scope) {
        CooldownStore current = store;
        if (current == null) {
            return;
        }
        Map<String, Long> saved = current.load(scope.storageId(), clock.getAsLong());
        if (saved.isEmpty()) {
            return;
        }
        LONG.computeIfAbsent(scope, s -> ConcurrentHashMap.newKeySet()).addAll(saved.keySet());
        // putIfAbsent, not put: anything started since the server came up is
        // newer than the file and must win.
        COOLDOWNS.compute(scope, (s, owned) -> {
            Map<String, Long> map = owned != null ? owned : new ConcurrentHashMap<>();
            saved.forEach(map::putIfAbsent);
            return map;
        });
    }

    /** Loads a player's saved cooldowns back into memory. */
    public static void load(@NotNull UUID player) {
        load(CooldownScope.player(player));
    }

    /** Writes one owner's long cooldowns, if any changed. */
    public static void flush(@NotNull CooldownScope scope) {
        if (!DIRTY.remove(scope)) {
            return;
        }
        CooldownStore current = store;
        if (current == null) {
            return;
        }
        Map<String, Long> snapshot = persistentOf(scope);
        writer.accept(() -> current.save(scope.storageId(), snapshot));
    }

    /**
     * Drops every cooldown that has run out.
     *
     * <p>An expired key is otherwise only dropped when something reads that
     * exact owner and key again. Player owners go on quit, but a group, block or
     * arena owner nobody asks about again would keep its map for the whole
     * uptime. Runs on the same asynchronous timer as {@link #flushAll()}; it does
     * not mark anything dirty, because expired keys are skipped when a file is
     * loaded.
     */
    public static void sweepExpired() {
        long now = clock.getAsLong();
        for (CooldownScope scope : COOLDOWNS.keySet()) {
            COOLDOWNS.computeIfPresent(scope, (s, owned) -> {
                owned.values().removeIf(expiry -> expiry <= now);
                return owned.isEmpty() ? null : owned;
            });
            LONG.computeIfPresent(scope, (s, keys) -> {
                Map<String, Long> owned = COOLDOWNS.get(s);
                keys.removeIf(key -> owned == null || !owned.containsKey(key));
                return keys.isEmpty() ? null : keys;
            });
        }
    }

    /** Writes every owner whose long cooldowns changed. */
    public static void flushAll() {
        if (DIRTY.isEmpty()) {
            return;
        }
        for (CooldownScope scope : Set.copyOf(DIRTY)) {
            flush(scope);
        }
    }

    /**
     * The cooldowns of an owner that are worth saving.
     *
     * <p>The ones that were long when they started, however little is left:
     * judging them by what remains let a ten-minute one be shed by leaving
     * halfway through and coming back.
     */
    private static Map<String, Long> persistentOf(CooldownScope scope) {
        Map<String, Long> owned = COOLDOWNS.get(scope);
        if (owned == null || owned.isEmpty()) {
            return Map.of();
        }
        Set<String> lasting = LONG.getOrDefault(scope, Set.of());
        long now = clock.getAsLong();
        Map<String, Long> snapshot = new HashMap<>();
        owned.forEach((key, expiry) -> {
            if (expiry > now && lasting.contains(key)) {
                snapshot.put(key, expiry);
            }
        });
        return snapshot;
    }

    // ------------------------------------------------------------------
    // Namespacing
    // ------------------------------------------------------------------

    /**
     * A view of this API that prefixes every key with the plugin's name.
     *
     * <p>The cure for two plugins both calling something {@code "pearl"}:
     *
     * <pre>{@code
     * private final PluginCooldowns cooldowns = Cooldowns.forPlugin(this);
     * cooldowns.tryStart(player, "pearl", Duration.ofSeconds(16));
     * }</pre>
     */
    public static @NotNull PluginCooldowns forPlugin(@NotNull Plugin plugin) {
        return new PluginCooldowns(plugin.getName().toLowerCase());
    }

    /** A view of this API with a prefix of your choosing. */
    public static @NotNull PluginCooldowns namespaced(@NotNull String namespace) {
        return new PluginCooldowns(namespace);
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    /** Removes a key and tidies up after it. */
    private static void drop(CooldownScope scope, Map<String, Long> owned, String key) {
        owned.remove(key);
        COOLDOWNS.computeIfPresent(scope, (s, map) -> map.isEmpty() ? null : map);
        // The file may hold this key, so it needs rewriting even though what
        // changed was a removal.
        markDirty(scope);
    }

    private static void markDirty(CooldownScope scope) {
        if (store != null) {
            DIRTY.add(scope);
        }
    }

    // ------------------------------------------------------------------
    // Test seams
    // ------------------------------------------------------------------

    /** For tests: replaces the clock so time can be moved without sleeping. */
    static void setClock(@NotNull LongSupplier replacement) {
        clock = replacement;
    }

    /** For tests: restores the real clock. */
    static void resetClock() {
        clock = System::currentTimeMillis;
    }

    /** For tests: how many owners hold at least one cooldown. */
    static int trackedOwners() {
        return COOLDOWNS.size();
    }

    /** For tests: installs a store and a runner that writes inline. */
    static void installStore(CooldownStore replacement) {
        store = replacement;
        writer = Runnable::run;
    }

    /** For tests: removes the store, restoring memory-only behaviour. */
    static void removeStore() {
        store = null;
        writer = Runnable::run;
        DIRTY.clear();
    }

    /** For tests: how many owners are waiting to be written. */
    static int dirtyCount() {
        return DIRTY.size();
    }
}
