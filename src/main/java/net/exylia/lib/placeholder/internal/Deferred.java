package net.exylia.lib.placeholder.internal;

import net.exylia.lib.placeholder.Request;
import net.exylia.lib.platform.Platform;
import net.exylia.lib.task.TaskScheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Honours {@code async()}: a resolver not declared async is not called off its viewer's thread when a fresh answer
 * from that thread is at hand. An off-thread render (a scoreboard, a hologram) gets the value the viewer's thread
 * resolved on the last tick and asks for the next one; {@link PapiBridge}'s pass fills them, every tick, on each
 * viewer's own thread. With no answer yet, or one older than {@link #FRESH_NANOS} (a text rendered rarely, such as
 * a chat format), it is resolved where it is, as before.
 */
final class Deferred {

    /** How old a remembered answer may be: older, and the render resolves it itself. */
    static final long FRESH_NANOS = 1_500_000_000L;
    /**
     * How old an answer is before the pass resolves it again. A tab list or a board asks every tick or two, and
     * answering every one of its placeholders for every viewer twenty times a second was the most expensive thing
     * the bridge did; a value a few ticks behind is still well inside what such a render shows.
     */
    static final long REFILL_NANOS = 250_000_000L;
    /** The clock answers are stamped with; tests move it. */
    static java.util.function.LongSupplier clock = System::nanoTime;
    private static final Object NONE = new Object();

    private record Asked(Registry.Entry entry, String name, Request request) {
    }

    private record Answer(Object value, long at) {
    }

    private static final Map<UUID, Map<Object, Asked>> WANTED = new ConcurrentHashMap<>();
    private static final Map<UUID, Map<Object, Answer>> VALUES = new ConcurrentHashMap<>();

    /** A placeholder about another player, without arguments: what a tab list asks for every pair of players. */
    private record Targeted(String name, UUID target) {
    }

    private Deferred() {
    }

    /** Whether this thread may run a resolver that is not async for this viewer. */
    static boolean owns(Player viewer) {
        try {
            return Platform.isFolia() ? Bukkit.isOwnedByCurrentRegion(viewer) : Bukkit.isPrimaryThread();
        } catch (Throwable noServer) {
            return true;
        }
    }

    /**
     * The viewer thread's last answer for this placeholder, asking for the next.
     *
     * @return {@code null} when there is no fresh answer (resolve it here), otherwise a one-element array holding it
     */
    static Object[] remembered(Registry.Entry entry, String name, Request request) {
        Player viewer = request.viewer();
        UUID id = viewer.getUniqueId();
        Object key = key(name, request);
        Map<Object, Answer> values = VALUES.get(id);
        Answer answer = values == null ? null : values.get(key);
        long age = answer == null ? Long.MAX_VALUE : clock.getAsLong() - answer.at();
        // Young enough that the pass would leave it alone: asking for the next one
        // now is a map write per placeholder per render for nothing. Once it ages
        // past that, the next render asks, and the pass answers on the next tick.
        if (age >= REFILL_NANOS) {
            WANTED.computeIfAbsent(id, ignored -> new ConcurrentHashMap<>()).put(key, new Asked(entry, name, request));
        }
        if (answer == null || age > FRESH_NANOS) return null;
        return new Object[]{answer.value() == NONE ? null : answer.value()};
    }

    private static Object key(String name, Request request) {
        boolean other = request.target() != null && request.target() != request.viewer();
        if (request.args().isEmpty()) {
            // No string built per ask: a relational placeholder is asked for every
            // viewer and every player they see.
            return other ? new Targeted(name, request.target().getUniqueId()) : name;
        }
        String target = other ? request.target().getUniqueId().toString() : "";
        return name + '\u0000' + String.join("\u0001", request.args()) + '\u0000' + target;
    }

    /** Whether an off-thread render asked this viewer for something their thread has not answered yet. */
    static boolean waiting(Player viewer) {
        Map<Object, Asked> asked = WANTED.get(viewer.getUniqueId());
        if (asked == null || asked.isEmpty()) return false;
        Map<Object, Answer> values = VALUES.get(viewer.getUniqueId());
        for (Object key : asked.keySet()) {
            if (values == null || !values.containsKey(key)) return true;
        }
        return false;
    }

    /** Answers what was asked since the last pass, each on its viewer's thread. Main thread or Folia's global. */
    static void refresh(TaskScheduler tasks, Logger logger) {
        if (WANTED.isEmpty() && VALUES.isEmpty()) return;
        for (UUID id : List.copyOf(WANTED.keySet())) {
            Map<Object, Asked> asked = WANTED.remove(id);
            Player player = Bukkit.getPlayer(id);
            if (player == null || asked == null || asked.isEmpty()) continue;
            if (tasks != null && !owns(player)) tasks.runAtEntity(player, () -> fill(id, asked, logger));
            else fill(id, asked, logger);
        }
        if (!VALUES.isEmpty()) VALUES.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);
    }

    private static void fill(UUID id, Map<Object, Asked> asked, Logger logger) {
        Map<Object, Answer> values = VALUES.computeIfAbsent(id, ignored -> new ConcurrentHashMap<>());
        long now = clock.getAsLong();
        asked.forEach((key, ask) -> {
            Answer last = values.get(key);
            if (last != null && now - last.at() < REFILL_NANOS) return;
            // On the viewer's thread already: no second ownership check per key.
            Object value = Registry.run(ask.entry(), ask.name(), ask.request(), logger);
            values.put(key, new Answer(value == null ? NONE : value, now));
        });
    }

    static void clear() {
        WANTED.clear();
        VALUES.clear();
    }
}
