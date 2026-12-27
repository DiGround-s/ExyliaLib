package net.exylia.lib.database;

import net.exylia.lib.database.internal.DatabaseRuntime;
import net.exylia.lib.database.internal.EntityModel;
import net.exylia.lib.database.internal.Carry;
import net.exylia.lib.database.internal.GatedStorage;
import net.exylia.lib.database.internal.SqlSettings;
import net.exylia.lib.database.internal.Storage;
import net.exylia.lib.debug.Debug;
import net.exylia.lib.redis.Channel;
import net.exylia.lib.redis.RedisSettings;
import net.exylia.lib.redis.internal.RedisRuntime;
import net.exylia.lib.redis.internal.RowCache;
import net.exylia.lib.task.Tasks;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * One plugin's view of its configured database target.
 *
 * <p>Obtained from {@link Databases#of(Plugin)} and normally kept in a field:
 *
 * <pre>{@code
 * private Repository<PlayerStats> stats;
 *
 * @Override
 * public void onEnable() {
 *     stats = Databases.of(this).repository(PlayerStats.class);
 * }
 * }</pre>
 *
 * <p>The client is owned by ExyliaLib, while this view owns one lazy lease on
 * its resolved target. Equal settings share a target; differing settings never
 * do. Disabling the plugin drops its repositories and lease.
 *
 * <h2>Nothing here blocks, including registration</h2>
 * {@link #repository} returns immediately. Behind it, the pool is opened if it
 * is not already and the table is created if it is not already, both on a
 * background thread; operations issued in the meantime are chained onto that
 * work rather than raced against it. So this is correct, in the same tick, with
 * no table in the database yet:
 *
 * <pre>{@code
 * Repository<PlayerStats> stats = Databases.of(this).repository(PlayerStats.class);
 * stats.save(new PlayerStats(uuid, 1200));   // lands after the CREATE TABLE
 * }</pre>
 *
 * <p>The reason it has to work that way: registration happens in
 * {@code onEnable}, on the main thread, and creating a table is a round trip to
 * a machine that may not be this one. Blocking there is a server that takes a
 * second longer to start for every plugin that stores anything, and on an
 * unreachable database it is a server that never starts at all.
 *
 * <h2>One repository per record type</h2>
 * Asking twice for the same class returns the same instance, so a plugin that
 * cannot conveniently keep the reference does not create a second table
 * preparation by asking again.
 *
 * <h2>Threads</h2>
 * Safe from any thread.
 *
 * @since 1.24.0
 */
public final class PluginDatabase {

    /** How long a failed preparation is kept before it is tried again. */
    private static final long RETRY_AFTER_MILLIS = 30_000L;

    /** How often a listener waiting for Redis checks again: five seconds. */
    private static final long LISTEN_RETRY_TICKS = 100L;

    private final Plugin plugin;
    private final SqlSettings settings;

    /**
     * This plugin's repositories, by record class.
     *
     * <p>Unbounded on purpose: the key is a loaded {@code Class} and a plugin
     * has a fixed, small number of them. A bounded cache here would mean
     * preparing a table again because a different record was used more recently.
     */
    private final Map<Object, Repository<?>> repositories = new ConcurrentHashMap<>();
    private volatile DatabaseRuntime.Lease lease;
    private boolean released;

    /**
     * The shared cache once one was found; {@code null} until then.
     *
     * <p>Only a found cache is kept. Keeping "there is none" too used to turn a
     * Redis that was briefly unreachable at startup into a run without a
     * cache or cross-server invalidation until the next restart. Asking again
     * costs nothing when Redis is off — the settings say so before any
     * connection is looked up — and the Redis module rate-limits the retries
     * when it is down.
     */
    private volatile RowCache cache;

    /** How to stop each listener this plugin registered, so a reload does not hear twice. */
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    PluginDatabase(@NotNull Plugin plugin) {
        this.plugin = plugin;
        this.settings = DatabaseRuntime.settings(plugin);
    }

    /** The plugin this view belongs to. */
    public @NotNull Plugin plugin() {
        return plugin;
    }

    /** The configured engine for this plugin's target, for diagnostics. */
    public @NotNull String engine() {
        return settings.engine();
    }

    /**
     * Where this plugin's tables physically live, for telling two views of
     * one database apart from two databases.
     *
     * <p>Not API. Two plugins with the same location share every table of the
     * same name, which is what lets a network-wide wipe count and delete such a
     * table once.
     *
     * @return the engine and its address, never {@code null}
     * @since 1.439.0
     */
    @ApiStatus.Internal
    public @NotNull String location() {
        return settings.engine().toLowerCase(java.util.Locale.ROOT) + '|' + settings.host() + '|'
                + settings.port() + '|' + settings.database() + '|'
                + (settings.file() == null ? "" : settings.file().toAbsolutePath().normalize());
    }

    /** Whether this plugin's acquired target is open and usable. */
    public boolean isReady() {
        DatabaseRuntime.Lease current = lease;
        return current != null && current.isReady();
    }

    /**
     * The repository for a record type, creating its table if it is missing.
     *
     * <p>Call this once per record type, from {@code onEnable}. It returns
     * without waiting for anything; see the class documentation for what happens
     * behind it.
     *
     * <p>The record is compiled here, and a record that cannot be stored fails
     * here, synchronously, with a message naming the component at fault. That is
     * deliberate: a missing {@link Table}, two {@link Id}s or a type nothing can
     * encode are mistakes in code, identical on every row and every server, so
     * they are worth one loud failure at enable — where the developer is
     * watching — rather than an exception inside a background write three days
     * later, where nobody is.
     *
     * @param recordType the record class, annotated with {@link Table} and
     *                   carrying exactly one {@link Id}
     * @param <T>        the record type
     * @return the repository, the same instance every time
     * @throws IllegalArgumentException if the class cannot be stored
     */
    /**
     * Starts a unit of writes to this database's tables that land together or not at all.
     *
     * @return an empty unit
     * @since 1.663.0
     */
    public @NotNull Atomic atomic() {
        return new Atomic(this);
    }

    @SuppressWarnings("unchecked")
    public <T> @NotNull Repository<T> repository(@NotNull Class<T> recordType) {
        if (released) {
            throw new IllegalStateException("The database view for " + plugin.getName()
                    + " was released because the plugin is disabled.");
        }
        // A plugin named by the storage layer keeps even its plain tables under it (NetworkGroups#setLayer).
        if (net.exylia.lib.network.NetworkGroups.layersPlainTables(plugin)) {
            return repository(recordType, net.exylia.lib.network.NetworkGroups.current(), false);
        }
        return (Repository<T>) repositories.computeIfAbsent(recordType,
                ignored -> build(EntityModel.of(recordType), "", false));
    }

    /**
     * A repository for the same record in a table of its own: {@code scope_table}.
     *
     * <p>For a plugin part that several servers share with some and not with
     * others: an auction house two survivals share and a third server keeps to
     * itself. Each group names a scope, and its rows live in that scope's
     * table, on the same database and the same cache, so servers in one group
     * see each other's rows and nobody else's. A blank scope is the plain
     * table, exactly {@link #repository(Class)}.
     *
     * <p>A scope is lower-cased, a hyphen becomes an underscore, and it keeps
     * letters, digits and underscores, at most 24 of them; anything else is an
     * {@link IllegalArgumentException}.
     *
     * @param recordType the record class
     * @param scope      the scope, or blank for the plain table
     * @param <T>        the record type
     * @return the repository, the same instance for the same scope
     * @since 1.336.0
     */
    public <T> @NotNull Repository<T> repository(@NotNull Class<T> recordType, @Nullable String scope) {
        return repository(recordType, scope, false);
    }

    /**
     * A scoped repository that, when its table is created, starts with the
     * rows the record kept before it was scoped.
     *
     * <p>For data that moves from one table every server shared into one per
     * server or per group: arenas, regions and other places a server owns.
     * The new table takes the rows of the same record under a previous
     * {@code server-id} of this server (a rename) or, failing that, of the
     * plain table. A server alone on its file loses nothing by the switch; on
     * a shared database every server starts from the same shared rows and
     * keeps only what it edits from then on, which is no worse than all of
     * them reading one table. Never use it for anything that is worth
     * something (balances, listings, items): two servers starting from the
     * same rows would each hold a copy.
     *
     * <p>A plugin moved by the setup takes its old file's rows either way:
     * that file was this server's alone.
     *
     * @param recordType the record class
     * @param scope      the scope, or blank for the plain table
     * @param inherit    whether a new scoped table copies the rows it had before
     * @param <T>        the record type
     * @return the repository, the same instance for the same scope
     * @since 1.581.0
     */
    @SuppressWarnings("unchecked")
    public <T> @NotNull Repository<T> repository(@NotNull Class<T> recordType, @Nullable String scope,
                                                 boolean inherit) {
        String clean = scope(scope);
        if (clean.isEmpty()) return repository(recordType);
        // A layer's table starts empty: copying the plain rows would show one game's data in the other.
        String layer = net.exylia.lib.network.NetworkGroups.layer();
        boolean copy = inherit && (layer.isEmpty() || !(clean.equals(layer) || clean.endsWith("_" + layer)));
        if (released) {
            throw new IllegalStateException("The database view for " + plugin.getName()
                    + " was released because the plugin is disabled.");
        }
        return (Repository<T>) repositories.computeIfAbsent(new Scoped(recordType, clean),
                ignored -> build(EntityModel.of(recordType).scoped(clean), clean, copy));
    }

    /**
     * A scope as tables are named with it: lower case, blank for none.
     *
     * @throws IllegalArgumentException if it holds anything but letters, digits and underscores, or is too long
     * @since 1.336.0
     */
    public static @NotNull String scope(@Nullable String scope) {
        if (scope == null || scope.isBlank()) return "";
        String clean = scope.trim().toLowerCase(java.util.Locale.ROOT).replace('-', '_');
        if (!clean.matches("[a-z0-9_]{1,24}")) {
            throw new IllegalArgumentException("A database scope is letters, digits and underscores, at most 24: '"
                    + scope + "'");
        }
        return clean;
    }

    /**
     * Keeps the old H2 file of a move out of scoped tables this plugin is about to open for the first time.
     *
     * <p>For a plugin that starts scoping tables it used to keep plain, and copies the plain rows itself. On a
     * server the setup moved to a shared database (see {@code docs/database.md}), a table opened for the first
     * time takes the old file's rows, and those stopped being true the day of the move: players spent and earned
     * in the plain table since. Each record whose plain table the move already copied gets its scoped table
     * written down as done, so it starts without them. A record whose plain table was never copied is left
     * alone: its old file is still the only copy. Call it before asking for the scoped repositories.
     *
     * @param scope   the scope the tables are about to be opened under; blank does nothing
     * @param records the record classes
     * @throws IllegalArgumentException when the scope is not a valid one
     * @throws IllegalStateException    when one of the scoped tables is already open here, too late to tell
     * @since 1.811.0
     */
    public void keepMovedRowsOut(@Nullable String scope, @NotNull Class<?> @NotNull ... records) {
        String clean = scope(scope);
        if (clean.isEmpty()) return;
        for (Class<?> record : records) {
            if (repositories.containsKey(new Scoped(record, clean))) {
                throw new IllegalStateException(record.getSimpleName() + " is already open under " + clean
                        + ": call keepMovedRowsOut before its repository is asked for.");
            }
            EntityModel<?> model = EntityModel.of(record);
            net.exylia.lib.database.internal.Moves.keepOut(plugin.getName(), model.table(), model.scoped(clean).table());
        }
    }

    /** The key of a scoped repository. */
    private record Scoped(Class<?> type, String scope) {
    }

    /**
     * Whether this plugin has already registered a repository for a record type.
     *
     * @param recordType the record class
     * @return whether it is registered
     */
    public boolean has(@NotNull Class<?> recordType) {
        return repositories.containsKey(recordType);
    }

    /** Whether this view handed the repository out, scoped tables and those under a storage layer included. */
    boolean owns(@NotNull Repository<?> repository) {
        return repositories.containsValue(repository);
    }

    /**
     * How many repositories this plugin registered, for diagnostics.
     *
     * @return the count
     */
    public int registered() {
        return repositories.size();
    }

    /**
     * The tables this plugin has registered so far, by table name.
     *
     * <p>Public because a whole-plugin operation — an export, a diagnostic
     * listing — has no other way to find out which tables a plugin owns, and
     * because the answer is only names and repositories, both of which are
     * already public.
     *
     * <h2>It is what has been registered, not what exists</h2>
     * A repository appears here the moment {@link #repository(Class)} is
     * called, and not before. A plugin that registers a record type lazily —
     * on first use, behind a config switch, from a subcommand — has fewer
     * tables here than it will eventually have, and nothing can tell the
     * difference from outside. That is why every caller of this reports the
     * table names it found rather than only their count: a silent short list
     * is an export missing a table, and the only way anybody notices is by
     * reading the names.
     *
     * <p>Ordered by table name so the same plugin lists the same way twice,
     * which a report of what was exported has to.
     *
     * @return the repositories by table name, never {@code null}, possibly
     *         empty
     * @since 1.36.0
     */
    public @NotNull java.util.SortedMap<String, Repository<?>> tables() {
        java.util.SortedMap<String, Repository<?>> found = new java.util.TreeMap<>();
        for (Repository<?> repository : repositories.values()) {
            found.put(repository.table(), repository);
        }
        return java.util.Collections.unmodifiableSortedMap(found);
    }

    /**
     * Forgets this plugin's repositories.
     *
     * <p>Called by the library when the plugin is disabled; a consumer does not
     * need to. The tables stay exactly where they are — this drops the objects
     * that address them, not the data.
     */
    /**
     * Returns whether this view belongs to the given load of its plugin.
     *
     * <p>Identity, not {@code equals}: that one is final on {@code Plugin} and
     * compares names, which is what two loads of the same plugin share.
     */
    boolean ownedBy(Plugin other) {
        return plugin == other;
    }

    /**
     * Hears every row of a table that another server writes or deletes.
     *
     * <p>For a plugin that keeps the table in its own maps rather than reading
     * rows one at a time: the cache module keeps a {@code find} honest across
     * the network, but a map filled by {@code findAll} at enable is the
     * plugin's own copy, and nothing in the library can reach into it. This
     * tells the plugin which row to read again, through the same message the
     * cache itself acts on, and the read that follows is answered from Redis
     * with what the other server stored.
     *
     * <pre>{@code
     * database.onRemoteChange(Clan.class, change -> {
     *     if (change.wholeTable()) { reloadClans(); return; }
     *     clans.find(change.id()).thenAccept(row -> Tasks.of(plugin).run(() ->
     *             row.ifPresentOrElse(this::remember, () -> forget(change.id()))));
     * });
     * }</pre>
     *
     * <p>Contracts:
     *
     * <ul>
     *   <li>This server's own writes are never reported.</li>
     *   <li>The listener runs on the Redis subscriber thread, after the
     *       library dropped its own copy of the row. Hop through {@code Tasks}
     *       before touching the game.</li>
     *   <li>Without Redis nothing is ever reported, and the subscription is a
     *       no-op: a lone server has no other server to hear from.</li>
     *   <li>Every listener is closed with the plugin.</li>
     * </ul>
     *
     * @param recordType the record whose table to follow
     * @param listener   what to tell
     * @return how to stop listening early; closing twice is harmless
     * @since 1.155.0
     */
    public @NotNull Channel.Subscription onRemoteChange(@NotNull Class<?> recordType,
                                                        @NotNull Consumer<RowChange> listener) {
        return onRemoteChange(recordType, "", listener);
    }

    /**
     * Hears every row of one scope's table that another server writes or
     * deletes; see {@link #onRemoteChange(Class, Consumer)} and
     * {@link #repository(Class, String)}.
     *
     * @since 1.336.0
     */
    public @NotNull Channel.Subscription onRemoteChange(@NotNull Class<?> recordType, @Nullable String scope,
                                                        @NotNull Consumer<RowChange> listener) {
        Repository<?> repository = repository(recordType, scope);
        RowCache shared = cache();
        if (shared != null) {
            return attach(shared, repository.model(), listener);
        }
        if (!DatabaseRuntime.redis(plugin).enabled()) {
            return () -> { };
        }
        // Configured but not connected yet: at enable, or during an outage.
        // Checked again in the background until the cache is there, however
        // long that takes, so the listener is attached late rather than lost
        // while the repositories themselves heal. The timer dies with the
        // plugin.
        AtomicBoolean closed = new AtomicBoolean();
        AtomicReference<Channel.Subscription> attached = new AtomicReference<>();
        Tasks.of(plugin).runAsyncTimer(1L, LISTEN_RETRY_TICKS, handle -> {
            if (closed.get()) {
                handle.cancel();
                return;
            }
            RowCache later = cache();
            if (later == null) {
                return;
            }
            handle.cancel();
            attached.set(attach(later, repository.model(), listener));
            if (closed.get()) {
                // Closed while attaching: whichever side takes it closes it.
                Channel.Subscription late = attached.getAndSet(null);
                if (late != null) {
                    late.close();
                }
            }
        });
        return () -> {
            closed.set(true);
            Channel.Subscription live = attached.getAndSet(null);
            if (live != null) {
                live.close();
            }
        };
    }

    private Channel.Subscription attach(RowCache shared, EntityModel<?> model,
                                        Consumer<RowChange> listener) {
        Runnable stop = shared.listen(model, listener);
        synchronized (this) {
            if (released) {
                stop.run();
                return () -> { };
            }
            listeners.add(stop);
        }
        return () -> {
            stop.run();
            listeners.remove(stop);
        };
    }

    public synchronized void release() {
        released = true;
        repositories.clear();
        listeners.forEach(Runnable::run);
        listeners.clear();
        if (lease != null) {
            lease.release();
            lease = null;
        }
    }

    private <T> Repository<T> build(EntityModel<T> model, String scope, boolean inherit) {
        // Compiled first, by the caller, and outside the background work: a
        // record that cannot be stored must fail on the thread that asked,
        // where the stack trace points at the plugin's own onEnable.
        DatabaseRuntime.Lease target = lease();
        Debug debug = Debug.of(plugin);
        // The library's own records (pending rewards, locks, logs) are one
        // table every plugin shares on purpose; only a plugin's own can clash.
        String other = model.type().getName().startsWith("net.exylia.lib.") ? null
                : target.claim(model.table(), plugin.getName());
        if (other != null) {
            debug.error("The table " + model.table() + " of " + plugin.getName() + " is also a table of " + other
                    + " on this database. Both write into the same rows and neither reads what it wrote. Give one"
                    + " of them a database of its own in its database.yml until it is updated.");
        }
        return new Repository<>(new GatedStorage(retrying(() -> prepare(target, model, scope, inherit)),
                target::submit), model,
                // Against the plugin that owns the repository, not the library:
                // the console line has to name whose query broke.
                debug::error);
    }

    /**
     * The shared cache for this plugin, or {@code null} when it configured none
     * or Redis is not reachable right now.
     *
     * <p>Kept once found, so the common case is a field read. Until then every
     * call asks again, which is what lets a cache that comes up late be used:
     * one connection however many record types ask, because the Redis module
     * shares it.
     */
    private @Nullable RowCache cache() {
        RowCache found = cache;
        if (found == null) {
            // Never waits for a connect: this runs on every operation, and
            // during an outage a wait here would hold every database thread
            // for the connect timeout once per retry window.
            found = RedisRuntime.cacheIfOpen(plugin, DatabaseRuntime.redis(plugin));
            if (found != null) {
                cache = found;
            }
        }
        return found;
    }

    /**
     * Puts the cache in front of a storage, when this plugin configured one.
     *
     * <p>The one place that may wait for Redis to connect: it runs once per
     * table, in the background, while the repository is being prepared, so a
     * plugin whose Redis is up starts cached from its first operation.
     */
    private static boolean cached(EntityModel<?> model) {
        Table table = model.type().getAnnotation(Table.class);
        return table == null || table.cache();
    }

    private Storage wrap(Storage opened) {
        RedisSettings settings = DatabaseRuntime.redis(plugin);
        if (!settings.enabled()) {
            return opened;
        }
        if (cache == null) {
            RowCache found = RedisRuntime.cache(plugin, settings);
            if (found != null) {
                cache = found;
            }
        }
        return RedisRuntime.wrap(opened, this::cache, DatabaseRuntime.executor());
    }

    /**
     * Opens the shared connection if needed and creates the table, in the
     * background.
     *
     * <p>The returned future is what every operation on the repository waits
     * for, so a failure to prepare is a failure of everything that record type
     * does — which is the honest answer. A read answered with an empty list
     * would be indistinguishable from a database that is simply new.
     */
    /**
     * Keeps one preparation, and starts a new one once the last has failed.
     *
     * <p>Preparing is opening the connection and creating the table, and both
     * fail together when the server is not there. Holding on to that failure
     * is what used to make an outage permanent for the rest of the run. A
     * failed attempt is kept for {@link #RETRY_AFTER_MILLIS} — long enough
     * that a table which is genuinely wrong is not retried once per query, and
     * short enough that a database coming back is noticed within a minute.
     *
     * @param prepare how to start a preparation
     * @return a supplier of the current preparation
     */
    private static java.util.function.Supplier<CompletableFuture<Storage>> retrying(
            java.util.function.Supplier<CompletableFuture<Storage>> prepare) {
        return new java.util.function.Supplier<>() {

            private CompletableFuture<Storage> current;
            private long attempted;

            @Override
            public CompletableFuture<Storage> get() {
                CompletableFuture<Storage> preparing;
                synchronized (this) {
                    if (current != null && !(current.isCompletedExceptionally()
                            && System.currentTimeMillis() - attempted >= RETRY_AFTER_MILLIS)) {
                        return current;
                    }
                    attempted = System.currentTimeMillis();
                    preparing = new CompletableFuture<>();
                    current = preparing;
                }
                // Outside the monitor: during a stop the preparation runs here, callbacks included.
                prepare.get().whenComplete((storage, failure) -> {
                    if (failure == null) {
                        preparing.complete(storage);
                    } else {
                        preparing.completeExceptionally(failure);
                    }
                });
                return preparing;
            }
        };
    }

    private CompletableFuture<Storage> prepare(DatabaseRuntime.Lease target, EntityModel<?> model,
                                               String scope, boolean inherit) {
        Debug debug = Debug.of(plugin);
        return target.submit(() -> target.storage().thenApply(opened ->
                // Wrapped before the table is prepared, so preparing is what
                // registers the table for invalidation: a peer's message names
                // a table, and this is the one place that knows this server
                // reads it.
                // A supplier, not the cache: a Redis that is down while this
                // runs must not leave the repository uncached for the run.
                cached(model) ? wrap(opened) : opened).thenCompose(storage ->
                storage.prepare(model).thenCompose(report -> {
                    // Only the start where something changed is worth a line. On
                    // a server that has been running for months nothing changes
                    // on any start, and a line per table per boot is how a
                    // startup log stops being read at all.
                    String summary = report.summary();
                    if (summary != null) {
                        debug.log("Database schema " + summary + ".");
                    }
                    // A warning rather than a log line, and separate from the
                    // summary: an index that could not be created is not news
                    // about a successful start, it is a table running without an
                    // index the code asks for, and it stays that way until
                    // somebody acts.
                    String blocked = report.blocked();
                    if (blocked != null) {
                        debug.warn(blocked);
                    }
                    // Rows the table inherits (a move from the old file, an
                    // older name) land before anything can read it.
                    return Carry.after(plugin, storage, model, report, scope, inherit);
                }).exceptionallyCompose(failure -> {
                    debug.error("The table for " + model.type().getSimpleName() + " ("
                            + model.table() + ") could not be prepared. Nothing of that type"
                            + " can be read or written until this is fixed: "
                            + failure.getMessage(), failure);
                    return CompletableFuture.failedFuture(failure);
                })));
    }

    /**
     * What this plugin's storage is doing, for the library's own command.
     *
     * <p>The aggregate the command used to show said "on" when any plugin had
     * a database open, so one plugin whose MariaDB was unreachable was hidden
     * behind the ones whose was not.
     *
     * @return the engine and its state
     * @since 1.187.0
     */
    @ApiStatus.Internal
    public @NotNull String status() {
        DatabaseRuntime.Lease current;
        synchronized (this) {
            current = lease;
        }
        String engine = settings.engine();
        if (current == null) {
            return engine + ", nothing opened yet";
        }
        if (current.isFailed()) {
            return engine + ", not answering";
        }
        return engine + (current.isReady() ? ", ready" : ", opening");
    }

    private synchronized DatabaseRuntime.Lease lease() {
        if (lease == null) {
            if (released) {
                throw new IllegalStateException("The database view for " + plugin.getName()
                        + " was released because the plugin is disabled.");
            }
            lease = DatabaseRuntime.acquire(plugin, settings);
        }
        return lease;
    }

    @Override
    public String toString() {
        return "PluginDatabase[" + plugin.getName() + ", " + repositories.size() + " repositories]";
    }
}
