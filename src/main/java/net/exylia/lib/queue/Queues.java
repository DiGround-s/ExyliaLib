package net.exylia.lib.queue;

import net.exylia.lib.party.Parties;
import net.exylia.lib.party.Party;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.Unmodifiable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Forming groups of players from a queue: a minimum and a maximum, a countdown that starts at the minimum and
 * shortens when the group is full, parties kept together, and a preference each entry carries (a role, a team, a
 * kit) for the plugin to read when it forms. A player waits in one queue of a plugin at a time; joining another
 * moves them. Players who leave the server leave the queue.
 *
 * <pre>{@code
 * Queues.Queue classic = Queues.of(plugin, "classic",
 *         () -> new Queues.Settings(2, 8, 30, 10),
 *         formed -> hunts.start(formed.entries()));
 * classic.ready(() -> worlds.available("classic"));   // the countdown waits while this is false
 *
 * switch (classic.join(player, "runner")) { case JOINED -> ...; case NOT_LEADER -> ...; }
 * }</pre>
 *
 * <p>The countdown runs on the global thread, once a second; the formed callback runs there too.
 *
 * @since 1.757.0
 */
public final class Queues {

    private static final Map<String, Registry> REGISTRIES = new ConcurrentHashMap<>();

    private Queues() {
    }

    /**
     * How a queue forms.
     *
     * @param min          players needed to start the countdown
     * @param max          players in one group; the rest wait for the next
     * @param countdown    seconds from reaching {@code min} to forming
     * @param fullCountdown the countdown is cut to this when the group is full; 0 forms at once
     */
    public record Settings(int min, int max, int countdown, int fullCountdown) {
    }

    /**
     * Players who joined together: a party, or one player.
     *
     * @param players    who, the one who joined first
     * @param preference what they asked for ({@code null} for no preference)
     * @param since      when they joined, epoch ms
     */
    public record Entry(@NotNull @Unmodifiable List<UUID> players, @Nullable String preference, long since) {
    }

    /**
     * A group that formed.
     *
     * @param queue   the queue's id
     * @param entries the entries in it, in the order they joined
     */
    public record Formed(@NotNull String queue, @NotNull @Unmodifiable List<Entry> entries) {

        /** Every player of the group. */
        public @NotNull List<UUID> players() {
            List<UUID> all = new ArrayList<>();
            for (Entry entry : entries) all.addAll(entry.players());
            return all;
        }
    }

    /** What a join did. */
    public enum JoinResult {
        /** The player (with their party) waits now. */
        JOINED,
        /** Already in this queue: only the preference was updated. */
        UPDATED,
        /** In a party and not its leader: only the leader queues the party. */
        NOT_LEADER,
        /** The party has more online members than a group holds. */
        TOO_MANY
    }

    /**
     * The queue {@code id} of {@code plugin}, made on first call; later calls return the same queue and replace its
     * settings source and callback.
     *
     * @param settings read every second, so a reload applies
     * @param formed   called on the global thread with each group that formed; its players are out of the queue
     */
    public static @NotNull Queue of(@NotNull Plugin plugin, @NotNull String id, @NotNull Supplier<Settings> settings,
                                    @NotNull Consumer<Formed> formed) {
        Registry registry = REGISTRIES.computeIfAbsent(plugin.getName(), k -> new Registry(plugin));
        Queue queue = registry.queues.computeIfAbsent(id, k -> new Queue(registry, k));
        queue.settings = settings;
        queue.formed = formed;
        return queue;
    }

    /** The queue of {@code plugin} a player waits in, if any. */
    public static @NotNull Optional<Queue> queued(@NotNull Plugin plugin, @NotNull UUID player) {
        Registry registry = REGISTRIES.get(plugin.getName());
        if (registry == null) return Optional.empty();
        for (Queue queue : registry.queues.values()) if (queue.contains(player)) return Optional.of(queue);
        return Optional.empty();
    }

    /** Every queue of {@code plugin}. */
    public static @NotNull Collection<Queue> all(@NotNull Plugin plugin) {
        Registry registry = REGISTRIES.get(plugin.getName());
        return registry == null ? List.of() : List.copyOf(registry.queues.values());
    }

    /** On disable: empties and forgets every queue of {@code plugin}. */
    public static void release(@NotNull Plugin plugin) {
        Registry registry = REGISTRIES.remove(plugin.getName());
        if (registry != null) registry.close();
    }

    private static final class Registry implements Listener {
        final Plugin plugin;
        final Map<String, Queue> queues = new ConcurrentHashMap<>();
        final TaskHandle timer;

        Registry(Plugin plugin) {
            this.plugin = plugin;
            Bukkit.getPluginManager().registerEvents(this, plugin);
            timer = Tasks.of(plugin).runTimer(20, 20, () -> queues.values().forEach(Queue::tick));
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            UUID id = event.getPlayer().getUniqueId();
            for (Queue queue : queues.values()) queue.drop(id);
        }

        void close() {
            timer.cancel();
            org.bukkit.event.HandlerList.unregisterAll(this);
            queues.values().forEach(Queue::clear);
        }
    }

    /** One queue. Thread-safe. */
    public static final class Queue {
        private final Registry registry;
        private final String id;
        private final List<Entry> entries = new ArrayList<>();
        private volatile Supplier<Settings> settings;
        private volatile Consumer<Formed> formed;
        private volatile BooleanSupplier ready = () -> true;
        private volatile int seconds = -1;

        private Queue(Registry registry, String id) {
            this.registry = registry;
            this.id = id;
        }

        public @NotNull String id() {
            return id;
        }

        /** While this answers false (no world ready yet), the countdown holds at its last second. */
        public @NotNull Queue ready(@NotNull BooleanSupplier ready) {
            this.ready = ready;
            return this;
        }

        /** Whether the countdown is held by {@link #ready(BooleanSupplier)}. */
        public boolean held() {
            return seconds >= 0 && !ready.getAsBoolean();
        }

        /**
         * Queues a player, with their party's online members when they lead one; leaves any other queue of the
         * plugin first. A player already here only changes their preference.
         */
        public @NotNull JoinResult join(@NotNull Player player, @Nullable String preference) {
            UUID uuid = player.getUniqueId();
            List<UUID> group = new ArrayList<>(List.of(uuid));
            Optional<Party> party = Parties.of(uuid);
            if (party.isPresent()) {
                if (!party.get().isLeader(uuid)) return JoinResult.NOT_LEADER;
                for (UUID member : party.get().online()) if (!group.contains(member)) group.add(member);
            }
            if (group.size() > settings.get().max()) return JoinResult.TOO_MANY;
            synchronized (this) {
                for (int i = 0; i < entries.size(); i++) {
                    Entry entry = entries.get(i);
                    if (entry.players().contains(uuid)) {
                        entries.set(i, new Entry(entry.players(), preference, entry.since()));
                        return JoinResult.UPDATED;
                    }
                }
            }
            add(group, preference);
            return JoinResult.JOINED;
        }

        /** Queues a group as one entry, taking its players out of every other queue of the plugin. */
        void add(List<UUID> group, @Nullable String preference) {
            for (Queue other : registry.queues.values()) for (UUID member : group) other.drop(member);
            synchronized (this) {
                entries.add(new Entry(List.copyOf(group), preference, System.currentTimeMillis()));
            }
        }

        /** Takes the player's whole entry (their party too) out. */
        public synchronized boolean leave(@NotNull UUID player) {
            boolean removed = entries.removeIf(e -> e.players().contains(player));
            if (waiting() < settings.get().min()) seconds = -1;
            return removed;
        }

        /** Takes one player out, leaving the rest of their entry queued. */
        synchronized void drop(UUID player) {
            for (int i = 0; i < entries.size(); i++) {
                Entry entry = entries.get(i);
                if (!entry.players().contains(player)) continue;
                List<UUID> rest = new ArrayList<>(entry.players());
                rest.remove(player);
                if (rest.isEmpty()) entries.remove(i);
                else entries.set(i, new Entry(List.copyOf(rest), entry.preference(), entry.since()));
                break;
            }
            if (waiting() < settings.get().min()) seconds = -1;
        }

        public synchronized boolean contains(@NotNull UUID player) {
            for (Entry entry : entries) if (entry.players().contains(player)) return true;
            return false;
        }

        /** The preference a waiting player's entry carries. */
        public synchronized @Nullable String preference(@NotNull UUID player) {
            for (Entry entry : entries) if (entry.players().contains(player)) return entry.preference();
            return null;
        }

        /** Players waiting. */
        public synchronized int waiting() {
            int count = 0;
            for (Entry entry : entries) count += entry.players().size();
            return count;
        }

        /** Seconds until the next group forms, or -1 when not counting down. */
        public int seconds() {
            return seconds;
        }

        public @NotNull Settings settings() {
            return settings.get();
        }

        public synchronized @NotNull List<Entry> entries() {
            return List.copyOf(entries);
        }

        /** Forms a group now with whoever waits, if at least one player does. */
        public void force() {
            Formed group;
            synchronized (this) {
                group = take(settings.get().max());
            }
            if (group != null) formed.accept(group);
        }

        public synchronized void clear() {
            entries.clear();
            seconds = -1;
        }

        void tick() {
            Formed group = null;
            synchronized (this) {
                Settings s = settings.get();
                int waiting = waiting();
                if (waiting < Math.max(1, s.min())) {
                    seconds = -1;
                    return;
                }
                boolean started = seconds < 0;
                if (started) seconds = s.countdown();
                if (waiting >= s.max()) seconds = Math.min(seconds, s.fullCountdown());
                if (!started && seconds > 0) seconds--;
                if (seconds <= 0 && ready.getAsBoolean()) {
                    group = take(s.max());
                    seconds = -1;
                }
            }
            if (group != null) {
                Formed out = group;
                try {
                    formed.accept(out);
                } catch (RuntimeException e) {
                    registry.plugin.getLogger().warning("[queues] Forming " + id + " failed: " + e);
                }
            }
        }

        /** The oldest entries that fit in {@code max}, taken out; entries that do not fit keep their place. */
        private @Nullable Formed take(int max) {
            List<Entry> chosen = new ArrayList<>();
            int count = 0;
            for (Entry entry : entries) {
                if (count + entry.players().size() > max) continue;
                chosen.add(entry);
                count += entry.players().size();
            }
            if (chosen.isEmpty()) return null;
            entries.removeAll(chosen);
            return new Formed(id, List.copyOf(chosen));
        }

        /** Online players of the queue, for messages. */
        public @NotNull List<Player> online() {
            List<Player> out = new ArrayList<>();
            for (Entry entry : entries()) for (UUID uuid : entry.players()) {
                Player player = Bukkit.getPlayer(uuid);
                if (player != null) out.add(player);
            }
            return out;
        }
    }
}
