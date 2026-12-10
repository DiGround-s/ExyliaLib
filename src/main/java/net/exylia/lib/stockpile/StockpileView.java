package net.exylia.lib.stockpile;

import java.util.Map;

/**
 * What a storage holds right now, stored and not yet written alike. A copy: reading it never
 * changes anything, so a menu can hand it to a {@code Supplier} row.
 *
 * @param items item key to count, in the order items first appeared
 * @param extra the second counter (experience in ExyliaSpawners); 0 when a plugin has none
 * @since 1.747.0
 */
public record StockpileView(Map<String, Long> items, long extra) {

    public static final StockpileView EMPTY = new StockpileView(Map.of(), 0);

    public long total() {
        long total = 0;
        for (long count : items.values()) total += count;
        return total;
    }

    public long count(String key) {
        return items.getOrDefault(key, 0L);
    }
}
