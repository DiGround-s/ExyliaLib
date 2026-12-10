package net.exylia.lib.redis;

import net.exylia.lib.config.Comment;
import net.exylia.lib.config.Time;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * How a server reaches Redis, and how long it trusts what it finds there.
 *
 * <p>Lives under {@code database.redis} in a consumer's {@code database.yml},
 * with the key names ExyliaCommons already wrote, so a server that had Redis
 * working before keeps its file. What was dropped from that block is what this
 * library does not implement rather than what it does differently.
 *
 * <h2>Off unless asked for</h2>
 * A single server has nothing to gain here: it already has the row in memory,
 * and adding a network round trip in front of that is slower, not faster. This
 * is for a network of servers sharing one database, which is why {@code enabled}
 * defaults to false and why turning it on is a decision an operator makes once.
 *
 * @param enabled      whether to use Redis at all
 * @param host         the Redis host
 * @param port         the port
 * @param password     the password, empty when the server needs none
 * @param username     the ACL user, empty for the default user
 * @param ssl          whether to connect over TLS
 * @param database     which numbered Redis database to use
 * @param poolSize     connections at most
 * @param ttlSeconds   how long a row stays in Redis
 * @param localSeconds how long a row stays in this process's memory
 * @param localEntries how many rows this process keeps at most
 * @param keyPrefix    what every key of this network starts with
 * @param serverId     this server's name, used to ignore its own invalidations
 * @param previousIds  names this server ran under before, still read as this one
 * @since 1.31.0
 */
@Comment("Shared cache and cross-server invalidation.")
@Comment("")
@Comment("Off by default, and a single server should leave it that way: a lone")
@Comment("server already has the row in memory, so this would only add a network")
@Comment("round trip in front of it.")
@Comment("")
@Comment("Turn it on for a network of servers sharing one database. A change made")
@Comment("on one server is then visible on the others immediately, including for")
@Comment("a player the proxy moves between them in the same tick.")
@Comment("")
@Comment("Redis is never load-bearing: if it stops answering, everything keeps")
@Comment("working straight against the database and the console says so once.")
public record RedisSettings(

        @Comment("Whether to use Redis. Leave false on a single server.")
        boolean enabled,

        @Comment("Host of the Redis server.")
        String host,

        @Comment("Port of the Redis server.")
        int port,

        @Comment("Password, if the server needs one.")
        @net.exylia.lib.config.Secret
        String password,

        @Comment("ACL user, if the server uses Redis 6+ users. Empty for the")
        @Comment("default user, which is what a password alone logs in as.")
        String username,

        @Comment("Connect over TLS (rediss://). Only for a Redis that has TLS")
        @Comment("enabled, typically a managed one reached over the internet.")
        @Comment("The certificate must be trusted by Java: a public CA works as is.")
        boolean ssl,

        @Comment("Which numbered Redis database to use. 0 unless you share the")
        @Comment("server with something else that already uses it.")
        int database,

        @Comment("Connections kept at most. The default suits any number of")
        @Comment("plugins on one server: they share this pool.")
        int poolSize,

        @Comment("How long a row stays in Redis, in seconds.")
        @Comment("This is a cache, not storage: the database is still the truth,")
        @Comment("and an entry expiring only costs one query to rebuild.")
        @Comment("Reads a written duration too: 30s, 5m, 1m30s.")
        @Time int ttlSeconds,

        @Comment("How long a row stays in this server's own memory, in seconds.")
        @Comment("Shorter than the Redis one on purpose. This is the backstop for")
        @Comment("the one invalidation that never arrived, so a shorter value")
        @Comment("bounds how long a server can be wrong; it does not add queries,")
        @Comment("because a local miss is answered by Redis, not by the database.")
        @Comment("Reads a written duration too: 30s, 5m, 1m30s.")
        @Time int localSeconds,

        @Comment("Rows this server keeps in memory at most.")
        @Comment("Reached only on a very large network; past it the least useful")
        @Comment("rows are dropped and re-read from Redis when needed.")
        int localEntries,

        @Comment("What every key of this network starts with.")
        @Comment("Change it only if two separate networks share one Redis server,")
        @Comment("in which case each needs its own value or they will read each")
        @Comment("other's data.")
        String keyPrefix,

        @Comment("This server's name on the network.")
        @Comment("Used to ignore its own messages, and to say which server a")
        @Comment("change came from. Give every server a different one: two")
        @Comment("servers sharing a name ignore each other's changes.")
        String serverId,

        @Comment("Names this server had before, read as this server.")
        @Comment("Homes, warps, arenas and every other place saved under an old")
        @Comment("name keep working here after a rename, and are saved under the")
        @Comment("new one the next time they change. A server that played alone")
        @Comment("and joins a network puts server-1 here.")
        @Comment("Never list a name another server of the network is using.")
        List<String> previousIds
) {

    /** The defaults: off, and pointed at a local Redis if it is ever turned on. */
    public RedisSettings() {
        this(false, "localhost", 6379, "", "", false, 0, 8, 1800, 300, 10_000, "exylia", "server-1", List.of());
    }

    /**
     * Settings without a user or TLS, as they were before either existed.
     *
     * @deprecated use the canonical constructor, which takes {@code username} and {@code ssl}
     */
    @Deprecated(since = "1.484.0")
    public RedisSettings(boolean enabled, String host, int port, String password, int database,
                         int poolSize, int ttlSeconds, int localSeconds, int localEntries,
                         String keyPrefix, String serverId, List<String> previousIds) {
        this(enabled, host, port, password, "", false, database, poolSize, ttlSeconds, localSeconds,
                localEntries, keyPrefix, serverId, previousIds);
    }

    /**
     * Settings without previous names, as they were before a server could have any.
     *
     * @deprecated use the canonical constructor, which takes {@code previousIds}
     */
    @Deprecated(since = "1.365.0")
    public RedisSettings(boolean enabled, String host, int port, String password, int database,
                         int poolSize, int ttlSeconds, int localSeconds, int localEntries,
                         String keyPrefix, String serverId) {
        this(enabled, host, port, password, "", false, database, poolSize, ttlSeconds, localSeconds,
                localEntries, keyPrefix, serverId, List.of());
    }

    /**
     * The names this server ran under before, trimmed, never {@code null}.
     *
     * @since 1.365.0
     */
    public @NotNull List<String> previousIds() {
        return previousIds == null ? List.of() : previousIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .map(String::trim)
                .toList();
    }

    /** The key prefix, never empty: an empty one would put keys at the root. */
    public @NotNull String keyPrefix() {
        return keyPrefix == null || keyPrefix.isBlank() ? "exylia" : keyPrefix.trim();
    }

    /** This server's name, never empty. */
    public @NotNull String serverId() {
        return serverId == null || serverId.isBlank() ? "server-1" : serverId.trim();
    }

    /** The host, never empty. */
    public @NotNull String host() {
        return host == null || host.isBlank() ? "localhost" : host.trim();
    }

    /** The password, or an empty string when the server needs none. */
    public @NotNull String password() {
        return password == null ? "" : password;
    }

    /**
     * The ACL user, or an empty string for the default user.
     *
     * @since 1.484.0
     */
    public @NotNull String username() {
        return username == null ? "" : username.trim();
    }

    /** The port, or Redis's own default when none was set. */
    public int port() {
        return port > 0 ? port : 6379;
    }

    /** Connections at most, floored at one. */
    public int poolSize() {
        return poolSize > 0 ? poolSize : 8;
    }

    /** How long a row stays in Redis, floored at a second. */
    public int ttlSeconds() {
        return ttlSeconds > 0 ? ttlSeconds : 1800;
    }

    /** How long a row stays in memory, floored at a second. */
    public int localSeconds() {
        return localSeconds > 0 ? localSeconds : 300;
    }

    /** Rows kept in memory at most, floored at one. */
    public int localEntries() {
        return localEntries > 0 ? localEntries : 10_000;
    }
}
