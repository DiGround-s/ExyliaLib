package net.exylia.lib.stockpile;

import java.util.UUID;

/**
 * One stockpile as stored. Every write is a compare-and-set on {@code version}: a writer that read
 * an older version loses and reads again, so two writers never both take the same items.
 *
 * <p>A plugin declares its own {@code @Table} record (its table name, {@code DataKind} and
 * {@code @Owner}) and converts it to and from this one in {@link RepositoryStockpileStore}.
 *
 * @param id      the stockpile's id (a spawner, a generator, a player...)
 * @param version row version, 0 while nothing was ever written
 * @param counts  JSON object of item key (a material name or a {@code bytes:} snapshot) to count;
 *                {@code null} when empty
 * @param extra   the second counter (experience in ExyliaSpawners)
 * @since 1.747.0
 */
public record StockpileRow(UUID id, long version, String counts, long extra) {
}
