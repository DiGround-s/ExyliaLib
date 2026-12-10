# Public API

The contract third-party developers write against. One artifact,
`net.exylia:exylia-api`, covering every Exylia plugin. Since ExyliaLib 1.112.0;
the survival events arrived in 1.113.0, mine breaks in 1.131.0, and on-demand
actions and lifecycle events across the suite in 1.133.0 (`exylia-api` 1.3.0),
and the aim trainer in 1.153.0 (`exylia-api` 1.6.0).

Entry point: `net.exylia.lib.api.ExyliaAPI`.

## For developers consuming Exylia

```gradle
repositories {
    maven { url 'https://jitpack.io' }
}

dependencies {
    compileOnly 'com.github.DiGround-s.ExyliaLib:exylia-api:v1.651.0'
}
```

```yaml
# plugin.yml
depend: [ ExyliaLib ]
```

```java
ExyliaAPI.get(ClansService.class)
         .flatMap(clans -> clans.clanOf(player.getUniqueId()))
         .ifPresent(clan -> player.sendMessage("Clan: " + clan.name()));
```

`compileOnly` is not a suggestion. The classes ship inside `ExyliaLib.jar`, and
a second copy shaded into a consumer's own jar would be a different `Class`
loaded by a different classloader — every service lookup would then miss.

Three ways in, all on `ExyliaAPI`:

| Call | For |
| --- | --- |
| `get(Service.class)` | soft integration — `Optional`, empty when the plugin is absent |
| `require(Service.class)` | hard `depend` — throws when the plugin is absent |
| `isAvailable(Service.class)` | a capability check, without unwrapping |

Services register when their plugin enables, so resolve one at the point of use
or from `ServerLoadEvent`, never by caching a reference in your own `onEnable`.

## Why the contract lives in the library

Every Exylia plugin ships as a Lukittu loader jar: the server loads a small
loader `JavaPlugin`, which decrypts the real plugin into a `LukittuClassLoader`
of its own. Bukkit's soft-dependency delegation reaches the loader's classloader
and stops there.

So an interface shipped inside a plugin is invisible to every other plugin, no
matter what either `plugin.yml` says — and a copy shipped in both is two
different classes, which makes every lookup miss. ExyliaLib is a normal plugin
with a normal `PluginClassLoader` that everything on the server can see, so the
contract lives there and nowhere else.

That is also why an `-api` artifact per plugin cannot work on its own: the
artifact would have to be loaded by ExyliaLib's classloader anyway, which makes
it one artifact rather than twenty.

## Structure

```
net.exylia.lib.api
├── ExyliaAPI                  the entry point
└── <domain>
    ├── <Domain>Service        the interface
    ├── <records, enums>       the values it returns
    └── event                  the Bukkit events the plugin fires
```

One package per plugin. Every type in it is paper-api, the JDK, or another type
from the same package — the module depends on nothing else, so nothing a
consumer resolves can drift from what the server loads.

## Versioning

JitPack names a build after the ExyliaLib release tag, so the dependency is
`exylia-api:v<release>` (for example `v1.651.0`, the first with
`EventsService#forceJoin`). The API's own number below is the one the
`@since` tags carry; it is not a JitPack version.

`exylia-api` is versioned separately from ExyliaLib, and semantic versioning
applies to it and to nothing else in the project. ExyliaLib's own version moves
whenever its internals move; the API's version moves only when the contract
does, so a developer targeting `exylia-api:1.0.0` is not disturbed by library
releases.

`exylia-api` 2.0.0 replaced the first board-game contract whole: written for
menu boards, rounds and modes, it described a plugin that no longer exists, and
no plugin implemented or consumed it.

`exylia-api` 2.1.0 deprecated `MarketLogEvent` (plugins record into ExyliaLib's
`net.exylia.lib.log.Logs` since ExyliaLib 1.296.0, see [logs.md](logs.md)) and
gave `SurvivalService.crateKeys` and `giveCrateKeys`, deprecated since 1.10.0,
default bodies answering `0` and `false`, so an implementation no longer
carries stubs for them.

`exylia-api` 2.2.0 added `SpecialsService.isSpecialProjectile`, so a plugin
applying vanilla rules to thrown items (ExyliaCombat's pearl cooldown) can tell
a projectile a special item launched from a player's own throw. It defaults to
`false`.

`exylia-api` 3.0.0 replaced that package with `api.tabletop`, for the plugin
that runs player-against-player board games (ExyliaTabletop): `TableService`,
`TableGameInfo`, `TableMatch`, `TableSeat`, `TableStats`, `MatchState`,
`EndReason` and the `TableMatch*Event`s, the same capability as before under
neutral names. The game category enum is gone, since every game the contract
describes is played against another player. A removal is a major release; the
package's only implementation moved with it.

`exylia-api` 3.2.0 (ExyliaLib 1.383.0) added `api.duels.DuelKitSource`, the
other direction from a service: a plugin that owns kits (ExyliaRandomKitsCore)
registers one and ExyliaDuels offers its kits in kit duels. ExyliaDuels reads
every registration (`ServicesManager.getRegistrations`), so several sources
sit side by side, and equips both players with the same seed so a rolled kit
is the same kit for both. See [Kit sources for duels](#kit-sources-for-duels).

`exylia-api` 3.4.0 (ExyliaLib 1.391.0) added `api.journey` for ExyliaJourney:
`JourneyService` (start, stop, complete and reset a journey; a player's running
journeys as `JourneyProgress`; `state`; `trigger(player, key, amount)` for
`CUSTOM` objectives; `playCinematic`; the journey and cinematic ids),
`JourneyState`, `StartResult`, and the events `JourneyStartEvent`
(cancellable), `JourneyStepCompleteEvent`, `JourneyCompleteEvent` and
`JourneySkipEvent`.

`exylia-api` 3.5.0 (ExyliaLib 1.412.0) opened ExyliaPracticeCore's kits and
arenas to other modes (events, FFA, sandbox, bots). `PracticeService` gained
`kitItems` (`KitItems`: the kit's own items, never a loadout), `kitRules`
(`KitRules`), `applyKitEffects` (attributes, start values and potion effects;
`applyKit` sets items only), `arenaLayout` (`ArenaLayout`) and
`acquireArena`/`releaseArena` (`ArenaLease`, a reserved arena copy regenerated
on release). `ArenaUsage.EVENT` lets admins set arenas aside for those modes;
`acquireArena` does not check usages, so filter on it yourself. All of them are
`default` methods, so nothing that compiled before breaks.

`exylia-api` 3.6.0 (ExyliaLib 1.480.0) added `api.jobs` for ExyliaJobs:
`JobsService` (`jobIds`, `jobsOf(player)` as `JobLevel(jobId, level, xp,
prestige)`, `level(player, jobId)`) and the events `JobJoinEvent`,
`JobLeaveEvent`, `JobPayoutEvent` (money and experience settable),
`JobPerkChosenEvent`, `JobPrestigeEvent` (all cancellable),
`JobLevelUpEvent` and `WorkOrderFilledEvent`. The events live here, not in
the plugin, because a Lukittu-loaded plugin's own event classes are invisible
to every other plugin (see [Why the contract lives in the
library](#why-the-contract-lives-in-the-library)).

`exylia-api` 3.7.0 (ExyliaLib 1.486.0) let other plugins keep a replay in
ExyliaStaff. `StaffService.saveReplay(reason, about, aboutName, at, detail,
recording)` takes a recording the caller cut itself (the bytes of ExyliaLib's
`Replay#toBytes()`, terrain inline) and stores it as a staff replay listed under
`about`, with the `ReplayReason` (`RAID`) as its cause and `detail` as its line;
it completes with the replay's id off the server's thread, and exceptionally
when the replay module is off. `watchReplay(viewer, id)` opens a saved replay
the way `/staffreplay watch <id>` does. Both are `default` methods: an older
ExyliaStaff answers a failed future and `false`, so a caller keeps the replay
itself instead. ExyliaProtections uses it for the minute before a base is
raided.

`exylia-api` 3.8.0 (ExyliaLib 1.649.0) makes the killcam a killer's cosmetic.
`KillEffectService.killCamStyle(killer)` answers the `KillCamStyle` (an id and
its settings map) the killer equipped in ExyliaKillEffect, or empty for the
killcam's own style; ExyliaKillCam reads the keys it knows over its default
and ignores the rest. A `default` method: an older ExyliaKillEffect answers
empty.

`exylia-api` 3.10.0 (ExyliaLib 1.652.0) adds `KillEffectService.drawsBody(id)`:
whether an effect puts a ragdoll of its own where the player fell, so a killcam
that replays it hides the recorded body and draws no second one of its own.

Adding a method to a service interface is a minor release: it breaks
implementations, all of which are ours, and no consumers. Changing or removing
one is a major release, so it does not happen — curate the surface before
publishing it rather than after.

## For maintainers adding a plugin's API

Everything lives in `ExyliaLib/exylia-api/`, a Gradle module on ExyliaLib's
`shade` configuration: its classes are bundled into `ExyliaLib.jar` and kept out
of ExyliaLib's published POM.

1. Write `net.exylia.lib.api.<domain>.<Domain>Service` plus its records, enums
   and events in `exylia-api`. Only paper-api, the JDK, and
   `org.jetbrains.annotations` — no library internals, no plugin types.
2. Write `net.exylia.<plugin>.api.<Domain>ServiceImpl` in the plugin. It
   delegates to the plugin's existing internal facade and translates types.
   Nothing else.
3. Register from the plugin's `start(...)`, after the managers it reads exist:

   ```java
   loader.getPlugin().getServer().getServicesManager()
         .register(ClansService.class, new ClansServiceImpl(), loader.getPlugin(),
                   ServicePriority.Normal);
   ```

   Never unregister. Bukkit drops every registration a plugin owns when that
   plugin disables, which is exactly the lifetime wanted.

The plugin's own code keeps calling its own internal facade. Routing internal
calls through `ServicesManager` would mean asking Bukkit for a reference to
ourselves, would break on anything that runs before the registration, and would
freeze every internal signature into a contract we could no longer change.

Public events are the one thing that moves rather than being wrapped: a Bukkit
event is only listenable by a third party when its class is loaded by a
classloader that third party can see, so the class lives in `exylia-api` and the
plugin imports it from there.

## Services

Twenty-six services across twenty-five plugins, plus one plugin that publishes
only events. Every one is reached the same way:
`ExyliaAPI.get(<Service>.class)`. The event counts leave out abstract bases
such as `TableEvent` and `PracticeEvent`.

| Package | Service | Plugin | Events |
| --- | --- | --- | --- |
| `api.armorskin` | `ArmorSkinService` | ExyliaArmorSkin | 2 |
| `api.armortrims` | `ArmorTrimService` | ExyliaArmorTrims | 2 |
| `api.arrows` | `ArrowsService` | ExyliaArrows | 1 |
| `api.capture` | `CaptureService` (`defineKoth`, `defineConquest`, `remove`, `ownedBy`, `rotate`, `stopRotation`; `CaptureEndEvent#getWinnerClan`, exylia-api 3.16.0) | ExyliaCapture | 3 |
| `api.chatcosmetics` | `CosmeticsService`, `ChatService` | ExyliaChatCosmetics | 10 |
| `api.clans` | `ClansService` (`claimAt`, `claimsOf`, `freezeDtr`, `applyPreset`; event `ClanDtrLossEvent`, exylia-api 3.15.0) | ExyliaClans | 9 |
| `api.crates` | `CratesService` (`place`, `unplace`, exylia-api 3.17.0) | ExyliaCrates | 1 |
| `api.classes` | `ClassesService` | ExyliaClasses | 3 |
| `api.enchants` | `EnchantsService` (`enchants`, `enchant`, `registerLevelSource`, `registerEffect`, `refresh`, `level`) (exylia-api 3.13.0) | ExyliaEnchants | — |
| `api.warzone` | `WarzoneService` (`startDrop`, `defineRegenZone`, `removeRegenZone`, exylia-api 3.17.0) | ExyliaWarzone | — |
| `api.events` | `EventsService` | ExyliaEvents | 6 |
| `api.ffa` | `FfaService` | ExyliaFFA | 4 |
| `api.hiteffect` | `HitEffectService` | ExyliaHitEffect | 1 |
| `api.jobs` | `JobsService` | ExyliaJobs | 7 |
| `api.journey` | `JourneyService` | ExyliaJourney | 4 |
| `api.killeffect` | `KillEffectService` | ExyliaKillEffect | 1 |
| `api.market` | `MarketService` (`isModuleEnabled`, `autoSell`); events `MarketDealEvent`, `MarketLogEvent` (deprecated, see [logs.md](logs.md)), `TradeRequestEvent`, `SellWandUseEvent` | ExyliaMarket | 2 |
| `api.pearls` | `PearlsService` | ExyliaPearls | 1 |
| `api.practice` | `PracticeService` | ExyliaPracticeCore | 8 |
| `api.practicebot` | `PracticeBotService` | ExyliaPracticeBotV3 | 2 |
| `api.sandbox` | `SandBoxService` | ExyliaSandBox | 3 |
| `api.shields` | `ShieldsService` | ExyliaShields | 2 |
| `api.store` | `StoreService` (`orders`, `activeGoal`); events `StorePurchaseEvent`, `StoreRefundEvent`, `StoreGoalReachedEvent` (exylia-api 3.11.0) | ExyliaStore | 3 |
| `api.specials` | `SpecialsService` | ExyliaSpecialsV3 | 3 |
| `api.staff` | `StaffService` | ExyliaStaff | 5 |
| `api.survival` | `SurvivalService` | ExyliaSurvivalCore | 10 |
| `api.tabletop` | `TableService` | ExyliaTabletop | 4 |
| `api.totems` | — | ExyliaTotems | 2 |
| `api.totemtrainer` | `TotemTrainerService` | ExyliaTotemTrainer | 8 |
| `api.aimtrainer` | `AimTrainerService` | ExyliaAimTrainer | 7 |

| `api.duels` | `DuelKitSource` (implemented by kit owners, read by ExyliaDuels) | ExyliaRandomKitsCore | — |

ExyliaTotems has no service on purpose: it holds nothing worth asking about, and
it cancels the death it handles, so neither `PlayerDeathEvent` nor
`EntityResurrectEvent` reaches an observer. Its two events are the whole of its
API: `PlayerTotemSaveEvent` after a save, and `PlayerTotemHoldEvent` before a
death is held open for one, which a plugin running its own deaths cancels.

`EventsService` also takes minigames of your own: `registerMinigame` adds one
that behaves like a built-in, with the same admin setup, arena protection,
statistics and rewards. See [custom-minigames.md](custom-minigames.md).

ExyliaProxyUtils is not here. It runs on Velocity and BungeeCord, which have no
Bukkit `ServicesManager` and no Lukittu Spigot loader, so it needs a different
mechanism than this one.

## Kit sources for duels

`DuelKitSource` is implemented by the plugin that owns the kits and read by
ExyliaDuels, the opposite of every service above:

```java
getServer().getServicesManager().register(DuelKitSource.class, source, plugin, ServicePriority.Normal);
```

| Method | Contract |
| --- | --- |
| `id()` | lower case, unique; a duel stores its kit as `<source>:<kit>` |
| `kits(viewer)` | what the challenge screen lists now; memory only |
| `equip(player, kit, seed)` | on the player's thread, inventory already empty, once per player with the duel's seed |
| `finished(kit, seed, winner, loser)` | a decided duel, global thread; default no-op |

A network duel is fought on the arena server, so the source must be installed
there; where it is absent the kit is not offered and a duel naming it is
called off before anybody is dressed.

## What a service drives

Since 1.3.0 a service does more than answer questions. Throughout the suite:

- **On-demand actions** go through the same path the plugin's own trigger uses:
  a kill effect played without a kill, a duel started without a request, a kit
  given as a reward. The gates a real trigger passes (regions, cooldowns,
  visibility) still apply, and each method says which ones it skips.
- **Menu openers** open a player-facing screen exactly as its command does, so
  an NPC, a sign or a lobby item can lead into it.
- **Lifecycle events** are fired at the moment that matters, and the cancellable
  ones fire after the plugin's own checks and before anything is written, so a
  cancelled event leaves nothing half done.
- **Result enums** replace booleans wherever a call can be refused for more than
  one reason.

## What each service does not expose

Every service is curated rather than a mirror of the plugin's internal facade.
Left out throughout: interactive editor flows, administrative and destructive
writes, anything that spends or stakes a player's money on their behalf, session
arbitration, raw configuration rows, and anything returning a type that only
makes sense inside one classloader.

The plugin keeps all of it internally. A method that is absent here is absent
because it was judged not to belong in a contract that cannot be broken later,
not because it does not exist.
