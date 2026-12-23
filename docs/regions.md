# Regions

Areas of the world that plugins can ask about, register and be told about.

```java
PluginRegions regions = Regions.of(this);

// When your database load finishes, hand over the whole set at once.
regions.replaceAll(rows.stream()
        .map(row -> regions.region(row.id(),
                new WorldIdentity(row.worldId(), row.worldName()),
                Cuboid.blocks(row.minX(), row.minY(), row.minZ(),
                              row.maxX(), row.maxY(), row.maxZ()),
                row.priority(),
                PolicySet.of(CommonRegionPolicies.PVP, row.pvp())))
        .toList());

// Ask, from anywhere.
boolean pvp = Regions.resolve(player.getLocation(), CommonRegionPolicies.PVP).value();
```

## Three things kept apart

`RegionSnapshot` is a region as it is right now: an id, an owner, a world, a
shape, a priority and its policies. It is immutable, so nothing can change under
a query, and it holds no `World`, `Player`, `Location`, `Plugin` or callback.

`PolicySet` is what a region *says*. Saying nothing is not the same as saying
the default, which is the distinction that makes overlapping regions work.

`RegionData` is the same region as something a database can store. The region
module never touches a database itself.

## Shapes

```java
Cuboid.blocks(0, 64, 0, 15, 79, 15);          // an arena, a mine, a portal
Cuboid.block(100, 70, 100);                    // a single block
new UnboundedYRectangle(0, 0, 64, 64);         // a claim: bedrock to sky
new Sphere(0, 64, 0, 16);                      // spawn protection, a payload
new HorizontalCylinder(0, 0, 100);             // a safe zone with no ceiling
new Cylinder(0, 0, 12, 40, 80);                // a round mine between two heights
Polygon.prism(vertices, 60, 90);               // a plaza of any outline (since 1.312.0)
Polygon.columns(vertices);                     // a claim of any outline, bedrock to sky
```

`Cuboid.blocks` takes the **inclusive** block corners an admin selects and the
ones the old system stored, so `0..15` is sixteen blocks. Coordinates inside are
half-open, which is what makes a block's own volume come out right.

Containment is arithmetic on three doubles. No `Location` is created, which
matters because this runs on every step of every player.

A `Polygon` is a polygon **of blocks**: a column belongs to it when the centre of
that column is inside the outline or on it, which is why `Polygon.Vertex.block(x, z)`
puts a vertex in the middle of a block. The clicked corners and every block the
outline runs through are part of it, and two points in the same column always
get the same answer. The outline may cross itself — the even-odd rule decides —
so a freehand selection is stored exactly as it was drawn. `columnCount()` counts
the columns a row at a time, exactly as `contains` answers.

There is no rotated box: nothing in the ecosystem has ever used one. A shape that
moves or shrinks is not mutated — a new snapshot replaces it, and the index
follows. Mutating a shape in place is what left the old system pointing at
bounds a region no longer had.

## Priority and policies

```yaml
world_rules   priority 0    pvp: true
claim         priority 10   build: false
mine          priority 20   pvp: false
```

Standing in all three, `Regions.at(...)` returns them innermost first. Asking
about a policy walks that order and takes **the first region that mentions it**:

- `pvp` → `false`, from the mine.
- `build` → `false`, from the claim; the mine is silent and does not mask it.
- `interact` → `true`, nobody said otherwise, so the key's own default.

A region that does not declare a key is skipped rather than answering for it.
The old system let the top region decide everything, so a small high-priority
region silently switched off every rule of the one it sat in.

`CommonRegionPolicies` carries the sixteen keys the ecosystem already uses,
with the same names and the same defaults, plus the two block lists
`allowed_blocks` and `breakable_blocks` (1.201.0), whose value is a
`MaterialSet` and whose default is empty. Policies are open namespaced keys,
not an enum, so a plugin can add its own without changing the library.

## Queries

```java
Regions.at(location);                          // everything here, any plugin
Regions.at(worldId, x, y, z);                  // without building a Location
Regions.resolve(location, key);                // one policy, everybody's regions
Regions.get(id);

regions.at(location);                          // only this plugin's regions
regions.resolve(location, key);                // only this plugin's answer
```

Global by default because a claim has to see the arena it is inside. The
owner-scoped versions live on `PluginRegions`, where the name says so.

### What a lookup costs

Regions are held in an immutable index, keyed by **world UUID** and by a
hierarchy of aligned power-of-two cells. A shape is filed at the smallest level
that covers it, so it occupies at most four buckets no matter how big it is: a
claim a hundred thousand blocks wide costs the same to index as a house.

A point lookup reads one bucket per level and merges preordered arrays. Nothing
is sorted per query, no candidate set is built, an empty answer allocates
nothing, and a single answer allocates nothing but the singleton list.

The old index kept a `Map<World, ...>`. Bukkit hands out a new `World` instance
when a world is unloaded and loaded again, so every region in it silently became
unreachable while the dead world was pinned in memory. World UUIDs do not have
that problem.

### What a step costs

Membership is refreshed on every `PlayerMoveEvent` that crosses a block
boundary, so the number that matters is not the lookup but what one step
allocates: allocation here is paid back later as a GC pause, which is what a
player feels as a stutter.

Measured by `RegionBenchmark` (`./gradlew test --tests "*RegionBenchmark*" -i`),
per move, with the test harness floor subtracted:

| Situation | ns | bytes |
| --- | --- | --- |
| no regions registered anywhere | 42 | 48 |
| standing outside every region | 103 | 72 |
| inside one region | 136 | 136 |
| inside two overlapping regions | 241 | 280 |

Four things keep it there. A server with no regions at all skips the lookup
entirely and only advances the stored position. An unchanged membership is
detected by comparing snapshot **references**, which is exact rather than
optimistic because both lists come out of the same immutable index — so the
overwhelmingly common "nothing changed" allocates nothing. The stored position
is held as primitives and materialized into a `BlockPosition` only when an event
is about to carry it. And the enter/exit lists are built only once something
actually crossed a boundary.

Note that a query result is immutable in contract but is not a
`java.util.ImmutableCollections` type, so `List.copyOf` does **not** recognize it
and copies. Storing one defensively is silent work on this path; it is kept as
handed over.

## The box in a Bukkit world: `Boxes` (since 1.266.0)

`Boxes.min/max(region)` are the inclusive block corners (a shape's maxima are
exclusive), `world`, `contains(region, location)`, `volume`, `loaded` (every
chunk of the box loaded, asked without loading any) and `playersInside`. A
shape with no height limit takes the world's build height.


## Rows written by ExyliaCommons: `StoredRegion` (since 1.785.0)

`RegionCodec` writes its own shape, keyed by world UUID. Rows on live servers
were written by Commons' `RegionSerializer`: a whole region bean with a nested
`selection` (one world name, two corners in click order), a tri-state `flags`
block (`ALLOW`, `DENY`, `DEFAULT`), owners, members and metadata.
`net.exylia.lib.region.StoredRegion` reads both that and its own compact shape
(`world`, `minX`…`maxZ`, `flags` as booleans, `allowedBlocks`,
`temporaryBlocksSeconds`), and always writes the compact one, so a row converts
the first time its module saves it.

```java
Databases.codec(StoredRegion.class, Codec.of(StoredRegion::encode, StoredRegion::decode)); // before the first repository
StoredRegion area = StoredRegion.from(selection);              // a wizard's selection, corners sorted
regions.register(regions.region(key, WorldIdentity.from(world), area.shape(), 0, area.policies()));
```

- `DEFAULT` is not stored: a region silent about a flag lets whatever contains
  it decide. Owners, members, description and metadata are dropped.
- Flags are stored by their Commons name. `CommonRegionPolicies.commonsNames()`
  maps every shared boolean policy by that name (the id in upper case);
  `byCommonsName(name)` looks one up, any casing.
- A plugin with its own flag (`KEEP_INVENTORY`) passes its lookup:
  `policies(name -> ...)`, `editable(name -> ...)` and
  `withEdited(edited, offeredFlags)`; a stored flag not in `offeredFlags` is
  dropped on save, which is how a plugin retires one.
- `TEMPORARY_BLOCKS` declares `TEMPORARY_BLOCKS_SECONDS` beside it; the block
  list goes to `ALLOWED_BLOCKS` or `BREAKABLE_BLOCKS` only beside the flag that
  turns it on.
- A row that cannot describe an area (no world, a corner missing, not JSON)
  decodes to `null` instead of throwing, so one bad row does not stop the rest.

Moved from ExyliaSurvivalCore and ExyliaWarzone. Test: `region/StoredRegionTest`.

## Registering

```java
regions.register(snapshot);      // fails if that id already exists
regions.replace(snapshot);       // fails if it does not
regions.unregister(id);
regions.replaceAll(all);         // this plugin's whole set, atomically
```

`replaceAll` is what a database reload should call. The new index is built and
validated off to the side and swapped in with a single assignment, so a rejected
build leaves the server exactly as it was. It replaces **only the calling
plugin's** regions; the old system emptied one global registry, so reloading one
plugin turned off protection everywhere.

A plugin can only touch its own regions. Ownership is the exact plugin name, so
two plugins with similar names are still two plugins.

## Entering and leaving

```java
@EventHandler
public void onRegionChange(PlayerRegionChangeEvent event) {
    for (RegionSnapshot left : event.exited(regions))  { ... }
    for (RegionSnapshot entered : event.entered(regions)) { ... }
}
```

One event per change, carrying everything that changed. A single step can leave
one region and enter another, and both are in the same event, ordered the same
way a query is.

**Pass your own `PluginRegions`.** The event carries the whole server's regions,
not just yours: a step out of a claim belonging to another plugin arrives in
your listener too. `exited(regions)` and `entered(regions)` return only the ones
you registered, and `involves(regions)` answers whether you have anything to do
at all — which is usually the answer, because a player crossing a border is
usually crossing somebody else's.

The unfiltered `exited()` and `entered()` are still there for the rare listener
that genuinely wants to watch the whole server move. Reading them by mistake is
how a game eliminates a player for leaving a region it does not own.

It is fired **after** the change is committed and is not cancellable: the move
itself was already accepted, and a cancellable exit is what let the old system
commit half a transition and leave a player permanently marked as inside a
region they had left.

The tracker holds a UUID, a block position and a list of ids. It never expires.
Commons dropped a tracker after ten minutes of standing still, so an away player
was re-entered on their next twitch and every enter effect fired again.

What causes an event:

| Cause | When |
| --- | --- |
| `MOVE` | crossed into a different block |
| `TELEPORT` | arrived somewhere else |
| `SYNC` | the poll found them somewhere no event reported |
| `WORLD_CHANGE` | changed world |
| `REGISTER`, `REPLACE`, `UNREGISTER`, `RELEASE` | a region changed under a standing player |

That last row is the one people forget. Creating a region around somebody who is
already standing there enters them; deleting the region they are in exits them.
Without it, an admin who makes a region and does not move sees nothing happen.

Joining inside a region does **not** fire an enter — they did not walk in — and
quitting does not fire an exit. Firing them would mean every portal teleporting
at login and every arena eliminating whoever disconnects, which is why the
library refuses to invent a crossing that did not happen. A plugin that needs to
know where somebody landed asks, and a plugin that closes a session on quit
already has `PlayerQuitEvent`:

```java
@EventHandler
public void onJoin(PlayerJoinEvent event) {
    for (RegionSnapshot region : regions.at(event.getPlayer().getLocation())) {
        zones.getByRegion(region).ifPresent(zone -> service.enter(event.getPlayer(), zone));
    }
}
```

Events are the fast path, not the only one. Every tracked player also carries a
poll on their own thread, four times a second, that compares where the server
says they are with where the tracker last put them. It costs the same point
lookup a step costs and stays silent when nothing changed, and it is what makes
membership true on a server whose events do not tell the whole story: Folia does
not put every teleport through `PlayerTeleportEvent`, a plugin can move somebody
by packet, and a passenger's movement belongs to the vehicle. Anything the
listeners miss is corrected within a quarter of a second and arrives as `SYNC`.

`TELEPORT` is listened for separately rather than as a move. `PlayerTeleportEvent`
extends `PlayerMoveEvent`, so it reads like one, but it declares its own handler
list and Bukkit delivers an event only to the list its concrete class returns —
a move listener never sees a teleport, and neither does it see the portal and
respawn events that move a player without one. All four feed the tracker, which
is what stops a player who was teleported into a zone from counting as outside it
until their first step.

## Enforcing a region's policies

*Since 1.201.0.*

Declaring a policy refuses nothing by itself. A plugin that wants the common
policies applied to its regions says so once, and the library does it:

```java
PluginRegions regions = Regions.of(this);
regions.enforce();                     // everyone but creative mode
```

That replaces the listener every consumer used to write: breaking and scooping
a bucket (`break`), placing and pouring (`build`), the block lists
(`allowed_blocks_only` + `allowed_blocks`, `breakable_blocks_only` +
`breakable_blocks`), `player_build_only`, `explosion_player_blocks_only`, using
blocks and entities (`interact`), PvP (`pvp`), fall damage, dropping and picking
up.

The flags themselves are edited on the library's
[policy editor](editors.md#the-policy-editor): `regions.policyEditor(policies)`
hands back the edited `PolicySet` (since 1.202.0).

### Why this does not reintroduce the old problem

The old system cancelled on everybody's behalf, so two plugins claiming the same
block fought over it silently. This does not, for two reasons:

- **Opt-in per owner.** Nothing is enforced for a plugin that did not call
  `enforce`. Declaring policies is still just declaring them.
- **Owner-scoped.** An enforcing plugin is judged over its own regions only. At
  a point, its regions that apply to the player are taken in priority order and
  the first that declares the policy decides; none declaring it means the
  key's permissive default. Another plugin's region, whatever its priority,
  neither enforces nor relaxes it. The action is refused when any enforcing
  owner refuses it.

### Who the rules hold

The audience decides, per region, whether that region's rules apply to a
player. A region it rejects is left out, as if it were not there. Calling
`enforce` again replaces the audience.

```java
// Survival or sandbox: everyone but creative mode (the no-argument form).
regions.enforce();

// A game: whoever is in a match or a session, anywhere in this plugin's regions.
regions.enforce((player, region) -> sessions.contains(player.getUniqueId()));

// An event: its own players, inside its own arena, and nowhere else.
regions.enforce((player, region) -> events.of(player)
        .map(event -> event.arenaId().equals(region.id()))
        .orElse(false));
```

The audience runs inside the event on the thread that owns it — a region
thread on Folia — so it must be cheap and read only thread-safe state.

### What each policy refuses

| Policy | Refused |
| --- | --- |
| `break` | breaking a block; filling a bucket from one; breaking a painting, an item frame (or taking its item by hitting it) or an armour stand (since 1.808.0) |
| `build` | placing a block (both halves of a door or bed); emptying a bucket; hanging a painting or a frame (since 1.808.0) |
| `breakable_blocks_only` | when it holds, `breakable_blocks` alone decides for the material, even where `break` is false |
| `allowed_blocks_only` | when it holds, `allowed_blocks` alone decides; a bucket counts as its item, such as `WATER_BUCKET` |
| `player_build_only` | breaking (or scooping) what no player placed; independent of `break`, which still refuses on its own |
| `explosion_player_blocks_only` | an explosion (TNT, creeper, crystal, fireball, bed, anchor) breaking what no player placed. The explosion still goes off, hurts and knocks back, and player-built blocks still go; only the map's blocks leave its block list. No audience is asked: the explosion has no player, so every region of the owner at the block counts (since 1.536.0) |
| `build_max_y` | placing or pouring above that block Y; `0` (the default) is no limit. Absolute, so an arena copy pasted elsewhere on X/Z keeps it (since 1.429.0) |
| `interact` | using a clicked block — the item in hand still works, so eating, pearls and bows go through; stepping on plates and farmland; right-clicking any entity but a player: armour stands, frames, villagers, mounts, leads |
| `pvp` | a player hurting a player, directly or through an arrow, TNT, a crystal, a harmful potion or a tamed pet, when a region applying to the victim at the victim's place, or to the attacker at the attacker's, says no |
| `fall_damage` | fall damage at the player's position |
| `item_drop` / `item_pickup` | dropping / picking up at the player's position |
| `projectiles_stay_inside` | a player's projectile (arrow, pearl, wind charge, snowball, potion; not a trident) outliving the region it was launched in: it is removed once it leaves the region's footprint (measured at launch height, so an arc over the ceiling is not an exit) or a minute after launch. Off by default; arenas turn it on. Without it, projectiles thrown out of an arena hang in the non-ticking chunks around it and are saved with them (since 1.792.0) |

Since 1.808.0 `break` and `build` also stop what reaches over a region's edge with no
player behind it: a piston pushing in or pulling out, water or lava flowing in, a
dispenser emptying a bucket and a falling block landing. It is refused only when the
region says no at the block and not at the place it comes from, so machines and
fountains inside a region keep working. No audience is asked.

Refusals happen at `HIGH` with `ignoreCancelled`, so the owning plugin can
still overrule one at `HIGHEST` — a duel room re-allowing PvP in a no-PvP
zone.

Not enforced, on purpose: `entry`, `exit` and `region_members_only` have a single
consumer and the library has no concept of members; explosions have no player
to put through an audience, so beyond `explosion_player_blocks_only` (which asks
none) each consumer keeps its own explosion rules; temporary and re-given blocks
were already the library's, and are unchanged.

`stopEnforcing()` ends it, and so does disabling the plugin. A server where no
plugin enforces pays one volatile read per event the listener handles, and
nothing else.

## Who placed this block

The region module cancels an event only for a plugin that opted in with
`enforce`, and only over that plugin's own regions. It says what a region
declares; without `enforce`, acting on it is the consumer's. `player_build_only`
is the one policy a consumer cannot act on alone, because the answer is not in
the event:
whether a block was put there by a player is state that outlives every event,
and every plugin keeping its own copy would mean every plugin paying for the
same table and disagreeing wherever regions overlap.

So the library keeps the record. Under `enforce` it also applies it; a plugin
that does not enforce makes the decision where the others are:

```java
if (regions.resolve(location, CommonRegionPolicies.PLAYER_BUILD_ONLY).value()
        && !regions.placedByPlayer(event.getBlock())) {
    event.setCancelled(true);
}
```

Blocks are recorded only for regions that declare `player_build_only`,
`explosion_player_blocks_only` or `temporary_blocks`. What counts as placed:

- a block a player places, both halves of a bed, a door or a tall plant included;
- the fluid a player pours from a bucket, unless it only waterlogs a block that
  was already there;
- a block that forms where there was air or a fluid: cobblestone, stone and
  obsidian from fluids, snow, ice;
- a recorded block that falls, at the position it lands on.

A block the plugin sets on a player's behalf (a pop-up tower, a bridge laid by a
thrown egg) raises no place event; `regions.markPlaced(block)` (1.789.0) records it
the same way, so it breaks and blows up like a block placed by hand.

A record is forgotten when its block is broken, blown up, scooped into a bucket
or starts to fall, and when the region is unregistered, replaced without the
policy, or released with its plugin. There is no separate expiry and nothing to
clean up: the record lives exactly as long as the region does.
An [arena](arenas.md) regenerated from its schematic (released, or in place
between rounds) also forgets its region's record, temporary blocks included,
through `PlacedBlockRuntime.forget` (1.388.0): the blocks it described are gone.
A plugin that pastes a schematic over its own region does the same with
`PluginRegions.forgetPlaced(key)` (or a `RegionId`, since 1.458.0): every
record of that region goes, pending temporary blocks included, and the region
stays registered.

A break is not the only way a block leaves. A consumer enforcing
`player_build_only` asks the same question of an explosion's block list and of a
bucket fill (under `enforce`, declaring `explosion_player_blocks_only` does the
explosion half for you):

```java
if (regions.resolve(event.getLocation(), CommonRegionPolicies.PLAYER_BUILD_ONLY).value()) {
    event.blockList().removeIf(block -> !regions.placedByPlayer(block));
}
```

A server whose regions declare neither policy pays one volatile read per block
event the record listens to, and nothing else — no lookup, no query, no allocation. When it
is armed, a position costs sixteen bytes rather than the fifty-six a set of
boxed keys would: positions are packed into a `long` and held in a flat table.

### Temporary blocks

`temporary_blocks` is the exception, because nothing about it is a decision. A
block placed in a region declaring it disappears after
`temporary_blocks_seconds`, and comes back to the player's inventory when the
region also declares `re_give_blocks`:

```java
PolicySet.of(CommonRegionPolicies.TEMPORARY_BLOCKS, true)
        .with(CommonRegionPolicies.TEMPORARY_BLOCKS_SECONDS, 10)
        .with(CommonRegionPolicies.RE_GIVE_BLOCKS, true)
```

Commons carried the lifetime as a field on the region object, so every consumer
read it from somewhere else and ran its own clock. It is a policy here, which is
what lets the library own the whole behaviour.

One timer serves the whole server, not one task per block: a region's blocks all
carry the same lifetime, so they expire in the order they were placed and a
queue per region has the earliest at its head. The timer starts with the first
temporary block and cancels itself when the last one is gone, so a server with
none holds no timer at all. Removal runs on the thread that owns the block, and
the material is checked again first — a block broken and replaced with something
else is not the one that was placed.

## Clearing what a region collected

A region that hosts rounds fills up with what the last one dropped. Clearing it
is one call, and it is about geometry rather than ownership — the snapshot is
already in the caller's hand:

```java
regions.get("arena").ifPresent(regions::clearEntities);
```

Loose means dropped items, experience orbs, projectiles, minecarts, end crystals
and fireworks. Armour stands, item frames, paintings and mobs are **not**
touched: a decorated region cleared between rounds would lose its decoration
once and never say so. Widen or narrow it with a predicate, which sees every
non-player entity inside the shape:

```java
int removed = regions.clearEntities(arena, entity -> entity instanceof Monster);
```

Players are never removed, whatever the predicate answers. Membership is the
shape's own, not its bounding box's, so a spherical region leaves the corners of
the cube around it alone; the box only narrows the world read.

It is a world read, so it runs on the thread that owns the region — hop through
`Tasks.of(plugin).runAtLocation(...)` first. A region whose world is not loaded
returns `0` rather than throwing. On Folia a region that reaches into chunks
another region thread owns has those chunks cleared on their own threads a
moment later, and the count is of what was removed on the calling thread
(1.660.2; before, the sweep threw on the first entity of a foreign chunk).

For the regeneration case there is nothing to call: `RegenerateOptions` already
carries `clearEntities`, and [schematics](schematics.md) does it inside the same
pipeline. This is for clearing without regenerating.

## Selecting

```java
regions.beginSelection(player).result()
        .thenAccept(result -> save(result.cuboid()));
```

That one line hands the player a golden axe, draws the box as they pick it, and
answers only once they confirm. The result is coordinates and the shape they
make; what to do with them is the plugin's business. One selection per player across the whole server, and
it ends when they leave, when the plugin is disabled, or when they walk away.

### What the player actually does

| Gesture | Box | Polygon | Freehand | Circle / sphere |
| --- | --- | --- | --- | --- |
| Left-click | first corner | adds a point | pen down / up (air too) | centre |
| Right-click | second corner | takes the last point back (air too) | takes the last point back (air too) | a block on the edge |

- **Shift + left-click** accepts the shape, in every mode; a block under the
  cursor is not needed.
- **Shift + right-click** goes to the next shape on offer and starts over. Only
  with more than one; the selector's lore and the action bar follow it.

Every click can be redone for as long as the shape is unconfirmed, and the
outline follows it. Nothing is answered until the confirmation, so a misclick
costs a click rather than an arena. An outline is always confirmed, even with
`requireConfirmation(false)`: there is no last click that could mean "done".

With the freehand pen down, the block the player is looking at becomes a point
every two blocks, and a straight run keeps only its two ends. The pen lifts on a
left click, on a right click, or by itself at 256 points.

### Shapes on offer

```java
SelectionOptions mine = SelectionOptions.builder()
        .modes(SelectionMode.CUBOID, SelectionMode.CIRCLE, SelectionMode.SPHERE)
        .build();
```

The first mode is where every selection starts. What the result holds:

| Mode | `result.shape()` | `first()` / `second()` |
| --- | --- | --- |
| `CUBOID` | `Cuboid`, or `UnboundedYRectangle` at full height | the clicked corners, exactly as before |
| `POLYGON`, `FREEHAND` | `Polygon` — between the clicked heights, or through every y at full height | the corners of the box around it |
| `CIRCLE` | `Cylinder` between the clicked heights, or `HorizontalCylinder` at full height | the corners of the box around it |
| `SPHERE` | `Sphere` (not offered at full height) | the corners of the box around it |

A plugin that stores boxes keeps reading `result.cuboid()` and keeps working
whatever was picked: it gets the box around the shape. Offering a shape is the
moment a plugin decides it can store it.

### What is drawn

The outline is made of **real lines**: thin block displays sent only to the
player, lit at full brightness and glowing through walls, in palette colours —
`primary` for the shape as it stands, `info` for a ghost towards the block the
player is looking at (the box the next click would make, the next edge of a
polygon, the radius of a circle), `secondary_light` for the edge that closes an
outline, `highlight` for a marker on every clicked point.

| Height | How it is drawn |
| --- | --- |
| `NORMAL` | every face where it is: a box's twelve edges, a polygon's top and bottom with an edge up each corner, a cylinder's two rims |
| `FULL` | the outline at the player's own height with a short post at each corner; the column has no top or bottom worth drawing, and the outline only follows the player once they have moved two blocks up or down, so jumping does not make it bob |

Lines are sent once and moved only when the shape or the cursor moves — gliding
there on the client — so a still outline costs nothing per frame. They are
clipped to a box around the player, which keeps every bar where the client can
draw it and makes a huge shape cost what its near part costs.
`previewParticle("FLAME")` draws particles instead, and a server without
PacketEvents falls back to that particle on its own.

The selector goes into the **main hand**, always, and is taken back however the
selection ends. Whatever was in that hand moves to the first free slot; an
inventory with no free slot loses it. The tool being where the player is already
looking is what that trade buys — and what the player was holding is only ever
moved out of the way, never swapped with another slot's contents.

### The switches

Every part of that is a switch on `SelectionOptions`, and the defaults are the
ExyliaCommons selector rather than WorldEdit's wand:

```java
SelectionOptions quiet = SelectionOptions.builder()
        .selectorMaterial(Material.GOLDEN_AXE)   // default
        .giveSelector(true)                      // default — hand it over
        .requireConfirmation(true)               // default — shift + left-click
        .previewLines()                          // default; previewParticle("FLAME") for particles, null for nothing
        .modes(SelectionMode.CUBOID)             // default
        .previewSpacing(1.0)                     // particles only
        .previewPeriodTicks(5L)                  // particles only
        .feedback(true)                          // default — coordinates, volume, standing prompt
        .selectorName("{primary}&lARENA SELECTOR")
        .selectorLore(List.of("{letters}Pick two corners"))
        .build();
```

A plugin that draws its own outline turns the preview off; one asking for a
corner inside its own flow turns the confirmation off and answers on the second
click. `feedback(false)` silences the library's own messages for a plugin that
words them itself.

`feedback(true)` also keeps a standing action bar up for as long as the session
lives: what to click next while corners are missing, and `shift + left-click to
confirm` with the volume once the box is complete. It goes away with the session
rather than after a couple of seconds.

Every one of those lines — the corners, the volume, the confirmation and the
standing prompt — is the **library's** text, in `plugins/ExyliaLib/messages.yml`
under `selection`, reloaded by `/exylialib reload`. `%x%`, `%y%` and `%z%` are
the block just clicked, `%blocks%` the volume, `%points%` how many points an
outline has, `%radius%` a circle's radius, `%mode%` the shape being picked, and
`%selector%` the tool being handed out, named the way a player would name it —
so changing `selectorMaterial` can never leave a prompt naming the old one. The
names of the shapes are there too (`mode-cuboid`, `mode-polygon`, ...).

### The states

| State | Means |
| --- | --- |
| `ACTIVE` | the shape is not complete yet, or a freehand pen is down |
| `AWAITING_CONFIRMATION` | the shape is complete and is a proposal |
| `COMPLETED` | confirmed, and the stage has the result |
| `CANCELLED` | ended without one |

`SelectionSession.confirm()` is the same door the shift-click uses, for a plugin
that accepts a selection from its own button. Without a confirmation the second
corner still answers — and only the second: a left click never completes, so
correcting a corner already placed cannot end the selection.

### Threads and endings

The outline and the two inventory writes run on **ExyliaLib's** scheduler, not
the owning plugin's: a plugin is already disabled by the time its selections are
released, and a disabled plugin cannot schedule the return of its own tool. On
Spigot and Paper the write happens inline when the caller is already on the main
thread, so the player has the axe the moment they are told to select.

Nothing about giving the tool back can strand a selection. The session leaves the
registry and completes its stage first, and the inventory work runs after that,
guarded — a failed write costs a console line, never the player's ability to
select again with any plugin.

## Showing a region

```java
regions.visualize(player, "arena");
```

Lines along the outline — the same glowing bars a selection is drawn with, in
the palette's `primary` — on the player's own scheduler, for as long as the
options say. The region is looked up again on **every frame**, so replacing a
shrinking zone updates what the viewer sees without touching the handle; a frame
where nothing changed sends nothing.

```java
VisualizationOptions.builder().lineColor(0xA33B53).build();   // a zone that hurts, in red
VisualizationOptions.builder().particleName("WAX_ON").build(); // particles instead of lines
```

With particles — named, or because the server has no PacketEvents — a frame
draws at most 512 points, and the budget is spent *before* the points are worked
out. Generating a whole outline and thinning it afterwards is the same picture
and a very different cost: a claim a hundred thousand blocks wide would produce
eight hundred thousand points to keep five hundred.

Shapes with no ceiling — a claim, a safe zone — are drawn at the viewer's own
height with a short post at each corner, because a rectangle drawn at y=0 is
underground.

### An outline that belongs to a match

The defaults describe an admin being shown where a region is: two hundred ticks
and gone. A zone that is part of a game is the other case — drawn for as long as
the game lasts, to everybody online, and paid for every frame by every viewer.

```java
VisualizationOptions zone = VisualizationOptions.builder()
        .lineColor(0x59A4FF)
        .periodTicks(40L)
        .untilClosed()          // the event decides when, not a tick count
        .viewDistance(48.0)     // the default; the far side of the map is skipped
        .build();

handles.add(regions.visualize(player, zoneId, zone));
```

`untilClosed()` is what makes that possible without naming a duration nobody can
know in advance. It is not "forever": the visualization still stops on its own
when the viewer leaves, when the region is unregistered and when the owning
plugin is disabled, so an event that ends badly cannot leave an outline behind.
Closing the handle is the fourth way, and the one the event itself uses.

`viewDistance` is what keeps it affordable. A viewer farther than that from the
**nearest point of the region's bounds** is skipped *before* the outline is
worked out — measured to the bounds rather than to the centre, because standing
on the edge of a hundred-block arena is standing at it, and a centre-based check
would stop drawing the border to the players actually on it. The default is 48
blocks, the same as a hologram's, and for the same reason: past it the client has
nothing to draw, so the packets were only ever bandwidth.

`VisualizationOptions` is a builder rather than a record since 1.61.0, the way
`SelectionOptions` already was. The four-argument constructor still compiles and
picks up the view distance it never knew about.

## Storing regions

The region module does not talk to a database. It offers the value that one
would store:

```java
RegionData data = RegionCodec.encode(snapshot, myPolicyKeys);
RegionSnapshot back = RegionCodec.decode(data, myPolicyKeys);
```

`RegionData` is a format version, an id, an owner, a world UUID with its name
kept as a fallback, a shape type with its coordinates, a priority and scalar
policies; a block list (`MaterialSet`) is stored as a list of material names. It maps onto one encoded column or onto plain columns, whichever the
database module ends up wanting.

Decoding a policy the caller did not declare **fails** rather than dropping it
silently. The old serializer swallowed every error and returned `null`, so a
region with one bad field simply stopped existing with nothing in the console.
The one exception is a material name nothing answers to inside a block list: it
is skipped and logged, so a block a Minecraft update renamed costs that entry,
not the region.

## Threads

Queries are safe from anywhere: the index is immutable and swapped atomically.

Registering is safe from anywhere; the work happens under a lock and publishes
once.

Events are fired on the thread that owns the player. Reconciliation after a
registry change is scheduled through `Tasks` on ExyliaLib's own scheduler, not
the changing plugin's — a plugin being disabled must still be able to correct
the players standing in its regions on the way out.

## Lifecycle

Nothing survives the plugin that made it. Disabling one releases its regions,
its selections, its outlines and its enforcement, and leaves every other plugin's alone.
ExyliaLib registers one listener for the whole server.

## Where the code is

| | |
| --- | --- |
| Public API | `region/Regions`, `PluginRegions`, `RegionSnapshot`, `RegionId`, `WorldIdentity`, `BlockPosition`, `RegionShape` (`Cuboid`, `UnboundedYRectangle`, `Sphere`, `HorizontalCylinder`, `Cylinder`, `Polygon`), `HorizontalBounds`, `VerticalBounds`, `PolicyKey`, `PolicySet`, `PolicyResolution`, `CommonRegionPolicies`, `MaterialSet`, `RegionData`, `RegionCodec`, `PlayerRegionChangeEvent`, `RegionChangeCause`, `SelectionOptions`, `SelectionMode`, `SelectionSession`, `SelectionResult`, `SelectionState`, `OutlineStyle`, `VisualizationOptions`, `RegionVisualization` |
| Internal | `region/internal/RegionIndex`, `RegionRuntime`, `RegionListener`, `PlacedBlockRuntime`, `PlacedBlockListener`, `RegionEnforcement`, `EnforcementListener`, `Culprits`, `PolicyDraft`, `PolicyLooks`, `PolicyEditorHolder`, `PolicyEditorListener`, `PositionSet`, `RegionEntities`, `SelectionRuntime`, `SelectionListener`, `SelectorWand`, `SelectionSketch`, `SelectionPreview`, `VisualizationRuntime`, `OutlineSampler`, `OutlineLines`, `LineRenderer`, `Line` |
| Lifecycle | `ExyliaLib` — listener registration, release before `Tasks.release` |
