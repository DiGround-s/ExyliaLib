package net.exylia.lib.stockpile;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Virtual storage: for every id (a spawner, a generator), capped counters per item key plus one
 * extra counter (experience in ExyliaSpawners).
 *
 * <p><b>Production</b> ({@link #add}) only touches memory; it is written behind, by {@link #flush}
 * (periodic, on chunk unload and on shutdown). <b>Taking</b> ({@link #withdraw}, {@link #drain},
 * {@link #claimExtra}, {@link #sell}) is a transaction: it runs after every earlier transaction of the
 * same id, writes the new counters with a compare-and-set on the row's version (a lost race
 * reads the row again and decides again), and only then answers what was taken. Hand the items
 * over in the answer, never before. Each taking call carries a request id: the same id a second
 * time (a double click, a repeated packet) takes nothing.
 *
 * <p>Safe from any thread. Answers complete on a database thread. Guide: {@code docs/stockpiles.md}.
 *
 * @since 1.747.0
 */
public final class Stockpiles {

    private static final int ATTEMPTS = 6;
    private static final Gson GSON = new Gson();
    private static final Type COUNTS = new TypeToken<LinkedHashMap<String, Long>>() { }.getType();

    private final StockpileStore store;
    private final Consumer<String> warn;
    private final Map<UUID, Ledger> ledgers = new ConcurrentHashMap<>();
    private final Cache<String, Boolean> requests = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(5)).maximumSize(50_000).build();
    
    /**
     * @param store where rows live
     * @param warn  receives operational warnings (lost deposits, writes that committed after a failure)
     */
    public Stockpiles(StockpileStore store, Consumer<String> warn) {
        this.store = store;
        this.warn = warn;
    }

    // ---- lifecycle ----

    /** Reads every stored row (startup), before any id is tracked. */
    public CompletableFuture<Integer> load() {
        return store.all().thenApply(rows -> {
            for (StockpileRow row : rows) {
                Ledger ledger = new Ledger(row.id());
                try {
                    ledger.adopt(row);
                } catch (IllegalStateException unreadable) {
                    // Not taken as empty: the first write would erase what it holds.
                    warn.accept("Stockpile " + row.id() + " was not loaded and its row is left as it is: "
                            + unreadable.getMessage());
                    continue;
                }
                ledgers.put(row.id(), ledger);
            }
            return rows.size();
        });
    }

    /** Starts an empty stockpile for a new id (nothing is written until it holds something). */
    public void track(UUID id) {
        ledgers.computeIfAbsent(id, Ledger::new);
    }

    /**
     * Reads the stored row again and adopts it, keeping what production added here and has not written yet.
     * For a server that may hold an old copy: another server sold or added since {@link #load} (a player
     * arriving from another server of a network). Taking stays correct without it (a stale copy loses the
     * compare-and-set and reads again); this keeps {@link #view}, the caps and the decisions made on them current.
     * Runs after every pending transaction of the id; starts tracking an id not tracked yet.
     *
     * @return what it holds after the read
     * @since 1.769.0
     */
    public CompletableFuture<StockpileView> refresh(UUID id) {
        Ledger ledger = ledgers.computeIfAbsent(id, Ledger::new);
        synchronized (ledger) {
            CompletableFuture<StockpileView> next = ledger.tail.handle((ignored, failure) -> null)
                    .thenCompose(ignored -> store.fresh(id))
                    .thenApply(found -> {
                        synchronized (ledger) {
                            if (!ledger.deleted) ledger.adopt(found.orElse(new StockpileRow(id, 0, null, 0)));
                            return ledger.view();
                        }
                    });
            ledger.tail = next;
            return next;
        }
    }

    /** Deletes a storage for good, after every pending transaction of it. */
    public CompletableFuture<Boolean> delete(UUID id) {
        Ledger ledger = ledgers.remove(id);
        if (ledger == null) return store.delete(id);
        synchronized (ledger) {
            ledger.deleted = true;
            CompletableFuture<Boolean> deleted = ledger.tail.handle((ignored, failure) -> null)
                    .thenCompose(ignored -> store.delete(id));
            ledger.tail = deleted;
            return deleted;
        }
    }

    // ---- reading ----

    /** What it holds now, or {@link StockpileView#EMPTY}. */
    public StockpileView view(UUID id) {
        Ledger ledger = ledgers.get(id);
        if (ledger == null) return StockpileView.EMPTY;
        synchronized (ledger) {
            return ledger.view();
        }
    }

    /** Whether it holds anything not yet written. */
    public boolean dirty(UUID id) {
        Ledger ledger = ledgers.get(id);
        if (ledger == null) return false;
        synchronized (ledger) {
            return ledger.hasDelta();
        }
    }

    // ---- putting in ----

    /**
     * Production: adds what fits under the caps, in memory only. Answers how many items went in;
     * the rest is lost, like loot nobody picked up.
     *
     * @param itemCap most items stored in all (every key together)
     * @param extraCap most of the extra counter stored
     */
    public long add(UUID id, Map<String, Long> items, long extra, long itemCap, long extraCap) {
        Ledger ledger = ledgers.get(id);
        if (ledger == null) return 0;
        synchronized (ledger) {
            if (ledger.deleted) return 0;
            StockpileView now = ledger.view();
            long room = Math.max(0, itemCap - now.total());
            long added = 0;
            for (Map.Entry<String, Long> item : items.entrySet()) {
                long amount = Math.min(room, Math.max(0, item.getValue()));
                if (amount == 0) continue;
                ledger.delta.merge(item.getKey(), amount, Long::sum);
                room -= amount;
                added += amount;
            }
            long extraRoom = Math.max(0, extraCap - now.extra());
            ledger.deltaExtra += Math.min(extraRoom, Math.max(0, extra));
            return added;
        }
    }

    /** Puts items and extra back with no cap: a refund after a failed hand-over or sale. Written behind. */
    public void deposit(UUID id, Map<String, Long> items, long extra) {
        Ledger ledger = ledgers.get(id);
        if (ledger == null) {
            warn.accept("Stockpile " + id + " is gone; could not put back " + items + " and " + extra + " extra.");
            return;
        }
        synchronized (ledger) {
            items.forEach((key, amount) -> {
                if (amount > 0) ledger.delta.merge(key, amount, Long::sum);
            });
            ledger.deltaExtra += Math.max(0, extra);
        }
    }

    // ---- taking out ----

    /** Takes up to {@code amount} of one item. Answers how many were taken (0 on a repeated request). */
    public CompletableFuture<Long> withdraw(UUID id, String key, long amount, String requestId) {
        return transact(id, requestId, "withdraw", view -> {
            long taken = Math.min(Math.max(0, amount), view.count(key));
            return taken == 0 ? Change.none(0L) : new Change<>(Map.of(key, taken), 0, taken);
        });
    }

    /**
     * Takes every item of the given keys ({@code null}: all of them), at most {@code maxTotal} in all
     * (what fits in an inventory). Answers what was taken, by key.
     */
    public CompletableFuture<Map<String, Long>> drain(UUID id, Set<String> keys, long maxTotal, String requestId) {
        return transact(id, requestId, "drain", view -> {
            Map<String, Long> taken = new LinkedHashMap<>();
            long left = Math.max(0, maxTotal);
            for (Map.Entry<String, Long> item : view.items().entrySet()) {
                if (left == 0) break;
                if (keys != null && !keys.contains(item.getKey())) continue;
                long amount = Math.min(left, item.getValue());
                if (amount <= 0) continue;
                taken.put(item.getKey(), amount);
                left -= amount;
            }
            return taken.isEmpty() ? Change.none(Map.of()) : new Change<>(taken, 0, Map.copyOf(taken));
        });
    }

    /** Takes up to {@code max} of the extra counter. Answers how much was taken. */
    public CompletableFuture<Long> claimExtra(UUID id, long max, String requestId) {
        return transact(id, requestId, "extra", view -> {
            long taken = Math.min(Math.max(0, max), view.extra());
            return taken == 0 ? Change.none(0L) : new Change<>(Map.of(), taken, taken);
        });
    }

    /**
     * Sells the given keys ({@code null}: everything) through {@code payer}: drained first, then
     * paid; what the payer did not pay for goes back. The payer runs once per request id, after the
     * items already left, on a database thread. A failed or {@code null} answer puts everything back.
     * Answers what was sold.
     *
     * @param payer given what was drained, answers what it did not pay for
     */
    public CompletableFuture<Map<String, Long>> sell(UUID id, Set<String> keys, String requestId,
                                                     Function<Map<String, Long>, CompletableFuture<Map<String, Long>>> payer) {
        return drain(id, keys, Long.MAX_VALUE, requestId).thenCompose(drained -> {
            if (drained.isEmpty()) return CompletableFuture.completedFuture(Map.<String, Long>of());
            CompletableFuture<Map<String, Long>> paid;
            try {
                paid = payer.apply(drained);
            } catch (RuntimeException failure) {
                paid = CompletableFuture.failedFuture(failure);
            }
            return paid.handle((unsold, failure) -> {
                Map<String, Long> back = failure != null || unsold == null ? drained : unsold;
                if (failure != null) warn.accept("Selling stockpile " + id + " failed; put back: " + failure);
                if (!back.isEmpty()) deposit(id, back, 0);
                Map<String, Long> sold = new LinkedHashMap<>();
                drained.forEach((key, amount) -> {
                    long left = amount - back.getOrDefault(key, 0L);
                    if (left > 0) sold.put(key, left);
                });
                return (Map<String, Long>) sold;
            });
        });
    }

    // ---- writing ----

    /** Writes what production added since the last write. */
    public CompletableFuture<Void> flush(UUID id) {
        return transact(id, null, "flush", view -> Change.none(null)).thenApply(ignored -> null);
    }

    /** Writes at once, at most: the database queue is shared by every plugin and refuses work past its end. */
    private static final int FLUSH_WINDOW = 500;

    public CompletableFuture<Void> flush(Collection<UUID> ids) {
        return flush(ids.stream().filter(this::dirty).toList(), 0);
    }

    private CompletableFuture<Void> flush(List<UUID> ids, int from) {
        int to = Math.min(ids.size(), from + FLUSH_WINDOW);
        CompletableFuture<Void> window = CompletableFuture.allOf(ids.subList(from, to).stream().map(this::flush)
                .toArray(CompletableFuture[]::new));
        if (to == ids.size()) return window;
        // The rest is written whether or not this window was; a failure is still the answer.
        return window.handle((ignored, failure) -> failure).thenCompose(failure -> flush(ids, to).thenCompose(
                ignored -> failure == null ? CompletableFuture.completedFuture(null) : CompletableFuture.failedFuture(failure)));
    }

    public CompletableFuture<Void> flushAll() {
        return flush(List.copyOf(ledgers.keySet()));
    }

    // ---- the transaction ----

    /** What one transaction takes out, and what it answers. */
    private record Change<R>(Map<String, Long> items, long extra, R result) {
        static <R> Change<R> none(R result) {
            return new Change<>(Map.of(), 0, result);
        }

        boolean isEmpty() {
            return items.isEmpty() && extra == 0;
        }
    }

    private <R> CompletableFuture<R> transact(UUID id, String requestId, String operation,
                                              Function<StockpileView, Change<R>> decide) {
        if (requestId != null && requests.asMap().putIfAbsent(id + ":" + operation + ":" + requestId, Boolean.TRUE) != null) {
            return CompletableFuture.completedFuture(decide.apply(StockpileView.EMPTY).result());
        }
        Ledger ledger = ledgers.get(id);
        if (ledger == null) return CompletableFuture.completedFuture(decide.apply(StockpileView.EMPTY).result());
        synchronized (ledger) {
            CompletableFuture<R> next = ledger.tail.handle((ignored, failure) -> null)
                    .thenCompose(ignored -> attempt(ledger, decide, 1));
            ledger.tail = next;
            return next;
        }
    }

    private <R> CompletableFuture<R> attempt(Ledger ledger, Function<StockpileView, Change<R>> decide, int attempt) {
        Change<R> change;
        Map<String, Long> sentDelta;
        long sentDeltaExtra;
        StockpileRow row;
        long expected;
        synchronized (ledger) {
            if (ledger.deleted) return CompletableFuture.completedFuture(decide.apply(StockpileView.EMPTY).result());
            StockpileView totals = ledger.view();
            change = decide.apply(totals);
            if (change.isEmpty() && !ledger.hasDelta()) return CompletableFuture.completedFuture(change.result());
            sentDelta = new LinkedHashMap<>(ledger.delta);
            sentDeltaExtra = ledger.deltaExtra;
            Map<String, Long> next = new LinkedHashMap<>(totals.items());
            change.items().forEach((key, amount) -> next.computeIfPresent(key, (k, held) -> held - amount > 0 ? held - amount : null));
            expected = ledger.version;
            row = new StockpileRow(ledger.id, expected + 1, encode(next), totals.extra() - change.extra());
        }
        CompletableFuture<Boolean> write;
        try {
            write = expected == 0 ? store.create(row) : store.compareAndSet(row, expected);
        } catch (RuntimeException failure) {
            write = CompletableFuture.failedFuture(failure);
        }
        return write.handle((won, failure) -> failure == null ? CompletableFuture.completedFuture(won) : landed(row, failure))
                .thenCompose(settled -> settled).thenCompose(won -> {
            if (won) {
                synchronized (ledger) {
                    ledger.adopt(row);
                    sentDelta.forEach((key, amount) -> ledger.delta.computeIfPresent(key,
                            (k, held) -> held - amount > 0 ? held - amount : null));
                    ledger.deltaExtra -= sentDeltaExtra;
                }
                return CompletableFuture.completedFuture(change.result());
            }
            if (attempt >= ATTEMPTS) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                        "Stockpile " + ledger.id + " kept changing under " + ATTEMPTS + " attempts"));
            }
            // Another writer got there first: read what it stored and decide again on that.
            return store.fresh(ledger.id).thenCompose(found -> {
                synchronized (ledger) {
                    ledger.adopt(found.orElse(new StockpileRow(ledger.id, 0, null, 0)));
                }
                return attempt(ledger, decide, attempt + 1);
            });
        });
    }

    /**
     * A write that failed (a timeout, a dropped connection) may still have committed. The row as the
     * database holds it decides: exactly what was sent, at its version, is a won write; anything else
     * fails as before.
     */
    private CompletableFuture<Boolean> landed(StockpileRow sent, Throwable failure) {
        return store.fresh(sent.id()).handle((found, unread) -> {
            if (unread == null && found.isPresent() && same(found.get(), sent)) {
                warn.accept("A write of stockpile " + sent.id() + " reported a failure but had committed; counted once.");
                return true;
            }
            throw failure instanceof java.util.concurrent.CompletionException completion
                    ? completion : new java.util.concurrent.CompletionException(failure);
        });
    }

    static boolean same(StockpileRow stored, StockpileRow sent) {
        return stored.version() == sent.version() && stored.extra() == sent.extra()
                && decode(stored.counts()).equals(decode(sent.counts()));
    }

    static String encode(Map<String, Long> items) {
        return items.isEmpty() ? null : GSON.toJson(items);
    }

    static Map<String, Long> decode(String stored) {
        if (stored == null || stored.isBlank()) return new LinkedHashMap<>();
        try {
            Map<String, Long> read = GSON.fromJson(stored, COUNTS);
            return read == null ? new LinkedHashMap<>() : read;
        } catch (RuntimeException unreadable) {
            throw new IllegalStateException("its stored counts cannot be read", unreadable);
        }
    }

    /** One stockpile's counters: what the database holds (base) and what production added since (delta). */
    private static final class Ledger {
        final UUID id;
        Map<String, Long> base = new LinkedHashMap<>();
        long baseExtra;
        /** The stored row's version; 0 while nothing was ever written. */
        long version;
        final Map<String, Long> delta = new LinkedHashMap<>();
        long deltaExtra;
        CompletableFuture<?> tail = CompletableFuture.completedFuture(null);
        boolean deleted;

        Ledger(UUID id) {
            this.id = id;
        }

        void adopt(StockpileRow row) {
            base = decode(row.counts());
            baseExtra = row.extra();
            version = row.version();
        }

        boolean hasDelta() {
            return !delta.isEmpty() || deltaExtra != 0;
        }

        StockpileView view() {
            Map<String, Long> items = new LinkedHashMap<>(base);
            delta.forEach((key, amount) -> items.merge(key, amount, Long::sum));
            return new StockpileView(items, baseExtra + deltaExtra);
        }
    }
}
