package net.exylia.lib.stockpile;

import net.exylia.lib.database.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * {@link StockpileStore} over the ExyliaLib repository of the plugin's own record: {@code updateIf}
 * on the {@code version} column. The plugin's record keeps its table, so existing rows load as they are.
 *
 * @param <R> the plugin's {@code @Table} record
 * @since 1.747.0
 */
public final class RepositoryStockpileStore<R extends Record> implements StockpileStore {

    private final Repository<R> rows;
    private final Function<R, StockpileRow> read;
    private final Function<StockpileRow, R> write;

    /**
     * @param rows  the repository of the plugin's record (its version column is named {@code version})
     * @param read  record to row
     * @param write row to record
     */
    public RepositoryStockpileStore(Repository<R> rows, Function<R, StockpileRow> read, Function<StockpileRow, R> write) {
        this.rows = rows;
        this.read = read;
        this.write = write;
    }

    @Override
    public CompletableFuture<List<StockpileRow>> all() {
        return rows.findAll().thenApply(found -> found.stream().map(read).toList());
    }

    @Override
    public CompletableFuture<Optional<StockpileRow>> fresh(UUID id) {
        return rows.findFresh(id).thenApply(found -> found.map(read));
    }

    @Override
    public CompletableFuture<Boolean> create(StockpileRow row) {
        return rows.insertIfAbsent(write.apply(row));
    }

    @Override
    public CompletableFuture<Boolean> compareAndSet(StockpileRow row, long expected) {
        return rows.updateIf(write.apply(row), "version", expected);
    }

    @Override
    public CompletableFuture<Boolean> delete(UUID id) {
        return rows.delete(id);
    }
}
