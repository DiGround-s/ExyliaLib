package net.exylia.lib.stockpile;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Where stockpile rows live. {@link RepositoryStockpileStore} over the database in a plugin; a map in
 * the tests.
 *
 * @since 1.747.0
 */
public interface StockpileStore {

    CompletableFuture<List<StockpileRow>> all();

    /** The row as the database holds it now, past every cache. */
    CompletableFuture<Optional<StockpileRow>> fresh(UUID id);

    /**
     * Writes a row that has never been stored (version 1), only while no row holds its id; answers
     * whether it did. A {@code false} is a lost race: another writer created it first.
     */
    CompletableFuture<Boolean> create(StockpileRow row);

    /** Writes the row only while the stored version is still {@code expected}; answers whether it did. */
    CompletableFuture<Boolean> compareAndSet(StockpileRow row, long expected);

    CompletableFuture<Boolean> delete(UUID id);
}
