package net.exylia.lib.database.internal;

import net.exylia.lib.config.Configs;
import net.exylia.lib.database.DatabaseException;
import net.exylia.lib.database.DatabaseSettings;
import net.exylia.lib.debug.Debug;
import net.exylia.lib.redis.RedisSettings;
import net.exylia.lib.task.Tasks;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/** Owns the ref-counted database targets used by consumer plugins. */
public final class DatabaseRuntime {

    /** The library's own plugin and folder name. */
    private static final String LIBRARY = "ExyliaLib";


    private static final Set<String> SQL_ENGINES =
            Set.of("h2", "mysql", "mariadb", "postgres", "postgresql", "pgsql");
    private static final Object LOCK = new Object();

    /** How long a failed connection is remembered before it is tried again. */
    private static final long RETRY_AFTER_MILLIS = 30_000L;

    /** Plugins already told about the embedded file they left behind. */
    private static final Set<String> STRANDED_REPORTED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static volatile Plugin library;
    private static volatile Executor executor;
    /** Whether the module ran and was shut down, so a late call is told apart from an early one. */
    private static volatile boolean stopped;
    private static final Map<TargetKey, Target> targets = new LinkedHashMap<>();
    private static volatile Map<String, SqlSettings> overrides = Map.of();

    /** How long a stop waits for database work already handed over. */
    private static final long SHUTDOWN_WAIT_MILLIS = 10_000L;

    /** How long a stop waits for one database server's connections to close. */
    private static final long CLOSE_WAIT_MILLIS = 10_000L;

    /** How long nothing may be in flight before a stop closes: a chain may be between two of its steps. */
    private static final long QUIET_MILLIS = 50L;

    /**
     * How long a target nobody owns stays idle before it closes, while the server runs. A disabled
     * plugin's last work can be a chain with a hop between two operations, and a reload tool asks
     * for the same database again within the tick.
     */
    private static final long SETTLE_TICKS = 20L;

    /** How long a target nobody owns waits for work that does not end. */
    private static final long SETTLE_LIMIT_MILLIS = 30_000L;

    /** Test seam: the Redis block a forced datasource pretends to have read. */
    private static volatile RedisSettings redisOverride;

    /** Test seam: the database a forced datasource carries cross-server messages through. */
    private static volatile SqlSettings busOverride;

    /** Plugins already told that an embedded engine cannot carry cross-server messages. */
    private static final Set<String> BUS_REFUSED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private DatabaseRuntime() {
        throw new AssertionError("No instances.");
    }

    /** The library, once it enabled; {@code null} before. */
    public static @Nullable Plugin library() {
        return library;
    }

    /** Starts lifecycle support without loading any consumer configuration. */
    public static void init(@NotNull Plugin plugin) {
        synchronized (LOCK) {
            library = plugin;
            executor = new TaskExecutor(plugin);
            stopped = false;
        }
        // Fired before each plugin's onDisable, which may wait for a write queued on the last tick.
        org.bukkit.Bukkit.getPluginManager().registerEvents(new StopWatch(), plugin);
    }

    /** Test seam: supplies one datasource to every plugin. */
    public static void installForTests(@NotNull Plugin plugin, @NotNull SqlSettings settings) {
        installForTests(plugin, Map.of("*", settings));
    }

    /** Test seam: supplies datasources by plugin name. */
    public static void installForTests(@NotNull Plugin plugin, @NotNull Map<String, SqlSettings> settings) {
        closeAll();
        synchronized (LOCK) {
            library = plugin;
            executor = new TaskExecutor(plugin);
            overrides = Map.copyOf(settings);
            redisOverride = null;
            busOverride = null;
        }
    }

    /** Test seam: the Redis block forced datasources report. */
    public static void installRedisForTests(@Nullable RedisSettings settings) {
        redisOverride = settings;
    }

    /** Test seam: the database forced datasources carry cross-server messages through. */
    public static void installBusForTests(@Nullable SqlSettings settings) {
        busOverride = settings;
    }

    /** Resolves and loads the configuration owned by this consumer plugin. */
    public static @NotNull SqlSettings settings(@NotNull Plugin plugin) {
        requireStarted();
        SqlSettings forced = overrides.get(plugin.getName());
        if (forced == null) {
            forced = overrides.get("*");
        }
        if (forced != null) {
            return forced;
        }
        return resolve(plugin).toSql(dataFolder(plugin));
    }

    /**
     * The shared cache settings this consumer asked for.
     *
     * <p>Separate from {@link #settings} because a {@link SqlSettings} is what
     * identifies a datasource, and two plugins pointed at the same database
     * through different Redis servers are still one datasource. The config file
     * is read once and cached by the config module, so asking twice is a map
     * lookup rather than a second parse.
     *
     * @param plugin the consumer
     * @return its Redis block, disabled when it configured none
     */
    public static @NotNull RedisSettings redis(@NotNull Plugin plugin) {
        requireStarted();
        if (!overrides.isEmpty()) {
            // A forced datasource is a test fixture, which names no config
            // file. Tests that want a cache supply its settings directly.
            return redisOverride == null ? new RedisSettings() : redisOverride;
        }
        DatabaseSettings values = resolve(plugin);
        DatabaseSettings.Database block = values.database();
        RedisSettings redis = block == null || block.redis() == null ? new RedisSettings() : block.redis();
        if (bus(plugin, values) == null || redis.enabled()) {
            return redis;
        }
        // The database carries the messages, so everything that asks whether
        // cross-server delivery is on hears yes. The rest of the block still
        // names this server and its network.
        return new RedisSettings(true, redis.host(), redis.port(), redis.password(), redis.username(),
                redis.ssl(), redis.database(), redis.poolSize(), redis.ttlSeconds(), redis.localSeconds(),
                redis.localEntries(), redis.keyPrefix(), redis.serverId(), redis.previousIds());
    }

    /**
     * The database that carries this consumer's cross-server messages, when its
     * {@code database.yml} says {@code cross-server: database}.
     *
     * @param plugin the consumer
     * @return the database to talk through, or {@code null} for Redis or none
     * @since 1.561.0
     */
    public static @Nullable SqlSettings bus(@NotNull Plugin plugin) {
        requireStarted();
        if (!overrides.isEmpty()) {
            return busOverride;
        }
        return bus(plugin, resolve(plugin));
    }

    private static @Nullable SqlSettings bus(Plugin plugin, DatabaseSettings values) {
        DatabaseSettings.Database block = values.database();
        if (block == null || !block.crossServerByDatabase()) {
            return null;
        }
        if (values.embedded()) {
            if (BUS_REFUSED.add(plugin.getName())) {
                Debug.of(plugin).warn("database.yml says cross-server: database, but the engine is h2,"
                        + " a file only this server can open. Servers stay on their own until the"
                        + " engine is mysql, mariadb, postgresql or mongodb, shared by every server.");
            }
            return null;
        }
        return values.toSql(dataFolder(plugin));
    }

    /** Reads and validates this consumer's {@code database.yml}. */
    private static DatabaseSettings resolve(Plugin plugin) {
        seedFromLibrary(plugin);
        DatabaseSettings values = Configs.define(plugin, "database", DatabaseSettings.class)
                .version(2)
                .migration(1, DatabaseRuntime::nest)
                .load().get();

        if (values.mongo() || SQL_ENGINES.contains(values.engine())) {
            warnStrandedEmbedded(plugin, values);
            return values;
        }
        // An error rather than a warning: the plugin keeps running, but every
        // row it was meant to send to a server is landing in a local file
        // instead, which is the kind of thing that is only noticed once the
        // data is needed somewhere else.
        Debug.of(plugin).error("database.yml asks for the engine \"" + values.engine()
                + "\", which does not exist, so this plugin is storing everything in its own"
                + " embedded h2 file and nothing it writes reaches a database server."
                + " Valid values are: h2, mysql, mariadb, postgresql, mongodb.");
        // The engine falls back; everything else the owner configured, the
        // Redis block included, is still theirs and still honoured.
        return new DatabaseSettings(new DatabaseSettings.Database("h2",
                values.database().settings(), values.database().h2(),
                values.database().mysql(), values.database().mariadb(),
                values.database().postgresql(), values.database().mongodb(),
                values.database().redis(), values.database().crossServer()));
    }

    /**
     * Starts a plugin's first {@code database.yml} as a copy of ExyliaLib's, when the server shares one.
     *
     * <p>Only when {@code share-database} is on in ExyliaLib's {@code config.yml}, the plugin has no
     * {@code database.yml} yet, and ExyliaLib's names a database server rather than H2: a plugin installed
     * on a network then joins it instead of keeping its rows in a file only this server reads. A file that
     * exists is never touched.
     */
    private static void seedFromLibrary(Plugin plugin) {
        if (LIBRARY.equals(plugin.getName()) || !net.exylia.lib.internal.LibrarySettings.get().shareDatabase()) {
            return;
        }
        java.io.File own = new java.io.File(plugin.getDataFolder(), "database.yml");
        java.io.File shared = new java.io.File(plugin.getDataFolder().getParentFile(), LIBRARY + "/database.yml");
        if (own.exists() || !shared.isFile()) {
            return;
        }
        String engine = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(shared)
                .getString("database.type", "h2").trim();
        if (engine.equalsIgnoreCase("h2")) {
            return;
        }
        try {
            java.nio.file.Files.createDirectories(own.toPath().getParent());
            java.nio.file.Files.copy(shared.toPath(), own.toPath());
            Debug.of(plugin).log("database.yml starts as a copy of ExyliaLib's (share-database): " + engine + ".");
        } catch (java.io.IOException failed) {
            Debug.of(plugin).warn("Could not copy ExyliaLib's database.yml (" + failed.getMessage()
                    + "); this plugin starts on its own H2 file.");
        }
    }

    /**
     * Says so when a plugin on a database server still has its old H2 file.
     *
     * <p>A plugin that was moved from {@code h2} to {@code mysql} leaves its
     * embedded file behind, full of the rows it held on the day of the move.
     * Nothing opens it again, so it is harmless until somebody wonders where
     * the missing history went, or moves the server and copies the file along
     * with it. One line at startup is what turns it from a discovery into a
     * decision: import it or delete it.
     *
     * @param plugin the consumer
     * @param values its configuration, already known to name a valid engine
     */
    private static void warnStrandedEmbedded(Plugin plugin, DatabaseSettings values) {
        // Configuration is resolved once for the datasource and again for the
        // Redis block, and both land here: the line is worth one printing.
        if (values.embedded() || !STRANDED_REPORTED.add(plugin.getName())) {
            return;
        }
        Path file = embeddedFile(plugin, values);
        if (file == null || !java.nio.file.Files.exists(file)) {
            return;
        }
        Debug.of(plugin).warn("This plugin stores its data in " + values.engine()
                + ", but the embedded database it used before is still on disk at "
                + file + ". Nothing reads it: whatever it holds is not in "
                + values.engine() + ". Import it with \"/exylialib import\" or delete it.");
    }

    /** Where this plugin's embedded file is, or would be. */
    private static @Nullable Path embeddedFile(Plugin plugin, DatabaseSettings values) {
        DatabaseSettings.Database block = values.database();
        DatabaseSettings.H2 h2 = block == null ? null : block.h2();
        String name = h2 == null || h2.file() == null || h2.file().isBlank()
                ? "database/h2" : h2.file();
        try {
            // The extension H2 itself adds; the configured name carries none.
            return dataFolder(plugin).resolve(name + ".mv.db");
        } catch (RuntimeException noFolder) {
            return null;
        }
    }

    /**
     * Moves a flat {@code database.yml} under the {@code database:} block.
     *
     * <p>A file written by ExyliaCommons already nests, so it arrives here
     * untouched and keeps every credential its owner set. A file written by
     * ExyliaLib 1.24 to 1.30 was flat, and without this its keys would be pruned
     * as ones the schema no longer owns — taking a MySQL password with them.
     *
     * <p>Every value is read before anything is written, because the old flat
     * {@code database:} key is the new block's own name: renaming it one key at
     * a time would drop whatever the previous rename had just put there.
     */
    private static void nest(@NotNull net.exylia.lib.config.MutableConfig data) {
        // The marker of the flat layout. A nested file has a section here, and a
        // section is not a value, so it is left alone.
        Object flatType = data.get("type");
        if (flatType == null) {
            return;
        }

        // The flat layout had one set of connection fields, so they belong to
        // whichever engine the file names. Sending them to mysql regardless
        // would hand a postgresql server an empty block and lose the password.
        String server = switch (String.valueOf(flatType).toLowerCase(Locale.ROOT).trim()) {
            case "mariadb" -> "mariadb";
            case "postgres", "postgresql", "pgsql" -> "postgresql";
            case "mongo", "mongodb" -> "mongodb";
            default -> "mysql";
        };

        Map<String, String> moves = new LinkedHashMap<>();
        moves.put("type", "database.type");
        moves.put("file", "database.h2.file");
        moves.put("pool-size", "database.settings.pool-size");
        moves.put("host", "database." + server + ".host");
        moves.put("port", "database." + server + ".port");
        moves.put("database", "database." + server + ".database");
        moves.put("user", "database." + server + ".username");
        moves.put("password", "database." + server + ".password");

        Map<String, Object> carried = new LinkedHashMap<>();
        moves.forEach((from, to) -> {
            Object value = data.get(from);
            if (value != null) {
                carried.put(to, value);
            }
            data.remove(from);
        });
        carried.forEach(data::set);
    }

    /** Acquires a target lease, opening nothing until its first repository needs storage. */
    public static @NotNull Lease acquire(@NotNull Plugin plugin, @NotNull SqlSettings settings) {
        TargetKey key = TargetKey.of(settings);
        synchronized (LOCK) {
            requireStarted();
            Target target = targets.get(key);
            if (target == null || target.isClosed()) {
                target = new Target(key, settings, plugin,
                        target == null ? CompletableFuture.completedFuture(null) : target.finished);
                targets.put(key, target);
            }
            // One that is only waiting to close is taken over: a second pool on it would read past
            // what the first one is still writing.
            target.owners++;
            return new Lease(target);
        }
    }

    /** Whether any active target is open and usable. */
    public static boolean isReady() {
        synchronized (LOCK) {
            return owned().stream().anyMatch(Target::isReady);
        }
    }

    /** One engine only when exactly one target is active; otherwise an honest aggregate. */
    public static @NotNull String engine() {
        synchronized (LOCK) {
            java.util.List<Target> owned = owned();
            if (owned.isEmpty()) {
                return overrides.values().stream()
                        .map(SqlSettings::engine)
                        .map(DatabaseRuntime::canonicalEngine)
                        .distinct()
                        .reduce((first, second) -> "multiple")
                        .orElse("unconfigured");
            }
            if (owned.size() > 1) {
                return "multiple";
            }
            return owned.get(0).settings.engine();
        }
    }

    /**
     * Closes every target and forgets lifecycle state.
     *
     * <p>Work already handed over is waited for first, {@value #SHUTDOWN_WAIT_MILLIS} ms at most, and
     * every connection is closed when this returns: nothing of it can run once the library is gone.
     */
    public static void shutdown() {
        closeAll();
        synchronized (LOCK) {
            // After the wait: a copy still running reads the old file and writes down what it finished.
            Carry.shutdown();
            Moves.reset();
            library = null;
            executor = null;
            overrides = Map.of();
            stopped = true;
        }
    }

    /** The number of active targets, for tests and internal diagnostics. */
    public static int targetCount() {
        synchronized (LOCK) {
            return owned().size();
        }
    }

    private static java.util.List<Target> all() {
        synchronized (LOCK) {
            return java.util.List.copyOf(targets.values());
        }
    }

    /** The targets some plugin still holds. Under {@link #LOCK}. */
    private static java.util.List<Target> owned() {
        return targets.values().stream().filter(target -> target.owners > 0).toList();
    }

    /**
     * Waits for the work in flight on every target, then closes them all on the calling thread.
     * No lock is held while waiting or closing.
     */
    private static void closeAll() {
        // An interrupt left on the stopping thread would cut the wait and the close short.
        boolean interrupted = Thread.interrupted();
        try {
            interrupted |= awaitIdle();
            for (Target target : all()) {
                int left = target.operations();
                if (left > 0) {
                    Debug.of(target.owner).error("Stopping with " + left + " operations of " + target.key
                            + " still unfinished after " + SHUTDOWN_WAIT_MILLIS / 1000
                            + " seconds. Closing it now; what they were writing may be lost.");
                }
                target.close();
                synchronized (LOCK) {
                    targets.remove(target.key, target);
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Returns once nothing has been in flight on any target for {@link #QUIET_MILLIS}, or after
     * {@link #SHUTDOWN_WAIT_MILLIS}.
     *
     * @return whether the thread was interrupted meanwhile, which does not cut the wait
     */
    private static boolean awaitIdle() {
        boolean interrupted = false;
        long quietSince = System.nanoTime();
        long deadline = quietSince + SHUTDOWN_WAIT_MILLIS * 1_000_000L;
        for (java.util.List<Target> closing = all(); !closing.isEmpty(); closing = all()) {
            // Every turn: a write may have been queued just as the stop began.
            runStranded();
            long now = System.nanoTime();
            boolean callbacks = executor instanceof TaskExecutor tasks && !tasks.idle();
            if (callbacks | closing.stream().filter(Target::busyLately).count() > 0) {
                quietSince = now;
            }
            if (now - quietSince >= QUIET_MILLIS * 1_000_000L) {
                break;
            }
            if (now - deadline >= 0) {
                Debug.of(library).warn("Database work, or what a plugin does when it ends, did not finish within "
                        + SHUTDOWN_WAIT_MILLIS / 1000 + " seconds of the stop. The databases close now.");
                break;
            }
            try {
                Thread.sleep(5L);
            } catch (InterruptedException stop) {
                interrupted = true;
            }
        }
        return interrupted;
    }

    /**
     * The sole target's storage, retained for internal tests that verify a
     * repository facade cannot close its shared storage.
     */
    public static @NotNull CompletableFuture<Storage> storage() {
        Target target;
        synchronized (LOCK) {
            if (owned().size() != 1) {
                throw new IllegalStateException("No single database target is active.");
            }
            target = owned().get(0);
        }
        return target.storage();
    }

    /** The only handle a plugin view holds for a shared target. */
    public static final class Lease {
        private final Target target;
        private boolean released;

        private Lease(Target target) {
            this.target = target;
        }

        public @NotNull CompletableFuture<Storage> storage() {
            return target.storage();
        }

        public boolean isReady() {
            return target.isReady();
        }

        /** Whether the last attempt to open this target failed. */
        public boolean isFailed() {
            return target.isFailed();
        }

        public <T> @NotNull CompletableFuture<T> submit(@NotNull Supplier<CompletableFuture<T>> operation) {
            return target.submit(operation);
        }

        /**
         * Writes down that a plugin keeps a table on this target, and names the
         * other plugin that already does when there is one.
         *
         * <p>Two plugins on one database with a table of the same name write
         * into each other's rows. Each on its own H2 file never meets the
         * other, which is why this is only found once a network shares a server.
         *
         * @return the other plugin, or {@code null} when the table is this one's alone
         * @since 1.581.0
         */
        public @Nullable String claim(@NotNull String table, @NotNull String plugin) {
            String owner = target.tables.putIfAbsent(table.toLowerCase(java.util.Locale.ROOT), plugin);
            return owner == null || owner.equals(plugin) ? null : owner;
        }

        public void release() {
            synchronized (LOCK) {
                if (released) {
                    return;
                }
                released = true;
                if (--target.owners > 0) {
                    return;
                }
                target.releasedAt = System.nanoTime();
            }
            closeOnceSettled(target);
        }
    }

    /**
     * One shared connection and the work in flight on it.
     *
     * <p>The monitor guards the fields only. An operation, a callback, an open or a close never runs
     * under it: while the server stops they run on whichever thread asked, and two threads each
     * inside one target and finishing work of the other's would wait for each other for good.
     */
    private static final class Target {
        /** Which plugin keeps each table on this target, by lower-cased name. */
        final Map<String, String> tables = new java.util.concurrent.ConcurrentHashMap<>();

        private final TargetKey key;
        private final SqlSettings settings;
        private final Plugin owner;
        /** The one before it on the same database, closed before this one opens. */
        private final CompletableFuture<Void> previous;
        /** Completes once the connection is closed, or there was none. */
        private final CompletableFuture<Void> finished = new CompletableFuture<>();
        /** Both under {@link #LOCK}. */
        private int owners;
        private long releasedAt;
        private CompletableFuture<Storage> storage;
        private long attempted;
        private int operations;
        private boolean busy;
        private boolean closed;
        private boolean closeStarted;

        private Target(TargetKey key, SqlSettings settings, Plugin owner, CompletableFuture<Void> previous) {
            this.key = key;
            this.settings = settings;
            this.owner = owner;
            this.previous = previous;
        }

        /**
         * The open connection, opening it the first time and again after a
         * failure.
         *
         * <p>A database that was down when the server started used to stay
         * down for the rest of the run: the failed attempt was kept and handed
         * to every later call, so a plugin came back only when somebody
         * reloaded it. Retrying costs one connection attempt per
         * {@link #RETRY_AFTER_MILLIS} — the calls in between still fail fast on
         * the last failure, and still say so — and a server that starts before
         * its MariaDB does heals itself.
         */
        private @NotNull CompletableFuture<Storage> storage() {
            CompletableFuture<Storage> opening;
            synchronized (this) {
                if (storage != null && !retryDue()) {
                    return storage;
                }
                if (closed) {
                    return CompletableFuture.failedFuture(new DatabaseException(
                            "The database target is closed because its last plugin was disabled."));
                }
                attempted = System.currentTimeMillis();
                opening = new CompletableFuture<>();
                storage = opening;
            }
            previous.whenComplete((ignored, failure) -> open(opening, owner, settings, key.poolName()));
            return opening;
        }

        private boolean retryDue() {
            return !closed
                    && storage.isCompletedExceptionally()
                    && System.currentTimeMillis() - attempted >= RETRY_AFTER_MILLIS;
        }

        private synchronized boolean isReady() {
            return storage != null && storage.isDone() && !storage.isCompletedExceptionally();
        }

        private synchronized boolean isFailed() {
            return storage != null && storage.isCompletedExceptionally();
        }

        private <T> @NotNull CompletableFuture<T> submit(@NotNull Supplier<CompletableFuture<T>> operation) {
            synchronized (this) {
                if (closed) {
                    return CompletableFuture.failedFuture(new DatabaseException(
                            "The database target is closed because its last plugin was disabled."));
                }
                operations++;
                busy = true;
            }
            CompletableFuture<T> future;
            try {
                future = operation.get();
            } catch (Throwable failure) {
                future = CompletableFuture.failedFuture(failure);
            }
            future.whenComplete((ignored, failure) -> completeOperation());
            return future;
        }

        private synchronized void completeOperation() {
            operations--;
        }

        private synchronized int operations() {
            return operations;
        }

        /** Whether anything was in flight since this was last asked with nothing in flight. */
        private synchronized boolean busyLately() {
            boolean was = busy;
            busy = operations > 0;
            return was;
        }

        private synchronized boolean isClosed() {
            return closed;
        }

        /** Takes no more work; {@link #close} follows. */
        private synchronized void refuse() {
            closed = true;
        }

        /** Closes the connection on the calling thread, or waits for the thread already closing it. */
        private void close() {
            CompletableFuture<Storage> opened;
            boolean mine;
            synchronized (this) {
                closed = true;
                mine = !closeStarted;
                closeStarted = true;
                opened = storage;
            }
            if (!mine) {
                awaitClosed(finished);
                return;
            }
            try {
                awaitClosed(previous);
                if (opened == null) {
                    return;
                }
                if (!opened.isDone()) {
                    // Still connecting after the whole wait: closed by the thread that opens it, if it ever does.
                    opened.thenAccept(Storage::close);
                    return;
                }
                if (!opened.isCompletedExceptionally()) {
                    close(opened.join());
                }
            } catch (Throwable broken) {
                Debug.of(owner).error("The database " + key + " did not close cleanly: " + broken, broken);
            } finally {
                finished.complete(null);
            }
        }

        private void close(Storage storage) throws Exception {
            if (settings.file() != null) {
                storage.close();
                return;
            }
            // MariaDB's driver blocks for good closing a busy connection over a dead network.
            java.util.concurrent.FutureTask<Void> closing = new java.util.concurrent.FutureTask<>(storage::close, null);
            Thread closer = new Thread(closing, "ExyliaLib database close");
            closer.setDaemon(true);
            closer.start();
            if (H2Files.join(closer, CLOSE_WAIT_MILLIS)) {
                closing.get();
            } else {
                Debug.of(owner).error("The database " + key + " did not close within " + CLOSE_WAIT_MILLIS / 1000
                        + " seconds; the server goes on stopping.");
            }
        }

        private void awaitClosed(CompletableFuture<Void> closing) {
            try {
                closing.get(SETTLE_LIMIT_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException late) {
                Debug.of(owner).error("The database " + key + " is still closing; the server goes on stopping.");
            }
        }
    }

    private static final class TargetKey {
        private final String engine;
        private final String host;
        private final int port;
        private final String database;
        private final String user;
        private final String password;
        private final Path file;
        private final int poolSize;
        private final Map<String, String> properties;

        private TargetKey(SqlSettings settings) {
            this.engine = canonicalEngine(settings.engine());
            this.host = canonicalHost(settings.host());
            this.port = settings.host() == null ? 0 : settings.portOr(defaultPort(engine));
            this.database = settings.database();
            this.user = settings.user();
            this.password = settings.password();
            this.file = settings.file() == null ? null : settings.file().toAbsolutePath().normalize();
            this.poolSize = settings.poolSize();
            this.properties = Map.copyOf(settings.properties());
        }

        private static @NotNull TargetKey of(@NotNull SqlSettings settings) {
            return new TargetKey(settings);
        }

        private @NotNull String poolName() {
            return engine + "-" + Integer.toUnsignedString(hashCode(), 36);
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof TargetKey key)) {
                return false;
            }
            return port == key.port && poolSize == key.poolSize
                    && java.util.Objects.equals(engine, key.engine)
                    && java.util.Objects.equals(host, key.host)
                    && java.util.Objects.equals(database, key.database)
                    && java.util.Objects.equals(user, key.user)
                    && java.util.Objects.equals(password, key.password)
                    && java.util.Objects.equals(file, key.file)
                    && java.util.Objects.equals(properties, key.properties);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(engine, host, port, database, user, password, file, poolSize, properties);
        }

        @Override
        public String toString() {
            return "DatabaseTarget[" + engine + " "
                    + (file != null ? file : displayHost(host) + ":" + port + "/" + database) + "]";
        }
    }

    private static void open(@NotNull CompletableFuture<Storage> future, @NotNull Plugin plugin,
                             @NotNull SqlSettings settings, @NotNull String name) {
        Executor where = executor;
        if (where == null) {
            future.completeExceptionally(new DatabaseException(
                    "The database module was used before ExyliaLib enabled."
                            + " Ask for repositories from onEnable."));
            return;
        }
        try {
            where.execute(() -> {
                try {
                    Debug debug = Debug.of(plugin);
                    Storage opened;
                    if (isMongo(settings)) {
                        opened = new MongoStorage(MongoBackend.open(settings, name), executor(), debug::warn);
                    } else {
                        if (H2Guard.applies(settings)) {
                            // Before the pool: a damaged file is found, and repaired, before anything writes to it.
                            H2Guard.prepare(settings, (level, message) -> {
                                if (level == java.util.logging.Level.SEVERE) {
                                    debug.error(message);
                                } else {
                                    debug.warn(message);
                                }
                            });
                        }
                        SqlBackend backend = SqlBackend.open(settings, name);
                        opened = new SqlStorage(backend, executor(), debug::warn);
                    }
                    debug.log("Database ready: " + settings + ".");
                    future.complete(opened);
                } catch (Throwable failure) {
                    if (H2Guard.repeated(failure)) {
                        // Already said in full; a retry every few seconds adds nothing.
                        future.completeExceptionally(failure);
                        return;
                    }
                    Debug.of(plugin).error("The database target could not be opened: "
                            + failure.getMessage(), failure);
                    future.completeExceptionally(failure);
                }
            });
        } catch (RuntimeException rejected) {
            future.completeExceptionally(new DatabaseException(
                    "The database could not be opened: the work could not be scheduled,"
                            + " which normally means ExyliaLib is being disabled.", rejected));
        }
    }

    /**
     * The background executor every storage runs its blocking work on.
     *
     * <p>Public for the Redis cache, whose round trips must leave the calling
     * thread exactly as a query does.
     */
    public static @NotNull Executor executor() {
        requireStarted();
        return executor;
    }

    /**
     * Starts the database work queued before the server began stopping; nothing
     * while the server runs. See {@link TaskExecutor#runStranded}.
     */
    public static void runStranded() {
        if (executor instanceof TaskExecutor tasks) {
            tasks.runStranded();
        }
    }

    private static void requireStarted() {
        if (library == null || executor == null) {
            if (stopped) {
                throw new IllegalStateException("The database module was used after ExyliaLib disabled."
                        + " A plugin that depends on ExyliaLib must stop or restart with it, not outlive it.");
            }
            throw new IllegalStateException("The database module was used before ExyliaLib enabled."
                    + " Ask for repositories from onEnable, not from a static initialiser.");
        }
    }

    private static boolean isMongo(@NotNull SqlSettings settings) {
        String engine = canonicalEngine(settings.engine());
        return engine.equals("mongodb");
    }

    private static @NotNull String canonicalEngine(@NotNull String engine) {
        return switch (engine.toLowerCase(Locale.ROOT).trim()) {
            case "postgres", "pgsql" -> "postgresql";
            case "mongo" -> "mongodb";
            default -> engine.toLowerCase(Locale.ROOT).trim();
        };
    }

    private static int defaultPort(@NotNull String engine) {
        return switch (engine) {
            case "mysql", "mariadb" -> 3306;
            case "postgresql" -> 5432;
            case "mongodb" -> 27017;
            default -> 0;
        };
    }

    private static @Nullable String canonicalHost(@Nullable String host) {
        if (host == null || isMongoUri(host)) {
            return host;
        }
        return host.toLowerCase(Locale.ROOT);
    }

    private static @NotNull String displayHost(@Nullable String host) {
        return host != null && isMongoUri(host) ? MongoBackend.redact(host) : String.valueOf(host);
    }

    private static boolean isMongoUri(@NotNull String host) {
        return host.startsWith("mongodb://") || host.startsWith("mongodb+srv://");
    }

    private static @NotNull Path dataFolder(@NotNull Plugin plugin) {
        java.io.File folder = plugin.getDataFolder();
        if (folder == null) {
            throw new DatabaseException(plugin.getName() + " has no data folder, so its embedded database"
                    + " has nowhere to live.");
        }
        return folder.toPath();
    }

    /** Starts what the last tick left queued as soon as the first plugin is disabled by a stop. */
    private static final class StopWatch implements org.bukkit.event.Listener {

        @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
        public void onDisable(org.bukkit.event.server.PluginDisableEvent event) {
            runStranded();
        }
    }

    /**
     * Closes a target its last plugin let go of, off the main thread, once it has been idle for
     * {@link #SETTLE_TICKS}. While the server stops nothing is scheduled: {@link #shutdown} closes it.
     */
    private static void closeOnceSettled(Target target) {
        Plugin plugin = library;
        if (plugin == null || !plugin.isEnabled() || org.bukkit.Bukkit.isStopping()) {
            return;
        }
        target.busyLately();
        Tasks.of(plugin).runAsyncLater(SETTLE_TICKS, () -> {
            int left;
            synchronized (LOCK) {
                if (target.owners > 0 || targets.get(target.key) != target) {
                    return;
                }
                left = target.operations();
                boolean late = System.nanoTime() - target.releasedAt > SETTLE_LIMIT_MILLIS * 1_000_000L;
                if (!late && (left > 0 || target.busyLately())) {
                    left = -1;
                } else {
                    target.refuse();
                }
            }
            if (left < 0) {
                closeOnceSettled(target);
                return;
            }
            if (left > 0) {
                Debug.of(target.owner).error("Closing " + target.key + " with " + left + " operations unfinished "
                        + SETTLE_LIMIT_MILLIS / 1000 + " seconds after its plugin was disabled.");
            }
            // Out of the map only once closed, so a stop in the meantime waits for it.
            target.close();
            synchronized (LOCK) {
                targets.remove(target.key, target);
            }
        });
    }

    /** The one ready storage, when exactly one target exists, for internal diagnostics. */
    public static @Nullable Storage current() {
        synchronized (LOCK) {
            if (owned().size() != 1) {
                return null;
            }
            Target target = owned().get(0);
            return target.isReady() ? target.storage.getNow(null) : null;
        }
    }
}
