# Seasons

Numbered, timed seasons a plugin runs on a clock, shared by every server of a
scope: rolled over exactly once when one ends, with an optional final stretch
before the end. The clock numbers and times seasons; what a new season clears is
the plugin's own business, and a whole-server wipe stays with
`/exylialib wipe @season` ([Wipes](wipes.md)).

Since 1.742.0. Package `net.exylia.lib.season`.

```java
PluginSeason seasons = Seasons.of(this, "city")
        .scope(NetworkGroups.scope(this, settings.share()))      // default "server": this server alone
        .length(() -> Duration.ofDays(settings.days()))          // zero or negative: ends only by hand
        .finalStretch(() -> Duration.ofHours(24))                // zero: none
        .onFinalStretch(season -> announceFinalNight(season))     // once per season, on every server
        .onRollover((ended, next) -> resetMyRows(ended))          // once per ended season, on one server
        .onChange(season -> boards.season("loot", season.start(), season.end()))
        .start();

seasons.current();                     // Optional<Season>: number, start, end (null = no end), finalStart
seasons.endNow();                      // the next read rolls it over
seasons.setEnd(Instant.parse("..."));  // move the end; null for no end
seasons.stop();                        // onDisable
```

## Contracts

- **One row per clock**, `exylia_seasons` (`DataKind.WORLD`), keyed `plugin:id:scope`, in the plugin's
  own database. Servers that should share a season share the database and give the same scope.
- **Exactly once.** Every server reads the row every 10 seconds. A rollover is an `updateIf` on the
  season number: when several servers see the end in the same second, one wins and runs
  `onRollover`; the others read the new season. A first season is an `insertIfAbsent`.
- **Callbacks run off the main thread.** `onRollover` returns a future; the clock waits for it
  before the next read, and a failure is logged without undoing the new season. `onChange` runs on
  every server the first time it reads a season and whenever the row changes. `onFinalStretch` runs
  once per season per server when the final stretch starts (or on start, when a server comes up
  inside one).
- **Length is read when a season starts**: changing the setting times the next season; move the
  current one with `setEnd`.
- A lagging server learns of a rollover at most 10 seconds later.

## Source and tests

`src/main/java/net/exylia/lib/season/`; `SeasonsTest` covers the decision (create, roll, nothing),
the next season's numbers and the final stretch.
