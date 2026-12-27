# Database

Records stored in a database, configured by the plugin that owns them.

```java
@Table("practice_player_stats")
public record PlayerStats(
        @Id UUID uuid,
        @Column int elo,
        @Column int kills,
        @Indexed @Column(value = "kit_id", length = 64) String kitId) {
}

private Repository<PlayerStats> stats;

@Override
public void onEnable() {
    stats = Databases.of(this).repository(PlayerStats.class);
}

// later, anywhere
stats.find(player.getUniqueId()).thenAccept(found ->
        tasks.runAtEntity(player, () -> found.ifPresent(this::show)));
```

That is the whole setup. No connection, no credentials, no schema: the table is
created from the record, and the engine is whatever the consumer's
`plugins/<Plugin>/database.yml` says.

## One client per datasource

Each consumer plugin owns `database.yml`; ExyliaLib owns the client it needs.
The default embedded H2 file is therefore `plugins/<Plugin>/database/h2`, so two
plugins that leave their files alone never share data by accident.

ExyliaLib resolves every setting that affects a connection and shares exactly
one SQL/Mongo client among plugins whose resolved settings are identical. This
avoids duplicate pools when plugins intentionally point at the same datasource.
Different settings, including credentials, pool size, URL properties, or an H2
file path, are separate targets. Credentials are used for matching but are never
printed in logs or diagnostics.

**H2 is the default and the fallback.** A file next to the consumer plugin: no daemon, no
credentials, nothing to install. It is never YAML — a YAML "database" cannot
index, cannot sort, cannot count without reading everything, and rewrites the
whole file to change one row.

## What a record may hold

| Java | Stored as | Notes |
| --- | --- | --- |
| `int`, `long`, `double`, `float`, `short`, `byte`, `boolean` | the engine's own type | so `ORDER BY` is numeric |
| `String` | `VARCHAR(n)`, or the largest text type for `Column.UNBOUNDED` | |
| `UUID` | `VARCHAR(36)` | matches every row already stored |
| `BigDecimal` | `DECIMAL(38,10)` | for money; a `double` cannot hold a balance |
| enum | its **name** | never the ordinal |
| `ItemStack`, `ItemStack[]` | Base64, Bukkit's own versioned format | |
| `Location` | `world,x,y,z,yaw,pitch` | |
| `ExyliaLocation` | text | `server,world,x,y,z,yaw,pitch`; reads a six-part `Location` row too, as a place on this server. *Since 1.109.0.* |
| `List<X>` | a JSON array | `X` needs a codec or be a plain value |
| anything else | whatever a registered `Codec` says | |

An unsupported type is a **registration error**, at enable, naming the
component. It is never a column that quietly stores `toString()`.

```java
Databases.codec(MyThing.class, Codec.of(MyThing::pack, MyThing::unpack));
```

### A JSON array of objects in a text column: `Beans` (since 1.266.0)

A list column holds a JSON array of encoded strings. Rows written by
ExyliaCommons-era plugins hold an array of *objects* instead (mine blocks and
levels, power-up zones). `Beans.encode(list)` writes that shape (`null` for an
empty list) and `Beans.decode(stored, Type.class)` reads it back, empty on
anything unreadable. Nested `LootEntry` and `EffectEntry` values go through
their own codecs.


## Everything is a future

There is no synchronous form of anything, on purpose. A database call takes as
long as the database takes, and the one thread that must never wait for it is
the one running the game. ExyliaCommons offered both, and the ecosystem is full
of blocking calls made from an event handler because the blocking method existed
and was one word shorter.

Come back to the game with `Tasks`, as everywhere else:

```java
stats.find(id).thenAccept(found ->
        tasks.runAtEntity(player, () -> show(found)));
```

## Reading

```java
stats.find(uuid);                       // one row by id
stats.findAll();                        // every row — fine for arenas, not for players
stats.findFresh(uuid);                  // the same, past every cache (1.319.0)
stats.exists(uuid);
stats.count();

stats.where("kit_id", "boxing")         // filter
     .orderByDescending("elo")          // sort
     .limit(10)                         // and stop
     .find();

stats.where("kit_id", "boxing").count();   // counted in the database, nothing read
balances.where("currency", "coins").sum("amount");   // added up in the database (since 1.183.0)
```

`sum` takes a numeric column and answers a `BigDecimal`, zero when nothing
matches. It is one `SUM` on SQL and one `$group` on MongoDB, so a total over every
player is one number rather than every row read and added — or paged, which
counts a value that moved between pages twice. Order, limit and skip do not
apply to it. A column that is not stored as a number is refused on the calling
thread, like any other mistake in code.

Filters are equalities, which is what all forty-nine existing lookups in the
ecosystem are. Anything richer belongs in the plugin: a repository that grows an
expression tree has become an ORM.

## Writing

```java
stats.save(row);            // insert or update, one round trip
stats.saveAll(rows);        // batched — about 8x faster on MySQL
stats.delete(uuid);

stats.where("played_at", cutoff).delete();   // deleted in the database
```

`save` completes when the row is **durable**. There is no flush interval:
Commons buffered writes for thirty seconds by default, so a crash discarded half
a minute of every player's progress on the whole server. Ignore the future if
you do not care; wait for it before telling a player their purchase worked.

Writes to the same row land in the order they were made (since 1.311.4):
`save`, `saveAll`, `update`, `updateIf` and `delete` on one key wait for the
previous write to that key, so a later save is never overtaken by an earlier
one. Writes to different rows still run in parallel. A filtered delete
(`where(...).delete()`) is not ordered with them; chain what must come after it:
`rows.where(...).delete().thenCompose(gone -> rows.save(row))`.

### Counters and claims several servers write (since 1.163.0)

A `find`, a change in memory and a `save` lose whichever of two servers writes
first. These two do the arithmetic and the check inside the database:

```java
// one more kill, from any server; creates the row the first time
kills.increment(new PlayerKills(uuid, 1), "kills");

// claimed only if still unclaimed: exactly one caller is answered true
votes.updateIf(vote.withClaimed(true), "claimed", false).thenAccept(won -> {
    if (won) pay(player);
});
```

- **`increment(row, column)`** adds the row's value of an `int` or `long` column
  to the stored one, and stores the row as it is when there is none. The other
  columns of an existing row are not touched. A generated key is refused: there
  is no key to create the row under.
- **`updateIf(row, column, expected)`** writes the whole row only while `column`
  still holds `expected` (`null` compares as absent), and answers whether it
  did. It never creates a row. Compare something exact — a number, a bounded
  string, a boolean, a UUID.
- **`insertIfAbsent(row)`** (1.438.0) creates the row under its own key only
  when none holds it, and answers whether it did; an existing row is left as it
  was. The first write of a versioned row goes here, every later one through
  `updateIf`, so two servers writing version 1 at once cannot both win. SQL runs
  a plain `INSERT` and reads a duplicate key (`23505`, or `23000`/1062 on
  MySQL and MariaDB) as losing; Mongo an `insertOne`. A generated key is
  refused (use `insert`).
- **One statement on every engine.** SQL runs `UPDATE ... SET c = c + ?` under
  the row lock and inserts on a miss; an insert that loses to another server
  adds to the winner's row. The condition of `updateIf` sits in the `UPDATE`'s
  `WHERE`. Mongo uses `$inc` with `$setOnInsert`, and `replaceOne` with the
  condition in its filter.
- **The cache follows.** An increment drops the cached row, a won `updateIf`
  or `insertIfAbsent` caches the row it wrote, and a lost one drops the stale copy it most likely
  compared against.

### Several tables in one transaction: `atomic()` (since 1.663.0)

```java
database.atomic()
        .updateIf(accounts, paid, "version", read.version())   // no match: nothing lands
        .insert(ledger, new LedgerRow(operationId, ...))        // key taken: nothing lands
        .save(audit, entry)
        .commit()                                               // true: all landed
        .thenAccept(landed -> ...);
```

The writes of one plugin's database land together or not at all. `commit`
answers `false`, with nothing written, when an `updateIf` matched no row, an
`insert` found its key taken, or the engine broke a deadlock by rolling this
transaction back: read again and retry. A failed future means the outcome is
unknown (the answer to the commit was lost): put a unique key in the unit, such
as an operation id in a ledger table, and asking again is safe. H2, MySQL,
MariaDB and Postgres run it as one transaction; MongoDB as a multi-document
transaction, which needs a replica set or a sharded cluster. A standalone
MongoDB server has none: the first unit finds that out, logs one warning, and
from then on writes each unit's steps one after another, as plugins did before
`atomic()`. There a step that fails after earlier ones landed fails the future,
and a crash between two steps leaves the earlier ones written; a single-node
replica set is enough to close that. A cached table's
rows are dropped from the cache after the unit, landed or not.

Since 1.801.0 a unit can also take a row: `delete(repository, row)` deletes the
row with that record's key, and a row that is not there fails the unit (`false`,
nothing written), so of two units taking the same queued row only one commits.
An `insert` into a table with a generated key (`@Id(generated = true)`) gets a
new key from the engine, as `Repository#insert` does; before 1.801.0 it wrote
the record's placeholder key.

### Locks across servers (since 1.163.0)

`RowLocks` holds a key for one server at a time, and a crash cannot leave it held:

```java
RowLocks locks = RowLocks.of(database, "auctions");

locks.hold(auction.id(), () -> auctions.findFresh(auction.id()).thenCompose(this::bid))
     .thenAccept(done -> { if (done.isEmpty()) busy(player); });
```

- **`hold(key, work)`** takes the lock, runs the work and gives the lock back
  however the work ends, a failed future or a thrown exception included. It
  answers what the work answered, or empty without running it when another
  server held the key for every attempt — 12 tries 150ms apart by default,
  `attempts(n, retry)`.
- **A lock is a lease**: one row in `exylia_row_locks` holding `namespace:key`,
  the holder, an expiry and a version. Taking and giving back are an `updateIf`
  on the version. A holder that crashed lets its lease run out — 30 seconds by
  default, `lease(duration)` — and the next caller takes it over. A missing row
  is created with a zero `increment`, so a restarting server never overwrites a
  lock another server holds.
- **The lease is a promise about time.** Keep it well above the longest the
  work takes plus the clock drift between servers, or a slow hold can be taken
  over while it still runs.
- **`holdRenewing(key, lease -> work)`** (since 1.167.0) is for holds that last
  as long as a player keeps something open. The lease stays short and is
  renewed every third of it while the work is pending, so a crashed server's
  lock is free one short lease later. Every renewal is a compare-and-set on the
  version, so it fails once another server took the lock over;
  `lease.lost()` completes then, or when the database has not answered a
  renewal before the lease would run out. The work is not interrupted — it
  listens to `lost()` and ends itself. `lease.renew()` extends it right now
  and answers whether it is still held. Renewals stop when the work's future
  completes and the lock is given back.

```java
locks.lease(Duration.ofSeconds(60)).holdRenewing(vault.id(), lease -> {
    CompletableFuture<Void> closed = openWindow(player, vault);
    lease.lost().thenRun(() -> saveAndClose(player, vault));   // database or scheduler thread
    return closed;
});
```

- Holds for the same key on one server queue behind each other before they
  reach the database, and the queue is forgotten when it empties.
- The work runs on the database callback thread; hop through `Tasks` before
  touching the game.
- **Read the row with `findFresh` inside a hold** (since 1.319.0). `find` may
  answer from this server's memory, and another server's write reaches that
  copy only when its invalidation message arrives — which can be after this
  server took the lock the writer just gave back. `findFresh(id)` goes to the
  database past every cache and replaces the local copy with what it read.
- **`write(rows, id, change, same[, stored])`** (since 1.354.0) is the usual
  shape of a hold: it reads the row with `findFresh`, stores what `change`
  answers (the same row writes nothing, `null` declines) and runs `stored`
  before the lock is given back. A save that fails is read back while the lock
  is still held: a row holding what was written proves it landed, one holding
  what was read proves it did not, and anything else completes with
  `WriteUnknownException` — refund nothing and pay nothing for that one.
  The id may be any id the repository takes (a `UUID` since 1.425.0); the key
  locked is its `toString()`.
  `same` must tell the row read from the row written (a balance, a stamp).

```java
locks.write(accounts, id, account -> account.withBalance(account.balance().add(amount)), Account::sameBalance)
     .thenAccept(stored -> stored.ifPresentOrElse(this::deposited, this::busy));
```
- `forget(key)` deletes the row — only from inside the last hold on something
  that is gone for good.

### Player sessions across servers (since 1.785.0)

`PlayerSessions` keeps one server at a time on a player's rows: a renewing
`RowLocks` lease per player, taken before the join reads and given back once
the quit write landed. A player who switches servers is read by the next one
only after the previous server's last write; a quick rejoin here waits for
this server's own write. A crashed server's lease runs out on its own.

```java
sessions = PlayerSessions.of(database, "prison-players")
        .onLost(id -> kick(id));                       // another server took over; any thread

// AsyncPlayerPreLoginEvent: blocks that thread only
if (!sessions.begin(id, () -> players.load(id)).join()) event.disallow(...);
// PlayerQuitEvent: released once the save completes, failed or not
sessions.end(id, players.save(id));
// before every write of the player's rows
if (!sessions.holds(id)) return;
// onDisable, after the last saves
sessions.endAll();
```

- `begin` answers `false` and loads nothing when another server kept the
  lease for the whole wait, the database was unreachable, the player left
  first or the load failed. A plugin that would rather read anyway passes a
  load that does nothing and reads itself after the answer.
- Lease 20 seconds (`lease`), renewed every third of it; joins wait up to 30
  seconds (`waitAtMost`). Keep the wait above the lease so a join always
  outlasts a crashed holder.
- A second `begin` for a player whose quit never came ends the first one.
- Lifted from ExyliaGensCore and ExyliaJobs. Test: `database/PlayerSessionsTest`.

## Keys the database hands out

Most tables key a row by something it already is — a player's `UUID`, a kit's
id — and those need nothing beyond `@Id`. A row that has no natural key asks the
database for one:

```java
@Table("shield_design_library")
public record Design(
        @Id(generated = true) long id,
        @Column("owner_uuid") UUID owner,
        @Column("design_json") String json) {
}

// The zero is a placeholder. The database picks the real one.
long id = designs.insert(new Design(0L, owner, json)).join();

// Or keep the whole row, carrying its new key:
Design stored = designs.insertReturning(new Design(0L, owner, json)).join();
```

The key component must be `long`, `Long`, `int` or `Integer` — every engine
counts in integers, and a generated `UUID` would be invented by the library
rather than the database, so two servers would each invent their own.

`insert` always creates a row; it never updates one. A record that came back
from a read is written with `update`:

```java
Design published = designs.find(id).join().orElseThrow();
designs.update(published.withOneMoreUse()).join();
```

`update` never creates a row either. A key that matches nothing changes
nothing, which is the honest outcome for a design somebody deleted while it was
open on a screen — creating it would give it a different key from the one the
caller is holding.

The three refuse each other's records rather than guessing. `save` is an upsert
and needs to be told which row to merge with, so it is not for a generated key
at all: on a placeholder it would merge onto whichever row holds id 0. `insert`
on a record that brought its own key has nothing to hand out, and `update` on a
record still carrying the placeholder has no row to write to.

`saveAll` refuses a generated key outright, because a batch cannot answer with
the keys it was given — a caller would have stored a hundred rows nothing can
refer to.

The key comes back from the same statement that wrote the row
(`getGeneratedKeys`). Reading it afterwards with `SELECT MAX(id)` or
`LAST_INSERT_ID()` is the classic version of this bug: the pool hands out a
different connection, and on a table two servers write to the number belongs to
whoever inserted last.

Each engine spells the column its own way — `AUTO_INCREMENT` on H2, MySQL and
MariaDB, `GENERATED BY DEFAULT AS IDENTITY` on Postgres — and MongoDB, which has
no counter at all, keeps one per table in an `exylia_sequences` collection
advanced with an atomic `$inc`. All four are safe with several servers on one
database, and none of them reuses the key of a deleted row: anything that stored
the old id would otherwise start pointing at somebody else's.

## Indexes

Without one, a database answers a query by reading every row. Invisible on a
test server with forty rows; the entire cost on a live one with four hundred
thousand.

```java
@Indexed @Column("player_uuid") UUID playerUuid     // looked up by
```

For a leaderboard, one column is not enough:

```java
@Table("practice_player_stats")
@Index(columns = {"kit_id", "elo"}, descending = {"elo"})
@Index(columns = {"kit_id", "wins"}, descending = {"wins"})
public record PlayerStats(...) { }
```

`(kit_id, elo DESC)` is already in the answer's order, so the database reads ten
rows and stops however many players the kit has. Two separate single-column
indexes are **not** the same thing and do not help: a database uses one of them.

A query that filters or sorts on a column no index covers is **reported once** in
the console. A missing index is invisible until the table is large, which is the
one bug this module exists to prevent.

## Engines

`h2`, `mysql`, `mariadb`, `postgresql`, `mongodb`. Each is used the way it
should be rather than through a lowest common denominator:

| | |
| --- | --- |
| H2 | `MERGE INTO ... KEY (...)`; embedded, small pool, no network |
| MySQL | `INSERT ... AS new ON DUPLICATE KEY UPDATE`, `rewriteBatchedStatements` |
| MariaDB | `ON DUPLICATE KEY UPDATE ... VALUES(col)` — it **cannot parse** MySQL's `AS new` |
| PostgreSQL | `ON CONFLICT (pk) DO UPDATE`, `reWriteBatchedInserts` |
| MongoDB | real BSON types, `replaceOne` upsert, `bulkWrite`, compound indexes |

`type: mysql` against a MariaDB server is fine. The name picks the driver and
the URL, and connector-j connects to MariaDB happily; the engine that answers
is then asked what it is on the first connection, and the upsert form follows
the answer rather than the config file. The same check covers a MySQL server
older than 8.0.20, which cannot parse the row alias either.

Some of the differences are traps rather than preferences, and each one is a
test:

- `FLOAT` is 4 bytes on MySQL and 8 everywhere else, so a `double` written to
  one truncates **on MySQL only**. `REAL` and `DOUBLE PRECISION` are emitted.
- MySQL rejects `CREATE INDEX IF NOT EXISTS`; the other three accept it.
- MySQL rejects `OFFSET ... FETCH`; Postgres rejects `LIMIT ?,?`.
- An indexed `VARCHAR` above 768 characters errors on MySQL and silently becomes
  a prefix index on MariaDB — where a `UNIQUE` constraint then stops enforcing
  uniqueness on the full value.
- H2 uppercases unquoted identifiers, Postgres lowercases them. Everything is
  quoted lowercase, so one name works on all five.
- H2 throws at connect if `AUTO_SERVER=TRUE` meets `DB_CLOSE_ON_EXIT=FALSE`.
  The library sets the second one, and leaves it out when the first is on. A URL
  parameter an operator sets always wins, in any case.
- H2's background compaction is lowered from 90 % to 50 %
  (`AUTO_COMPACT_FILL_RATE=50`, since 1.696.0). At 90, a table that is
  updated all the time never reaches the target, and the writer keeps copying
  live pages into new chunks. ExyliaMarket on a busy survival server wrote
  about 5 MB/s that way with nobody trading; at 50 it writes nothing while
  idle. A file with less than half live data is still compacted.

- H2 2.2.224 can keep returning an old row on one connection after another one
  committed a newer value, until that table is written again. The library turns
  the cache behind it off (`OPTIMIZE_REUSE_RESULTS=FALSE`), so `find` and
  `findFresh` read what is stored.

### What Mongo does differently

Worth knowing if a server runs it:

- A record gaining a component needs no migration; old documents simply lack the
  field and read as absent. SQL runs `ALTER TABLE`.
- `saveAll` is not a transaction. One bad document does not stop the rest and
  nothing rolls back.
- A limited delete is two round trips and not atomic: Mongo has no
  `DELETE ... LIMIT`.
- Deep pagination is slow, because `skip(n)` is O(n).

## Writes that may have landed: `Rows` (since 1.785.0)

A save that failed with a timeout may still have committed. A plugin that reads
"failed" as "not there" and hands the contents back (a listing's items, a
grave's loot) has then duplicated them. `net.exylia.lib.database.Rows` encodes
the rule: remove the row first, hand back only once the removal answered.

```java
listings.save(listing).exceptionally(failure -> null).thenCompose(saved -> saved != null
        ? CompletableFuture.completedFuture(Rows.Written.YES)
        : Rows.discard(plugin, listings, listing.id(), "listing"))
    .thenAccept(written -> { if (written == Rows.Written.NO) giveBack(player, listing.items()); });
```

- `Rows.discard(plugin, repo, id, what)` answers `NO` once the row is surely
  gone (removed, or never written) and `UNKNOWN` when the delete itself failed;
  `UNKNOWN` is logged as severe and nothing is handed back.
- `Rows.readBack(repo, id)` reads a row a failed write may have changed, a
  second apart, up to five times, for a caller still holding the row's lock.
- The residual race: a row another server claimed between the two calls looks
  like one that was never written. It needs a database failure and a buyer in
  the same milliseconds.

Moved from ExyliaMarket and ExyliaSurvivalCore. Test: `database/RowsTest`.

## Reading data ExyliaCommons wrote

Every stored format is byte for byte what Commons produced, because there are
ninety-six tables of live data in those formats. A server swaps the library and
reads its rows unchanged.

Two deliberate differences, both bug fixes rather than format changes:

- A `Location` is written in a fixed locale. Commons used the default one, so a
  server running under `es_ES` wrote `world,10,50,64,00,...` — a string whose
  commas are both separators and decimal points. Rows written that way were
  already unreadable.
- An empty list is written as `[]` rather than `null`, so "no kits" and "this
  column did not exist yet" stop being the same value. Both still read back as
  an empty list, and reading absence gives an empty list rather than `null` —
  every list consumer in the ecosystem was either null-checking or a latent NPE.

### A column the table requires and no record declares

Every entity in Commons extended a base class carrying `created_at` and
`updated_at`, and its `CREATE TABLE` wrote them `NOT NULL` with no default. No
record in this library declares them, because nothing reads them — so the first
insert after a migration names only the columns the record has, and the row is
refused for a column the code no longer knows exists:

```
NULL not allowed for column "CREATED_AT"
INSERT INTO "shield_design_library" ("owner_uuid", "owner_name", "design_json", "uses") VALUES (?,?,?,?)
```

On the start that finds it, such a column **stops being required**. It keeps its
name and its data; only the refusal goes, and the change is named in the schema
summary.

The column is not dropped and not filled in. Dropping it would take the existing
rows' values with it, and a plugin that has not migrated yet still reads them.
Filling it in would mean inventing a value for a column that means something —
a creation time that is not when the row was created is worse than an absent
one.

Only columns with no default and no generated value are touched, so an identity
column or one the engine fills in for itself is left alone. A database that
refuses the alteration is left exactly as it was rather than kept from starting.

### A column too narrow for what the record now writes

A column declared `@Column(length = 64)` when an icon was a material name, and
`@Column(length = Column.UNBOUNDED)` now that it can hold a head or a whole
serialised item, is still `VARCHAR(64)` on every server that already has the
table. The first long value is refused, or — on a MySQL that is not strict —
truncated into something that no longer parses back:

```
Data too long for column 'icon' at row 1
```

Since 1.72.0, a **text** column narrower than the record declares is widened in
place on the start that finds it, and the change is named in the schema summary.
Its data and its name are untouched, and a `NOT NULL` column stays `NOT NULL`.

It never goes the other way. A column stored wider than the record declares is
left exactly as it is: it may be another plugin's view of the same table, and
narrowing it truncates rows. Numeric columns are not touched at all — precision
is not a width. A database that refuses the alteration is left as it was rather
than kept from starting, with a warning naming the table and the column, because
the next long write will fail.

### A table an older plugin created unquoted

Since 1.27.0, a table stored under the engine's own folding — `PLAYER_DATA`
where this library writes `"player_data"` — is renamed once, with its declared
columns, on the start that finds it.

The library always quotes a lower-case identifier, so on H2 and Postgres a
table created unquoted by an older plugin was found by the metadata lookup,
skipped by `CREATE TABLE`, and then missed by every statement:

```
Table "player_data" not found (candidates are: "PLAYER_DATA")
```

Every read and write for that record type failed, and the rows were still
there. Renaming is what makes them reachable; addressing the table in its own
case instead would spread each engine's folding rules through every statement
the library emits. Columns another plugin owns are never touched.

### A column an older plugin created unquoted

The same reconciliation runs per column, on **every** table that already
existed — not only on one whose name had to be renamed. A table can have some
columns folded and others not, and production did: on `killeffect_players`,
`uuid`, `name`, `killeffect` and `particlevisibility` were stored lower case
while the timestamp pair an ExyliaCommons-era base class added was stored
`CREATED_AT` / `UPDATED_AT`. The table name itself was fine, so nothing was
ever reconciled, and every statement failed:

```
Column "created_at" not found
```

For each column the record declares, one metadata read now decides between
three answers: stored exactly as addressed → nothing; stored under another
case → `ALTER TABLE ... RENAME COLUMN`; not there at all → `ALTER TABLE ...
ADD COLUMN`, as before. A column the record does not declare is neither
dropped nor renamed, whatever case it is in — it may belong to another
plugin's view of the same table.

Renames appear in the schema report alongside additions, so the one start that
repaired the table says so on the console and the next start says nothing.

## Failures are never silent

Since 1.27.0, an operation that fails prints through `Debug` against the plugin
that owns the repository, **even when nobody attached a handler**:

```
[ExyliaArmorTrims] A find on player_data (PlayerData) failed
```

A caller that does handle it — `exceptionally`, `handle`, `whenComplete` —
still gets it, and still gets it first. This only covers the dropped future.

The one exception is an embedded database that broke under the running server
(read only or closed): after its single report, the repeats are counted and
summed up once a minute instead; see "A damaged embedded file repairs itself".

The bug that prompted it: a plugin wrote `find(id).thenAccept(...)` with no
error branch, the read failed, and the menu it fed simply never opened. No
stack trace, no console line, nothing to search the logs for. Dropping the
future is the caller's mistake; a database error that reaches nobody at all
was the library's.

### An outage is not permanent (since 1.187.0)

A database that was unreachable when the server started used to stay
unreachable for the rest of the run: the failed connection was kept and handed
to every later call, so a plugin came back only when somebody reloaded it. The
connection and the table preparation are now retried, at most once every 30
seconds. The calls in between still fail fast on the last failure, and still
say so, so nothing becomes quieter — a server that starts before its MariaDB
does simply heals itself.

### An embedded file left behind (since 1.187.0)

A plugin configured for a database server that still has its old `h2.mv.db`
says so once at startup:

```
[ExyliaClans] This plugin stores its data in mysql, but the embedded database it
used before is still on disk at plugins/ExyliaClans/database/h2.mv.db. Nothing
reads it: whatever it holds is not in mysql. Import it with "/exylialib import"
or delete it.
```

Nothing opens that file, so it is harmless until somebody wonders where the
missing history went — or moves the server and copies the file along with it.

### An embedded file is never closed by H2 itself

H2 2.2.224's own close (its exit hook, `SHUTDOWN`, the last connection closing)
can bring back an old state on the next start, with no error. It may cut unused
chunks off the end of the file, mark the file `clean:1`, and leave its list of
chunks still naming the ones it cut. The next open trusts the mark, misses a
chunk and falls back to an old version; the first write then destroys the new
one. Without the mark H2 looks for the newest complete version, which is right.
So for an H2 **file** (never `mem:`, never another engine) the library, in
`H2Files` (internal):

- **Closes it itself.** When the last pool of this JVM on that file closes, it
  runs `CHECKPOINT SYNC` and then `SHUTDOWN IMMEDIATELY`, which writes no mark.
  Pools that differ only in size or URL properties count as users of one file.
  Under `AUTO_SERVER` only the process that holds the file does this.
- **Sets `DB_CLOSE_ON_EXIT=FALSE`**, so H2's exit hook only saves.
- **Removes a mark left by an older version** before the first open, so data an
  old close hid comes back on the start after the update. Only the 8 KB header
  changes, one copy at a time, and only when it is exactly what 2.2.224 writes
  and nobody else has the file locked. No copy of the file is made. While another
  process still holds the file (the old server, after a restart) the open waits
  up to 3 seconds, then fails and is tried again; it never opens unchecked.

The close waits up to 5 seconds for running statements and 20 seconds in all;
after that it logs a warning and the server goes on stopping. A process that ends
without disabling its plugins (`System.exit` from a plugin) keeps what H2's exit
hook saves; a write answered after that, in the last instants, is lost. When the save
fails (disk full) the library warns and leaves the database open rather than
dropping what is only in memory, but do not count on it: with a full disk those
last changes were still missing on the next start, even when space came back.

Never run `SHUTDOWN` on a plugin's file: it is the faulty close. `SHUTDOWN
COMPACT` is not affected.

### A damaged embedded file repairs itself (since 1.286.0)

A crash in the middle of a write (out of memory, a killed process) can leave the
newest chunk of an `h2.mv.db` torn. H2 opens such a file and even answers
`SELECT COUNT(*)`; the first read of a torn page fails and closes the database
for the rest of the run. So before an embedded file is handed out, ExyliaLib
reads every row of every table on a read-only connection. When that read finds
corruption (H2 `90030`, or an `MVStoreException` "File corrupted" / missing
chunk; never an ordinary SQL error, a lock, a newer format or a server that ran
out of memory while reading, which is only logged):

1. A copy of the damaged file goes to `database/corrupted/<UTC time>/`. It is
   never deleted.
2. **Rollback.** On a copy, the newest chunk is zeroed (up to the 3 newest), so
   H2 falls back to the previous complete version. The survivor is dumped with
   `SCRIPT` and loaded into a fresh file, which replaces the damaged one.
3. **Nothing.** The rollback did not work: the damaged file stays where it is
   and the database stays unavailable, with one error naming the damaged copy.
   An empty database is never created in its place, because the plugin would
   seed new rows (start keys, defaults) over the lost ones.

Every repair is logged as an error saying which path was taken and, table by
table, what was lost.

**Damage while the server runs** (since 1.288.2) is one line, not one per
query. These failures count as damage, because the run can no longer use the
file until a restart: corruption (above), `90098` (H2 closed the database),
`90097` (the database is read only: H2 opened a file the server cannot write,
or a write failed and the store stopped writing) and an `MVStoreException`
writing failure (code 2: disk full, I/O error). `90096` (no rights on a table)
and every ordinary SQL error are not. The first one prints

```
DATABASE READ ONLY: the embedded H2 database refuses every write (...). Every write of this plugin fails until the server restarts. Usual causes: the disk is full, the server cannot write the database folder (owner/permissions), or the file is damaged. ...
```

(`DATABASE DAMAGED: ... stopped working` for the closed/corrupt kind) plus the
usual full error of that one query. Every later damage failure of that storage
skips the per-query printer below and is counted instead, summed up at most
once a minute when failures keep coming:

```
N more database operations failed: the embedded database has been read only since 21:14:05. Restart the server to repair it.
```

Callers with their own handlers still receive every failure. On the next start
the check above repairs a damaged file; a healthy one opens normally (the check
connection is read-only and closed before the pool connects, so nothing stays
read-only). A file or folder the server user cannot write is reported once at
start, with its path, because H2 would otherwise open it read-only in silence.

`H2Guard` (internal) holds all of it. Every database the check opens, the copy
in `database/check-<n>/` included, is shut down (`SHUTDOWN IMMEDIATELY`) when
the check ends, whether it passed or not. Closing the connection is not enough:
the pool's `DB_CLOSE_DELAY=-1` is stored inside the file, so its copies carry it
and stay open in the JVM. Before 1.709.0, a check that passed left the copy open, and
its background writer kept compacting the deleted file for the whole run (tens
of MB/s for a 2.5 GB file). A failed read is the other reason: it leaves H2's
database registered with the old file still open.

Automatic backups (`database.h2.backups`, `backups/h2-<time>.zip` at startup and
every 6 hours) were removed in 1.709.0. Each one read and rewrote the whole file,
which on a large database saturated the disk the server shares with others.
The old `backups:` key leaves `database.yml` on the next load, and zips already
written are left where they are; delete them when you like.

### An engine that does not exist

A `type:` nothing recognises still falls back to the embedded database, because
refusing to start would take a whole server down over a typo. It is an **error**
rather than a warning, and says what actually happens: the plugin is writing to
a local file and nothing it stores reaches a database server.

## One record, several groups of servers (since 1.336.0)

Some parts of a plugin are shared by some servers of a network and not by
others: two survivals trade on one auction house, a full-PvP server keeps its
own. `repository(type, scope)` stores the same record in a table of its own per
scope, `scope_table`, on the same database and the same Redis cache:

```java
String group = NetworkGroups.scope(plugin, settings.listingsGroup()); // "survival", or blank
Repository<Listing> listings = database.repository(Listing.class, group);
database.onRemoteChange(Listing.class, group, change -> reload(change));
```

Read the scope from [`NetworkGroups`](network.md#groups-which-servers-share-what-since-1576)
(1.576.0+), never from a group setting of the plugin's own: the server's group
is written once, in ExyliaLib's `config.yml`, and the plugin's setting only
says `default`, `global`, `server` or another group's name.

- A blank scope is the plain table, exactly `repository(type)`, so a plugin can
  offer the setting with blank as its default and change nothing for servers
  that never set it.
- `PluginDatabase.scope(text)` normalises a scope: lower case, a hyphen becomes
  an underscore, letters, digits and underscores only, at most 24. Anything else
  throws, so read it at enable.
- Index names are scoped too: an explicit `@Index(name = ...)` becomes
  `scope_name`, because some engines name indexes per schema.
- Rows written before a scope was set stay in the plain table. For data tied
  to one place (arenas, spawns, regions), `repository(type, scope, true)`
  (1.581.0+) starts a scoped table, the first time it is created, from the rows
  under a previous `server-id`'s scope or else the plain table. Never for
  valuables: two servers would each start with a copy.

## A plugin that moved to a shared database (since 1.581.0)

When the [setup](setup.md#the-database-step) points a plugin at a shared
database, it writes the old H2 file down in `plugins/ExyliaLib/moves.yml`. The
first time each table is prepared there, its rows are copied from that file
before any operation of the repository runs, so the plugin reads its own data
on its first read: no seeding into a table that only looked empty, no cache
built on nothing. A table the plugin first opens later is copied then. A
scoped table takes the old file's table of that scope, else the plain one.

When the shared table already has rows, the move's choice decides: `merge`
adds the keys the network lacks and keeps the network's row where both have
one (logged, with the count); `network` adds nothing. A failed copy is not
written down as done and is tried again on the next start.

A plugin that starts scoping a table it used to keep plain, and copies the
plain rows itself, calls `keepMovedRowsOut(scope, Record.class, ...)`
(1.811.0+) before asking for the scoped repositories. Without it, a server
moved earlier would fill the new scoped table from the old file, whose rows
are as old as the move. Only records whose plain table was already copied are
affected.

## Renaming a table: `@Table(previous = ...)` (since 1.581.0)

```java
@Table(value = "clan_player_stats", previous = "player_stats", data = DataKind.PROGRESS)
```

When the new table is created, the rows of the first old name that exists and
has every column the record declares are copied into it. The column check is
what keeps a table another plugin keeps under that old name from being read.
On MongoDB, where any collection reads, only the record's own scoped tables are
looked at.

## Two plugins, one table name (since 1.581.0)

Two plugins on one server that open the same table with different records log
an error naming both: their rows mix. Rename one with `previous` above. The
library's own tables (`exylia_*`, records under `net.exylia.lib`) are shared by
design and never flagged.

## Hearing another server's writes (since 1.155.0)

The [cache module](redis.md) keeps a `find` honest across the network. It
cannot keep a plugin's own map honest: a table read with `findAll` at enable
and indexed in memory — every clan, every member — is the plugin's copy, and
a row another server writes changes nothing in it until a restart. Worse, the
next save of that stale copy puts the old values back.

`onRemoteChange` tells the plugin which row to read again, through the very
message the cache acts on:

```java
database.onRemoteChange(ClanMember.class, change -> {
    if (change.wholeTable()) { reloadMembers(); return; }
    members.find(change.id()).thenAccept(row -> Tasks.of(plugin).run(() ->
            row.ifPresentOrElse(this::remember, () -> forget(change.id()))));
});
```

- **Only other servers' writes are reported.** Whoever wrote a row already
  updated its own map.
- **The listener runs after the library dropped its own copy**, on the Redis
  subscriber thread, so the `find` that follows misses memory and reads what
  the peer stored. Hop through `Tasks` before touching the game.
- **`RowChange.id()` is in record form**, ready for `find`; `wholeTable()` is
  true for the rare table-wide drop (`deleteAll`, a filtered `delete`), when
  everything has to be read again.
- **Without Redis nothing is reported**, and the subscription is a no-op: a
  lone server has nobody to hear from. Every listener closes with the plugin.

This is a message, and a message can be missed by a server that was
restarting — which is fine, because a restart reads the table again anyway.

## Threads

Every operation runs off the game threads, through `Tasks`, on the pool the
server already has. No executor is created: `runAsync` **is** a pool, and adding
another loses the automatic cancellation on disable.

Codecs run on that background thread, so a codec may serialise an `ItemStack`
and look a `World` up by name; it may not spawn anything.

## Lifecycle

Disabling a plugin releases its repositories and its datasource lease. A shared
target remains open until its final consumer releases it, then closes. ExyliaLib
releases every remaining target on shutdown, after everything pending is written.

**A save issued from your `onDisable` still works.** That is the point at which
a plugin writes what it was holding in memory, so the release is deferred until
your teardown is over rather than done when the library first hears about it:

```java
@Override
public void onDisable() {
    players.repository().saveAll(cache.values()).join();
}
```

The reason it needs saying is that `PluginDisableEvent` — how the library finds
out — fires **before** `onDisable`, not after. Both Bukkit's `JavaPluginLoader`
and Paper's `PaperPluginInstanceManager` deliver the event and only then call
`setEnabled(false)`. Released on the event, the datasource dropped its last
owner one step ahead of the write that needed it, and the save came back as
`the database target is closing because its last plugin was disabled` with the
rows gone. Since 1.45.0 the datasource, and the modules layered on it, are
released one tick later instead.

The same holds for a full server stop, by a different route: there the deferred
task never runs, and the shutdown path releases everything after every plugin's
`onDisable` has finished. It first waits for the operations already handed over,
10 seconds at most; what did not finish by then is logged as an error, and the
connections close.

## What a table holds: `DataKind` and `@Owner` (since 1.439.0)

```java
@Table(value = "homes", data = DataKind.PROGRESS)
public record Home(@Id String id, @Owner @Indexed @Column UUID player, @Column String name) { }
```

`@Table#data` says what the rows are (`PROGRESS`, `WORLD`, `ACCOUNT`,
`HISTORY`, `CACHE`, `SETUP`, or `UNSPECIFIED` by default) and `@Owner` marks the
component holding the player a row belongs to (a `UUID` or its text form; may be
the `@Id`; one per record). Neither changes the schema: they are what the
library's wipes and player resets select by. An unclassified table is never
touched by a preset or a player reset. How to pick a kind: [wipes.md](wipes.md).

## Enumerating what a plugin stores (since 1.36.0)

For a whole-plugin operation — an export, a diagnostic listing — there has to
be a way to ask which tables a plugin owns:

| Method | Contract |
| --- | --- |
| `Databases.find(String pluginName)` | that plugin's view, or `null` when it has never registered a repository |
| `Databases.registeredPlugins()` | the names of every plugin holding a view, sorted |
| `PluginDatabase.tables()` | its repositories by table name, sorted, unmodifiable |

`find` is a **lookup and deliberately not a factory**. `Databases.of(plugin)`
creates the view if it is missing, and creating one reads — and therefore
*writes* — that plugin's `database.yml`: looking an unrelated plugin up through
`of` would leave a config file behind in the data folder of a plugin that never
asked for one.

**A plugin appears once it has called `repository(...)`, not before.** One that
registers a record type lazily — on first use, behind a config switch, from a
subcommand — has fewer tables here than it eventually will, and nothing can
tell the difference from outside. Anything built on this should therefore
**name** the tables it found rather than only counting them: a silent short
list is the failure mode, and reading the names is the only way anybody
notices it.

`Repository.model()` and `Repository.storage()` also exist and are marked
`@ApiStatus.Internal`. They hand back `internal` types, which by this library's
own rule change without notice; they are public only because the transfer
module lives in another package. A plugin calling them has coupled itself to
something that carries no compatibility promise at all.

## Configuration

Each consumer gets `plugins/<Plugin>/database.yml`, generated with its own
explanation when it first calls `Databases.of(plugin)`:

```yaml
database:
  type: h2                  # h2 | mysql | mariadb | postgresql | mongodb

  settings:
    pool-size: 0            # 0 lets the library size it

  h2:
    file: database/h2       # relative to this plugin folder
    auto-server: false

  mysql:                    # and mariadb, and postgresql
    host: localhost
    port: 0                 # 0 uses the engine's default
    database: minecraft
    username: root
    password: ''

  mongodb:
    host: localhost
    port: 0
    database: minecraft
    username: ''
    password: ''
    connection-string: ''   # a full URI wins over everything above

  cross-server: redis       # since 1.561.0: redis | database
```

`cross-server` picks what carries messages between servers that share this
database. `redis` (the default) is what every earlier version did: the `redis`
block when it is enabled, nothing otherwise. `database` carries them through this
database instead, for a network without a Redis server; see
[redis.md](redis.md#without-a-redis-server-since-1561-0).

Only the block `type` names is read; the rest sit there as documentation of what
switching engine would need.

The layout is ExyliaCommons', key for key, so a server already running commons
plugins keeps the credentials it has. The keys commons wrote that this library
does not implement — `server-id`, `write-behind`, `cache`, `redis`, and the
`settings` entries beyond `pool-size` — are removed on load and reported, because
a setting that no longer does what it says is worse than no setting at all.

A file written by ExyliaLib 1.24 to 1.30 was flat (`type`, `host`, `user`, …).
It is migrated to the layout above on first load, and its connection fields land
in the block its `type` names, not in `mysql` regardless.

### Starting on ExyliaLib's database (since 1.572.0)

With `share-database: true` in ExyliaLib's `config.yml`, a plugin that has no
`database.yml` yet starts with a copy of ExyliaLib's own, when that names a
database server rather than H2. A network sets the shared database once, in
ExyliaLib, and every plugin installed afterwards joins it. An existing file is
never touched. `/exylialib setup` writes ExyliaLib's file and turns the switch
on; see [setup.md](setup.md).

## Reading another plugin's database (since 1.480.0)

An importer reads the plugin it replaces from that plugin's own SQLite file or
MySQL server, with the values in that plugin's config. `ForeignDatabase` opens
it **read-only** (SQLite with `SQLITE_OPEN_READONLY`, MySQL connections marked
read-only), with the drivers Paper ships, and is closed when the import ends.

```java
// off the main thread
try (ForeignDatabase old = ForeignDatabase.sqlite(jobsFolder.resolve("jobs.sqlite.db"))) {
    String table = old.table("jobs");                      // the real name, any case; null when absent
    for (Map<String, Object> row : old.rows(table)) {      // column labels lower case
        UUID player = UUID.fromString(ForeignDatabase.text(row, "player_uuid"));
        long level = ForeignDatabase.number(row, "level", 1);
    }
}
ForeignDatabase.mysql("db.host:3306", "jobs", "user", "pass");   // or (host, port, database, user, password)
```

| Method | What it does |
| --- | --- |
| `sqlite(path)` | opens the file read-only; a missing file throws rather than creating an empty one |
| `mysql(host[:port], database, user, password)` / `mysql(host, port, …)` | opens MySQL or MariaDB read-only; port 3306 when none is written |
| `h2(file[, user, password])` | opens an H2 `.mv.db` file read-only, never creating or upgrading it (1.707.0); the source plugin must be stopped, and a file written by H2 older than 2.2.220 does not open with the server's driver |
| `tables()` | every table and its lower-cased columns, read once |
| `table(name)` | a table's real name for any spelling, or `null` |
| `rows(table)` | every row; `null` answers none; anything but `[A-Za-z0-9_]` is refused |
| `query(sql, params…)` | a prepared query with `?` parameters |
| `connection()` | the raw connection, for anything else |
| `text`, `number`, `decimal`, `bytes` (static) | a column's value, whatever type the driver handed back (text from bytes, numbers from text, booleans as 1/0, blobs as bytes) |

Every call blocks: run it in `Tasks.runAsync`. Nothing is pooled — an import
opens one connection, reads and closes it.

## Where the code is

| | |
| --- | --- |
| Public API | `database/Databases`, `PluginDatabase`, `ForeignDatabase`, `Repository`, `RowLocks`, `PlayerSessions`, `Rows`, `Query`, `Table`, `Column`, `Id`, `Indexed`, `Index`, `Codec`, `DatabaseException`, `DatabaseSettings` |
| Internal | `database/internal/EntityModel`, `LockRow`, `ColumnModel`, `IndexModel`, `IndexCoverage`, `CodecRegistry`, `Codecs`, `Coercions`, `Storage`, `SqlStorage`, `MongoStorage`, `GatedStorage`, `SqlBackend`, `SqlSchema`, `SqlSettings`, `SchemaReport`, `Dialect`, `AnsiDialect`, `H2Dialect`, `MySQLDialect`, `MariaDBDialect`, `PostgresDialect`, `MongoBackend`, `MongoDocuments`, `DatabaseRuntime`, `TaskExecutor`, `H2Guard`, `H2Files` |
| Moving a database | `database/transfer/` — see [transfer.md](transfer.md) |
| Lifecycle | `ExyliaLib` starts target management; each consumer loads `database.yml` on view creation and leases a target lazily |
