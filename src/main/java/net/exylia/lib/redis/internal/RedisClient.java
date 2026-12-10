package net.exylia.lib.redis.internal;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.function.Consumer;

/**
 * Everything the module asks of Redis, without naming a Redis library.
 *
 * <p>{@link JedisClient} is the only class that mentions Jedis, so a server
 * without it never loads one. It is also what lets the cache and the bus be
 * tested for real: {@link MemoryClient} implements this in a map, so a test
 * exercises the actual key format, the actual publish ordering and the actual
 * failure handling rather than asserting that a mock was called.
 *
 * <h2>Failures are thrown, not swallowed</h2>
 * Every method may throw. Deciding what a failure means belongs to the caller:
 * a read that fails falls through to the database, while a write that fails
 * must not be followed by the invalidation that would tell peers to re-read a
 * value that was never stored. Swallowing here would take that choice away.
 */
public interface RedisClient {

    /**
     * Reads a value.
     *
     * @param key the full key
     * @return the value, or {@code null} when the key is absent or expired
     */
    @Nullable String get(@NotNull String key);

    /**
     * Writes a value with an expiry.
     *
     * <p>Always with a TTL, never without: a cache entry that outlives the
     * process that could invalidate it is a permanent wrong answer.
     *
     * @param key            the full key
     * @param value          the value
     * @param ttlSeconds     how long it may live, always positive
     */
    void set(@NotNull String key, @NotNull String value, int ttlSeconds);

    /**
     * Removes keys.
     *
     * @param keys the full keys, possibly empty
     */
    void delete(@NotNull Collection<String> keys);

    /**
     * Removes every key that starts with a prefix.
     *
     * <p>A scan, so only for the rare path that has no other way to name its
     * keys: a table-wide drop. A routine write must never call it.
     *
     * @param prefix the prefix, ending in a colon
     * @since 1.108.0
     */
    void deleteByPrefix(@NotNull String prefix);

    /**
     * Sends a message to every subscriber of a channel, this server included.
     *
     * @param channel the channel
     * @param message the message
     */
    void publish(@NotNull String channel, @NotNull String message);

    /**
     * Listens on a channel until the returned subscription is closed.
     *
     * <p>Blocking in Redis, so implementations run it on their own thread and
     * return once it is established. The handler is called from that thread.
     *
     * @param channel the channel
     * @param handler what to do with each message
     * @return a handle that stops the listener
     */
    @NotNull Subscription subscribe(@NotNull String channel, @NotNull Consumer<String> handler);

    /**
     * Writes a value that lives until a moment, or forever.
     *
     * @param key            the full key
     * @param value          the value
     * @param expireAtMillis epoch millis it expires at, {@code 0} for never
     * @since 1.271.0
     */
    default void setUntil(@NotNull String key, @NotNull String value, long expireAtMillis) {
        throw new UnsupportedOperationException("setUntil");
    }

    /**
     * Writes a value only when the key is absent.
     *
     * @param key        the full key
     * @param value      the value
     * @param ttlMillis  how long it may live, always positive
     * @return whether it was written
     * @since 1.271.0
     */
    default boolean setIfAbsent(@NotNull String key, @NotNull String value, long ttlMillis) {
        throw new UnsupportedOperationException("setIfAbsent");
    }

    /**
     * Appends to a stream, trimming it to about {@code maxLength} entries.
     *
     * @return the new entry's id
     * @since 1.271.0
     */
    default @NotNull String streamAdd(@NotNull String stream, @NotNull java.util.Map<String, String> fields,
                                      long maxLength) {
        throw new UnsupportedOperationException("streamAdd");
    }

    /**
     * Creates a consumer group reading from the start, creating the stream too;
     * a group that already exists is left alone.
     *
     * @since 1.271.0
     */
    default void streamGroup(@NotNull String stream, @NotNull String group) {
        throw new UnsupportedOperationException("streamGroup");
    }

    /**
     * Entries never delivered to the group, without blocking.
     *
     * @return {@code {id, fields}} pairs, oldest first
     * @since 1.271.0
     */
    default @NotNull java.util.List<java.util.Map.Entry<String, java.util.Map<String, String>>> streamRead(
            @NotNull String stream, @NotNull String group, @NotNull String consumer, int count) {
        throw new UnsupportedOperationException("streamRead");
    }

    /**
     * Pending entries idle for at least {@code minIdleMillis}.
     *
     * @return {@code {id, deliveries}} pairs
     * @since 1.271.0
     */
    default @NotNull java.util.List<java.util.Map.Entry<String, Long>> streamPending(
            @NotNull String stream, @NotNull String group, long minIdleMillis, int count) {
        throw new UnsupportedOperationException("streamPending");
    }

    /**
     * Takes pending entries over for {@code consumer}.
     *
     * @return the entries still idle long enough, as {@code {id, fields}}
     * @since 1.271.0
     */
    default @NotNull java.util.List<java.util.Map.Entry<String, java.util.Map<String, String>>> streamClaim(
            @NotNull String stream, @NotNull String group, @NotNull String consumer, long minIdleMillis,
            @NotNull Collection<String> ids) {
        throw new UnsupportedOperationException("streamClaim");
    }

    /**
     * Acknowledges entries.
     *
     * @since 1.271.0
     */
    default void streamAck(@NotNull String stream, @NotNull String group, @NotNull Collection<String> ids) {
        throw new UnsupportedOperationException("streamAck");
    }

    /** Closes the connections this client owns. */
    /**
     * Deletes a key only while it still holds the given value.
     *
     * <p>The default reads then deletes; a client talking to a real Redis
     * overrides it with one atomic script.
     *
     * @param key   the full key
     * @param value the value it must hold
     * @return whether the key was deleted
     */
    default boolean deleteIfEquals(@NotNull String key, @NotNull String value) {
        if (!value.equals(get(key))) {
            return false;
        }
        delete(java.util.List.of(key));
        return true;
    }

    void close();

    /** A running subscription. */
    interface Subscription {

        /** Stops listening and releases the connection behind it. */
        void close();
    }
}
