package net.exylia.lib.database;

import net.exylia.lib.database.internal.ColumnModel;
import net.exylia.lib.database.internal.EntityModel;
import net.exylia.lib.database.internal.Storage;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Everything one record type can do against the database.
 *
 * <pre>{@code
 * Repository<PlayerStats> stats = databases.repository(PlayerStats.class);
 *
 * stats.find(uuid).thenAccept(found -> ...);
 * stats.save(new PlayerStats(uuid, 1200));
 * stats.where("kit", "boxing").orderByDescending("elo").limit(10).find();
 * }</pre>
 *
 * <h2>Everything is a future</h2>
 * There is no synchronous form of anything. A database call takes as long as
 * the database takes, and the one thread that must never wait for it is the one
 * running the game. ExyliaCommons offered both, and the ecosystem is full of
 * blocking calls made from an event handler because the blocking method existed
 * and was one word shorter.
 *
 * <p>Come back to the game with {@code Tasks}, exactly as anywhere else:
 *
 * <pre>{@code
 * stats.find(player.getUniqueId()).thenAccept(found ->
 *         tasks.runAtEntity(player, () -> found.ifPresent(this::showTo)));
 * }</pre>
 *
 * <h2>Writes</h2>
 * {@link #save} returns as soon as the write is queued and completes when it is
 * durable. There is no flush interval to lose data in: Commons buffered writes
 * for thirty seconds by default, so a crash discarded half a minute of every
 * player's progress on the whole server.
 *
 * @param <T> the record stored
 * @since 1.24.0
 */
public final class Repository<T> {

    private final Storage storage;
    private final EntityModel<T> model;
    private final java.util.function.BiConsumer<String, Throwable> unhandled;

    /**
     * The newest write queued for each row, by stored key.
     *
     * <p>The storage runs writes in parallel, so two saves of one row made one
     * after the other could land the other way round and leave the older
     * values in the table: a match's stats batch overtaken by the rating save
     * that followed it put a player's previous rating back on their next join.
     */
    private final ConcurrentHashMap<Object, CompletableFuture<?>> lastWrite = new ConcurrentHashMap<>();

    /**
     * How many write completions may nest on one thread before the rest wait
     * for the outermost one to finish.
     *
     * <p>When a write finishes at once (during a stop every write runs inline),
     * completing it starts and finishes the next write to the same row from
     * inside that completion: a few thousand queued writes to one balance
     * overflowed the stack, lost the balance and hung the stop.
     */
    private static final int MAX_SETTLE_DEPTH = 64;

    private static final ThreadLocal<Settling> SETTLING = ThreadLocal.withInitial(Settling::new);

    private static final class Settling {
        int depth;
        final java.util.ArrayDeque<Runnable> deferred = new java.util.ArrayDeque<>();
    }

    /** Set by a wipe; every write is dropped until the plugin's next load. */
    private volatile boolean frozen;

    Repository(Storage storage, EntityModel<T> model) {
        this(storage, model, (message, failure) -> { });
    }

    Repository(Storage storage, EntityModel<T> model,
               java.util.function.BiConsumer<String, Throwable> unhandled) {
        this.storage = storage;
        this.model = model;
        this.unhandled = unhandled;
    }

    /**
     * Drops every write until the server restarts.
     *
     * <p>What {@code /exylialib wipe} does to a table it has emptied. The
     * plugin that owns it still holds the rows in memory and would write them
     * back on its next save — on a server stop, every online player's quit —
     * so the wipe would be undone by the very restart meant to apply it. A
     * frozen repository answers every write with success and stores nothing;
     * reads go through, and find the empty table. The repositories of a plugin
     * are rebuilt when it is enabled, so a restart is the thaw.
     *
     * <p>Not for plugin code: a plugin wiping its own tables through
     * {@code Transfers} keeps writing to them, which is the point.
     *
     * @since 1.108.0
     */
    public void freeze() {
        frozen = true;
    }

    /**
     * Accepts writes again, without a restart.
     *
     * <p>What an import does: a table put back from a dump is one the admin
     * wants written to.
     *
     * @since 1.108.0
     */
    public void thaw() {
        frozen = false;
    }

    /** Whether {@link #freeze()} is in force. */
    public boolean frozen() {
        return frozen;
    }

    /**
     * Reports a failure nobody attached a handler to.
     *
     * <p>Every operation is wrapped in this. A caller that handles the failure
     * itself — {@code exceptionally}, {@code handle}, {@code whenComplete} —
     * still gets it and gets it first; this only covers the future that was
     * dropped, which is otherwise a database error that reaches nobody at all.
     *
     * <p>The bug that prompted it: a plugin wrote
     * {@code find(id).thenAccept(...)} with no error branch, the table could
     * not be read, and the menu it fed simply never opened. No stack trace, no
     * console line, nothing to search the logs for. A failure that is invisible
     * costs more than one that is merely loud.
     */
    private <R> CompletableFuture<R> reported(String operation, CompletableFuture<R> future) {
        future.whenComplete((result, failure) -> {
            // A damage failure after the one "DATABASE DAMAGED"/"READ ONLY" report is
            // counted by the storage and summed up once a minute, not printed per query.
            if (failure != null && !net.exylia.lib.database.internal.H2Guard.damageReported(failure)) {
                unhandled.accept("A " + operation + " on " + model.table() + " ("
                        + model.type().getSimpleName() + ") failed", failure);
            }
        });
        // The original future, not the one whenComplete returns: handing back
        // the derived one would make a caller's own exceptionally() run after
        // this and change what their chain sees.
        return future;
    }

    private Object keyOf(T record) {
        return orderKey(model.idOf(record));
    }

    private Object keyOfId(Object id) {
        try {
            return orderKey(model.id().encode(id));
        } catch (RuntimeException unencodable) {
            // The storage reports it, as it did before; there is no row to order on.
            return new Object();
        }
    }

    /** An absent key is no row another write can touch, so it orders against nothing. */
    private static Object orderKey(Object stored) {
        return stored != null ? stored : new Object();
    }

    /**
     * Runs a write once every earlier write to the same rows has finished.
     *
     * <p>Successful or not: a failed write does not hold the next one back.
     * With nothing pending the write starts at once, on the calling thread, as
     * it did before the ordering existed.
     */
    private <R> CompletableFuture<R> ordered(List<Object> keys, Supplier<CompletableFuture<R>> write) {
        CompletableFuture<R> mine = new CompletableFuture<>();
        List<CompletableFuture<?>> before = new ArrayList<>(keys.size());
        if (keys.size() == 1) {
            queue(keys.get(0), mine, before);
        } else {
            // All of a batch's rows at once: two batches sharing two rows, each
            // registered first on one of them, would wait for each other for good.
            synchronized (lastWrite) {
                for (Object key : keys) queue(key, mine, before);
            }
        }
        CompletableFuture<?> ready = before.isEmpty()
                ? CompletableFuture.completedFuture(null)
                : CompletableFuture.allOf(before.toArray(CompletableFuture[]::new));
        if (!ready.isDone()) {
            // During a stop the earlier write may sit in a queue nothing drains any more.
            net.exylia.lib.database.internal.DatabaseRuntime.runStranded();
        }
        ready.thenCompose(ignored -> write.get()).whenComplete((result, failure) -> settle(() -> {
            for (Object key : keys) lastWrite.remove(key, mine);
            if (failure == null) {
                mine.complete(result);
            } else {
                // Unwrapped, so a caller sees the storage's own exception as before.
                mine.completeExceptionally(failure instanceof CompletionException && failure.getCause() != null
                        ? failure.getCause() : failure);
            }
        }));
        return mine;
    }

    /** Puts a write behind the last one to its row. */
    private void queue(Object key, CompletableFuture<?> mine, List<CompletableFuture<?>> before) {
        CompletableFuture<?> previous = lastWrite.put(key, mine);
        if (previous != null) before.add(previous.handle((result, failure) -> null));
    }

    /** Runs a completion now, or past {@link #MAX_SETTLE_DEPTH} once the outermost one on this thread returns. */
    private static void settle(Runnable completion) {
        Settling settling = SETTLING.get();
        if (settling.depth >= MAX_SETTLE_DEPTH) {
            settling.deferred.add(completion);
            return;
        }
        settling.depth++;
        try {
            completion.run();
            if (settling.depth == 1) {
                Runnable next;
                while ((next = settling.deferred.poll()) != null) next.run();
            }
        } finally {
            settling.depth--;
        }
    }

    /** The record type this stores. */
    public @NotNull Class<T> type() {
        return model.type();
    }

    /**
     * The compiled model, for the library's own row-level paths.
     *
     * <p>Not API. It is {@code public} only because the one caller — the
     * transfer module — lives in another package, and it hands back an
     * {@code internal} type, which by the library's own rule is free to change
     * without notice. A plugin that calls this has coupled itself to something
     * that carries no compatibility promise at all.
     *
     * <p>It exists because an export needs the column layout of a table it did
     * not compile: the layout is what the dump's header carries, and it is what
     * makes a dump readable after a record gains a component.
     *
     * @return the model, never {@code null}
     * @since 1.36.0
     */
    @ApiStatus.Internal
    public @NotNull EntityModel<T> model() {
        return model;
    }

    /**
     * The store underneath, for the library's own row-level paths.
     *
     * <p>Not API, for the same reason as {@link #model()}. This is the
     * <em>gated</em> view the repository itself writes through, which is why a
     * transfer goes through here rather than reaching for the shared storage:
     * the gate is what holds an export back until the {@code CREATE TABLE} the
     * repository is still waiting on has actually run.
     *
     * @return the storage, never {@code null}
     * @since 1.36.0
     */
    @ApiStatus.Internal
    public @NotNull Storage storage() {
        return storage;
    }

    /** The table or collection it is stored in. */
    public @NotNull String table() {
        return model.table();
    }

    // -------------------------------------------------------------- reading

    /**
     * Reads one record by its id.
     *
     * @param id the id, in record form — a {@code UUID} stays a {@code UUID}
     * @return the record, or empty when there is no such row
     */
    public @NotNull CompletableFuture<Optional<T>> find(@NotNull Object id) {
        return reported("find", storage.find(model, id).thenApply(Optional::ofNullable));
    }

    /**
     * Reads one record by its id from the database itself, past every cache.
     *
     * <p>{@link #find} may answer from this server's memory, which another
     * server's write reaches only when its invalidation message arrives. That
     * is fine for a scoreboard and wrong for a read that decides what a player
     * may take: inside a {@link RowLocks} hold, read the row with this, or the
     * hold can be taken right after another server's write and still be handed
     * the row from before it. The row read replaces this server's cached copy.
     *
     * @param id the id, in record form
     * @return the record, or empty when there is no such row
     * @since 1.319.0
     */
    public @NotNull CompletableFuture<Optional<T>> findFresh(@NotNull Object id) {
        return reported("findFresh", storage.findFresh(model, id).thenApply(Optional::ofNullable));
    }

    /**
     * Reads every row.
     *
     * <p>Fine for the tables that hold arenas or kits, which is what most
     * configuration-shaped tables are. Not fine for player data: use
     * {@link #where} or {@link #all} with a limit, or this reads the entire
     * table into memory to find one row.
     *
     * @return every record
     */
    public @NotNull CompletableFuture<List<T>> findAll() {
        return all().find();
    }

    /**
     * Starts a query with no filter.
     *
     * @return a query
     */
    public @NotNull Query<T> all() {
        return new Query<>(this);
    }

    /**
     * Starts a query filtered on one column.
     *
     * @param column the column or record component name
     * @param value  what it must equal
     * @return a query
     */
    public @NotNull Query<T> where(@NotNull String column, @NotNull Object value) {
        return new Query<>(this).where(column, value);
    }

    /**
     * Whether a row with this id exists, without reading it.
     *
     * @param id the id
     * @return whether it is there
     */
    public @NotNull CompletableFuture<Boolean> exists(@NotNull Object id) {
        return reported("exists", storage.exists(model, id));
    }

    /**
     * How many rows there are.
     *
     * @return the count
     */
    public @NotNull CompletableFuture<Long> count() {
        return all().count();
    }

    // -------------------------------------------------------------- writing

    /**
     * Stores a record, inserting or updating as needed.
     *
     * <p>Returns when the row is durable. A caller that does not care can
     * ignore the future; one that does — a purchase, a rank change — should
     * wait for it before telling the player it worked.
     *
     * @param record the record
     * @return completes when written
     */
    public @NotNull CompletableFuture<Void> save(@NotNull T record) {
        if (model.generatedId()) {
            throw new IllegalArgumentException(model.type().getSimpleName()
                    + " has a generated key, so it is written with insert() when it is new"
                    + " and update() when it came back from a read, not save()."
                    + " A save has to be told which row to merge with, and the key of a"
                    + " record that has not been stored yet is a placeholder — merging on"
                    + " it would overwrite whichever row happens to hold that id.");
        }
        if (frozen) {
            return CompletableFuture.completedFuture(null);
        }
        return reported("save", ordered(List.of(keyOf(record)), () -> storage.save(model, record)));
    }

    /**
     * Creates a row under the record's own key, only when no row holds that key yet.
     *
     * <p>Answers {@code true} when this call created it and {@code false} when the
     * row already existed, which it leaves untouched. One statement, so of several
     * servers creating the same key exactly one wins: the first write of a row
     * that must never be overwritten by a racing first write (a counter's version
     * 1, a claim) goes here, and every later one through {@link #updateIf}.
     *
     * <pre>{@code
     * if (!storage.insertIfAbsent(new Row(id, 1, items)).join()) {
     *     // somebody else created it first: read it and decide again
     * }
     * }</pre>
     *
     * @param record the record, carrying its key
     * @return completes with whether the row was created
     * @throws IllegalArgumentException if the key is generated (use {@link #insert})
     * @since 1.438.0
     */
    public @NotNull CompletableFuture<Boolean> insertIfAbsent(@NotNull T record) {
        if (model.generatedId()) {
            throw new IllegalArgumentException(model.type().getSimpleName()
                    + " has a generated key, so a new row is written with insert(), not insertIfAbsent().");
        }
        if (frozen) {
            return CompletableFuture.completedFuture(false);
        }
        return reported("insertIfAbsent", ordered(List.of(keyOf(record)),
                () -> storage.insertIfAbsent(model, record)));
    }

    /**
     * Stores a new record and answers the key the database gave it.
     *
     * <p>For a record whose {@link Id} is {@code generated}: the key component
     * of the record passed in is a placeholder and is not written. The row is
     * always new — this never updates one — so a record that came back from a
     * read is changed with {@link #save} instead.
     *
     * <pre>{@code
     * long id = designs.insert(new Design(0L, owner, json)).join();
     * }</pre>
     *
     * <p>Prefer {@link #insertReturning} when the whole record is wanted back;
     * this exists because most callers only need the number to hand to
     * something else.
     *
     * @param record the record, its key ignored
     * @return completes with the assigned key
     * @throws IllegalArgumentException if the record's key is not generated
     * @since 1.32.0
     */
    public @NotNull CompletableFuture<Long> insert(@NotNull T record) {
        requireGenerated("insert");
        if (frozen) {
            return CompletableFuture.completedFuture(0L);
        }
        return reported("insert", storage.insert(model, record));
    }

    /**
     * Stores a new record and answers it carrying the key it was given.
     *
     * <p>A record is immutable, so the key cannot be written into the instance
     * that was passed in: what comes back is an equal record with the key filled
     * in, and it is the one to keep.
     *
     * <pre>{@code
     * Design stored = designs.insertReturning(new Design(0L, owner, json)).join();
     * player.sendMessage("Design #" + stored.id());
     * }</pre>
     *
     * @param record the record, its key ignored
     * @return completes with the stored record
     * @throws IllegalArgumentException if the record's key is not generated
     * @since 1.32.0
     */
    public @NotNull CompletableFuture<T> insertReturning(@NotNull T record) {
        requireGenerated("insertReturning");
        if (frozen) {
            // ponytail: the placeholder key, not a stored one; a plugin that
            // dereferences it after a wipe reads a row that is not there.
            return CompletableFuture.completedFuture(record);
        }
        return reported("insert", storage.insert(model, record)
                .thenApply(key -> model.withId(record, key)));
    }

    /**
     * Writes a record that is already stored back to its own row.
     *
     * <p>For a record whose {@link Id} is {@code generated}. A generated key is
     * a placeholder only until the row exists; once the database has chosen it,
     * the record names exactly one row and changing it is unambiguous. Without
     * this a table could be inserted into and never changed again.
     *
     * <pre>{@code
     * Design published = designs.find(id).join().orElseThrow();
     * designs.update(published.withOneMoreUse()).join();
     * }</pre>
     *
     * <p>Never inserts. A key that names no row changes nothing, which is the
     * honest outcome for an update: creating the row would give it a different
     * key from the one the caller was holding.
     *
     * @param record the record, carrying the key it was stored under
     * @return completes when written
     * @throws IllegalArgumentException if the key is not generated, or is still
     *                                  the placeholder of a record that has
     *                                  never been stored
     * @since 1.43.0
     */
    public @NotNull CompletableFuture<Void> update(@NotNull T record) {
        requireGenerated("update");
        if (model.hasPlaceholderId(record)) {
            throw new IllegalArgumentException(model.type().getSimpleName()
                    + " still carries the placeholder key, so update() has no row to write to."
                    + " A record that has never been stored is written with insert().");
        }
        if (frozen) {
            return CompletableFuture.completedFuture(null);
        }
        return reported("update", ordered(List.of(keyOf(record)), () -> storage.update(model, record)));
    }

    private void requireGenerated(String operation) {
        if (!model.generatedId()) {
            throw new IllegalArgumentException(model.type().getSimpleName()
                    + " brings its own key, so " + operation + "() has nothing to hand out."
                    + " Use save(), or mark the @Id generated if the database should"
                    + " choose the key.");
        }
    }

    /**
     * Stores many records in one round trip.
     *
     * <p>Meaningfully faster than a loop of {@link #save}: on MySQL a batched
     * insert is around eight times quicker, and every engine saves the network
     * round trip per row.
     *
     * @param records the records
     * @return completes when all of them are written
     */
    public @NotNull CompletableFuture<Void> saveAll(@NotNull Collection<T> records) {
        if (model.generatedId()) {
            throw new IllegalArgumentException(model.type().getSimpleName()
                    + " has a generated key, so it is written with insert(), one row at a"
                    + " time. A batch cannot answer with the keys it was given, and a"
                    + " caller that inserted a hundred rows without learning their ids"
                    + " has stored a hundred rows nothing can refer to.");
        }
        if (frozen) {
            return CompletableFuture.completedFuture(null);
        }
        // Copied now: the write may start after the caller has reused the collection.
        List<T> batch = List.copyOf(records);
        return reported("saveAll", ordered(batch.stream().map(this::keyOf).distinct().toList(),
                () -> storage.saveAll(model, batch)));
    }

    /**
     * Removes a row by its id.
     *
     * @param id the id
     * @return whether there was a row to remove
     */
    public @NotNull CompletableFuture<Boolean> delete(@NotNull Object id) {
        if (frozen) {
            return CompletableFuture.completedFuture(false);
        }
        return reported("delete", ordered(List.of(keyOfId(id)), () -> storage.delete(model, id)));
    }

    /**
     * Adds to a whole-number column in the database itself, creating the row
     * when there is none.
     *
     * <p>For a counter several servers write: a read, an addition in memory and
     * a {@link #save} loses whichever write lands first. Here the amount is
     * added where the row lives, so every call counts however many servers
     * make it at once. The record passed in is both the row to create and the
     * amount: its {@code column} value is what is added, and its other values
     * are only written when the row did not exist.
     *
     * <pre>{@code
     * // player_kills(uuid, kills): one more kill, from any server
     * kills.increment(new PlayerKills(uuid, 1), "kills");
     * }</pre>
     *
     * @param row    the row to create, carrying the amount to add
     * @param column the column or component, an {@code int} or {@code long} other than the key
     * @return completes when written
     * @throws IllegalArgumentException if the column is unknown, is the key, is
     *                                  not a whole number, or the key is generated
     * @since 1.163.0
     */
    public @NotNull CompletableFuture<Void> increment(@NotNull T row, @NotNull String column) {
        ColumnModel target = requireColumn("increment", column);
        Class<?> type = target.storedType();
        if (type != int.class && type != Integer.class && type != long.class && type != Long.class) {
            throw new IllegalArgumentException("increment() adds whole numbers, and " + model.table()
                    + "." + target.name() + " is a " + type.getSimpleName() + '.');
        }
        if (model.generatedId()) {
            throw new IllegalArgumentException(model.type().getSimpleName()
                    + " has a generated key, so there is no key to create the row under.");
        }
        if (frozen) {
            return CompletableFuture.completedFuture(null);
        }
        return reported("increment", ordered(List.of(keyOf(row)), () -> storage.increment(model, row, target)));
    }

    /**
     * Writes a record over its row only while one column still holds a value,
     * and answers whether it did.
     *
     * <p>A compare-and-set. The comparison is part of the write, so of every
     * caller on every server expecting the same value exactly one is answered
     * {@code true}. That is what a one-shot claim needs — a reward claimed
     * once, a version bumped by whoever read it last — and what a
     * {@code find} followed by a {@code save} cannot give. Never creates a
     * row: a missing one answers {@code false}.
     *
     * <pre>{@code
     * // claimed only if nobody claimed it since it was read
     * votes.updateIf(vote.withClaimed(true), "claimed", false).thenAccept(won -> {
     *     if (won) pay(player);
     * });
     * }</pre>
     *
     * <p>Compare something exact: a number, a bounded string, a boolean, a
     * UUID. A floating-point value or an unbounded text column may never
     * compare equal.
     *
     * @param row      the record to write, carrying the key of its row
     * @param column   the column or component compared, other than the key
     * @param expected the value it must hold now, in record form; {@code null} for none
     * @return completes with whether the row matched and was written
     * @throws IllegalArgumentException if the column is unknown or is the key
     * @since 1.163.0
     */
    public @NotNull CompletableFuture<Boolean> updateIf(@NotNull T row, @NotNull String column,
                                                       @org.jetbrains.annotations.Nullable Object expected) {
        ColumnModel target = requireColumn("updateIf", column);
        if (model.generatedId() && model.hasPlaceholderId(row)) {
            throw new IllegalArgumentException(model.type().getSimpleName()
                    + " still carries the placeholder key, so updateIf() has no row to write to.");
        }
        if (frozen) {
            return CompletableFuture.completedFuture(false);
        }
        return reported("updateIf", ordered(List.of(keyOf(row)),
                () -> storage.updateIf(model, row, target, expected)));
    }

    private ColumnModel requireColumn(String operation, String name) {
        ColumnModel column = model.byComponent(name);
        if (column == null) {
            column = model.column(name);
        }
        if (column == null || column.id()) {
            throw new IllegalArgumentException(operation + "() needs a column of " + model.table()
                    + " other than its key, and '" + name + "' is " + (column == null ? "not one" : "the key")
                    + '.');
        }
        return column;
    }

    // ------------------------------------------------------ used by Query

    CompletableFuture<List<T>> runFind(Query<T> query) {
        return reported("query", storage.select(model, query.filterColumns(), query.filterValues(),
                query.order(), query.limitValue(), query.offsetValue()));
    }

    CompletableFuture<Long> runCount(Query<T> query) {
        return reported("count", storage.count(model, query.filterColumns(), query.filterValues()));
    }

    CompletableFuture<java.math.BigDecimal> runSum(Query<T> query, String column) {
        // Checked here, on the caller's thread: a sum over a text column is a
        // bug at the call site, not a failure to log minutes later.
        ColumnModel target = model.byComponent(column);
        if (target == null) {
            target = model.column(column);
        }
        if (target == null || !target.numeric()) {
            throw new IllegalArgumentException("sum() needs a numeric column of " + model.table() + ", and '"
                    + column + "' is " + (target == null ? "not one" : "stored as "
                    + target.storedType().getSimpleName()) + '.');
        }
        return reported("sum", storage.sum(model, column, query.filterColumns(), query.filterValues()));
    }

    CompletableFuture<Integer> runDelete(Query<T> query) {
        if (frozen) {
            return CompletableFuture.completedFuture(0);
        }
        return reported("delete", storage.deleteWhere(model, query.filterColumns(), query.filterValues(),
                query.limitValue()));
    }

    @Override
    public String toString() {
        return "Repository[" + model.type().getSimpleName() + " -> " + model.table() + ']';
    }
}
