# Utilities

Self-contained helpers in `net.exylia.lib.util` that do not belong to a
specific module. Each is its own class, does not depend on the others, and
exposes an injectable seam (clock, resolver, overlay) so it can be tested
without a server.

Cooldowns live in this package too but have their own page:
[cooldowns.md](cooldowns.md).

## util.Effects — potion effects from a string

Since 1.9.0.

```java
Effects.apply(player, "SPEED|2|5");                  // Speed II, 5 seconds
Effects.apply(player, classDef.getPassiveEffects()); // a list of such lines
```

One effect per line, `NAME|LEVEL|SECONDS|PARTICLES|ICON|AMBIENT`,
pipe-separated — the notation every Exylia config already writes, taken from
ExyliaCommons unchanged and extended at the end:

- `LEVEL` is written the way a player reads it — `SPEED|2` is Speed II, which
  Bukkit calls amplifier 1. Missing means I.
- `SECONDS` is a duration in seconds; the words `infinite` and `-1` mean the
  effect does not end on its own. Missing means 10 seconds. It also reads a
  duration written out, so `90`, `90s` and `1m30s` are the same effect
  (1.171.0).
- `PARTICLES` is whether the swirls are drawn, `ICON` whether the effect shows
  in the corner of the screen, and `AMBIENT` whether the particles are the
  faint beacon kind. Written `true`/`false` — or `yes`/`no` — and missing means
  what a potion normally does: particles and icon shown, not ambient. Since
  1.170.0.

```java
Effects.apply(player, "SPEED|2|5|false|false");  // Speed II, nothing on screen
```

Anything malformed — an empty line, a name with a colon from some other
notation, an unparseable number — is skipped, never fatal. Several effects
are a `List<String>`, one line each, the way configs hand them over.

| Method | Contract |
| --- | --- |
| `parse(raw)` → `ParsedEffect?` | pure parse of one line — `ParsedEffect(name, amplifier, durationTicks, ambient, particles, icon)` holds standard Java types, no Bukkit types; `null` when malformed |
| `ParsedEffect.line()` | the effect written back as a config line; the display fields only appear when they differ from the vanilla behaviour |
| `parse(lines)` → `List<ParsedEffect>` | a list of lines, malformed skipped |
| `apply(player, raw)` / `apply(player, lines)` / `apply(player, ParsedEffect...)` | resolve and apply |
| `applyInfinite(player, raw/lines/ParsedEffect...)` | apply with no end; the duration on the line is overridden |
| `remove(player, raw/lines/ParsedEffect...)` | take back only the effects named |
| `clear(player)` | remove **every** effect the player has |

State a plugin owns — a class passive, a kit buff — is applied with
`applyInfinite` and taken back with `remove`:

```java
Effects.applyInfinite(player, classDef.passiveEffects());
Effects.remove(player, classDef.passiveEffects());
```

`applyInfinite` forces the infinite duration regardless of what the line
says; writing `|infinite` on the line achieves the same through `apply`.
`Effects.INFINITE` is that duration as a constant, for building a `ParsedEffect`
in code.

### Editing a list of effects

Since 1.56.0.

```java
Effects.editor(this, kit.passiveEffects())
       .title("{primary}&lPASSIVE EFFECTS")
       .onSave(edited -> kits.save(kit, edited))
       .open(player);
```

The [editor](editors.md) screen, over `ParsedEffect`. Levels are shown and asked
for the way a player reads them — Speed II, not amplifier 1 — and stored the way
Bukkit wants them. That one piece of arithmetic is what made the ExyliaCommons
potion editor hand back effects a level weaker than the admin asked for.

Pair those two, never `applyInfinite` with `clear`: the player may be carrying
effects from a potion they drank or from another plugin, and those are not the
caller's to take away. `clear` is for when the player really should end up with
nothing, such as respawning into a lobby.

### Putting effects back — `EffectSnapshot`

Since 1.140.0.

```java
EffectSnapshot own = EffectSnapshot.of(player, List.of("SPEED", "STRENGTH"));
Effects.remove(player, arenaEffects);
Effects.apply(player, arenaEffects);   // the arena's Speed and Strength
// ... the round ends ...
own.restoreTo(player);                  // the arena's are gone, theirs are back
```

For anything that lends a player effects for a while — a duel, an arena, a
zone — and has to hand back what they came in with.

| Method | Contract |
| --- | --- |
| `EffectSnapshot.of(player)` | holds every active effect; restoring clears every effect first |
| `EffectSnapshot.of(player, types)` | holds only the named types (names as `parse` reads them, any case; unknown names skipped); restoring touches only those types |
| `restoreTo(player)` | removes what is on now within the scope — including anything added in between — then puts back what was held |
| `effects()` → `List<Entry>` | what was held: type, ticks left, amplifier, ambient, particles, icon |
| `isEmpty()` | nothing in the scope was on at capture |

- **Scope.** A scoped snapshot never touches a type it was not given: the Night
  Vision a player walked into a duel with keeps ticking as it was.
- **Durations come back as captured.** The snapshot exists because something is
  about to replace those effects, so the time in between is time the player did
  not have them. Infinite stays infinite.
- **Pair it with the removal.** Take the snapshot, then `remove` the types before
  applying your own: Minecraft keeps the stronger of two effects of one type, so
  applying on top of a player's Strength II would leave the arena's Strength I
  hidden under it.
- **Not a death.** A player who died has already lost their effects; restoring
  onto them gives effects the death took. Skip the restore in that case.
- **`Snapshot` is the wide tool.** `SnapshotPart.POTION_EFFECTS` restores every
  effect as part of the whole player; this is the narrow one for a few types.
- The value is immutable and safe on any thread; `of` and `restoreTo` touch the
  player and follow the thread rules below.

### Threads

`parse` is pure data and safe from any thread. Everything that touches a player
— `apply`, `applyInfinite`, `remove`, `clear` — must be called from the thread
that owns that player:

```java
tasks.runAtEntity(player, () -> Effects.applyInfinite(player, passives));
```

On Folia the caller's own thread is the contract, and calling from anywhere else
throws. Two ways to get it wrong:

- **`runTimer` instead of `runAtEntityTimer`.** `run`/`runTimer` are the global
  region thread, which owns no player. A timer that ends up applying an effect
  belongs on `runAtEntityTimer`.
- **Applying to somebody else.** Being on one player's thread says nothing about
  another player near a region border. Each target needs its own
  `runAtEntity` hop.

This module deliberately does not schedule that hop for you. Folia's entity
scheduler always defers, even when the calling thread is already the right one,
so wrapping every line would turn one synchronous call into a task per effect
and leave the caller unable to read back what it just applied.

- Parsing is cached in Caffeine for 30 seconds.
- The resolver (`PotionEffectType.getByName`), applier (`addPotionEffect`) and
  remover (`removePotionEffect`) are injectable for tests, and so are
  `EffectSnapshot`'s reader (`getActivePotionEffects`) and restorer
  (`addPotionEffect` with every flag kept).
- Infinite is sent as duration `-1`, spelled out rather than taken from
  `PotionEffect.INFINITE_DURATION` so the class keeps compiling against older
  server API.

## TimeFormats — how time is written for a player

Since 1.12.0. The library's **one** implementation of time rendering, shared
by cooldowns, countdowns and `%time%`. Formatting time is the sort of thing
every plugin writes slightly differently until one shows `3,3` and another
`3.30`.

```java
TimeFormats.render(3.34, TimeFormats.Style.TENTHS);  // "3.3"
TimeFormats.render(95.0, TimeFormats.Style.CLOCK);   // "1:35"
TimeFormats.render(3.34);                            // AUTO → "3.3"
TimeFormats.render(3665, Style.FULL);                // "1h 1m 5s"
TimeFormats.render(432000, Style.FULL);              // "5d"
TimeFormats.render(9000, Style.COMPACT);             // "2h 30m"
TimeFormats.render(0.4, Style.PRECISE);              // "0.4s"
```

| Style | Output | Notes |
| --- | --- | --- |
| `AUTO` | tenths under 10s, whole seconds to a minute, clock past it | the default |
| `SECONDS` | `3` | floored |
| `TENTHS` | `3.3` | |
| `HUNDREDTHS` | `3.34` | |
| `CLOCK` | `1:35`, `1:05:03` past an hour | padded |
| `FULL` | `1h 5m 3s`, `2d 3h 4m 5s` | every part, days downwards; for durations read once |
| `COMPACT` | `3d`, `2h 30m`, `59m 50s` | two largest whole units, up to years, floored; for a duration inside a sentence |
| `PRECISE` | `0.4s`, `3.3s`, `45s`, `1m 30s` | tenths with the unit under 10s, `COMPACT` above; carries its unit, so the text must not append one. For cooldowns that can be under a second (1.247.0) |

API: `render(double, Style)`, `render(Duration, Style)`, `render(double)` —
AUTO, `render(double, String)` — style named the way a config names it
(`"tenths"`, `"1"`, `"s"`, ...), `styleOf(name)` — parse with AUTO fallback
(a typo in a config must not stop a boss bar from drawing).

Contracts:

- **Locale is fixed to US.** A host in Europe would otherwise render `3,3`
  from the same config another renders `3.3`.
- **Rounding is half-up.** Java's default half-even renders `0.25` as `0.2`,
  which reads as the countdown stalling.
- **Negative or non-finite input renders as zero** — a finished countdown
  reads `0.0`, never `-1.2`.
- Thread-safe: `DecimalFormat` is not, so each thread gets its own.
- **`FULL` rolls into days** (since 1.87.0). It counted hours upwards before,
  so a five day cooldown read `120h` and asked the reader to divide. It stops
  at days: a week and a month are approximations, and spelling out every part
  of a duration only to approximate the largest one is the worst of both.
- **Everything these styles write, `InputParser.duration()` reads back** — the
  same unit ladder and the same decimal. A duration a player can read is a
  duration an admin can type.

## Expressions — arithmetic from a config file

Since 1.63.0.

```java
double damage  = Expressions.evaluate("2 + %distance% * 0.5", player, 4.0);
double clamped = Expressions.evaluate("min(20, %hearts% * 2)", player, 20.0);
```

The companion of the condition parser: that one answers *whether*, this one
answers *how much*. A config that can say `damage: 2 + %kills% * 0.5` is the
difference between a server owner tuning a number and asking for a plugin
update.

Understood: `+ - * / % ^`, parentheses, unary sign, and the functions `min`,
`max`, `abs`, `floor`, `ceil`, `round`, `sqrt`. Nothing else, deliberately —
this is a formula in a YAML file, not a scripting language. `^` binds right,
so `2 ^ 3 ^ 2` is 512.

API:

| Call | Contract |
| --- | --- |
| `evaluate(formula, fallback)` | no placeholder pass |
| `evaluate(formula, player, fallback)` | player's placeholders resolved first |
| `evaluate(formula, player, data, fallback)` | with extra values, as `Placeholders.apply` takes them |
| `tryEvaluate(resolved)` | `OptionalDouble`; empty when unreadable |
| `compile(formula, variables...)` | a reusable `Formula`; throws `IllegalArgumentException` with the reason when unreadable (since 1.385.0) |

### Compiled formulas (since 1.385.0)

```java
Formula chance = Expressions.compile("6 + level * 4", "level");
double odds = chance.apply(3);          // 18
double safe = chance.applyOr(0, 3);     // the fallback instead of NaN
```

For a number worked out on a hot path, such as an ability's chance on every
hit: the text is parsed once and `apply` walks a tree. Variables are real
variables, not text substituted before parsing, so `level` never touches
`levels`. Names are letters, digits and `_`, matched ignoring case; a name
followed by `(` is always a function. Placeholders are not resolved: fill them
in first or pass the value as a variable.

- `apply(values...)` takes the values in the order the variables were
  declared; a missing one counts as `0`. Arithmetic with no answer at those
  values (division by zero, an infinity) answers `NaN`; `applyOr(fallback,
  values...)` answers the fallback.
- `isConstant()`: a formula naming none of its variables is worked out once,
  at compile.
- Immutable and safe to share between threads.

Contracts:

- **An unreadable formula returns the fallback.** A typo costs the owner their
  tuning, not the feature. `tryEvaluate` is for callers who need to tell "the
  formula said zero" from "the formula was broken" — to report the typo.
- **A division by zero is a broken formula, not an infinity.** So is any
  non-finite result: `Infinity` propagates into damage and cooldown numbers
  where it does far more harm than the fallback would.
- **A leftover placeholder is unreadable, not zero.** `%missing% + 1` returns
  the fallback rather than quietly becoming 1.
- **Deep nesting is a typo, not a crash.** `((((((...` is caught and reported
  as unreadable.
- Parsing touches no Bukkit state and is safe anywhere. Resolving placeholders
  is only as thread safe as the resolvers involved, which for PlaceholderAPI
  means the main thread; pass a `null` player from elsewhere.

## Condition — whether a comparison written in a config holds

Since 1.392.0.

```java
Condition unlocked = Condition.parse("%player_level% >= 5");   // parse once, at load
if (unlocked.problem() != null) logger.warning(unlocked.problem());
boolean met = unlocked.test(player, false);                      // unreadable counts as not met
boolean free = Condition.parse(text).test(side -> resolve(side), true);
```

The notation rewards, effects, schedules and holograms already read: a left
side, one of `>= <= == != > <`, a right side, placeholders resolved on both.
`==`/`!=` compare text ignoring case, the rest compare numbers. Blank holds;
`true`/`false`, written or as what a lone placeholder resolves to, mean
themselves.

Contracts:

- **Unreadable is the caller's choice.** Each `test` names what an unreadable
  condition answers: `true` where a typo must not withhold something (a
  reward), `false` where it must not grant something (a quest step). The
  module's own internal evaluator keeps failing open, as it always has.
- **`problem()` is known at parse** (no operator, a missing side), so it can
  be reported once at load. A side that does not resolve to a number is only
  known when tested, and answers the same fallback.
- **The operator is found in the text as written**, so a placeholder whose
  value contains `>` cannot move it.
- Immutable and safe to share; placeholder resolution is only as thread safe
  as its resolvers.

Two neighbours people look for here: a written length of time (`30s`,
`1m30s`, `2h`, `1d`, bare seconds) is `InputParser.duration().parse(text)`
(`.optional()`, or `.error()` for why it was refused) or
`Ticks.parseSeconds(text, fallback)`; a `KEY|volume|pitch` sound is
`Effects.soundFrom(line).show(player)` (`net.exylia.lib.effect`).

## Weighted — one entry, rolled by weight

Since 1.258.0.

```java
Material block = Weighted.pick(blocks, BlockEntry::weight).material();
```

| Call | Contract |
| --- | --- |
| `pick(entries, weight)` | `null` only for an empty list |
| `pick(entries, weight, random)` | the same with a given `RandomGenerator`, for tests |

- **Zero or negative weights are never rolled.**
- **All-zero weights pick evenly** rather than nothing: a list an admin filled
  with zeros still works.

## FairRoll — a weighted roll that remembers the player

*Since 1.379.0.*

```java
FairRoll<Kit> roll = FairRoll.of(kits, Kit::weight, Kit::id, Kit::rank)
        .avoidRecent(3)                                        // not one of the last 3 results
        .rules(List.of(new FairRoll.Rule("epic", 3, 10)));     // 10 rolls in a row below rank 3 force one

FairRoll.Result<Kit> result = roll.roll(profile.luck());       // picked(), forced(), luck()
profile = profile.withLuck(result.luck());                     // stored by the caller, per player

List<Kit> offer = roll.rollDistinct(luck, 3, random);          // a draft: distinct, the first with pity
luck = roll.record(luck, chosen);                              // what the player kept
```

| Call | Contract |
| --- | --- |
| `of(entries, weight, key, tier)` | a roll over a copy of the entries; tiers are numbers, higher is rarer |
| `avoidRecent(n)` / `rules(list)` | a new roll with anti-repeat / guarantees; the roll itself is immutable |
| `roll(luck[, random])` | one entry, and the `Luck` after it; `picked` is `null` only for an empty list |
| `rollDistinct(luck, n, random)` | up to `n` different entries, the first rolled as `roll` rolls; records nothing |
| `record(luck, entry)` | the luck after receiving `entry` |

- **`Luck(recent, misses)`** is plain data the caller stores: the keys of the
  latest results (at most `avoidRecent`) and, per rule name, the rolls in a row
  below its tier. `Luck.NONE` is a player who never rolled.
- **Anti-repeat gives way.** When leaving the recent keys out would leave
  nothing, they are rolled again rather than nothing.
- **A rule is due** once its misses reach `after`; the roll then draws only
  among entries of at least its tier and the count restarts. Several due: the
  highest tier wins. A rule nothing in the list satisfies is ignored, and its
  count keeps growing. `after` of `0` or less turns a rule off.
- Weights follow `Weighted`. Rules are keyed by name, so reordering them keeps
  every stored count.

## CommandLabels — is this command on the allowlist

*Since 1.380.0.*

```java
if (!CommandLabels.listed(event.getMessage(), config.allowedCommands())) event.setCancelled(true);
String label = CommandLabels.label("/Essentials:MSG Bob");   // "msg"
```

| Call | Contract |
| --- | --- |
| `label(line)` | the label, lower case, without the slash or a `plugin:` prefix; empty for none or `null` |
| `listed(line, allowed)` | whether the label is one of the entries, each written with or without a slash, any case; `false` for an empty label |

The stays' join recovery reads command labels the same way.

## PermissionNumbers — numbers granted by permission

*Since 1.319.0.*

```java
int vaults = PermissionNumbers.highest(player, "myplugin.vaults.amount.", settings.defaultVaults());
```

The largest whole number behind the prefix among the player's effective
permissions, or the fallback when none carries one. A node set to `false`
grants nothing and a tail that is not a number is skipped. Read it on the thread
that owns the player.

`lowest(player, prefix, fallback)` (since 1.424.0) is the same read for values
where less is the perk, such as a cooldown, a warmup or a tax:
`PermissionNumbers.lowest(player, "myplugin.cooldown.", settings.cooldownSeconds())`.

`limit(player, prefix, fallback)` (since 1.432.0) is the read for a cap granted
in tiers (`myplugin.limit.5`, `myplugin.limit.10`): the highest number, or
`PermissionNumbers.UNLIMITED` (`Integer.MAX_VALUE`) when the player holds a node
ending in `unlimited` or `*`. Compare with `count < limit` and unlimited needs
no special case. Only nodes the player holds count, so an operator is capped
too unless the plugin declares `<prefix>unlimited` with `default: op`.

```java
int cap = PermissionNumbers.limit(player, "exyliaspawners.limit.", settings.defaultLimit());
if (owned >= cap) refuse();
```

## PlayerStates — god mode and vanish kept by other plugins

*Since 1.332.0.*

```java
if (PlayerStates.disableGod(player)) { ... }
PlayerStates.disableVanish(player);
boolean hidden = PlayerStates.isVanished(player);
```

| Method | Contract |
| --- | --- |
| `isGod(player)` | god mode in EssentialsX or CMI, or Bukkit `isInvulnerable()` |
| `disableGod(player)` | turns it off in each of them; `true` when it was on anywhere |
| `isVanished(player)` | the `vanished` metadata (SuperVanish, PremiumVanish, EssentialsX, CMI), or EssentialsX/CMI's own flag |
| `disableVanish(player)` | turns vanish off in EssentialsX and CMI; other vanish plugins have no public switch and are left alone |

EssentialsX and CMI are reached by reflection through their plugin instance, so
neither is a dependency; a server without them pays a lookup, and a call that
cannot be made answers `false`. Call it on the thread that owns the player.

CMI keeps god mode in two places, both checked against the CMI API jar
(9.8.6.4): `/god` lives on its NMS layer (`getNMS().getGodMode(player)` /
`changeGodMode(player, false)`) and timed god on the user (`isTgod()` /
`setTgod(0)`). `CMIUser` has `isGod()` but no `setGod`, which is why
1.332.0's CMI branch never turned god mode off (fixed in 1.335.0).

## PvpZones — is PvP refused here

*Since 1.335.0.*

```java
Set<PvpZones.Source> sources = EnumSet.allOf(PvpZones.Source.class);
if (PvpZones.isDenied(to, player, sources)) {
    event.setTo(event.getFrom());       // a tagged player walking into a safe zone
}

// a scan: no Location per block
boolean wall = PvpZones.denies(PvpZones.Source.TOWNY, world, x, y, z, player);
```

| Source | Refuses where |
| --- | --- |
| `WORLDGUARD` | a region (or `__global__`) sets `pvp deny` |
| `EXYLIA_REGIONS` | an ExyliaLib region resolves `pvp` to `false` |
| `LANDS` | an area where the player's role lacks `ATTACK_PLAYER` (needs the player; `null` skips it) |
| `GRIEF_PREVENTION` | a claim `claimIsPvPSafeZone` says yes to, in a world where GP's PvP rules apply |
| `TOWNY` | `TownyAPI.isPVP(location)` is `false` (town blocks and wilderness) |
| `SUPERIOR_SKYBLOCK` | an island without the `PVP` island flag |

The caller names the sources, so a plugin exposes each as a switch in its own
config. `Source.available()` says whether the plugin behind one is enabled (for `EXYLIA_REGIONS`, whether any region is registered).

### Games that fight inside a refused region

*Since 1.682.0.* An arena built inside a WorldGuard region with `pvp deny` (a
hub, a spawn, `__global__`) gets no hits at all. A game declares which hits it
runs, and WorldGuard's refusal is lifted for those (through its
`DisallowedPVPEvent`); every other refusal, the game's own included, still applies.

```java
PvpZones.allow(this, (attacker, victim) -> match.fighting(attacker, victim));
```

Answer only for two players fighting each other now, never for a whole world
or lobby, or a spawn kept safe by a region stops being safe. Asked on the
victim's thread: read memory. Released with the plugin (`unallow` to take it back).
Every claim plugin is reached by reflection through its own class loader and
resolved once per plugin instance; one that is missing, cannot be resolved or
throws answers "allowed" and is logged once. Ask on the thread that owns the
location.

## Totp — authenticator app codes

Since 1.352.0. RFC 6238 one-time passwords, the six digits Google
Authenticator, Authy, Aegis or 1Password show: HMAC-SHA1, 30-second steps,
six digits (the only parameters every app honours).

```java
String secret = Totp.newSecret();                    // 160 bits, base32; store it sealed
String uri = Totp.uri("My Server", name, secret);    // what the app imports

long step = Totp.verify(secret, typed, System.currentTimeMillis());
if (step < 0 || step <= lastStep) refuse();          // wrong, or a code already used
```

`verify` accepts the step on either side of now, ignores spaces (`123 456`),
compares in constant time, and returns the matched step so the caller can
refuse a replay. `code(secret, step)`, `base32` and `base32Decode` are public
for tests and manual entry. Time is a parameter: no clock to inject.

## QrCodes — QR codes and map pixels

Since 1.352.0. `QrCodes.matrix(text)` is the code as `boolean[row][column]`;
`QrCodes.mapPixels(text)` draws it centred on a 128×128 map (`MAP_WHITE` and
`MAP_BLACK` colour ids, row by row), ready for
[`HeldMaps.show`](packets.md#heldmaps). Error correction M; a map fits about
200 characters, more throws `IllegalArgumentException`. Encoding is ZXing core,
shaded and relocated to `net.exylia.lib.internal.zxing`.

## PeriodClock — days and weeks that start at a reset hour

*Since 1.381.0.*

```java
PeriodClock clock = PeriodClock.of("Europe/Madrid", 5, DayOfWeek.MONDAY);
String today = clock.key(PeriodClock.Period.DAILY);       // "2026-10-27"
long left = clock.remaining(PeriodClock.Period.WEEKLY);   // millis until the week rolls over
```

When daily and weekly things roll over: missions, daily rewards, limits.
Everything is derived from the wall clock, so nothing is scheduled and a server
that was down over a reset needs no catch-up: a player who comes back after a
week is simply in another period than their rows say.

| Call | Contract |
| --- | --- |
| `of(timezone, resetHour, weekStart)` | a clock; blank or unknown zone is the server's, the hour wraps into 0-23 |
| `key(period[, moment])` | the period's name, its first day as `2026-10-27`: the same on every server of a network for the same instant |
| `previousKey(period)` | the name of the period before the current one |
| `startsAt / endsAt(period, moment)` | epoch millis |
| `remaining(period)` | millis left of the current period, never negative |

- A day starts at the reset hour, not at midnight: 03:00 with a reset hour of 5
  is still yesterday. A week starts on `weekStart`, a month on its first day,
  a year on the first of January (`Period.YEARLY`, since 1.563.0), all at the
  reset hour.
- Cheap enough to build on every call, which is how a reloaded hour or zone is
  picked up; zone ids are parsed once per distinct value. Pure, any thread.

## Upgrades — levels a player buys one at a time

*Since 1.381.0.* Package `net.exylia.lib.util.upgrade`.

```java
Upgrade luck = new Upgrade("luck", 10, "250 * %level% ^ 1.5", "gems", "%level% * 2", Map.of("level", 5));

luck.price(3);                       // what level 3 costs
luck.effect(owned);                  // the value the plugin applies at the level owned
luck.check(owned, profile::value);   // MAXED, LOCKED (requirement, needed) or READY (next, price)

Upgrades.buy(uuid, luck, owned, profile::value, level -> profile.raise("luck", level))
        .thenAccept(purchase -> { if (!purchase.bought()) tell(purchase); });
```

Every plugin with "spend currency to raise a level" wrote the same loop: a cost
curve, a cap, a requirement, a charge, and a second click that charged twice.

| Type / call | Contract |
| --- | --- |
| `Upgrade(id, maxLevel, cost, currency, effect, requirements)` | immutable; id lower case, max at least 1, blank currency is the default one; a no-argument default for config records |
| `price(level)` | the cost formula with `%level%` = the level being bought and `%max%`; two decimals, never negative; zero outside `1..max` or unreadable |
| `effect(level)` | the effect formula at the level owned (0 included), clamped to `0..max`; 0 when unreadable |
| `check(owned, progress)` | `Check(state, next, price, requirement, needed)`; requirements checked in map order, the first one short is named |
| `Upgrade(id, maxLevel, cost, currency, effect, requirements, permission, levels)` | the full record (1.432.0): `permission` is needed for every level, blank for none; `levels` overrides single levels by number; a written level above `maxLevel` raises it, a key that is no number is dropped |
| `Upgrade.Level(cost, currency, permission, requirements, values)` | one level written on its own; blank text and empty maps inherit the track; `requirements` are added to the track's; `values` are named numbers (`radius-bonus`, `max-members`) |
| `level(n)`, `currency(n)`, `permission(n)`, `requirements(n)` | what level `n` uses once its overrides are applied; `price(n)` uses the level's own cost formula when it writes one |
| `value(level, name, fallback)` | the named value at the level owned, or at the closest level below that writes it; `fallback` before any |
| `check(owned, progress, permitted)` | as `check`, then the level's permission: missing is `LOCKED` with `requirement = Upgrade.PERMISSION` (`"permission"`), `needed = 0`. The two-argument `check` ignores permissions |
| `problems()` | what does not read, for a load-time warning, per-level costs included |
| `Upgrades.buy(uuid, upgrade, owned, progress, store)` | `CompletableFuture<Purchase>`, never exceptional; `store` gets the level bought, once, before the guard opens (1.384.0). The overload without `store` leaves storing to the caller and is open to a double charge |
| `Upgrades.buy(player, upgrade, owned, progress, store)` | the online-player overload (1.432.0): permissions read with `player.hasPermission` on the calling thread, which must be the player's |
| `Upgrades.price(upgrade, level)` | the level's price through `Economy.format` in its own currency |
| `Upgrades.placeholders(upgrade, owned, check)` | plain values for a menu card: `level`, `max_level`, `next_level`, `price` (empty when maxed), `currency`, `effect`, `next_effect`, `state` (`maxed`/`locked`/`ready`), `requirement`, `needed`. Labels like "Maxed" or "Free" stay the plugin's messages |
| `Purchase` | `outcome` (`BOUGHT`, `MAXED`, `LOCKED`, `INSUFFICIENT_FUNDS` with `shortfall`, `BUSY`, `FAILED`), `level`, `price`, `requirement`, `needed`, `response` |

- **Charged through `Economy.of(currency).withdrawLater`**, in the currency of
  the level being bought, so a purchase works from any thread and in every
  currency, items and experience included: an item price is a registered
  `ItemCurrency` id. The
  transaction reason is `upgrade:<id>`. A free level is bought without a charge.
- **One purchase at a time per player and upgrade id**: a second click while the
  charge is under way answers `BUSY`. The library stores no levels; the plugin
  raises its own in `store`, which runs before the guard opens, so the next
  click never reads the old level and pays for it twice.
- Requirement names are the plugin's (`level`, `prestige`, `kills`): `progress`
  answers the player's value of each one.
- Formulas are `Expressions`: no placeholders other than `%level%` and `%max%`,
  so nothing touches PlaceholderAPI and every call is pure.
- **Written as config** (1.432.0), a track mixes formulas and levels written
  one by one, so a plugin whose levels are a hand-written table (cost, a
  permission and a few limits per level) and one whose levels are a curve read
  the same record:

  ```yaml
  speed:
    id: speed
    max-level: 5
    cost: '1000 * %level%'
    currency: coins
    effect: '%level%'
    requirements: {}
    permission: ''
    levels:
      '5': { cost: '64', currency: diamonds, permission: 'myplugin.speed.max', requirements: {}, values: { delay: 100 } }
  ```

## Curve — endless level tracks

*Since 1.631.0.* `net.exylia.lib.util.upgrade.Curve`.

```java
Curve strength = new Curve(new BigDecimal("50"), new BigDecimal("1.15"), 100, 0.5);
strength.price(owned);                // the next level: 50 × 1.15^owned
strength.price(owned, 10);            // the next ten bought together
strength.affordable(owned, balance);  // how many of the next levels the balance pays for ("buy max")
strength.levels(owned);               // what the levels owned are worth: 200 past a cap of 100 count as 110
```

For idle and clicker games, whose tracks never end and whose prices outgrow a
`double` long before the game does. `Upgrade` stays the track for levels with a
maximum, formulas, requirements and a charge.

| Call | Contract |
| --- | --- |
| `Curve(base, growth, softCap, falloff)` | `base` positive, `growth` 1 or more, `falloff` in (0, 1]; `softCap` 0 or less counts every level in full. `Curve(base, growth)` is that with no cap |
| `price(owned)` | `base × growth^owned`, in `BigDecimal` with twenty significant digits (`Curve.MC`) |
| `price(owned, count)` | the next `count` levels together (a geometric series); zero for none |
| `affordable(owned, budget)` | the most levels `price(owned, count)` fits in `budget`; estimated with logarithms that never overflow, then settled exactly |
| `levels(owned)` | effective levels: in full up to `softCap`, then `softCap + (owned − softCap)^falloff`, so each level past the cap is worth less but never nothing |

- The plugin keeps the levels, charges the price and applies `levels(owned)` to
  whatever the level raises; the curve is pure math and any thread may call it.
- A rebirth ladder is the same record: `new Curve(cost, growth).price(rebirths)`,
  and multi-rebirth is `affordable`.

## DecayingCounter — volumes with a half-life

Since 1.478.0. How much of something happened *recently*: a market that pays
less for a flooded target and recovers when it is left alone, a spam score, a
trending list.

```java
DecayingCounter mined = DecayingCounter.local(Duration.ofHours(2));
mined.add("diamond_ore", 1);
double recent = mined.value("diamond_ore");   // halves every two hours without adds
Map<String, Double> all = mined.values();      // every key, decayed to now

DecayingCounter market = DecayingCounter.shared(this, "jobs-market", Duration.ofHours(2));
```

- Each key keeps one value and the instant of its last add; a read decays it
  to now: `value * 2^(-elapsed / halfLife)` (`DecayingCounter.decay`, public and
  pure). There is no timer.
- A negative `add` takes away; a value never goes below zero.
- `addLocal(key, amount)` (1.480.0) adds on this server only, never sent to
  peers: for re-seeding a counter rebuilt with a new half-life from the old
  one's `values()`, which every server already holds.
- An untouched key is dropped after 32 half-lives (under a billionth of what it
  was). At most 100,000 keys.
- **`shared`** sends what this server added every five seconds on a
  [`Channels`](redis.md) channel named `decaying:<name>` and adds what peers
  send, aged by the batch's timestamp. Without Redis it is local. A server
  that starts later counts from then on, and a batch lost during a restart is
  forgiven within a few half-lives. Keys with a line break stay local. It stops
  with its plugin or on `close()`.
- Safe from any thread, memory only.

## CarriedItems — count and take what a player carries

Since 1.480.0. The items an order, a delivery or a sale takes from a player:
the hotbar and the 27 storage slots, never armour, the off hand or the
crafting grid.

```java
Predicate<ItemStack> wheat = CarriedItems.matching("wheat");     // "minecraft:wheat", "nexo:ruby"
int carried = CarriedItems.count(player.getInventory(), wheat);
List<ItemStack> taken = CarriedItems.take(player.getInventory(), wheat, 64);
int units = CarriedItems.amount(taken);
```

| Method | What it does |
| --- | --- |
| `matching(id)` | the exact item: a Nexo, Oraxen, ItemsAdder or CraftEngine id matches only that plugin's item; a vanilla material only a plain stack (no meta at all) |
| `similar(template)` | `ItemStack.isSimilar` against a copy of the template |
| `count(inventory, accepts)` | the amount in slots 0-35 the test accepts |
| `take(inventory, accepts, max)` | takes up to `max`, hotbar first; answers copies of what it took, one per slot |
| `amount(stacks)` | the stacks' amounts together |

- Any other rule is a `Predicate<ItemStack>` of your own.
- Call on the player's thread (`runAtEntity`): a take is one pass there, so
  nothing changes the inventory between the count and the removal.

## SpawnOrigin — where a mob came from

Since 1.478.0. Whether a mob came from a spawner, an egg, breeding or the world,
for rules that pay less for farms.

```java
if (SpawnOrigin.of(entity).playerMade()) return;   // SPAWNER, EGG or BREEDING
```

| Origin | Spawn reasons |
| --- | --- |
| `NATURAL` | natural spawns, chunk generation, jockeys, raids, patrols, reinforcements, portals, beehives, conversions and splits |
| `SPAWNER` | `SPAWNER`, `TRIAL_SPAWNER`, `OMINOUS_ITEM_SPAWNER` |
| `EGG` | `SPAWNER_EGG`, `DISPENSE_EGG`, `EGG` (thrown), `BUCKET` |
| `BREEDING` | `BREEDING`, `DUPLICATION` (allays) |
| `BUILT` | snow golems, iron golems, withers |
| `PLUGIN` | `CUSTOM`, `COMMAND`, `DEFAULT` |
| `OTHER` | anything else (pearls, shoulders, effects, enchantments, a reason newer than the table) |

- **Read from Paper's spawn reason**, which Paper saves with the entity, so
  the answer survives restarts and unloads. No tag is written for that.
- **Conversions inherit.** A mob made from another (slime split, drowned,
  witch, zombie villager, sheared mooshroom: `EntityTransformEvent`) gets the
  parent's origin in its persistent data (`exylialib:spawn_origin`), so the
  children of a spawner slime stay `SPAWNER`. Only non-natural parents write
  the tag. A conversion that happened before the library ran falls back to the
  child's own reason.
- `SpawnOrigin.ofReason(String)` maps a reason by name, so a reason newer than
  1.21.4 is read without breaking older servers.
- Ask from the thread that owns the entity.

## Elo — ratings for duels, free-for-alls and tables (since 1.785.0)

Pure arithmetic; the plugin stores ratings and adds its own rules (caps,
placement games, loss protection) on top.

```java
double change = Elo.delta(1200, 1100, 1, 32);                       // one-on-one: 1 win, 0.5 draw, 0 loss
List<Elo.Team> field = List.of(new Elo.Team(1, 1200, 1), new Elo.Team(2, 1000, 2), new Elo.Team(3, 1100, 2));
int next = Elo.apply(1200, Elo.delta(field.get(0), field, 32));      // placement: ahead 1, same place 0.5
int[] table = Elo.deltas(new int[]{1000, 1080}, Set.of(0), new double[]{Elo.k(3, 10, 40, 20), 20}); // winners vs the rest
int season = Elo.softReset(next, 1000, 0.5);                         // keep half the distance from 1000
int tier = Elo.tier(season, 1000, 1200, 1500);                       // 0 below 1000, 3 from 1500
```

- `delta(team, field, k)` averages over the opponents, so a big field moves a
  rating no more than a duel; a field of one is 0.
- `deltas` scores each winner against each loser only (teammates are not
  scored), every pair as a draw when nobody won, averaged over every other seat.
- `apply` rounds and never goes below 0, or below the floor passed.

Replaces the copies in SkyWarsCore, UhcCore, Tabletop and PracticeCore.

## Source and tests

- Public: `util/Effects.java`, `util/TimeFormats.java`,
  `util/Expressions.java`, `util/Formula.java`, `util/Condition.java`, `util/Weighted.java`, `util/FairRoll.java`, `util/CommandLabels.java`, `util/PeriodClock.java`, `util/upgrade/Upgrade.java`, `Upgrades.java`, `Purchase.java`, `util/PlayerStates.java`, `util/PvpZones.java` (and `util/BuildZones.java`, on its [own page](build-zones.md)), `util/Totp.java`, `util/QrCodes.java`, `util/DecayingCounter.java`, `util/SpawnOrigin.java`, `util/CarriedItems.java`, `util/Elo.java` (plus the cooldown classes on their own page).
- Internal: `util/internal/CooldownStore.java`, `util/internal/ClaimPvp.java` (the claim plugins), `util/internal/ClaimHooks.java` (their hook cache, shared with `ClaimBuild`), `util/worldguard/internal/WorldGuardAccess.pvpDenied`, `util/internal/SpawnOriginListener.java` (origin carried over transforms).
- Tests: `src/test/java/net/exylia/lib/util/EffectsTest.java`,
  `TimeFormatsTest.java`, `ExpressionsTest.java`, `ConditionTest.java`, `WeightedTest.java`, `FairRollTest.java`, `CommandLabelsTest.java`, `PeriodClockTest.java`, `upgrade/UpgradesTest.java`, `TotpTest.java`,
  `DecayingCounterTest.java`, `SpawnOriginTest.java`, `CarriedItemsTest.java`,
  `QrCodesTest.java` (scans the map pixels back with ZXing's reader), `EloTest.java`.
