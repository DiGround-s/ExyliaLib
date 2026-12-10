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
    private static final Object NONE = new Object();

    private record Asked(Registry.Entry entry, String name, Request request) {
    }

    private record Answer(Object value, long at) {
    }

    private static final Map<UUID, Map<String, Asked>> WANTED = new ConcurrentHashMap<>();
    private static final Map<UUID, Map<String, Answer>> VALUES = new ConcurrentHashMap<>();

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
        String key = key(name, request);
        WANTED.computeIfAbsent(id, ignored -> new ConcurrentHashMap<>()).put(key, new Asked(entry, name, request));
        Map<String, Answer> values = VALUES.get(id);
        Answer answer = values == null ? null : values.get(key);
        if (answer == null || System.nanoTime() - answer.at() > FRESH_NANOS) return null;
        return new Object[]{answer.value() == NONE ? null : answer.value()};
    }

    private static String key(String name, Request request) {
        String target = request.target() == null || request.target() == request.viewer() ? ""
                : request.target().getUniqueId().toString();
        return request.args().isEmpty() && target.isEmpty() ? name
                : name + '\u0000' + String.join("\u0001", request.args()) + '\u0000' + target;
    }

    /** Whether an off-thread render asked this viewer for something their thread has not answered yet. */
    static boolean waiting(Player viewer) {
        Map<String, Asked> asked = WANTED.get(viewer.getUniqueId());
        if (asked == null || asked.isEmpty()) return false;
        Map<String, Answer> values = VALUES.get(viewer.getUniqueId());
        for (String key : asked.keySet()) {
            if (values == null || !values.containsKey(key)) return true;
        }
        return false;
    }

    /** Answers what was asked since the last pass, each on its viewer's thread. Main thread or Folia's global. */
    static void refresh(TaskScheduler tasks, Logger logger) {
        if (WANTED.isEmpty() && VALUES.isEmpty()) return;
        for (UUID id : List.copyOf(WANTED.keySet())) {
            Map<String, Asked> asked = WANTED.remove(id);
            Player player = Bukkit.getPlayer(id);
            if (player == null || asked == null || asked.isEmpty()) continue;
            if (tasks != null && !owns(player)) tasks.runAtEntity(player, () -> fill(id, asked, logger));
            else fill(id, asked, logger);
        }
        if (!VALUES.isEmpty()) VALUES.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);
    }

    private static void fill(UUID id, Map<String, Asked> asked, Logger logger) {
        Map<String, Answer> values = VALUES.computeIfAbsent(id, ignored -> new ConcurrentHashMap<>());
        long now = System.nanoTime();
        asked.forEach((key, ask) -> {
            Object value = Registry.resolve(ask.entry(), ask.name(), ask.request(), logger);
            values.put(key, new Answer(value == null ? NONE : value, now));
        });
    }

    static void clear() {
        WANTED.clear();
        VALUES.clear();
    }
}
