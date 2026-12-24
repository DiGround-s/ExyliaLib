# Mob module

Custom mobs from a template: a living entity type with a name, equipment,
attributes, switches, potion effects and skills, spawned anywhere. The library
applies the template, runs the skills, keeps the health in the name current,
tracks who hurt each mob and tells the plugin when one dies. Storage, spawners
and payouts stay with the plugin. Available since 1.192.0; hits mode,
lifetime, roam, looks, auras, skill effects and the `JUMP`, `SIZE`, `SPEED` and
`BABY` skills since 1.195.0; staged casts (wind-up, aim, conditions, rotation
groups, chains) and the fight (global cooldown, group periods, phases) since
1.198.0; reactions since 1.199.0; the skill library, styles, theme, preview and
the `DASH`, `CHAIN`, `SHIELD`, `ZONE` and `BARRAGE` skills since 1.200.0.

Entry point: `net.exylia.lib.util.mob.Mobs`.

## Using

```java
private PluginMobs mobs;

@Override
public void onEnable() {
    mobs = Mobs.of(this);
    for (MobTemplate template : store.loadAll()) {
        mobs.register(template);           // again on reload: same id replaces
    }

    mobs.onDeath(deaths = death -> {
        if (death.cause() == MobDeath.Cause.EXPIRED) return;   // it simply left
        Player killer = death.killer();
        // A mob the void, a farm or another mob finished is worth nothing.
        if (killer == null || death.playerShare() < 0.5) return;
        Rewards.of(this).give(killer, death.template().rewards());
        economy.deposit(killer, death.template().money());
    });
}

@Override
public void onDisable() {
    mobs.offDeath(deaths);   // a module turned off and on again must not be told twice
}

// A spawner of the plugin's own, from any thread.
MobTemplate knight = mobs.template("frost_knight");
if (knight != null && mobs.count("frost_knight") < 6) {
    mobs.spawn(knight, spot).thenAccept(entity -> ...);
}
```

A template is built in code or read back from the plugin's columns:

```java
MobTemplate knight = MobTemplate.of("frost_knight", EntityType.ZOMBIE)
        .withName("{primary}&lFROST KNIGHT &8[{success}%health%&8/{info}%max_health%&8]")
        .withEquipment(loadout)                         // Loadout order, see below
        .withAttributes(Map.of("max_health", 80.0, "attack_damage", 7.0))
        .withFlags(Set.of(MobFlag.NO_SUN_BURN, MobFlag.NO_VANILLA_DROPS))
        .withEffects(List.of(Effects.parse("SPEED|1|infinite")))
        .withSkills(List.of(MobSkill.of(MobSkill.Type.LEAP, MobSkill.Trigger.INTERVAL)))
        .withRewards(rewards)
        .withExp(30)
        .withMoney(250);
```

A piñata: forty hits to break, one per player every half second, gone after
five minutes, always running around within twelve blocks of where it appeared,
with a cycling carpet, a cycling outline and a spinning aura:

```java
mobs.auras(Map.of("confetti", List.of(
        "[CIRCLE] DUST;color:{accent};size:1.2;radius:1.1;points:1;y:1.3;rotate:%angle%",
        "[CIRCLE] DUST;color:{highlight};size:1.2;radius:1.1;points:1;y:1.3;rotate:%angle2%",
        "[CIRCLE] DUST;color:{info};size:1.2;radius:1.1;points:1;y:1.3;rotate:%angle3%")));

MobTemplate pinata = MobTemplate.of("pinata", EntityType.LLAMA)
        .withName("<rainbow>PIÑATA</rainbow> &8[{success}%health%&8/{info}%max_health%&8]")
        .withFlags(Set.of(MobFlag.WANDERS, MobFlag.NO_INTERACT, MobFlag.PASSIVE,
                MobFlag.NO_VANILLA_DROPS, MobFlag.NO_VANILLA_EXP))
        .withBehaviour(new MobBehaviour(40, Duration.ofMillis(500), Duration.ofMinutes(5), 12))
        .withLook(new MobLook("CREAMY", MobLook.CYCLE, MobLook.CYCLE, "confetti"))
        .withSkills(List.of(
                MobSkill.of(MobSkill.Type.EFFECT, MobSkill.Trigger.DAMAGED)
                        .withCooldown(Duration.ZERO).withText("[SOUND] ENTITY_LLAMA_HURT;1;1.4"),
                MobSkill.of(MobSkill.Type.JUMP, MobSkill.Trigger.DAMAGED)
                        .withChance(0.15).withCooldown(Duration.ZERO)
                        .withEffect("[PARTICLE] CLOUD;count:10")));

mobs.onHit(hit -> rewards.give(hit.player(), perHit));   // every counted hit
```

### A random mob

`MobTemplate.random(id, random)` (since 1.193.0) rolls a random but playable
template, for an admin who wants to see what the module can do:

- **Type** — weighted from a curated list: zombie, husk, drowned, skeleton,
  stray, wither skeleton, piglin brute, vindicator, pillager, evoker, spider,
  cave spider, blaze, enderman, slime, magma cube, witch, iron golem, wolf and,
  rarely, ravager. Never a warden.
- **Name** — `{primary}&l` + a flavour prefix (`ASTRAL`, `VOID`, `NEBULA`...),
  the type, sometimes a suffix (`HERALD`, `STALKER`...), and the health bar
  `&8[{success}%health%&8/{info}%max_health%&8]`. Palette tokens only.
- **Equipment** — only on types that show it: 0-4 armour pieces of one tier
  (leather to netherite) on the zombie and skeleton families and the piglin
  brute, and a fitting main hand (a tier sword or axe, a bow for skeletons and
  strays, a crossbow for pillagers, a trident for drowned). One in four is
  enchanted: protection, sharpness or power I-III.
- **Attributes** — 2-5 of the nine: `max_health` 20-150, `attack_damage` 2-14,
  `movement_speed` 0.2-0.4, `armor` 2-12, `armor_toughness` 1-6,
  `knockback_resistance` 0.1-0.8, `follow_range` 16-40, `attack_knockback`
  0.5-2, `scale` 0.7-1.8 (1.3 at most for golems and ravagers).
- **Flags** — 0-3 the type can use: `BABY` only on zombies, husks, drowned and
  wolves, `NO_SUN_BURN` only on what burns, `FIRE_IMMUNE` never on what already
  is, `AGGRESSIVE` on neutral types and always on wolves and golems.
- **Effects** — 0-2 infinite buffs (speed, strength, resistance, regeneration,
  fire resistance, jump boost) at level I-II.
- **Skills** — 1-4 different types, each on a trigger that suits it, with sane
  numbers. `SUMMON` summons the template itself, `EFFECT` plays one of a few
  known particle and sound lines, `COMMAND` is never rolled.
- **Payout** — 5-60 experience, 5-80 money, no rewards (those are the admin's).
- Never hits mode, never a look, never a skill type added after 1.193.0: a
  seed rolls the same mob it always did.

The same seed gives the same template. The equipment is real items, so the
call needs a running server.

## API

| Call | Contract |
| --- | --- |
| `Mobs.of(Plugin)` | the plugin's `PluginMobs`, started on first use; the same instance every time |
| `register(MobTemplate)` / `unregister(String)` | the registry; a live mob keeps the template it was spawned from |
| `template(String)` / `templates()` | a registered template, or `null`; all of them |
| `spawn(MobTemplate, Location)` → `CompletableFuture<LivingEntity>` | any thread; inline on the location's own thread, otherwise its next tick. Fails with `IllegalArgumentException` for a type that is not a spawnable living entity, `IllegalStateException` when another plugin cancelled the spawn or the plugin is going away |
| `isMob(Entity)` | carries this plugin's tag, alive in this run or not |
| `templateOf(Entity)` | the template it was spawned from, or `null` |
| `live()` / `count(String)` | this plugin's live mobs; how many of one template (minions included) |
| `onDeath(Consumer<MobDeath>)` | told every death, break and expiry, on the mob's thread; a handler that throws is reported and the rest still run |
| `offDeath(Consumer<MobDeath>)` → `boolean` | since 1.195.0; stops telling that same instance; whether it was listening |
| `onHit(Consumer<MobHit>)` / `offHit(Consumer<MobHit>)` → `boolean` | since 1.195.0; every counted hit in hits mode, the breaking one included, on the mob's thread |
| `onEnrage(Consumer<LivingEntity>)` / `offEnrage(Consumer<LivingEntity>)` → `boolean` | since 1.772.0; a mob whose `fight.enrage` time is up, once, on the mob's thread after its multipliers are on; see [Enrage](#enrage-since-17720) |
| `auras(Map<String, List<String>>)` / `auras()` | since 1.195.0; the named auras a look can wear, replacing the ones before; in order, the first is the fallback; `MobLook.STOCK_AURAS` (since 1.357.0) is the six the library ships (confetti, sparks, galaxy, firestorm, waterworks, ender) |
| `effectRadius(double)` / `effectRadius()` | since 1.195.0; blocks from which skill effects, effect skills and auras are seen; 32 until set. Entrances and deaths are seen from here too |
| `visuals(MobVisuals)` / `visuals()` | since 1.199.0; the reactions switch, the numbers' range, the shake multiplier and the cap on large effects at once; `MobVisuals.DEFAULT` until set, see [Reactions](#reactions-since-11990) |
| `skillsEditor(List<MobSkill>)` → `ListEditor<MobSkill>` | the list editor over skills |
| `attributesEditor(Player, Map<String, Double>)` → `CompletionStage<Optional<Map<String, Double>>>` | one form, a field per attribute |
| `flagsEditor(Player, Set<MobFlag>)` → `CompletionStage<Optional<Set<MobFlag>>>` | one form, a checkbox per flag |
| `behaviourEditor(Player, MobBehaviour)` → `CompletionStage<Optional<MobBehaviour>>` | since 1.195.0; one form: hits, hit cooldown, lifetime (durations), roam |
| `lookEditor(Player, EntityType, MobLook)` → `CompletionStage<Optional<MobLook>>` | since 1.195.0; asks APPEARANCE or REACTIONS (since 1.199.0). APPEARANCE is one form: variant and body (only for types that have them), outline colour, aura; each hint lists the choices. REACTIONS lists spawn, hurt, death, low and numbers with what each is set to; picking one opens a choice of AUTO, NONE and its ids with the current one ticked, and saves that one change |
| `fightEditor(Player, MobFight, Set<String> groupsInUse)` → `CompletionStage<Optional<MobFight>>` | since 1.198.0; asks TIMING or PHASES. TIMING is one form: the global cooldown and one period per group in `groupsInUse` (a group not in it loses its period). PHASES is a list editor over `MobPhase` |

### The template

| Part | Type | Notes |
| --- | --- | --- |
| `id` | `String` | unique within the plugin |
| `type` | `EntityType` | a living type; a `Mob` gets targets, hunting and drop chances |
| `name` | `String` | Exylia text notation; `%health%` and `%max_health%` are rendered on spawn and after every hit and heal, rounded up — in hits mode they are the hits left and the hits it spawned with. A `<rainbow>` turns one step every 4 ticks. Blank for no name |
| `equipment` | `List<ItemStack>` | `Loadout` order: `0-3` armour, `4` offhand, `32` (`MobTemplate.MAIN_HAND`, the first hotbar slot) main hand; everything else is ignored. Never drops |
| `attributes` | `Map<String, Double>` | base values by registry key: `max_health`, `attack_damage`, `movement_speed`, `armor`, `armor_toughness`, `knockback_resistance`, `follow_range`, `attack_knockback`, `scale` (`MobTemplate.ATTRIBUTES`). A key the server or the type lacks is reported once and skipped. The mob spawns at full health |
| `flags` | `Set<MobFlag>` | see below |
| `effects` | `List<ParsedEffect>` | applied on spawn, the `Effects` notation |
| `skills` | `List<MobSkill>` | see below |
| `rewards` | `List<RewardEntry>` | stored, never given by the library |
| `exp` | `int` | added to the experience it drops |
| `behaviour` | `MobBehaviour` | since 1.195.0; hits mode, lifetime and roam, see below. `MobBehaviour.NONE` by default |
| `look` | `MobLook` | since 1.195.0; variant, body, outline colour and aura, and since 1.199.0 its reactions, see below. `MobLook.NONE` by default: vanilla appearance, AUTO reactions |
| `fight` | `MobFight` | since 1.198.0; global cooldown, rotation group periods and phases, see below. `MobFight.NONE` by default |
| `money` | `double` | stored, never paid by the library. One amount in no named currency: a consumer with several currencies keeps its own per-currency amounts beside the template and reads this as its default currency's (SurvivalCore does) |

### Flags

`GLOWING`, `BABY`, `SILENT`, `FIRE_IMMUNE` (no fire, fire tick, lava, magma or
campfire damage, never catches fire), `NO_VANILLA_DROPS`, `NO_VANILLA_EXP`,
`NO_ITEM_PICKUP`, `NO_SUN_BURN`, `AGGRESSIVE` (targets the nearest survival or
adventure player within its follow range, 48 blocks at most, whenever it has no
target; a type with no attack of its own follows but cannot hurt anybody).

Since 1.195.0:

- `WANDERS` — whenever it has no target and no path, runs (pathfinder speed
  1.8) to a random spot 30-100% of its `roam` from where it spawned, or of ten
  blocks around it when it has no roam. Checked every other tick. Needs Paper's
  pathfinder; on plain Spigot it is reported once and skipped.
- `NO_INTERACT` — cancels right-clicking, leashing, mounting (either way),
  opening its inventory, love mode and breeding.
- `PASSIVE` — cancels every `EntityTargetEvent` of it, so it never attacks or
  spits; wins over `AGGRESSIVE`. Its skills still aim (at the nearest player).

Since 1.321.0:

- `BOSS_BAR` — a boss bar with its name as drawn and what is left of it
  (health, or hits left in hits mode), shown to every player within 40 blocks
  and kept until they are 48 away. Purple in its first fight phase, pink in its
  second, red from its third. Refreshed once a second and whenever it is hurt,
  healed or renamed, and sent only when something on it changed. Packets where
  PacketEvents is installed, the server's own bars where not; taken off
  everybody however the mob ends.

No library mob goes through a portal (since 1.195.0): the other side would be
an entity the runtime is not tracking.

The constructor without `behaviour` and `look` (11 components) is kept and
means `NONE` for both; the one without `fight` (13 components) means
`MobFight.NONE`.

## Behaviour (since 1.195.0)

`MobBehaviour(int hits, Duration hitCooldown, Duration lifetime, double roam)`,
`MobBehaviour.NONE`, `usesHits()`, `withHits`/`withHitCooldown`/`withLifetime`/`withRoam`.
Negative values read as zero.

### Hits mode

With `hits > 0` the mob's health stops mattering:

- A listener at `HIGHEST` that **also reads cancelled events** cancels every
  damage event on the mob except `VOID` and `KILL`. A protection plugin that
  cancelled the hit does not make it unbreakable.
- An `ENTITY_ATTACK` by a `Player` counts one hit, at most once per
  `hitCooldown` per player. Arrows, fire and other mobs count nothing.
- A counted hit plays the hurt animation, adds **1** to that player's entry in
  the damage ledger, casts the `DAMAGED` skills (target: the hitter), then the
  `LOW_HEALTH` skills with the share `hits left / hits`, then tells the
  `onHit` handlers, then redraws the name.
- The hit that leaves 0 is the break: it casts only the `DAMAGED` skills of
  type `EFFECT` (so the hit still looks and sounds like one), tells `onHit`
  with `hitsLeft = 0`, then casts the `DEATH` skills (target: the breaker),
  drops an experience orb of `exp`, tells `onDeath` with `Cause.BROKEN` and
  `killer` = the breaker, and removes the mob. There is no death event and no
  vanilla drop.
- The void or `/kill` still kill it: a normal death, `Cause.KILLED`.
- `MobHit(template, entity, player, hitsLeft, maxHits)`. `maxHits` is the
  template's `hits` as it spawned: scale it per spawn with
  `mobs.spawn(template.withBehaviour(template.behaviour().withHits(n)), at)`.

### Lifetime

Checked once a second. When it runs out the `onDeath` handlers get
`Cause.EXPIRED` with no killer, then the mob is removed: no `DEATH` skills, no
experience, no drops. Works in either mode.

### Roam

`roam > 0` leashes the mob to where it spawned. Checked once a second: past
`roam` blocks it walks back (pathfinder, speed 1.8 with `WANDERS`, 1
otherwise); past `roam + 8`, or in another world, it is teleported back.
`WANDERS` and a radius `TELEPORT` stay inside it too.

## Look (since 1.195.0)

`MobLook(String variant, String body, String glow, String aura)`,
`MobLook.NONE`, `withVariant`/`withBody`/`withGlow`/`withAura`. Every part is a
name, `CYCLE` (a new one each second from the part's list, starting on the
first as it spawns), `RANDOM` (one from that list, as it spawns) or blank
(vanilla); `NONE` reads as blank and keywords read in any case.

| Part | Names | The list CYCLE and RANDOM use |
| --- | --- | --- |
| `variant` | `MobLook.variants(type)`: llama and horse colours, sheep wool, parrot, axolotl, rabbit, fox and mooshroom kinds | the same |
| `body` | any material: a llama's carpet (its decor), a horse's armour, anything else's body slot (wolf armour). Never drops | `MobLook.bodies(type)`: ten bright carpets, the four horse armours, `WOLF_ARMOR` |
| `glow` | a named text colour (`light_purple`...); any value also turns the outline on | `MobLook.GLOWS`: light purple, aqua, yellow, green, red, blue, gold, white |
| `aura` | a name from `mobs.auras(...)`; an unknown one wears the first registered | every registered aura |

The outline colour goes through a team `exylia_mob_<colour>` on the main
scoreboard; the mob leaves it when it dies, breaks, expires, is removed on
disable, or is found gone by the prune. Folia has no main scoreboard to write
to, so there the outline stays white. A name or material the type cannot use is
reported once and skipped.

### Reactions (since 1.199.0)

`MobLook` carries five more components: `spawn`, `hurt`, `death`, `low` (a
reaction id, `MobLook.AUTO` = blank, or `MobLook.OFF` = `none`) and `numbers`
(a boolean, `true` by default). The four-argument constructor is kept and means
every reaction AUTO with numbers on; `withSpawn`/`withHurt`/`withDeath`/
`withLow`/`withNumbers` change one. Ids read in any case; `auto` reads as blank
and `off` as `none`. An id this version does not draw plays AUTO.

| Reaction | Ids (`MobLook.SPAWNS`, `HURTS`, `DEATHS`, `LOWS`) | AUTO |
| --- | --- | --- |
| `spawn` | `rise`, `portal`, `drop`, `bolt` | `drop` in hits mode, else `rise`; a mob standing on nothing solid comes through a `portal`, and a `drop` with no room above rises |
| `hurt` | `spark`, `pop` | `pop` in hits mode, else `spark` |
| `death` | `ragdoll`, `shatter`, `pinata` | `pinata` in hits mode, `ragdoll` for a humanoid (zombie, husk, drowned, zombie villager, skeleton, stray, bogged, wither skeleton, piglin, piglin brute, zombified piglin, vindicator, pillager, evoker, illusioner, witch), else `shatter`; a `ragdoll` on anything else, or where ragdolls cannot be drawn, shatters |
| `low` | `wounded`, `frantic` | `frantic` in hits mode, else `wounded` |

What each one draws:

| Id | Recipe |
| --- | --- |
| `rise` | Hidden for 12 ticks. 12 chunks of the block it stands on erupt around its feet on an overshoot, 22 ms apart, hold 180 ms and are thrown aside to land and melt; the ground crumbles four times, then it appears in a spray of that block with its break sound |
| `portal` | Hidden for 12 ticks. An upright ring of 14 crying obsidian plates grows in across the way it faces, an inner ring of 8 purple glass shards with it, reverse-portal particles pull inwards; it steps out at 600 ms and both rings collapse into the middle. End portal frame, respawn anchor and teleport sounds |
| `drop` | Spawns 6 blocks up with 1.5 s of slow falling over a warning circle (`{accent}` in hits mode, else `{warning}`) that fills for 1.6 s, trailing cloud; on landing (polled every 2 ticks, 4 s at most) ground chunks kick outwards, a puff, a thud and a 6-block shake, and confetti for a hits-mode mob. The one reaction that touches the mob: it needs `6 + height` free blocks above, or rises instead |
| `bolt` | Hidden for 6 ticks. Sparks at its feet and a beacon charge, then at 300 ms a jagged glowing bolt (a white core, a pale blue halo) strikes from 16 blocks up, a thinner flicker follows at 420 ms; impact, a quiet thunder, end-rod and spark bursts, scorch smoke and an 8-block shake. No real lightning: nothing burns and nobody across the world hears it |
| `spark` | 8 crits at the wound (plus enchanted-hit sparks on a critical hit); a hit of 15% of its health or more also knocks 3 chips of its palette off the side away from the attacker, which land and melt |
| `pop` | Squashes a scale modifier +12% for 3 ticks (on top of any SIZE skill), 4 candies spill off the far side from the hitter and land, confetti in `{accent}`, `{highlight}` and `{info}`, an egg pop and a sparkle |
| `ragdoll` | The body in flat per-type colours (`RagdollSkin.flat`), detail 2, light 15, at the mob's scale (half for a baby), wearing its type's head (`ZOMBIE_HEAD`, `SKELETON_SKULL`, `WITHER_SKELETON_SKULL`, `PIGLIN_HEAD`; a plain head otherwise) or a head it wears; its helmet as a hat, its hands' items carried. Thrown apart away from the killer (a burst: 0.1 s intact, 2 s life) with a puff |
| `shatter` | 14 to 20 blocks (more for a bigger body) from its whole body in its palette &mdash; the type's colours, the variant's where it changes them, the wool of a carpet on its back leading &mdash; arc out 0.6-1.6 blocks, land exactly on the ground, rest and melt; a puff, block dust and the first block's break sound |
| `pinata` | `shatter`, plus 20 candies fountaining 1.2-3 blocks out that lie on the ground almost a second, three rounds of confetti, a burst of light, a shattering pot, a chime and a level-up chime, and a 6-block shake |
| `wounded` | Below its lowest `LOW_HEALTH` threshold, or a quarter: red dust drips from it every second, and every other second a two-beat heartbeat plays to players within 12 blocks |
| `frantic` | The same moment in hits mode: sweat splashes off its head twice a second and every other second it squeaks |

`numbers`: damage as `{error}7.5` (a critical hit `{warning}&l✦ 12`), healing as
`{success}+4 ❤`, and in hits mode the hits left as `{highlight}✦ 23`, through
`Indicators`. A heal of 5% of its health or more (regeneration, a HEAL skill)
also raises three hearts around it.

**What it costs.** Every reaction is a visual, built on the mob's thread with
`Vfx` and packets, and gives up rather than waits:

- Nobody within `effectRadius` (entrances and deaths) or 32 blocks (hits,
  healing, the low look) &rarr; nothing is built.
- `MobVisuals.reactions` off, or no display runtime &rarr; nothing at all.
- Hurt bursts at most every 4 ticks per mob, heal bursts every 10; the
  numbers merge on their own within 300 ms.
- Entrances and deaths count against `MobVisuals.maxCasts` (24 by default)
  large effects at once per plugin; past that the next one is simply not drawn.
- Above 15 viewers bursts halve (and a ragdoll drops to detail 1).
- Shakes play `MobVisuals.shake` times their designed beats; `0` turns them off.

A death with a drawn body hides the real one: invisible at once, removed a
tick later, once the drops and experience are in the world; a death another
plugin cancelled is shown again. A break in hits mode is drawn while the mob
still stands and removed with it, as before. With nothing drawn the vanilla
death plays.

```java
mobs.visuals(new MobVisuals(24, 24, true, 1.0));   // indicatorRange, maxCasts, reactions, shake
template.withLook(template.look().withSpawn("portal").withDeath(MobLook.OFF).withNumbers(false));
```

### Auras

`mobs.auras(Map<String, List<String>>)`: each entry is an aura's name and the
sequence lines of **one frame**. The frame is drawn at the mob every other
tick, seen within `effectRadius`. `%angle%` is `0, 20, 40 ... 340` across 18
frames (a full turn in 36 ticks), and `%angle2%`/`%angle3%` are 120 and 240
degrees ahead of it, so `rotate:%angle%` spins a shape and three of them spin a
third of a turn apart. Call it again on reload: live mobs keep the aura they
spawned with (a `CYCLE` reads the new set).

### The fast timer

A mob with an aura, a `<rainbow>` in its name or `WANDERS` runs its timer
every 2 ticks instead of every 20 and does the one-second work (lifetime,
leash, look cycles, hunting, interval skills) on every tenth pass. Every other
mob keeps the one-second timer.

## Skills

A `MobSkill` is one flat record: `trigger`, `type`, `chance` (0-1), `cooldown`,
`threshold` (0-1), `radius`, `amount`, `duration`, `text`, `effect` (since
1.195.0) and `cast` (since 1.198.0, see *Casting*). Each type reads a few of
those fields and ignores the rest. The constructors without `effect` (9
components) and without `cast` (10 components) are kept; the latter means
`Cast.NONE`.

`effect` works for every type: sequence lines, one per line, played at the mob
each time the skill goes off (after it did something: a `BABY` on a baby or a
`TELEPORT` with nowhere to go plays nothing). A `TELEPORT` plays them where it
leaves and again where it lands. Seen within `effectRadius`.

| Trigger | Fires |
| --- | --- |
| `SPAWN` | once, as it appears |
| `INTERVAL` | every `cooldown` (one second at least), while somebody is there to aim at; the period is spent whether or not the dice land, and the first cast waits one period |
| `ATTACK` | when it hurts an entity, its projectiles included |
| `DAMAGED` | when it is hurt and survives the hit; in hits mode on every counted hit (the breaking one only casts `EFFECT` skills) |
| `LOW_HEALTH` | once, the first time its health drops to `threshold` of its maximum; in hits mode, hits left over hits |
| `DEATH` | as it dies |
| `PHASE` | since 1.198.0; as its fight enters a new phase; with `cast.when.phase` set, only as it enters that one |

| Type | Reads | Does |
| --- | --- | --- |
| `LEAP` | `amount` strength, `radius` (since 1.200.0) | jumps at the target; with `radius` > 0 it lands hard: whoever is within `radius` as it comes down (polled every 2 ticks, 1.5 s at most) takes its `attack_damage` (2 without one) and is knocked back |
| `PULL` | `amount` strength | yanks the target to the mob |
| `PUSH` | `radius`, `amount` strength | throws every player in range away |
| `POTION` | `text` effect line (`SLOWNESS\|2\|5`), `radius` | the effect on the target, or on every player in range when `radius` > 0 |
| `SUMMON` | `text` template id, `amount` alive at once (10 at most), `radius` spread (8 at most) | tops its minions up to `amount`; they target its target. A minion never summons |
| `LIGHTNING` | `amount` damage | a lightning flash on the target that sets nothing alight, plus the damage |
| `PROJECTILE` | `text` kind, `amount` speed | `FIREBALL`, `SMALL_FIREBALL`, `WITHER_SKULL`, `ARROW` or `SNOWBALL` at the target; its explosions break no blocks |
| `HEAL` | `amount` percent | restores that share of its maximum health |
| `TELEPORT` | `radius` | `0`: a step and a half behind the target, if it fits there. Above `0` (since 1.195.0): needs no target and blinks to a random spot 1-`radius` blocks away, on top of the highest block, in a loaded chunk this thread owns and inside its `roam`; eight tries |
| `AREA_DAMAGE` | `radius`, `amount` damage, `duration` (since 1.200.0) | hurts every player in range; a `duration` > 0 also sets them alight that long |
| `IGNITE` | `duration` | sets the target on fire |
| `JUMP` | `amount` upward speed (0.8 by default) | since 1.195.0; jumps straight up |
| `SIZE` | `text` `min\|max` or one number (`0.7\|1.8` by default) | since 1.195.0; a random `scale` in the range, either order, `0.1` at least |
| `SPEED` | `amount` times, `duration` (1.5, 5s) | since 1.195.0; that many times the base speed it spawned with, then back to it; a later boost is not cut short by an earlier one ending |
| `BABY` | `duration` (5s) | since 1.195.0; an adult of a type that ages turns baby (its age locked), then adult again |
| `EFFECT` | `text` sequence lines, one per line | plays them at the mob ([sequences](sequences.md)), seen within `effectRadius` |
| `COMMAND` | `text` command | from the console; `%player%` is the target's name (skipped when the target is not a player), `%mob%` the template id |
| `DASH` | `radius` reach (12 when 0, 24 at most), `amount` damage | since 1.200.0; charges in a straight line towards where its target stood as the wind-up began (towards the aim point with an aim of its own; the way it faced with `SELF`): a push every 2 ticks, about 22 blocks a second, until it has gone its reach, stalls against a wall or runs out of pushes. Whoever it runs through (1.3 blocks plus half its width) takes `amount` once and is thrown aside. Its recovery waits the dash out |
| `CHAIN` | `amount` damage, `text` jumps (4 when blank, 1-8), `radius` jump range (6 when 0) | since 1.200.0; hits its target, then every 2 ticks jumps to the nearest survival or adventure player it has not hit within `radius` of the last one, on that spot's thread; stops when nobody is left or the mob is gone |
| `SHIELD` | `amount` percent blocked, `duration` (5 s when 0, 30 s at most) | since 1.200.0; every hit loses that share (100 cancels it: no flinch); in hits mode no hit counts while it lasts |
| `ZONE` | `radius` (3 when 0), `amount` damage a second, `duration` (5 s when 0, 30 s at most), `text` optional potion line | since 1.200.0; an area where its target stood (`AUTO`), where its aim lands, or riding the mob with `SELF`. Every half second the survival and adventure players inside take half of `amount` and the potion. Two per mob at most; it closes when its time is up, its mob dies or unloads, or its ground unloads |
| `BARRAGE` | `amount` strikes (5 when 0, 16 at most), `radius` scatter (6 when 0), `text` damage per strike (4 when blank) | since 1.200.0; the first strike on its target's spot (the mob's with none), the rest scattered over the disc, a fifth of a second apart. Each shows for a second before it lands on whoever stands within 1.5 blocks |

`chance` is rolled every time the skill is tried; `cooldown` is the shortest gap
between two casts and only starts when the skill fires. The target is the mob's
current target, else whoever the event is about (the entity it hit, the one that
hit it, its killer), else the nearest survival or adventure player within 16
blocks. A skill that needs a target (`MobSkill.needsTarget()`: the type's
answer, except `POTION` and `TELEPORT` with a radius) and finds none is not
tried at all. `JUMP`, `SIZE`, `SPEED` and `BABY` need none, so an interval one
fires whether or not anybody is near.

A skill cast while another of the same mob's skills is being cast is ignored,
so an attack skill that deals damage cannot trigger itself. A skill that throws
is reported once and keeps being tried.

## Casting (since 1.198.0)

`MobSkill.Cast(String name, Aim aim, Duration windup, String style, String tint,
double spread, Gate when, String group, String then, String windupLines)`,
`Cast.NONE`, `withName`/`withAim`/`withWindup`/`withSpread`/`withWhen`/`withGroup`/`withThen`/`withWindupLines`,
`withStyle`/`withTint` (since 1.200.0);
`skill.withCast(cast)`. `Cast.NONE` is exactly the behaviour before 1.198.0.

```java
MobSkill slam = MobSkill.of(MobSkill.Type.AREA_DAMAGE, MobSkill.Trigger.INTERVAL)
        .withCast(MobSkill.Cast.NONE.withName("slam").withAim(MobSkill.Aim.SELF)
                .withWindup(Duration.ofMillis(900))
                .withWindupLines("[SOUND] ENTITY_RAVAGER_ROAR;1;0.7")
                .withWhen(MobSkill.Gate.ANY.withNearby(16).withRange(0, 6)));
```

### Who may cast, and when

Checked in this order, all before the dice, so a skill kept out keeps its
cooldown for later:

1. the trigger;
2. a minion never summons;
3. `when` (`MobSkill.Gate(minHealth, maxHealth, minRange, maxRange, nearby, phase)`,
   `Gate.ANY`, `withHealth`/`withRange`/`withNearby`/`withPhase`, `admits(...)`):
   its share of health (hits left in hits mode) within `minHealth`-`maxHealth`;
   its target within `minRange`-`maxRange` blocks (`0` is no limit; with either
   set, no target means no cast); a survival or adventure player within
   `nearby` blocks when `nearby > 0`; the fight in `phase` when `phase > 0`;
4. a target, where the skill needs one (`needsTarget()`), and for the aims that
   find their own players, at least one within reach;
5. for a major skill (`major()`: anything but `EFFECT` and `COMMAND`), the
   fight's global cooldown and no other staged cast under way;
6. then its chance and cooldown, as before.

### Stages

- **Wind-up** (`windup > 0`, 10 s at most): the mob is rooted (a
  `movement_speed` modifier of −100% plus Paper's `stopPathfinding`), turns
  towards its target, and `windupLines` play at it. Nothing lands yet.
- **Impact**: the mechanics land where the aim says, and the skill's `effect`
  lines play; then `then` is cast.
- **Recovery**: 8 ticks later the root comes off.

A major staged cast holds the mob's turn from wind-up to the end of recovery;
a death, a break, an expiry or the plugin going away drops it without landing.
An `EFFECT` or `COMMAND` with a wind-up is only delayed: it neither roots nor
holds the turn. With `windup = 0` the skill lands inline, in the same call,
exactly as before. Each stage is one delayed entity task; nothing runs per tick.

### Aim

`MobSkill.Aim`: where it lands, worked out at impact against what was locked
as the wind-up started (the mob's spot and facing, where its target stood,
capped at 24 blocks).

| Aim | Lands on |
| --- | --- |
| `AUTO` | each type's own targeting, as before |
| `TARGET` | the target, wherever it is now |
| `NEAREST` / `FARTHEST` / `RANDOM` | one survival or adventure player within `radius` (16 when 0) |
| `ALL` | every such player within `radius` (16 when 0) |
| `CONE` | every such player within `radius` (16 when 0) and half of `spread` degrees (60 when 0) of the facing locked at the wind-up; 2.5 blocks of height either way |
| `LINE` | every such player within half of `spread` blocks (1.6 when 0) of a line `radius` long (16 when 0) towards where the target stood |
| `SELF` | the mob; an area type reaches everybody within `radius` |
| `GROUND` | where the target's feet were as the wind-up started, so it can be dodged; an area type reaches everybody within `radius` of it, any other type whoever stands within 1.5 blocks |

`AREA_DAMAGE`, `PUSH` and a `POTION` with a radius aimed at one body (`TARGET`,
`NEAREST`, `FARTHEST`, `RANDOM`) reach everybody within `radius` of it. `PULL`,
`POTION`, `LIGHTNING`, `IGNITE`, `PROJECTILE` (8 at most) and `COMMAND` act on
each body found; `LIGHTNING` with nobody strikes the spot. `LEAP` jumps at the
landing point, `TELEPORT` appears behind the first body (or on a free `GROUND`
spot), `SUMMON` sets its minions on the first body. `HEAL`, `JUMP`, `SIZE`,
`SPEED`, `BABY` and `EFFECT` act on the mob and ignore the aim. On Folia the
mechanics run on the landing spot's region when the mob's thread does not own it.

`style` and `tint` choose the look (see *Styles*). `DASH`, `ZONE` and
`BARRAGE` start on the mob's thread whatever their aim, since they move it or
keep a timer of their own.

### Rotation groups and chains

An `INTERVAL` skill with a `group` does not roll on its own (`grouped()`). Once
per the group's period (`MobFight.groups`, 10 s when unset, 1 s at least; the
first waits one period) exactly one member is cast: among those that pass the
checks above and their own `cooldown` (zero: every period), picked with
`chance` as the weight. A period in which nobody may be cast is not spent, so
the group goes off as soon as one can.

`then` names another skill of the same mob (`name`, any case). It is cast right
after this one lands, past the dice, its cooldown, the global cooldown and the
turn, never past its `when`. Chains stop after 4 hops, so `A → B → A` does not
loop.

## Fight (since 1.198.0)

`MobFight(Duration globalCooldown, Map<String, Duration> groups, List<MobPhase> phases)`,
`MobFight.NONE`, `period(group)`, `phaseAt(share)`, `phase(n)`,
`withGlobalCooldown`/`withGroups`/`withPhases`. Groups are sorted by name, phases
by `below`, highest first; a phase at 0 or 1 is dropped.

- `globalCooldown`: after any major cast starts, the wind-up plus this long
  before another major one may start.
- Phases: `MobPhase(double below, String style, String suffix, double speed,
  double damage, double resist, double size, String glow)`; the six-argument
  constructor is kept and means a size of 1 and no outline. The fight starts in phase 1 and is in phase
  `1 + ` the number of `below` shares its health (hits left in hits mode) has
  dropped under, checked on every hit it survives. It never goes back. Entering
  a phase replaces the previous one's `movement_speed` and `attack_damage`
  multipliers (attribute modifiers, so they stack with `SPEED` skills), appends
  ` suffix` to its name, and casts its `PHASE` skills. `resist` divides the
  damage it takes, in health mode. Multipliers are kept within 0.1-10. When one
  hit crosses two thresholds only the phase it lands in casts. Since 1.200.0
  the change plays `style` (`enrage` when blank, any skill style, `none` for
  nothing): the mob is held still for 1.2 s (24 ticks) while it winds up, and
  its `PHASE` skills are cast when it ends. A mob in the middle of a cast is not
  interrupted: the change is drawn at once and its `PHASE` skills cast right
  away. `enrage` lights its outline in the theme's danger colour for good.
  Since 1.321.0 a mob wearing a model also enters the phase on its model: each
  state plays the phase's own animation where the model has one (`walk_p2`, see
  [models.md](models.md#fight-phases-since-13210)), the model grows or shrinks
  to `size` (`0.1-4`) and is outlined in `glow` (`#rrggbb` or a named colour,
  blank for none). The phase editor asks for both.

### Enrage (since 1.772.0)

`MobFight.enrage()` is a `MobEnrage(Duration after, double damage, double speed)`,
`MobEnrage.NONE` (off) by default; `fight.withEnrage(...)`.

- `after` is counted **from the spawn**, like the lifetime: a world boss nobody
  fights for five minutes is already enraged when players arrive. Checked once a
  second on the mob's own timer.
- When it is up the mob's `attack_damage` is multiplied by `damage` and its
  `movement_speed` by `speed` (attribute modifiers `exylialib:mob_enrage`, on top
  of the phase's, so the two multiply), each kept within 0.1-10. Skills that read
  the mob's attack damage hit harder too; fixed amounts in a skill do not change.
- A `BOSS_BAR` turns red for good, whatever the phase.
- `mobs.onEnrage(entity -> ...)` is told once, on the mob's thread, to send a
  message; `mobs.templateOf(entity)` says which one.
- Only death or removal ends it: nothing calms an enraged mob.

```java
mobs.register(boss.withFight(boss.fight()
        .withEnrage(new MobEnrage(Duration.ofMinutes(5), 1.5, 1.3))
        .withArena(40)));
mobs.onEnrage(entity -> broadcastNear(entity, "boss-enraged"));
```

### Arena (since 1.772.0)

`MobFight.arena()`, a radius in blocks around where the mob spawned (its
anchor); `0`, the default, is none. `fight.withArena(40)`.

- **Damage credit.** A hit from a player standing outside the radius (or in
  another world) — melee, arrow, tamed wolf or TNT alike, measured where the
  player stands — still hurts the mob but goes into the ledger as no player's:
  it is not in `MobDeath.damage()`, cannot make the top damager, lowers
  `playerShare()`, and is not told to `onHit`. In hits mode such a hit is not
  counted at all.
- **Pull back.** Once a second, on the mob's own thread, a mob outside its
  arena is put back at the anchor through the engine's move (`teleportAsync`
  on Folia; non-player entities, so not the player teleport module), and lets
  go of a target standing outside so it does not walk straight back out.
- **Minions** a `SUMMON` skill spawns are held in their summoner's arena (same
  anchor and radius) unless their own template has one.
- Independent of `roam`: a leash walks a mob back inside its roam, the arena
  puts it back at the centre. Use one or the other.

## Styles (since 1.200.0)

A style is how a skill looks: a wind-up that tells players what is coming and
where, and an impact when it lands. It is drawn with packets through
[`Vfx`](vfx.md) and never touches gameplay: with nobody within `effectRadius`,
or the plugin already playing `MobVisuals.maxCasts` large effects (entrances,
deaths and styles share them), a cast is simply not drawn and plays exactly the
same. Past 15 viewers every style draws its rings and debris at half.

`MobSkills.STYLES` lists them; `Cast.style` picks one, `Cast.tint` recolours
its main colour (a `{token}` or `#rrggbb`), `Cast.withStyle`/`withTint`.

- **Blank** plays `MobSkills.autoStyle(skill)`, but only while the skill has
  no `effect` lines: an older skill with a look of its own keeps exactly that
  look. `none` draws nothing. An id this version does not know plays as blank.
- `MobSkills.styleOf(skill)` is the style a skill is drawn in, after those rules.
- The parts of a type that happen over time are drawn as the mechanics reach
  them: a dash's afterimages, a chain's arcs, a zone, a shield, a barrage's
  strikes, a hard landing.

| Type | AUTO draws |
| --- | --- |
| `AREA_DAMAGE` | slam |
| `LEAP` / `PULL` / `PUSH` | pounce / hook / burst |
| `POTION` | nova for `SLOWNESS` with a radius, puff otherwise (in the potion's own colour) |
| `SUMMON` / `TELEPORT` / `HEAL` | portal / blink / renew |
| `LIGHTNING`, `CHAIN` | chain |
| `PROJECTILE` | volley |
| `IGNITE` | puff, in the fire colour |
| `JUMP` / `SIZE` / `SPEED` / `BABY` | hop / inflate / zoom / shrink |
| `DASH` / `SHIELD` / `BARRAGE` | charge / bubble / rain |
| `ZONE` | blades aimed at `SELF`, miasma otherwise |
| `EFFECT` / `COMMAND` | none |

### The library

`MobSkills.library()` → `List<Preset(String id, String label, Material icon,
String blurb, MobSkill skill)>`, `MobSkills.preset(id)`. A preset is an
ordinary skill on `INTERVAL`; nothing about it is special once it is on a
template.

| Preset | Skill | Wind-up (the warning) | Impact |
| --- | --- | --- | --- |
| `slam` GROUND SLAM | `AREA_DAMAGE` r5, 8 dmg, `SELF`, 0.9 s, target within 6 | a circle filling to r; a crouch, then a hop that lands as it fills | three rings of the ground under it burst up as tilted slabs and sink, dust, a thud and an anvil, a shake |
| `meteor` METEOR | `AREA_DAMAGE` r3, 10 dmg, burns 3 s, `GROUND`, 1.6 s | a circle in danger with a cross in fire on the spot; fire crackling there; a glowing rock falls from behind the mob with a burning trail | molten debris, a splat that glows and sinks, a ring of flame, lava and smoke, an explosion, a shake |
| `blades` BLADE RING | `ZONE` r3, 3 dmg/s, 4 s, `SELF`, 0.5 s, a player within 6 | a circle, and six blades rising into a ring | the blades ride the mob, turning, a sweep every half second; they fly off as it ends |
| `charge` CHARGE | `DASH` 12 blocks, 7 dmg, 0.7 s, target 4-16 away | a lane to where it will run, filling from the mob; hooves scraping, a snort, a ram's wind-up | a gust behind it; an afterimage in its own colours every stride; whoever it hits flashes with a ram's thud and a jolt; stars round its head as it stops |
| `chain` CHAIN LIGHTNING | `CHAIN` 4 dmg, 4 jumps, range 6, 0.5 s | an orb of light gathering in its hands, sparks, a charge | a crooked white arc with a halo to each body, a flicker after it, a crack rising in pitch with each jump |
| `bubble` SHIELD BUBBLE | `SHIELD` 60 %, 5 s, 0.4 s | enchant sparkles gathering, a ring on the ground, a chime | three stacked rings of glass rise round it and turn, alternate ways; each hit it takes flashes a pane where it struck; at the end they are thrown off and break |
| `portal` SUMMON PORTAL | `SUMMON` 2 alive, spread 3, 1.2 s, a player within 16 | an upright ring of crying obsidian opening at each spot a minion will stand, turned to the summoner, portal dust drawn in | each minion steps out of its ring as it closes; no entrance of its own on top |
| `miasma` MIASMA | `ZONE` r3.5, 1.5 dmg/s, `POISON\|2\|3`, 6 s, `GROUND`, 0.8 s | a circle where you stood, and a flask thrown onto it | the pool's edge laid on the ground, a cloud over it and bubbles rising through it, a brew now and then |
| `nova` FROST NOVA | `POTION` `SLOWNESS\|6\|3` r5 (since 1.208.0; `\|3\|3` before), `SELF`, 0.6 s | a ring closing in, snowflakes drawn to it | two rings of ice spikes burst out leaning outwards and hold two seconds, snow, breaking glass; everyone slowed wears a ring of ice at their feet while it lasts |
| `blink` BLINK | `TELEPORT` behind the target, target 3-20 away | none | the body folds into a line and its shards are pulled in; five ticks later it opens where it lands, shards thrown off |
| `renew` RENEW | `HEAL` 20 %, 0.8 s, below 60 % health | a circle in heal colour and five hearts going round and up | three rings pulsing out, hearts, a chime; the heal number |
| `enrage` ENRAGE | `SPEED` ×1.6 for 8 s, 1.2 s, below half health | it swells, a growl, a heartbeat that quickens | a roar, a shockwave of crimson plates, a shake; its outline turns the danger colour while it lasts |
| `rain` ARROW RAIN | `BARRAGE` 5 strikes, scatter 6, 4 dmg each, 0.6 s | a crossbow drawn, arrows loosed into the sky | a circle per strike for a second, an arrow falling into it, sticking, and a hit |
| `pounce` POUNCE | `LEAP` ×1.2, lands hard within 2, 0.5 s, target 3-10 away | a crouch; a circle where it will come down | dust as it springs; broken ground in a small ring as it lands, a thud and a jolt |
| `hook` HOOK | `PULL` ×1.4, 0.3 s, target 5-14 away | a chain spinning in its hand | a chain paid out to you, a clank, the reel |
| `volley` VOLLEY | `PROJECTILE` `FIREBALL` ×1.5, 0.4 s, target 4-24 away | smoke (and flame, for fire) at its hands, a warning sound per projectile | a muzzle flash towards you and the shot's own sound |
| `cleave` CLEAVE (since 1.209.0) | `AREA_DAMAGE` 9 dmg, `CONE` 120° r4.5, 0.7 s, target within 4.5 | the wedge fills while a netherite axe is drawn back past the edge the swing starts from | a fan of axes and glass blades swept across the wedge, edge to edge, crits on whoever it caught |
| `fissure` EARTHSPLITTER (since 1.209.0) | `AREA_DAMAGE` 8 dmg, `LINE` 12 long 2.4 wide, 1 s, target 3-12 away | the strip fills while a crack of dust runs ahead of it; a crouch, a hop that lands as it fills | the ground splits from the mob outwards, slabs leaning away from the line one side then the other, a shake |
| `vortex` GRAVITY WELL (since 1.209.0) | `PULL` ×1.1, `ALL` r8, 0.9 s, target 4-8 away | a ring closing in, a three-armed spiral tightening on the mob, a dark heart growing with obsidian orbiting it | the heart swells and collapses, a streak from each body it drags, a sonic boom |
| `dread` DREAD (since 1.209.0) | `POTION` `DARKNESS\|1\|6` r10, 1 s, a player within 10 | souls drifting in from the whole area, a quickening heartbeat, a shriek | a wall of shadow running out to the edge, two rings of shuddering air, souls over everyone caught |
| `eruption` ERUPTION (since 1.209.0) | `AREA_DAMAGE` 9 dmg r2.5, burns 4 s, `GROUND`, 1.3 s, target within 18 | a circle where you stood, glowing cracks spreading to its edge, lava bubbling | a geyser of magma thrown up and falling back, rocks flung out, a ring of fire |
| `smite` SMITE (since 1.209.0) | `LIGHTNING` 7 dmg, `GROUND`, 1.1 s, target within 20 | a circle and cross, runes turning round them, a thread of light coming down at the end | a pillar of light from the sky, the ground cracking round it, sparks |
| `judgement` JUDGEMENT (since 1.213.0) | `AREA_DAMAGE` 12 dmg r4, `GROUND`, 2.2 s, target within 20 | a circle and cross with runes turning round it; a giant golden sword appears 24 blocks up, point down and always turned to whoever looks at it, a halo of light circling its guard while a bell tolls three times, then drops (since 1.219.1: an item's tip goes through `Shapes.tip`, which allows for the half turn the client gives every item display; before it the sword lay on its side, and ring blades and rain arrows were off the same way) | the sword drives into the ground and stands a second before sinking, three rings of slabs burst up, a column of light, a heavy shake |
| `supernova` SUPERNOVA (since 1.213.0) | `AREA_DAMAGE` 14 dmg r7, burns 3 s, `SELF`, 2.6 s, below half health with a player within 7 | a sun grows over its head while motes of light and rays are pulled into it and a charge quickens; in the last beat it collapses | a white flash, a sphere of light shards bursting out in every direction, a ring of magma running to the edge, star sparks and a chime |
| `tempest` TEMPEST (since 1.213.0) | `PUSH` ×1.8, `SELF` r6, 1.5 s, a player within 5 | a funnel of wind streaks turning round it, wider the higher, with gusts spiralling in along the ground | the funnel comes apart, every streak flung out and up, a ring of wind to the edge, a gust burst |
| `starfall` STARFALL (since 1.213.0) | `BARRAGE` 9 strikes of 5 within 7, 1.4 s, target within 20 | a constellation lit star by star over the area, each joined to the last with a thread of light, a chime rising with each | each strike is a falling star (not an arrow): a glowing stone and its glyph slanting down with a trail, bursting into sparks where it lands |
| `prism` PRISM BEAM (since 1.213.0) | `AREA_DAMAGE` 10 dmg, `LINE` 16 long 1.4 wide, 1.6 s, target 4-16 away | a crystal at its hands spinning faster, three rings of light closing round it, a flickering aiming line in the last third | a white beam held half a second with a pulsing halo, sparks and scorch along its length, a burst at the far end |

The styles with no preset of their own: `burst` (a shockwave ring of glass
flung out to the radius, a gust), `hop` (a ring of dust and kicked-up ground,
sparks rising), `inflate` (a shell of glass plates thrown off as it swells, a
pufferfish), `zoom` (streaks flying back from it, a gust), `shrink` (the
shell pulled in, a puff), `puff` (a cloud in the skill's colour on whoever it
reached; a potion with a radius also rings out to it).

### Theme

`PluginMobs.theme(MobTheme)`, `theme()`. `MobTheme(telegraph, danger, heal,
shield, arcane, fire, frost, poison, shock, crit)`, `MobTheme.DEFAULT` =
`{warning}`, `{error}`, `{success}`, `{info}`, `{primary}`, `#ff7a1a`,
`#9be7ff`, `#7bc043`, `#8fd3ff`, `{warning}`; `with*` for each,
`of(MobTheme.Role)`. A value is a palette token, read as it plays so a palette
reload shows at once, or `#rrggbb`; anything else draws the role's default.

### Preview

`PluginMobs.preview(Player, MobSkill)` plays a skill's style to that player
alone: a stand-in of white glass four blocks in front of them casts it at them,
wind-up and impact, with everything its type draws over time (a zone or a
shield at most 5 s). Nothing lands: no damage, no mob, no minion. Returns how
long it plays in milliseconds, `0` for a skill with no style. On the player's
thread.

## A shared store (since 1.316.0)

A plugin that keeps the server's templates (ExyliaMobs) answers
`Mobs.provide(store)`; any other plugin reaches them with `Mobs.store()`,
empty when none is installed. `MobStore.mobs()` is the store's own
`PluginMobs`: a mob spawned there pays out through the store, and a caller
listening on it filters by its own entities and removes its handlers on
disable. `stored()` reads every row from the database, `save(template,
payouts)` writes one (`Payouts` carries the store's extra reward lists, booster
source and delivery mode; `null` keeps the stored ones) and `edit(player, id,
back)` opens the store's editor. The store is forgotten when its plugin
disables.

## Models (since 1.317.0)

A template can wear a 3D model instead of its vanilla body: `MobTemplate.model`,
a `MobModel`, read from a `.bbmodel` in the plugin's own `models` folder (see
[models.md](models.md)).

```java
MobTemplate golem = MobTemplate.of("golem", EntityType.IRON_GOLEM)
        .withModel(MobModel.of("stone_golem").withScale(1.3)
                .withState(ModelState.cast("slam"), "animation.golem.slam")
                .withDeath(MobModel.Death.ANIMATION_APART));
```

The engine plays it with no code in the plugin:

| When | State |
| --- | --- |
| It spawns | `spawn`; since 1.324.0 the look's entrance only plays when one is chosen (not `auto`), since the vanilla entrances hide and show the body |
| It moves | `idle`, `walk`, `run`, from its speed |
| It lands a blow with its own body | `attack`; since 1.324.0 not when its arrow or fireball lands |
| It takes a hit (health or hits mode) | `hurt`, and a short red outline: the client never tints a display red |
| A skill starts its cast | `cast:<the cast's name>`, or `cast:<the skill's type>` when the cast has none; since 1.321.0 fitted to the wind-up, so it strikes (its `release` key, else `impact`, else its end) as the skill lands |
| It enters a fight phase | that phase's own animations, size and outline (since 1.321.0) |
| It dies or breaks | as `death` says, below |
| It expires | it is taken off |

| `death` | What happens |
| --- | --- |
| `AUTO` | Its `death` animation, then it shrinks away; with none, it comes apart |
| `ANIMATION` | Its death animation, then it shrinks away |
| `APART` | It comes apart at once, thrown away from its killer (since 1.321.0) |
| `ANIMATION_APART` | Its death animation, then it comes apart |
| `VANILLA` | The model goes and the look's own death reaction plays on the vanilla body |

A state with no animation in the model is matched by name, as
`Model.animationFor` describes. `states` can name the animation exactly,
casts included: `cast:slam`. A model that is missing from the folder is
reported once. The mob then wears its vanilla body, so a typo costs looks, not
the mob.

`MobCodec.encodeModel`/`decodeModel` store it as one column:
`{"model":"stone_golem","scale":1.3,"states":{"cast:slam":"animation.golem.slam"},"death":"APART","lookAt":false}`,
with defaults left out and `null` for none. Since 1.321.0 `MobModel.tweaks`
(see [models.md](models.md#tweaks-since-13210)) goes in the same column under
`tweaks`, `{"offset":[0,-0.2,0],"bones":{"cape":{"hidden":true}},"speeds":{"walk":1.3},"hitbox":[2,3]}`;
the five-argument constructor is kept and means none. Edit them with
`Models.of(plugin).tweakEditor(model.model(), model.options())`.

### Nothing of the vanilla body shows (since 1.324.0)

The mob under a model is a carrier, and nothing of it reaches a player:

| Leak | What the engine does |
| --- | --- |
| A frame of the vanilla body before the model is on | invisible in the spawn consumer, before it is in the world |
| Its groans, steps, hurt and death sounds | silent; it speaks with `MobModel.sounds` (below) |
| A zombie-shaped outline inside the model | the outline, the look's glow and a cast's flare go on the model |
| A flame column at the vanilla size | it never catches fire; fire and lava still hurt it, and the model flashes orange |
| Rotten flesh and vanilla experience | vanilla loot and experience are cleared; `exp` and the plugin's rewards stay |
| The death tilt and the puff of smoke | the body is removed a tick after it dies, while the model plays its own death |
| An attack animation when its arrow lands far away | `attack` plays only for a blow of its own body |
| A floating model | the model casts a round shadow under it |

A template whose model is missing keeps its vanilla body, and all of the
above is skipped for it.

`MobSounds` is the model mob's voice, stored under `sounds` in the model
column: `ambient` (every `every` seconds on average), `step` (each stride on
the ground, a stride being about the model's width), `hurt`, `death` and
`attack`. Each is `sound|volume|pitch`, a Bukkit name or a key; blank is
silent. A model's own animations can also play sounds and particles: see
[models.md](models.md#events).

### A body of its own (since 1.326.0)

A model on the vanilla body is still a zombie, a spider or a llama under its
cubes: it hunts villagers, climbs walls, explodes and is the vanilla size.
`MobModel.body` makes it a mob of its own instead:

```java
MobModel golem = MobModel.of("stone_golem").withScale(1.4)
        .withBody(MobBody.of(MobBody.Kind.HEAVY))
        .withAttacks(List.of(MobAttack.melee("slam").withReach(2.5).withArc(160).withDamage(9)
                .withCooldown(Duration.ofSeconds(3)).withKnockback(1.2)))
        .withSounds(MobSounds.NONE.withStep("minecraft:entity.iron_golem.step|1|0.7"));
```

| Kind | Moves | Carried by |
| --- | --- | --- |
| `VANILLA` | as the template's type does: its AI, its box (the default, as before) | the template's type |
| `WALKER` | walks, 3 blocks a second | a wandering trader, an iron golem or a pig, whichever is shaped most like the model |
| `HEAVY` | walks at 2, steps up whole blocks, barely knocked back, falls 8 blocks unhurt | as a walker |
| `CLIMBER` | walks and climbs straight up walls | a spider (removed on a peaceful server, as every spider is) |
| `FLYER` | flies, at its target's chest when hunting, 2.5 over the ground otherwise | a bee |
| `HOVER` | floats 1.5 over the ground and drifts | a bee |
| `SWIMMER` | swims; it never needs air, and dries out stranded on land | a dolphin |
| `STATIC` | never moves; turns and strikes | as a walker |

`MobBody` also holds `speed` (blocks a second, 0 for the kind's), `keepDistance`
(an archer's or a caster's distance: it backs off inside it and follows past
it), `fleeBelow` (the share of health below which it runs) and `hover`.

With any kind but `VANILLA`:

- **The carrier is the engine's choice** and the template's `type` is not used.
  Its `scale` attribute is set so its box is as big as it can be without sticking
  out of the model, so paths, walls, arrows, explosions and melee meet the model.
  The model is drawn at `MobModel.scale` whatever the carrier was grown to; a
  SIZE skill still grows both.
- **Its physics are the kind's**: movement and flying speed, step height,
  knockback resistance, safe fall distance, water movement. What the template's
  attributes set by hand still wins, but `scale`, `attack_damage` and
  `attack_knockback` are not applied to the carrier (the box is the model's, and
  attacks read the damage themselves).
- **Its vanilla AI is gone** (Paper's mob goals). Its one goal hunts players
  only: with `AGGRESSIVE` the nearest it can see within its follow range;
  otherwise only whoever hurts it; never with `PASSIVE`. It gives up on a
  target 1.5 times its follow range away, roams with `WANDERS` or a roam, goes
  home past its roam, keeps its distance and flees as its body says.
- **It strikes with its own attacks** (`MobModel.attacks`; empty strikes with
  `MobAttack.DEFAULT`). When a target is in reach, in front and in sight and an
  attack is ready, the attack's animation starts (`attack_<name>`, else
  `attack`); the blow lands on the animation's `release` key, else its
  `impact`, else its end, or after the attack's `windup` with the animation
  fitted to it. At that moment it lands only on a target still in reach (plus
  0.4 blocks), in the arc and in sight. A ranged attack throws its projectile
  instead, and the projectile deals the attack's damage. Vanilla melee is never
  used. The `ATTACK` skill trigger fires on each blow that lands.
- **Nobody can trade with it, saddle, leash, ride or breed it**, as if it had
  `NO_INTERACT`.
- **It closes in for its shorter blows** (since 1.809.0). A mob with attacks of different reach strikes with the long
  one when it is ready and walks in to use the others while it cools down; before, it stayed where only the longest
  reached. A body with `keepDistance` still stays at that distance.

On Spigot there are no mob goals: the carrier is still chosen, sized and given
its physics, but keeps its vanilla AI, reported once.

`PluginMobs.attacksEditor(attacks)` edits the attacks as a list (since
1.327.0): each row a blow or a throw, a click opening one form, prefilled.
`bodyEditor(viewer, body)` and `soundsEditor(viewer, sounds)` (since 1.331.0)
are one form each, prefilled. A mob wearing a model draws no variant, carpet or
outline of its carrier, so `reactionsEditor(viewer, look)` offers the
REACTIONS half of `lookEditor` alone.

### Telling them apart (since 1.331.0)

A custom mob is carried by a vanilla mob, and other plugins see that mob's
type. `Mobs.isCustom(entity)` and `Mobs.typeOf(entity)`
(`ExyliaMobs:stone_golem`) read the tag every custom mob carries, so a
clear-lag plugin, a stacker or a mob limiter can leave them alone or count them
apart: a pig carrying a golem is not a pig. They read the entity, so on Folia
they run on its thread.

`MobCodec` stores both in the model column:
`"body":{"kind":"HEAVY","speed":2.2}` and
`"attacks":[{"name":"slam","reach":2.5,"damage":9.0,"cooldown":3.0}]`, each
attack with what differs from `MobAttack.melee(name)`.

## Death

`MobDeath(template, entity, location, killer, damage, topDamager, playerShare, cause)`:

- `cause` (since 1.195.0) — `KILLED` (it died: health, `/kill`, the void, in
  either mode), `BROKEN` (its last hit in hits mode) or `EXPIRED` (its lifetime
  ran out). A consumer pays nothing for `EXPIRED`, and for a mob in hits mode
  only on `BROKEN`.

- `killer` — the player the server credits, or `null`.
- `damage` — damage by player id, through arrows, tamed animals and lit TNT,
  each hit capped at the health the mob had left.
- `topDamager` — whoever dealt most, or `null`.
- `playerShare` — the share of all damage taken (the environment and other
  mobs included) that players dealt, 0 to 1. A consumer refuses loot to farms
  with it.

For `KILLED`, before the handlers run, the library has applied
`NO_VANILLA_DROPS` and `NO_VANILLA_EXP`, removed the look's body item from the
drops, added `exp`, and cast the `DEATH` skills. For `BROKEN` it has cast the
`DEATH` skills and dropped an `exp` orb; the entity is still in the world and
is removed after the handlers. For `EXPIRED` nothing is cast or dropped. In
hits mode `damage` counts one per hit, so `topDamager` is who hit most and
`playerShare` is 1. It gives no rewards and pays no money.

## Storing a template

`MobCodec` writes the parts that go in columns; equipment stores the way the
plugin already stores items, and rewards through `RewardCodec`.

```text
skills      [{"trigger":"INTERVAL","type":"LEAP","cooldown":8.0,"amount":1.2}]
attributes  {"attack_damage":7.0,"max_health":80.0}
flags       ["NO_VANILLA_DROPS","NO_SUN_BURN"]
effects     ["SPEED|1|infinite"]
behaviour   {"hits":40,"hitCooldown":0.5,"lifetime":300.0,"roam":12.0}
look        {"variant":"CREAMY","body":"CYCLE","glow":"CYCLE","aura":"confetti","spawn":"portal","death":"none","numbers":false}
fight       {"gcd":1.5,"groups":{"melee":6.0,"tricks":4.0},"phases":[{"below":0.5,"style":"enrage","suffix":"&c⚡","speed":1.3,"damage":1.25}]}
```

A skill cast some other way than `Cast.NONE` writes a `"cast"` object (since
1.198.0), defaults left out: `{"name":"slam","aim":"SELF","windup":0.9,
"style":"slam","tint":"{warning}","spread":60.0,"when":{"minHealth":0.1,
"maxHealth":0.8,"minRange":2.0,"maxRange":6.0,"nearby":16.0,"phase":2},
"group":"melee","then":"stomp","windupLines":"[SOUND] ..."}`. A skill without
one reads as `Cast.NONE` and writes back byte for byte as it was stored. An
unknown `aim` is reported and read as `AUTO`. `encodeFight`/`decodeFight` write
`null` for `NONE`; a group period that is not a number or a phase without a
`below` costs itself and is reported.
Since 1.772.0 a fight also writes `"enrage":{"after":300.0,"damage":1.5,"speed":1.3}`
(only when on; a multiplier of 1 is left out) and `"arena":40.0` (only when
above 0); a fight stored before reads with neither. The fight editor keeps both
as they are; they are set in code or in the stored JSON, not in game yet.

A skill writes `"effect"` when it has one; a skill stored before 1.195.0 reads
with none. `encodeBehaviour`/`decodeBehaviour` and `encodeLook`/`decodeLook`
(since 1.195.0) write `null` for `NONE`, omit defaults, keep times in seconds,
and read a field that is missing or not a number as its default. A look's
reactions (since 1.199.0) are written only when not AUTO and `numbers` only
when `false`, so a look stored before them reads with every reaction AUTO and
writes back byte for byte. A chance or
threshold outside 0-1 reads clamped.

A skill field holding its default is not written, times are seconds, and an
empty part is `null`. Reading is tolerant: an unknown trigger, type or flag, a
non-numeric attribute or an unreadable effect line costs that one piece and is
reported through the `(where, problem)` callback; the rest is read. Attribute
keys written as `minecraft:max_health` or `generic.max_health` read as
`max_health`.

## Editing

| Part | Screen |
| --- | --- |
| skills | `mobs.skillsEditor(skills)` — add offers the library first (since 1.200.0: icon, name and its one-line blurb), then CUSTOM. A preset asks only when it fires (its own trigger ticked), then opens its form prefilled. CUSTOM asks the type, then the trigger, then a form with only the fields that type reads, (since 1.208.0 the trigger, aim, projectile and a summon's template are picked from a list, not typed; since 1.210.0 a potion's and a zone's effects are picked on the effect screen — several at once, stored one line each — and an effect skill's lines on the line screen, each behind a "Change…" toggle that opens it after submitting, ticked for a skill built from scratch; effect lines are no longer in this form, only under LOOK). A row click asks which section (since 1.198.0): MECHANICS (that form), TIMING & AIM (wind-up, aim, spread, rotation group for `INTERVAL`, name, then; wind-up lines live under LOOK since 1.208.0), CONDITIONS (health band, target range, a player nearby, phase), LOOK (since 1.200.0: STYLE — AUTO showing what it draws, NONE and every style, the current one ticked; TINT — THEME, the palette's tokens or a typed `#rrggbb`; WIND-UP LINES and IMPACT LINES on the sequence line screen) or ▶ PREVIEW (the screen steps aside while it plays, then the sections come back; only offered for a skill with a style). A grouped row shows its weight and share of its group; the lore shows its style, "(auto)" when blank |
| fight | `mobs.fightEditor(player, fight, groupsInUse)` — TIMING (global cooldown, a period per group) or PHASES (list: below, name suffix, style, speed, damage, resistance) |
| behaviour | `mobs.behaviourEditor(player, behaviour)` — hits, hit cooldown and lifetime as durations, roam |
| look | `mobs.lookEditor(player, type, look)` — APPEARANCE (variant and body only for types that have them; `NONE` clears a part) or REACTIONS (pick one, then AUTO, NONE or an id, the current one ticked) |
| attributes | `mobs.attributesEditor(player, attributes)` — blank keeps the vanilla value |
| flags | `mobs.flagsEditor(player, flags)` |
| equipment | `Editors.of(plugin).loadout(template.equipment())` |
| potion effects | `Effects.editor(plugin, template.effects())` |
| rewards | `Rewards.of(plugin).editor(template.rewards())` |

## Threads and lifecycle

- Spawning happens on the location's thread; everything a mob does after that
  runs on its own thread: its events and one entity timer, once a second (every
  2 ticks for the fast timer above), for interval skills, hunting, lifetime,
  leash and look. That per-mob timer is deliberate: Folia has no
  thread that may walk every mob, and a stopped timer is also how the runtime
  learns a mob is gone without a Paper-only event. `live()` and `count()` can
  therefore include a mob for up to a second after it unloaded.
- Mobs are not saved with their chunk and do not despawn with distance; they
  unload with their chunk and are gone. A tagged mob that loads without being
  alive in this run (a crash, a reload) is removed as its chunk loads, and on
  Spigot and Paper also on start.
- Every mob carries `exylialib:mob` = `<plugin>:<template id>` in its
  persistent data.
- Slimes do not split and zombies do not convert: a transformed mob would be a
  vanilla one wearing the tag.
- When the plugin is disabled its live mobs are removed, its templates and
  death handlers forgotten, its listeners unregistered.
- Palette reloads: not applicable. Nothing derived from the palette is kept; a
  name is rendered onto the entity at spawn and on every health change, and a
  reaction reads its colours as it plays.

## What it deliberately does not do

- Store templates, spawn mobs on its own, or cap them: spawners, regions and
  caps are the plugin's.
- Give rewards or money.
- Keep mobs across restarts.

## Where the code lives

| | |
| --- | --- |
| Public API | `util/mob/Mobs`, `PluginMobs`, `MobTemplate`, `MobSkill` (with `Cast`, `Gate`, `Aim`), `MobFlag`, `MobDeath`, `MobCodec`, `MobBehaviour`, `MobLook`, `MobHit`, `MobFight`, `MobPhase`, `MobVisuals`, `MobTheme`, `MobSkills` |
| Random templates | `util/mob/RandomTemplate` (package-private, behind `MobTemplate.random`) |
| Editor | `util/mob/MobSkillDescriptor`, `MobPhaseDescriptor` |
| Runtime | `util/mob/internal/MobEngine` (listeners, spawn, what each type does, hits mode, look, wander, leash), `MobCaster` (conditions, rotation groups, staged casts, aimed impacts, chains, phases), `MobAim` (aim geometry, no server), `MobReactions` (entrances, hits, heals, deaths, the low look; what AUTO picks; the large-effect cap), `MobBodies` (humanoid skins and heads, block palettes, vanish), `MobStyle` (every style's wind-up and impact), `MobShows` (plays them, the over-time parts, the preview, the cap), `MobMoves` (dash, chain, shield, zone, barrage, a hard landing), `Stage` (one cast: where, at whom, who is watching, what it reached), `Shapes` (models, colours, sounds, shared shapes), `LiveMob` (cooldowns, groups, global cooldown, cast under way, phase, damage ledger, hits, lifetime, leash) |
| Tests | `util/mob/MobCodecTest`, `util/mob/RandomTemplateTest`, `util/mob/MobSkillDescriptorTest`, `util/mob/GateTest`, `util/mob/internal/LiveMobTest`, `util/mob/internal/MobEngineTest`, `util/mob/internal/MobAimTest`, `util/mob/internal/RotationTest`, `util/mob/internal/MobCasterTest`, `util/mob/internal/MobBodiesTest`, `util/mob/internal/MobReactionsTest`, `util/mob/MobSkillsTest`, `util/mob/internal/MobStylesTest` (every style within budget at both levels of detail, the counts, real sounds), `util/mob/internal/MobMovesTest` (zones end on unload and death, shields) |

## Routes: patrols, posts and following (1.742.0)

`MobRoutes` walks any `Mob` (vanilla or a template's) when it has nobody to fight, on Paper's pathfinder,
from the mob's own scheduler (its region on Folia):

```java
MobRoutes.Route route = MobRoutes.patrol(plugin, guard, nodes).speed(0.9).start();  // loops over the nodes
MobRoutes.guard(plugin, guard, post, 6).start();                                     // stays near a post, faces its yaw
MobRoutes.follow(plugin, hostage, () -> captor, 2.5).start();                       // keeps close to a leader
route.stop();
```

- While the mob has a target its own AI fights and the route waits, then resumes from the nearest node.
- A mob that has not moved for `stuckAfter` periods (12 by default) is put on its goal; one more than 24 blocks
  behind its leader is brought up.
- The route ends by itself when the mob dies or is removed. The leader supplier runs on the mob's thread.
