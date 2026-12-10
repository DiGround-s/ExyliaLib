package net.exylia.lib.network;

import net.exylia.lib.redis.RedisKeys;
import net.exylia.lib.task.Tasks;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One line a server publishes about itself for every other server to show:
 * a game's mode and phase on the hub's selector, read as
 * {@code %network_status_<key>%} on any server with ExyliaLib.
 *
 * <pre>{@code
 * tasks.runAsyncTimer(0, 200, () -> NetworkStatus.publish(plugin, "hcf_" + group,
 *         "HCF · SOTW 1h 12m · 84 online", Duration.ofSeconds(30)));
 * }</pre>
 *
 * <p>Kept in Redis under {@code <key-prefix>:status:<key>} until the time to
 * live runs out, so a server that stops publishing fades to empty. Reads are
 * from memory and refreshed in the background at most every five seconds, so
 * a sidebar reads it every frame for free. Without Redis a line is seen only
 * on the server that published it.
 *
 * @since 1.774.0
 */
public final class NetworkStatus {

    private static final long REFRESH_MS = 5_000;
    private static final Map<String, Seen> SEEN = new ConcurrentHashMap<>();

    private record Seen(String text, long at, boolean reading) {
    }

    private NetworkStatus() {
        throw new AssertionError("No instances.");
    }

    /**
     * Publishes this server's line. One Redis call, made off the main thread.
     *
     * @param plugin the publishing plugin
     * @param key    what readers ask for: letters, digits and {@code _}
     * @param text   the line, with the usual colour tags
     * @param ttl    how long it stays without a new publish
     */
    public static void publish(@NotNull Plugin plugin, @NotNull String key, @NotNull String text, @NotNull Duration ttl) {
        String name = clean(key);
        SEEN.put(name, new Seen(text, System.currentTimeMillis(), false));
        Tasks.of(plugin).runAsync(() -> {
            RedisKeys keys = RedisKeys.of(plugin);
            if (!keys.available()) return;
            keys.set(keys.prefix() + ":status:" + name, text, System.currentTimeMillis() + Math.max(1_000, ttl.toMillis()));
        });
    }

    /**
     * The latest line published under a key, from memory; starts a background
     * read when the one in memory is older than five seconds.
     *
     * @param reader the plugin whose tasks read Redis
     * @param key    the key
     * @return the line, empty until one is known or after it expired
     */
    public static @NotNull String read(@NotNull Plugin reader, @NotNull String key) {
        String name = clean(key);
        if (name.isEmpty()) return "";
        long now = System.currentTimeMillis();
        Seen seen = SEEN.get(name);
        if (seen != null && (seen.reading() || now - seen.at() < REFRESH_MS)) return seen.text();
        String last = seen == null ? "" : seen.text();
        SEEN.put(name, new Seen(last, now, true));
        Tasks.of(reader).runAsync(() -> {
            String text = last;
            try {
                RedisKeys keys = RedisKeys.of(reader);
                if (keys.available()) {
                    String stored = keys.get(keys.prefix() + ":status:" + name);
                    text = stored == null ? "" : stored;
                }
            } finally {
                SEEN.put(name, new Seen(text, System.currentTimeMillis(), false));
            }
        });
        return last;
    }

    private static String clean(String key) {
        return key.trim().toLowerCase(Locale.ROOT).replace('-', '_');
    }
}
