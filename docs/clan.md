# Clan module

One API over clan plugins — FactionsUUID, HuskTowns, ZelTeams, RunithClans,
UltimateClans, Kingdoms, SimpleClans, ExyliaClans — plus externally registered
bridges. The consuming plugin never asks which clan
plugin is installed. Since 1.8.0.

Entry point: `net.exylia.lib.clan.Clans`.

## API

| Method | Contract |
| --- | --- |
| `clanOf(UUID | Player)` | the player's clan, if any |
| `byTag(tag)` / `byId(id)` | lookups |
| `all()` | every clan |
| `hasClan(UUID | Player)` | quick check |
| `clanName(UUID)` / `clanTag(UUID)` | display helpers |
| `areInSameClan(a, b)` | membership check |
| `areAllied(a, b)` / `areRivals(a, b)` | relations; false when either has no clan |
| `onlineMembersOf(UUID)` | for team features |
| `registerBridge(ClanBridge, priority)` | plug an external provider; priority 10 beats any built-in detection |
| `providerName()` / `isSupported()` | what is active, if anything |
| `invalidate()` | drop the per-player cache |

`Clan` — the view of one clan: id, name, tag, leaders, moderators, members.

`ClanBridge` — the SPI: `name()`, `available()`, `all()` (snapshots),
`hasClan(player)`, `alliesOf(clanId)`, `rivalsOf(clanId)`,
`sameClan(a, b)`, plus optional defaults for the bank (`hasBank`, `balance`,
`deposit`, `withdraw`) and `nationOf(clanId)` (1.780.0), `atWar` and `landRaided` (1.781.0).

## Clan bank (optional)

Some clan plugins keep a bank; `Clans.hasBank()` says whether the active one
does (ExyliaClans: yes; every other built-in provider: no, they answer "no
bank"). A `ClanBridge` opts in by overriding its bank defaults (1.780.0):
before that the bridge ExyliaClans registers hid its bank, so `hasBank()` was
`false` on every server running it.

```java
if (Clans.hasBank() && Clans.deposit(clanId, 500.0)) {
    // 500 landed in the clan's bank; nobody was charged
}
OptionalDouble live = Clans.balance(clanId); // empty: no bank or unknown clan
if (Clans.withdraw(clanId, 120.0)) {
    // 120 left the bank, to nowhere; the caller pays whatever it was for
}
```

- `deposit` pays from nothing and returns `false` for no bank, an unknown clan
  or an amount that is not finite and above zero. It is logged in the clan's
  log as a deposit by `Server`.
- `withdraw` (1.778.0) is all or nothing: `false`, taking nothing, for no bank,
  an unknown clan, a bad amount or a balance short of the amount. The balance
  never goes below zero. Logged as a withdrawal by `Server`. Recurring charges
  paid from a clan bank pair it with [Dues](dues.md).
- Every call is safe from any thread and finish before returning (ExyliaClans
  serialises the read-modify-write). `balance` is read live, unlike
  `Clan#balance()`, which is a snapshot up to 3 seconds old.
- A provider opts in by overriding `ClanProvider#hasBank`, `balance`,
  `deposit` and `withdraw`; the defaults mean "no bank".

## Nations (optional, 1.780.0)

ExyliaClans groups clans (towns) into nations: a capital clan, whose leader is
the king, and member clans. `Clans.nationOf(clanId)` answers the clan's
`Nation(id, name, capitalClanId)`, empty when it has none or the provider has
no nations (every provider but ExyliaClans).

Nations need nothing from a caller: `areAllied` and `areRivals` already apply
them. Two clans of one nation are allied; when both clans are in nations and
those nations are allied or enemies, that decides; otherwise the clans' own
relation does. A provider (or bridge) with nations answers `alliesOf` /
`rivalsOf` with this already applied, and overrides `nationOf`.


### Wars (1.781.0)

ExyliaClans lets two enemy nations go to war. `Clans.atWar(clanA, clanB)` is
true while the war between their nations is being fought (after its notice,
before it ends); every other provider answers `false`. A land plugin that runs
raids reports lives a clan's land lost with
`Clans.landRaided(clanId, raider, livesLost, raidable)`, on the server where it
happened; ExyliaClans scores it when the raider's nation is at war with the
land's. Bridges implement both as default methods (`atWar`, `landRaided`).

## Behavior

- **One provider is active at a time.** Each built-in provider references its
  plugin by reflection through the shared `Reflect` helper, so nothing is
  compiled against a clan plugin and a missing one is never an error; a
  `BridgeAdapter` wraps external `ClanBridge`s. Adding a provider touches
  nothing else.
- **External bridges beat built-ins** by priority.
- **The cache is Caffeine with a 3-second TTL**, because these calls sit on
  the hot path of damage events, kill messages and scoreboards. Dropped by
  `invalidate()` and by player quit.
- **What a plugin does not have comes back empty.** UltimateClans has no
  alliances → `alliesOf()` returns an empty set, not an exception.
- **Relations that are a graph are asked, not listed.** FactionsUUID and
  ExyliaClans store relations between two clans rather than on each clan, so
  `areAllied` / `areRivals` ask one question while `alliesOf` / `rivalsOf` walk
  every clan. For the same reason a snapshot from those two carries no allies
  or rivals — filling it would mean that walk on a damage event.

## Source and tests

- Public: `clan/Clans.java`, `Clan.java`, `ClanBridge.java`.
- Internal: `clan/internal/` (`ClanProvider`, `ClanRuntime`, `BridgeAdapter`,
  `Reflect`, and one provider per plugin: `FactionsProvider`,
  `HuskTownsProvider`, `ZelTeamsProvider`, `RunithClansProvider`,
  `UltimateClansProvider`, `KingdomsProvider`, `SimpleClansProvider`,
  `ExyliaClansProvider`).
- Tests: `src/test/java/net/exylia/lib/clan/`.
