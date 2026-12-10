# Stockpiles

Virtual storage for many ids (a spawner, a generator, a machine): capped counters per item key plus
one extra counter, produced in memory and written behind, taken out by transactions that never hand
out the same item twice. Moved from ExyliaSpawners' proven storage. *Since 1.747.0.*

```java
@Table(value = "gen_storage", data = DataKind.WORLD)
public record GenRow(@Id UUID id, @Column("version") long version,
                     @Column(value = "items", length = Column.UNBOUNDED) String items,
                     @Column("xp") long xp) { }

Stockpiles stock = new Stockpiles(new RepositoryStockpileStore<>(database.repository(GenRow.class),
        r -> new StockpileRow(r.id(), r.version(), r.items(), r.xp()),
        r -> new GenRow(r.id(), r.version(), r.counts(), r.extra())), debug::warn);

stock.load().join();                                   // startup: read every row
stock.track(id);                                       // a new id
stock.add(id, Map.of("COBBLESTONE", 12L), 0, 1000, 0); // production: memory only
stock.withdraw(id, "COBBLESTONE", 64, requestId)       // transaction, answers what was taken
     .thenAccept(taken -> giveItems(player, taken));
stock.flushAll();                                      // periodic, chunk unload, shutdown
```

## API

| Call | What it does |
|---|---|
| `load()` | Reads every stored row at startup, before ids are tracked. |
| `track(id)` / `delete(id)` | Starts an empty stockpile (nothing written until it holds something) / deletes after every pending transaction. |
| `refresh(id)` (1.769.0) | Reads the stored row again after pending transactions, keeping unwritten production; for a server whose copy may be old (a player arriving from another server). |
| `view(id)`, `dirty(id)` | `StockpileView(items, extra)` copy of what it holds now (stored plus unwritten); whether anything is unwritten. |
| `add(id, items, extra, itemCap, extraCap)` | Production: adds what fits under the caps (items capped in total across keys), memory only; answers items added. |
| `deposit(id, items, extra)` | Uncapped put-back (a refund). Written behind. |
| `withdraw(id, key, amount, requestId)` | Takes up to `amount` of one key; answers how many. |
| `drain(id, keys, maxTotal, requestId)` | Takes every item of `keys` (`null`: all), at most `maxTotal`; answers a map. |
| `claimExtra(id, max, requestId)` | Takes up to `max` of the extra counter. |
| `sell(id, keys, requestId, payer)` | Drains, calls `payer` with the drained map, puts back what it did not pay for (or all on failure). |
| `flush(id)`, `flush(ids)`, `flushAll()` | Writes what production added; only dirty ids are written. |

## Contracts

- **Threads.** Safe from any thread. Answers complete on a database thread: hop to the game thread
  before touching it. Hand items over in the answer, never before.
- **Taking is a transaction.** Per-id serialized, written with compare-and-set on the row `version`
  (lost race: re-read, decide again, up to 6 attempts), answered only once written. A write that
  failed after committing is recognised and counted once. Production during a take is kept.
- **Request ids.** The same `requestId` for the same operation on the same id within 5 minutes takes
  nothing (a double click, a repeated packet). `null` skips the check (`flush`).
- **Stored format.** `StockpileRow(id, version, counts, extra)`: `counts` is a JSON object
  `{"KEY":count}` (null when empty), `extra` a long. The plugin declares its own `@Table` record, so it
  keeps its table, `DataKind` and `@Owner`; the store adapter maps record and row. Existing rows load
  unchanged (ExyliaSpawners keeps `spawner_storage` with its `items` and `xp` columns).
- **Player resets.** The row is keyed by the stockpile's id, not a player. A plugin that wants
  `/exylialib wipe` player resets adds an indexed `@Owner` column to its record and fills it when
  it creates the id; with no owner the table is skipped by player resets (see `wipes.md`).
- **The version column** of the plugin's record must be named `version`.

## Source and tests

`net.exylia.lib.stockpile` (`Stockpiles`, `StockpileStore`, `RepositoryStockpileStore`,
`StockpileRow`, `StockpileView`); tests in `StockpilesTest` (caps, replayed request ids, concurrent
takers, lost races, writes that commit after a failure, dirty-only flush, sale put-back).
