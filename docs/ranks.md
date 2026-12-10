# Ranks

A rank ladder with rebirth layers on top: the engine of a rankup, prison or
progression plugin. The plugin keeps its files, its words and its table; the
ladder keeps where each online player stands, charges, writes and rewards.
All of it lives in `net.exylia.lib.ranks`. *Since 1.775.0.* Lifted from
ExyliaSurvivalCore's rankup module, which runs on it.

```java
Ladder ladder = Ladder.create(this, "rankup", RankStorage.table(this, "rankup"))
        .ranks(List.of(
                Rank.of("a", "{muted}A"),
                Rank.of("b", "{info}B").cost("", new BigDecimal("1000"))
                        .require(Requirement.permission("ranks.b"))
                        .commands(List.of("lp user %player_name% parent set b"))))
        .layers(List.of(
                RankLayer.of("prestige", "Prestige").cost("", new BigDecimal("25000")).costGrowth(1.5),
                RankLayer.of("rebirth", "Rebirth").climb(new Prestige.Layer(10, 5, 0, 0, 0.25)).max(20)))
        .gate((player, from, to) -> new MyRankUpEvent(player, from, to).callEvent())
        .onRankUp((player, result) -> tell(player, result))
        .onClimb((player, result) -> tell(player, result))
        .boosts(Modifiers.MONEY);
Ladder.placeholders(ladder, Placeholders.group(this, "rankup")).register();

ladder.rankUp(player);               // the next rank
ladder.rankUpMax(player);            // every rank met and affordable: one charge, one write, one onRankUp
ladder.climb(player, "prestige");    // back to the bottom, one level higher
ladder.close();                      // on disable
```

## Ranks

`Rank.of(id, name)` plus withers: `cost(currency, amount)` (`""` is the
default currency; several currencies add up), `require(Requirement)`,
`commands(lines)`, `rewards(entries)` and `auto(true)`.

- **Cost** is checked and taken in one go, every currency or none. Money is
  never a requirement: a rank that asks for money costs it.
- **Requirements** are `Requirement.permission(node)`,
  `Requirement.condition("%player_level% >= 30")` (read by `util.Condition`) or
  any `player -> boolean`. Asked on the player's thread.
- **Commands** are command lines; a bare line runs from the console, and
  `%rank%`, `%rank_id%` and `%ladder%` are filled in.
- **Rewards** go through `Rewards.of(plugin)`, so a full inventory follows the
  plugin's overflow policy (the reward queue when it set one).

## Layers

A `RankLayer` is a rebirth on top of the ladder. The first layer is climbed
from the top rank; each next one needs `climb.needs(level)` levels of the layer
under it ([`Prestige.Layer`](progression.md)). A climb pays the layer's `cost`,
drops the rank, puts every layer under it back to 0 and adds one level.

- `costGrowth(1.5)`: every rank cost is multiplied by 1.5 once per level of
  that layer (prestige 2 pays 2.25×).
- `climb.multiplier`: what each level adds to the player's multiplier
  (`ladder.multiplier(uuid)`, the product over the layers). `boosts(types...)`
  feeds it into [Modifiers](modifiers.md) for those types; nothing by default.
- `max(n)`: the top level, 0 for none.
- `commands(lines)`: run on each climb with `%layer%`, `%layer_id%`, `%level%`.

## Results, not messages

Every change answers a `RankResult`: `status` (`DONE`, `LOADING`, `BUSY`,
`TOP`, `NOT_MET`, `CANNOT_AFFORD`, `CANCELLED`, `CHANGED`, `UNKNOWN_LAYER`,
`NOT_READY`, `MAXED`), `from`, `reached` (every rank taken, in order), `layer`,
`level` and `paid`. The ladder sends nothing: the plugin says it in its own
words. `onRankUp` and `onClimb` run once per landed change, after the commands
and rewards; `onLoad` runs when a joining player's state is read (a login
notice), before the auto check.

`checkAuto(player)` takes the next rank when it is `auto` or the ladder's
`auto(() -> setting)` says so, and the player qualifies. Call it from a timer
on the player's thread; join does it by itself.

## Storage is the plugin's

```java
public interface RankStorage {
    CompletableFuture<RankState> load(UUID player);                                   // EMPTY for none
    CompletableFuture<Boolean> replace(UUID player, RankState expected, RankState changed); // compare-and-set
    CompletableFuture<Void> set(UUID player, RankState state);                         // admin edits
    default AutoCloseable watch(Consumer<UUID> changed);                               // null = everyone
}
```

A plugin with a table implements it over that table; `RankStorage.table(plugin,
ladder)` is a ready one (`exylia_ranks`, one row per player and ladder,
`DataKind.PROGRESS`, covered by player resets). `RankState` is the rank id plus
each layer's level; `layersText()`/`parseLayers` store the layers as one
column (`prestige=2,rebirth=1`).

## Threads and races

- `rankUp`, `rankUpMax`, `climb` and `checkAuto` run on the player's thread,
  because currencies of items or experience are taken there. Futures and hooks
  complete on the player's thread, or on the global one when they left, so a
  refund is never lost.
- Every change is `replace(expected, changed)`: two clicks, the auto check or a
  second server start from one read and exactly one lands; the rest answer
  `CHANGED` with their payment back. One change per player at a time on a
  server (`BUSY`).
- The gate (the plugin's cancellable event) is asked once per rank, after the
  cost and requirements are met and before the charge, so a cancelled rank-up
  costs nothing. `rankUpMax` stops at the first rank refused, unmet or
  unaffordable; requirements are read as the player is now, so a permission
  one rank's reward grants counts from the next call.
- Reads (`state`, `current`, `next`, `cost`, `multiplier`) are memory only.
  `canRankUp` and `progress` read balances and requirements: player's thread.
- `edit(uuid, change)` rewrites anyone's state with no charge and no reward.
- `refresh(uuid)` reads a player again; the storage's `watch` calls it when
  another server writes.

## Placeholders and objectives

`Ladder.placeholders(ladder, group)` adds `rank`, `rank_id`, `next_rank`,
`next_rank_id`, `rank_order`, `ranks_total`, `can_rankup`, `progress` (0-100),
`multiplier` and `layer_<id>`; add your own after to replace any by name.

Each rank reached fires the custom objective `exylia:ranks:rankup` with
`<ladder>:<rank>`, each climb `exylia:ranks:climb` with `<ladder>:<layer>`.

## Where the code is

`src/main/java/net/exylia/lib/ranks/` (`Ladder`, `Rank`, `RankLayer`,
`RankState`, `RankStorage`, `RankResult`, `Requirement`;
`internal/TableStorage`). Tests: `src/test/java/net/exylia/lib/ranks/`.
