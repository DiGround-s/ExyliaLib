package net.exylia.lib.placeholder.internal;

import net.exylia.lib.platform.Platform;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.logging.Level;

/**
 * Connects the module to PlaceholderAPI, when it happens to be installed.
 *
 * <p>PlaceholderAPI is optional. Every reference to its classes is confined to
 * {@link PapiExpansion}, which is only loaded once the plugin has been seen on
 * the server, so ExyliaLib works fine without it.
 *
 * <p>The bridge goes both ways:
 * <ul>
 *   <li>everything registered in ExyliaLib becomes visible to PlaceholderAPI, so
 *       other plugins can read Exylia values without anyone writing an
 *       expansion by hand;</li>
 *   <li>PlaceholderAPI placeholders inside Exylia text resolve normally.</li>
 * </ul>
 */
public final class PapiBridge {

    /**
     * The expansions of each plugin, by plugin name and then by identifier, so
     * unloading one plugin does not affect others and an alias is one more
     * expansion next to the plugin's own.
     */
    private static final Map<String, Map<String, Object>> EXPANSIONS = new ConcurrentHashMap<>();

    /** Identifiers PlaceholderAPI would not take, so each is reported once. */
    private static final Set<String> REFUSED = ConcurrentHashMap.newKeySet();

    /** The last value PlaceholderAPI gave for a piece of text, per player. */
    private static final Map<UUID, Map<String, String>> VALUES = new ConcurrentHashMap<>();

    /** Text an off-thread render asked about, waiting for the next main-thread pass. */
    private static final Map<UUID, Set<String>> WANTED = new ConcurrentHashMap<>();

    /** What a {@link #prefetch} on this thread is collecting, per player; unset otherwise. */
    private static final ThreadLocal<Map<UUID, Set<String>>> COLLECTING = new ThreadLocal<>();

    private static volatile boolean available;
    private static volatile BiConsumer<Player, Runnable> testHop;
    private static volatile BiFunction<Player, String, String> testApplier;
    private static volatile TaskHandle refresher;
    /** Where a Folia pass sends each player's resolution: their own region. */
    private static volatile TaskScheduler refresherTasks;
    /** So a broken PlaceholderAPI names itself once instead of once per render. */
    private static final AtomicBoolean FAILURE_REPORTED = new AtomicBoolean();

    private PapiBridge() {
    }

    /**
     * Returns whether PlaceholderAPI is installed.
     *
     * <p>Only a positive answer is cached. ExyliaLib is {@code load: STARTUP},
     * so the first call can happen before PlaceholderAPI has enabled; latching
     * that "no" left the bridge dead for the rest of the server's life, and the
     * {@code softdepend} that orders the load only helps once someone asks
     * again. A negative answer costs a map lookup on the plugin manager, and it
     * is only reached after the registry and the render's own values have both
     * missed.
     */
    public static boolean available() {
        if (available) {
            return true;
        }
        boolean found;
        try {
            found = Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null;
        } catch (Throwable ignored) {
            // No server running, which happens in tests.
            found = false;
        }
        if (found) {
            available = true;
        }
        return found;
    }

    /** Whether PlaceholderAPI, or the test stand-in, can answer at all. */
    private static boolean installed() {
        return testApplier != null || available();
    }

    /**
     * Returns whether PlaceholderAPI is installed but could not be consulted.
     *
     * <p>Read by the template so it does not call a placeholder unknown when it
     * never got to ask the one thing that might own it. Saying "register it
     * with Placeholders.register" about a PlaceholderAPI placeholder sends its
     * author looking for the wrong registration.
     */
    public static boolean deferred() {
        return !onMainThread() && installed();
    }

    private static boolean onMainThread() {
        try {
            return Bukkit.isPrimaryThread();
        } catch (Throwable ignored) {
            // No server running, which happens in tests: nothing to protect.
            return true;
        }
    }

    /**
     * Publishes a plugin's placeholders to PlaceholderAPI.
     *
     * <p>One expansion under the plugin's own name and one per alias. Safe to
     * call repeatedly: each is created once and reads the live registry, so
     * later registrations are picked up without re-registering anything. An
     * identifier PlaceholderAPI refused is tried again on the next call.
     *
     * @param plugin the plugin whose placeholders should be visible
     */
    public static void refresh(Plugin plugin) {
        if (!available()) {
            return;
        }
        Map<String, Object> expansions =
                EXPANSIONS.computeIfAbsent(plugin.getName(), name -> new ConcurrentHashMap<>());
        Set<String> identifiers = new LinkedHashSet<>();
        identifiers.add(plugin.getName().toLowerCase(Locale.ROOT));
        identifiers.addAll(Registry.aliasesOf(plugin.getName()));
        for (String identifier : identifiers) {
            Object expansion = expansions.computeIfAbsent(identifier,
                    id -> PapiExpansion.create(plugin, id));
            if (expansion == null && REFUSED.add(identifier)) {
                Loggers.get().warning("PlaceholderAPI already has an expansion called \""
                        + identifier + "\", so " + plugin.getName()
                        + " does not answer %" + identifier + "_...% there.");
            }
        }
    }

    /**
     * Resolves PlaceholderAPI placeholders in text.
     *
     * <p>On the main thread this asks PlaceholderAPI. Off it — which is where
     * scoreboards and holograms render — the answer is the one the last
     * main-thread pass got, and the text is remembered so {@link #refreshWanted}
     * has it next tick.
     *
     * <p>Asking from the render thread is what this avoids, not what it fixes:
     * PlaceholderAPI runs third-party expansions, and those read the world,
     * scoreboards and entities. Off the main thread Paper answers that with
     * {@code IllegalStateException: Asynchronous ... access}, thrown
     * <em>through</em> whoever was rendering, which blanked the sidebar before a
     * single line was sent. Refusing to ask kept the sidebar alive but left
     * every PlaceholderAPI placeholder on it written out as {@code %name%},
     * which is what remembering the values is for.
     *
     * @param player the viewer
     * @param text   the text to fill in
     * @return the filled text, or the original when PlaceholderAPI is absent
     */
    public static String apply(Player player, String text) {
        if (player == null || !installed()) {
            return text;
        }
        if (!ownsPlayer(player)) {
            return remembered(player, text);
        }
        return resolve(player, text);
    }

    /**
     * Whether this thread may ask PlaceholderAPI about the player.
     *
     * <p>On Folia every region thread is a "primary" thread, but expansions read
     * the player's world and entity, which only the player's own region may
     * touch. On Spigot and Paper this is the main thread.
     */
    private static boolean ownsPlayer(Player player) {
        try {
            return Platform.isFolia() ? Bukkit.isOwnedByCurrentRegion(player) : Bukkit.isPrimaryThread();
        } catch (Throwable ignored) {
            // No server running, which happens in tests: nothing to protect.
            return true;
        }
    }

    /**
     * The value from the last main-thread pass, asking for the next one.
     *
     * <p>So the first render of a placeholder shows it as written and the render
     * after it shows the value. A board refreshing every half second is that far
     * behind, which nobody sees on a rank, a balance or a clock.
     */
    private static String remembered(Player player, String text) {
        UUID id = player.getUniqueId();
        WANTED.computeIfAbsent(id, key -> ConcurrentHashMap.newKeySet()).add(text);
        Map<UUID, Set<String>> collecting = COLLECTING.get();
        if (collecting != null) {
            collecting.computeIfAbsent(id, key -> new LinkedHashSet<>()).add(text);
        }
        Map<String, String> values = VALUES.get(id);
        String value = values == null ? null : values.get(text);
        return value == null ? text : value;
    }

    /**
     * Whether a render off the main thread asked this player for a value the
     * main thread has not answered yet, and will: the refresher is running.
     *
     * <p>Lets a board hold its first frame for the tick it takes, instead of
     * drawing {@code %luckperms_prefix%} as written and sizing itself to it.
     */
    public static boolean waiting(Player player) {
        if (player == null || refresher == null) {
            return false;
        }
        if (Deferred.waiting(player)) {
            return true;
        }
        Set<String> asked = WANTED.get(player.getUniqueId());
        if (asked == null || asked.isEmpty()) {
            return false;
        }
        Map<String, String> values = VALUES.get(player.getUniqueId());
        for (String text : asked) {
            if (values == null || !values.containsKey(text)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Resolves, on each player's own thread, what {@code renders} asks
     * PlaceholderAPI for, and waits for the answers, so a render off the main
     * thread right after shows current values.
     *
     * <p>Without it an off-thread render shows the value the last pass got:
     * the placeholder as written the first time, and a value one message old
     * after that. Fine for a board that redraws itself; wrong for a chat line,
     * which is drawn once and stays.
     *
     * @param renders renders the text off the main thread; only what it asks is resolved
     * @return {@code true} when every value arrived within the timeout; {@code false}
     *         when nothing could be resolved this way (no PlaceholderAPI, called from
     *         a server thread, timed out), and renders keep the remembered values
     */
    public static boolean prefetch(Collection<? extends Player> players, Runnable renders, long timeoutMillis) {
        if (players.isEmpty() || !installed() || onMainThread()) {
            return false;
        }
        TaskScheduler tasks = refresherTasks;
        BiConsumer<Player, Runnable> hop = testHop;
        if (hop == null && tasks == null) {
            return false;
        }
        Map<UUID, Set<String>> asked = new HashMap<>();
        COLLECTING.set(asked);
        try {
            renders.run();
        } finally {
            COLLECTING.remove();
        }
        if (asked.isEmpty()) {
            return true;
        }
        CountDownLatch done = new CountDownLatch(asked.size());
        for (Map.Entry<UUID, Set<String>> entry : asked.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null) {
                done.countDown();
                continue;
            }
            Runnable fill = () -> {
                try {
                    fill(entry.getKey(), player, entry.getValue());
                } finally {
                    done.countDown();
                }
            };
            if (hop != null) {
                hop.accept(player, fill);
            } else {
                tasks.runAtEntity(player, fill, done::countDown);
            }
        }
        try {
            return done.await(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Asks PlaceholderAPI, from a thread that is allowed to. */
    private static String resolve(Player player, String text) {
        try {
            BiFunction<Player, String, String> applier = testApplier;
            return applier != null ? applier.apply(player, text) : PapiExpansion.apply(player, text);
        } catch (Throwable t) {
            // Throwable, not Exception: an absent or half-loaded PlaceholderAPI
            // fails with NoClassDefFoundError, and an expansion that touches the
            // server from the wrong place fails with IllegalStateException.
            // Neither is a reason for the text that mentioned it to disappear.
            if (FAILURE_REPORTED.compareAndSet(false, true)) {
                Loggers.get().log(Level.WARNING, "PlaceholderAPI could not fill in \"" + text
                        + "\", so it is left as written. Reported once per server.", t);
            }
            return text;
        }
    }

    /**
     * Starts the main-thread pass that keeps {@link #apply} answerable off it.
     *
     * <p>Every tick, but its work is only what an async render asked for since
     * the last one: a server whose boards use no PlaceholderAPI placeholder
     * resolves nothing. A board refreshing every half second costs two
     * resolutions a second per placeholder, which is what rendering it on the
     * main thread would have cost anyway.
     */
    public static void startRefreshing(Plugin plugin) {
        if (refresher != null) {
            return;
        }
        refresherTasks = Tasks.of(plugin);
        refresher = refresherTasks.runTimer(1L, 1L, PapiBridge::refreshWanted);
    }

    /** Stops the pass and forgets every remembered value. */
    public static void stopRefreshing() {
        TaskHandle handle = refresher;
        refresher = null;
        if (handle != null) {
            handle.cancel();
        }
        WANTED.clear();
        VALUES.clear();
        Deferred.clear();
    }

    /**
     * Resolves what the last renders asked about. Runs on the main thread, or on
     * Folia's global region, which hands each player to their own region.
     */
    static void refreshWanted() {
        Deferred.refresh(refresherTasks, Loggers.get());
        if (WANTED.isEmpty() && VALUES.isEmpty()) {
            return;
        }
        for (UUID id : List.copyOf(WANTED.keySet())) {
            Set<String> texts = WANTED.remove(id);
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) {
                VALUES.remove(id);
                continue;
            }
            if (texts == null || texts.isEmpty()) {
                continue;
            }
            TaskScheduler tasks = refresherTasks;
            if (tasks != null && Platform.isFolia() && !ownsPlayer(player)) {
                tasks.runAtEntity(player, () -> fill(id, player, texts));
            } else {
                fill(id, player, texts);
            }
        }
        // Somebody who left stops asking, so their values are only dropped here.
        // One entry per player who ever saw a board, so the sweep is cheap.
        if (!VALUES.isEmpty()) {
            VALUES.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);
        }
    }

    private static void fill(UUID id, Player player, Set<String> texts) {
        Map<String, String> values = VALUES.computeIfAbsent(id, key -> new ConcurrentHashMap<>());
        for (String text : texts) {
            values.put(text, resolve(player, text));
        }
    }

    /**
     * Installs a stand-in for tests without loading PlaceholderAPI's runtime.
     *
     * <p>Public inside {@code internal} because the modules that render through
     * this bridge — the scoreboard, off the main thread — are tested from their
     * own packages.
     */
    public static void setApplierForTests(BiFunction<Player, String, String> applier) {
        testApplier = applier;
    }

    /** Runs a {@link #prefetch} hop the test's way instead of on the scheduler. */
    public static void setHopForTests(BiConsumer<Player, Runnable> hop) {
        testHop = hop;
    }

    /** Removes the test stand-in, the caches and the reported failure. */
    public static void resetForTests() {
        testApplier = null;
        testHop = null;
        available = false;
        refresher = null;
        refresherTasks = null;
        EXPANSIONS.clear();
        REFUSED.clear();
        WANTED.clear();
        VALUES.clear();
        FAILURE_REPORTED.set(false);
        Deferred.clear();
    }

    /**
     * Drops what every expansion compiled, because a registration changed what a
     * name splits into.
     *
     * <p>The same reason {@link TemplateCache#invalidate()} exists, for the
     * per-expansion caches that one does not cover.
     */
    public static void invalidateCompiled() {
        EXPANSIONS.values().forEach(expansions ->
                expansions.values().forEach(PapiExpansion::invalidate));
    }

    /** Removes a plugin's expansions, under every identifier it answered as. */
    public static void release(String pluginName) {
        Map<String, Object> expansions = EXPANSIONS.remove(pluginName);
        if (expansions != null) {
            expansions.values().forEach(PapiExpansion::unregister);
        }
    }

    /** Removes every expansion and stops the refreshing pass. */
    public static void releaseAll() {
        EXPANSIONS.values().forEach(expansions ->
                expansions.values().forEach(PapiExpansion::unregister));
        EXPANSIONS.clear();
        REFUSED.clear();
        stopRefreshing();
    }
}
