package net.exylia.lib.stockpile;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StockpilesTest {

    /** A database in a map, answering on its own threads like the real one, with compare-and-set on the version. */
    static class MemoryStore implements StockpileStore {
        final Map<UUID, StockpileRow> rows = new ConcurrentHashMap<>();
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger lostRaces = new AtomicInteger();
        /** The next writes commit, then answer a failure (a timeout after the commit). */
        final AtomicInteger failAfterCommit = new AtomicInteger();

        private CompletableFuture<Boolean> answer(boolean won) {
            return won && failAfterCommit.getAndUpdate(n -> Math.max(0, n - 1)) > 0
                    ? CompletableFuture.failedFuture(new IllegalStateException("timed out"))
                    : CompletableFuture.completedFuture(won);
        }

        @Override
        public CompletableFuture<List<StockpileRow>> all() {
            return CompletableFuture.supplyAsync(() -> new ArrayList<>(rows.values()), pool);
        }

        @Override
        public CompletableFuture<Optional<StockpileRow>> fresh(UUID id) {
            return CompletableFuture.supplyAsync(() -> Optional.ofNullable(rows.get(id)), pool);
        }

        @Override
        public CompletableFuture<Boolean> create(StockpileRow row) {
            return CompletableFuture.supplyAsync(() -> {
                synchronized (rows) {
                    boolean won = rows.putIfAbsent(row.id(), row) == null;
                    if (!won) lostRaces.incrementAndGet();
                    return won;
                }
            }, pool).thenCompose(this::answer);
        }

        @Override
        public CompletableFuture<Boolean> compareAndSet(StockpileRow row, long expected) {
            return CompletableFuture.supplyAsync(() -> {
                synchronized (rows) {
                    StockpileRow stored = rows.get(row.id());
                    if (stored == null || stored.version() != expected) {
                        lostRaces.incrementAndGet();
                        return false;
                    }
                    rows.put(row.id(), row);
                    return true;
                }
            }, pool).thenCompose(this::answer);
        }

        @Override
        public CompletableFuture<Boolean> delete(UUID id) {
            return CompletableFuture.supplyAsync(() -> rows.remove(id) != null, pool);
        }

        /** Another server writing the row behind our back. */
        void external(UUID id, Map<String, Long> items, long xp) {
            synchronized (rows) {
                StockpileRow stored = rows.get(id);
                long version = stored == null ? 0 : stored.version();
                rows.put(id, new StockpileRow(id, version + 1, Stockpiles.encode(items), xp));
            }
        }

        Map<String, Long> stored(UUID id) {
            StockpileRow row = rows.get(id);
            return row == null ? Map.of() : Stockpiles.decode(row.counts());
        }
    }

    private final MemoryStore store = new MemoryStore();
    private final List<String> warnings = new ArrayList<>();
    private final Stockpiles storage = new Stockpiles(store, warnings::add);
    private final UUID id = UUID.randomUUID();

    private void fill(long flesh, long xp) {
        storage.track(id);
        storage.add(id, Map.of("ROTTEN_FLESH", flesh), xp, Long.MAX_VALUE, Long.MAX_VALUE);
    }

    @Test
    void unreadableCountsAreNeverOverwritten() {
        StockpileRow broken = new StockpileRow(id, 3, "{\"BONE\":7", 5);
        store.rows.put(id, broken);

        storage.load().join();
        assertEquals(1, warnings.size());
        fill(4, 0);
        assertTrue(storage.flush(id).handle((ignored, failure) -> failure != null).join());
        assertEquals(broken, store.rows.get(id));
    }

    @Test
    void aFlushOfManyWritesThemAll() {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 1201; i++) {
            UUID one = UUID.randomUUID();
            ids.add(one);
            storage.track(one);
            storage.add(one, Map.of("BONE", 1L), 0, 10, 10);
        }
        store.rows.put(ids.getFirst(), new StockpileRow(ids.getFirst(), 1, "broken", 0));

        assertTrue(storage.flushAll().handle((ignored, failure) -> failure != null).join());
        assertEquals(1200, ids.stream().skip(1).filter(one -> store.stored(one).getOrDefault("BONE", 0L) == 1L).count());
    }

    @Test
    void productionIsCappedAndWrittenBehind() {
        storage.track(id);
        long added = storage.add(id, Map.of("BONE", 70L, "ARROW", 70L), 500, 100, 300);
        assertEquals(100, added);
        assertEquals(100, storage.view(id).total());
        assertEquals(300, storage.view(id).extra());
        assertTrue(storage.dirty(id));
        assertTrue(store.rows.isEmpty(), "nothing written until a flush");
        storage.flush(id).join();
        assertFalse(storage.dirty(id));
        assertEquals(100, store.stored(id).values().stream().mapToLong(Long::longValue).sum());
        assertEquals(1, store.rows.get(id).version());
        assertEquals(0, storage.add(id, Map.of("BONE", 1L), 0, 100, 300), "full storage takes nothing");
    }

    @Test
    void withdrawTakesWhatIsThereAndWritesFirst() {
        fill(50, 0);
        assertEquals(30, storage.withdraw(id, "ROTTEN_FLESH", 30, "a").join());
        assertEquals(20, store.stored(id).get("ROTTEN_FLESH"), "durable before the answer");
        assertEquals(20, storage.withdraw(id, "ROTTEN_FLESH", 999, "b").join());
        assertEquals(0, storage.withdraw(id, "ROTTEN_FLESH", 1, "c").join());
        assertEquals(0, storage.view(id).total());
        assertEquals(0, storage.withdraw(id, "DIAMOND", 1, "d").join());
    }

    @Test
    void aRepeatedRequestTakesNothing() {
        fill(50, 100);
        assertEquals(10, storage.withdraw(id, "ROTTEN_FLESH", 10, "click-1").join());
        assertEquals(0, storage.withdraw(id, "ROTTEN_FLESH", 10, "click-1").join());
        assertEquals(40, storage.view(id).total());
        assertEquals(100, storage.claimExtra(id, 1000, "click-1").join(), "another operation, its own id space");
        assertEquals(0, storage.claimExtra(id, 1000, "click-1").join());
    }

    @Test
    void concurrentTakersNeverTakeMoreThanStored() throws Exception {
        fill(1_000, 0);
        storage.flush(id).join();
        List<CompletableFuture<Long>> takes = new ArrayList<>();
        ExecutorService clickers = Executors.newFixedThreadPool(8);
        for (int i = 0; i < 400; i++) {
            String request = "r" + i;
            takes.add(CompletableFuture.supplyAsync(() -> storage.withdraw(id, "ROTTEN_FLESH", 7, request), clickers)
                    .thenCompose(future -> future));
        }
        long taken = 0;
        for (CompletableFuture<Long> take : takes) taken += take.join();
        clickers.shutdown();
        assertEquals(1_000, taken);
        assertEquals(0, storage.view(id).total());
        assertTrue(store.stored(id).isEmpty());
    }

    @Test
    void aFailedWriteThatCommittedCountsOnce() {
        fill(100, 0);
        store.failAfterCommit.set(1);
        storage.flush(id).join();
        assertEquals(1, store.rows.get(id).version());
        assertFalse(storage.dirty(id), "the committed production is not written again");
        storage.flush(id).join();
        assertEquals(100, store.stored(id).get("ROTTEN_FLESH"));

        store.failAfterCommit.set(1);
        assertEquals(30, storage.withdraw(id, "ROTTEN_FLESH", 30, "late").join());
        assertEquals(70, storage.view(id).total());
        assertEquals(70, store.stored(id).get("ROTTEN_FLESH"));
        assertEquals(2, store.rows.get(id).version());
    }

    @Test
    void aFailedWriteThatDidNotCommitStillFails() {
        fill(10, 0);
        Stockpiles broken = new Stockpiles(new MemoryStore() {
            @Override
            public CompletableFuture<Boolean> create(StockpileRow row) {
                return CompletableFuture.failedFuture(new IllegalStateException("down"));
            }
        }, warnings::add);
        broken.track(id);
        broken.add(id, Map.of("BONE", 5L), 0, Long.MAX_VALUE, Long.MAX_VALUE);
        assertTrue(broken.flush(id).handle((ok, failure) -> failure != null).join());
        assertTrue(broken.dirty(id), "nothing landed: the production is still to write");
    }

    @Test
    void aFirstWriteNeverOverwritesARowAnotherServerCreated() {
        // Two servers both think the storage was never written (version 0).
        Stockpiles other = new Stockpiles(store, warnings::add);
        other.track(id);
        other.add(id, Map.of("BONE", 10L), 0, Long.MAX_VALUE, Long.MAX_VALUE);
        other.flush(id).join();
        storage.track(id);
        storage.add(id, Map.of("BONE", 5L), 0, Long.MAX_VALUE, Long.MAX_VALUE);
        storage.flush(id).join();
        assertEquals(15, store.stored(id).get("BONE"), "the loser re-read the row and added to it");
        assertEquals(2, store.rows.get(id).version());
        assertTrue(store.lostRaces.get() >= 1);
    }

    @Test
    void refreshAdoptsAnotherServersWriteAndKeepsUnwrittenProduction() {
        fill(100, 0);
        storage.flush(id).join();
        store.external(id, Map.of("ROTTEN_FLESH", 10L), 0); // sold elsewhere
        storage.add(id, Map.of("BONE", 3L), 0, Long.MAX_VALUE, Long.MAX_VALUE);
        assertEquals(103, storage.view(id).total(), "stale until refreshed");
        assertEquals(13, storage.refresh(id).join().total());
        storage.flush(id).join();
        assertEquals(10, store.stored(id).get("ROTTEN_FLESH"));
        assertEquals(3, store.stored(id).get("BONE"));
        assertTrue(store.lostRaces.get() == 0, "the write went through first time");
    }

    @Test
    void aLostRaceReadsAgainAndDecidesOnTheNewRow() {
        fill(100, 0);
        storage.flush(id).join();
        // Another server sold 90 of them: our memory still says 100.
        store.external(id, Map.of("ROTTEN_FLESH", 10L), 0);
        assertEquals(10, storage.withdraw(id, "ROTTEN_FLESH", 100, "x").join(), "only what is really there");
        assertTrue(store.lostRaces.get() >= 1);
        assertEquals(0, storage.view(id).total());
    }

    @Test
    void productionDuringATakeIsKept() {
        fill(10, 0);
        CompletableFuture<Long> take = storage.withdraw(id, "ROTTEN_FLESH", 10, "t");
        storage.add(id, Map.of("ROTTEN_FLESH", 5L), 0, Long.MAX_VALUE, Long.MAX_VALUE);
        take.join();
        storage.flush(id).join();
        assertEquals(5, storage.view(id).total());
        assertEquals(5, store.stored(id).get("ROTTEN_FLESH"));
    }

    @Test
    void drainRespectsKeysAndRoom() {
        storage.track(id);
        storage.add(id, Map.of("BONE", 100L, "ARROW", 100L, "STRING", 5L), 0, Long.MAX_VALUE, Long.MAX_VALUE);
        Map<String, Long> some = storage.drain(id, Set.of("BONE", "STRING"), 64, "d1").join();
        assertEquals(64, some.values().stream().mapToLong(Long::longValue).sum());
        assertFalse(some.containsKey("ARROW"));
        Map<String, Long> rest = storage.drain(id, null, Long.MAX_VALUE, "d2").join();
        assertEquals(141, rest.values().stream().mapToLong(Long::longValue).sum());
        assertEquals(0, storage.view(id).total());
    }

    @Test
    void sellingPutsBackWhatWasNotPaidFor() {
        fill(100, 0);
        storage.add(id, Map.of("BONE", 20L), 0, Long.MAX_VALUE, Long.MAX_VALUE);
        Map<String, Long> sold = storage.sell(id, null, "s1", items -> {
            Map<String, Long> unsold = new HashMap<>(items);
            unsold.remove("ROTTEN_FLESH");
            return CompletableFuture.completedFuture(unsold);
        }).join();
        assertEquals(Map.of("ROTTEN_FLESH", 100L), sold);
        assertEquals(Map.of("BONE", 20L), storage.view(id).items());

        assertTrue(storage.sell(id, null, "s2", items -> CompletableFuture.failedFuture(new IllegalStateException("economy down")))
                .join().isEmpty());
        assertEquals(20, storage.view(id).total(), "a failed payment puts everything back");
        assertEquals(0, storage.sell(id, null, "s2", items -> CompletableFuture.completedFuture(Map.of())).join().size(),
                "a repeated sale sells nothing");
    }

    @Test
    void flushWritesOnlyWhatIsDirty() {
        UUID clean = UUID.randomUUID();
        fill(10, 0);
        storage.track(clean);
        storage.flush(List.of(id, clean)).join();
        assertEquals(1, store.rows.size(), "an untouched stockpile writes nothing");
        storage.flush(List.of(id, clean)).join();
        assertEquals(1, store.rows.get(id).version(), "nothing new, no second write");
    }

    @Test
    void startupReadsStoredRowsAndDeleteRemovesThem() {
        store.rows.put(id, new StockpileRow(id, 7, Stockpiles.encode(Map.of("BONE", 3L)), 9));
        Stockpiles restarted = new Stockpiles(store, warnings::add);
        assertEquals(1, restarted.load().join());
        assertEquals(3, restarted.view(id).count("BONE"));
        assertEquals(9, restarted.view(id).extra());
        assertEquals(3, restarted.withdraw(id, "BONE", 3, "w").join());
        assertEquals(8, store.rows.get(id).version());
        restarted.delete(id).join();
        assertTrue(store.rows.isEmpty());
        assertEquals(StockpileView.EMPTY, restarted.view(id));
    }
}
