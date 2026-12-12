# Packets

Client-side tricks a staff plugin needs and the server has no API for: hiding
a player from some viewers, drawing the invisible ones for staff, showing
blocks that are not there, pinning a player in place, making one client
believe it is a spectator, watching a chest without opening it, world
borders only some players see, and lines under an item only its viewer reads.

Nothing here changes what the server believes. That is the point — no other
plugin's checks break — and the limit: every helper below says what it does
not do.

```java
PluginPackets packets = Packets.of(this);

// vanished staff are invisible to everyone without the permission
packets.visibility().rule((viewer, target) ->
        !vanished.contains(target.getUniqueId()) || viewer.hasPermission("staff.see"));
packets.visibility().refresh(staff);      // after toggling vanish

// a frozen suspect stays put but may look around
packets.movement().freeze(suspect);

// the suspect's chest, without the lid opening
packets.silentContainer().open(staff, chest.getInventory(), title, false);
```

## What is needed

PacketEvents. Without it `Packets.isAvailable()` is `false`, every helper is
a silent no-op, and the plugin is told once in its console. The one exception
is `SilentContainer`, which is plain Bukkit and works anywhere.

## Visibility

```java
Visibility visibility();
void rule(VisibilityRule rule);              // one per plugin; all plugins' rules must agree
void rule(VisibilityRule rule, boolean listed); // 1.653.0+; listed: hidden in the world, kept on the tab list
void refresh(Player target);                 // re-evaluate for every online viewer
void refresh(Player viewer, Player target);  // one pair only (1.604.1); use it inside a loop over players
boolean canSee(Player viewer, Player target);
void seal(Player viewer, Volume box);        // 1.420.0+; null lifts it
```

`rule(rule, true)` is for places where each player plays their own copy (a
private farm, an instanced dungeon): the players it hides leave the world but keep
their row on the viewer's tab list, so the server still reads as full. Vanish keeps
`rule(rule)`; a target that a plain rule also hides drops off the list. The kept row
holds the name, ping and game mode it had when the hide began (the server sends
those updates only to players who see the target) and catches up once shown.
Without PacketEvents the hide is Bukkit's and takes the row with it.

`seal(viewer, box)` keeps a box empty for one viewer while a screen stands in it
(since 1.442.0): every entity in it that is not the screen's own is out of their
sight, whoever drew it: the server's mobs, items and players, another plugin's
packet-only NPCs and holograms (FancyNpcs, DecentHolograms and the like, which
`hideEntity` cannot reach), this library's own holograms. It comes back where it
really is when it walks out or the box is lifted. Each plugin seals one box per
viewer (several plugins' boxes add up); quitting forgets it and disabling the
plugin lifts it. `Volume` is the shared maths: a square turned by a yaw between two
heights (`holds`, `holdsColumn`, `touches(box)`).

How: the module follows every entity sent to every viewer (spawn, absolute and
relative moves, despawn, passengers, a new level). Nothing is despawned: an entity
in a sealed box is moved, for that viewer alone, 100 000 blocks across (past every
client's entity and display view range) and moved back on lifting, so a foreign
NPC keeps the skin, equipment, metadata, team and passengers its plugin sent and
that plugin is never asked to draw it again. Absolute moves of a parked entity are
dropped, its real position kept; relative ones are applied far away. A vehicle the
viewer rides is never moved. The screen's own pieces are what is spawned to the
viewer after the box goes up with an id newer than any entity then (every id comes
from the server's one counter), so **seal before drawing**: an entity already
there, or spawned again under the id it had (a hologram redrawn, an NPC respawned),
is not the screen's, and neither is any real player (one who walks in or joins
while it is up included).

Limits: an entity another plugin spawns for the first time while the box is up,
with a brand-new id, counts as the screen's. The server still has every entity
where it is (it collides; `getNearbyEntities` finds it). Before 1.442.0 only
packet-only spawns landing inside after the box went up were dropped, displays
never; entities already drawn there stayed.

`refresh` despawns the target for viewers who lost sight — `hidePlayer` plus
an explicit destroy and tab-list removal — and respawns them for viewers who
regained it. A viewer the server still hides the target from, while every
rule now agrees they may see them, is shown them too: a hide left behind by a
quit or by another plugin is undone on the next `refresh` of that target.
Every hide and show is made in the library's name, so one plugin's `refresh`
undoes another's. Between refreshes every outbound packet about a hidden target is
dropped on its way to a viewer who may not see them: spawn, metadata,
movement, equipment, animations, entity sounds, damage. Tab-list updates lose
the hidden rows and keep the rest.

The target's own movement sounds (steps, swimming, splashes, landings) go out
as a position, not an entity; since 1.713.4 a sound in the `PLAYERS` category
played within a block of where a target hidden from that viewer stands is dropped
for that viewer (only that viewer's hidden targets are checked). The target still
hears their own.

Limits: the server still knows where the target is — they collide, block
arrows and appear in `getNearbyEntities`. Particles and positional sounds of
other categories (a door, a block broken) carry no entity id and pass through,
and so does another player's own sound made within a block of a hidden target.
Pair with `setCollidable(false)` and `setSilent(true)`.

## Reveal

```java
Reveal reveal();
void show(Player viewer, RevealStyle style);   // SOLID or OUTLINE
void hide(Player viewer);
RevealStyle styleOf(Player viewer);            // null when this plugin reveals nothing
```

A client draws a player invisible because of one bit in the entity flags. On
its way to a viewer who asked for this, `SOLID` clears that bit — the player
is drawn whole — and `OUTLINE` leaves it and adds the glow bit, which the
client draws as a bare outline through the world. The rest of the byte is kept
as the server sent it, so sneaking, sprinting and burning still read right.

Turning it on has the invisible players around the viewer tracked again, so
the new flags reach the client; the viewer sees them respawn a tick later.

Limits: only players are drawn, so an invisible armour stand holding a
hologram stays invisible. A player another plugin hid with `hidePlayer` is
never sent to the viewer at all — there is no packet to rewrite, and that one
needs the owning plugin. When the plugin is disabled the filter stops at once,
and whatever is on screen keeps its render until those flags change again.

## FakeBlocks

```java
FakeBlocks fakeBlocks();
void show(Player viewer, Map<Location, BlockData> blocks);
void clear(Player viewer);
void clear(Player viewer, Collection<Location> positions);
void keep(Player viewer, Map<Location, BlockData> blocks);   // 1.420.0+
```

Sent as one multi-block-change per chunk section (a single block change when
a section has one). The module remembers what each viewer was shown so
`clear` can send the real blocks back, and forgets it when they leave or
change world. Positions in another world are ignored.

`keep` shows them and keeps them shown: a block change, a multi-block change
or a whole chunk the server sends later for one of those positions (anybody
placing, breaking or updating a block, the chunk sent again) reaches the viewer
as the kept block. Keep a position as air to keep it empty whatever is put
there. `clear` lets it go.

Limits: a fake wall stops nobody, and with `show` a chunk the server resends
shows the truth again.

## BlockMasks

Since 1.434.0. Blocks only players close to them see as they are: an anti-ESP for spawners,
chests or anything a modified client looks for through the walls.

```java
BlockMasks masks = Packets.of(this).blockMasks();
masks.mask(spawner.getLocation(), Material.STONE.createBlockData(), 24);  // far players see stone
masks.unmask(spawner.getLocation());                                     // it was broken
```

| Method | Contract |
| --- | --- |
| `mask(at, shown, revealDistance)` | players farther than the distance see `shown`; calling again changes the mask |
| `unmask(at)` / `unmaskAll()` | the real block goes back to whoever was seeing the mask |
| `isMasked(at)` / `isRevealed(viewer, at)` | queries |

- **Never on the wire.** A chunk holding a mask a viewer is not near is rewritten before it leaves:
  the block in its section and its block entity taken out. Block changes, multi block changes,
  block entity data, block actions and world events at the position are rewritten or dropped
  the same way. A chunk with no mask is not decoded.
- **Who is near** is checked twice a second from memory. Coming within the distance sends the real
  block and its block entity (read on the block's region); going 2 blocks past it sends the mask again.
- Masks are shared by every plugin (a client sees one block per position) but each plugin unmasks
  only its own; a disabled plugin's masks are taken off.

Limits: nothing changes on the server, so keep the distance above a player's reach (8 blocks or
more) or someone may mine a block they see as stone. A player flying fast sees the mask for up to
half a second as they arrive. Lighting is the client's: a solid mask over a see-through block leaves
a shadow until the player comes near. Positions are not forgotten when their chunk unloads: unmask
what you remove.

## Movement

```java
Movement movement();
void freeze(Player player);
void freeze(Player player, boolean lockRotation);   // 1.351.0+
void confine(Player player, Location centre, double reach);   // 1.366.0+
void unfreeze(Player player);
boolean isFrozen(Player player);
```

Position packets from a frozen client are dropped and answered with a
teleport back to the anchor, so the server never sees the move. Rotation is
kept: the teleport carries it relative and as zero, so the camera is never
turned back to where it pointed a round trip ago, and since 1.366.0 a refused
step reaches the server with its position put back on the anchor and its
rotation intact, so the server always knows where the player looks. A
`PlayerMoveEvent` guard covers the case PacketEvents is missing.

`confine(player, centre, reach)` lets the player walk inside a square,
`reach` blocks to each side of `centre` and turned with its yaw (an
`Enclosure`'s walls, with `reach` its theme's reach): a step past an edge is
refused like a frozen one, back to where they last stood inside. An invisible
client-side hitbox fills the square, so a click at nothing is never a miss to
the client, which would otherwise ignore the next clicks for half a second;
its packets are kept from the server, the arm swing is not. It is sent again
every two seconds while the player plays (1.378.0), so a client that dropped
it (a chunk or a room redrawn round it) has it back at once. `unfreeze` ends
it, and a `freeze` replaces it.

Since 1.420.0 the square has a floor and a ceiling: from 0.55 under the lower
of the centre and the feet (a dropped half slab) to 2.6 over the higher (a
jump). A player under it or over it (a fall, a flight, an elytra), or more than
a block past an edge (knockback, lag), is put back on the centre, not where
they last stood, which may itself be over nothing. Before, only the square was
checked and the anchor followed the player down: a confined player stepping
off a ledge, or one whose floor a room had cleared, fell through.

While a player is frozen or confined, the library also cancels their fall
damage, a kick for flying (they may stand on blocks only their client has; with
five seconds' grace after they are let go), a teleport by ender pearl, chorus
fruit or portal, and the start of an elytra glide.

`freeze(player, true)` locks the camera as well: every rotation off the
anchor's is dropped and answered with the anchor's yaw and pitch, absolute
(a countdown nobody may pre-aim through). Freezing again replaces the lock,
so `freeze(player)` later frees the camera and keeps the player pinned.

Limits: knockback, pistons and a plugin teleport still move the player
server-side; the anchor does not follow. Freeze again after moving them on
purpose. `freeze` holds a player in mid-air where they are: bring them down
first with `Footing.ground(plugin, player).thenRun(...)` (1.616.0, see
`stage.md`), as screens, spatial menus, crate scenes and camera shots do.

## FakeGameMode

```java
FakeGameMode fakeGameMode();
void spectator(Player player, boolean enabled);
boolean isSpectator(Player player);
```

Sends the game-mode change and spectator abilities without `setGameMode`.
The server keeps the real mode, so other plugins' checks are unaffected.

Limits: the server simulates the real mode — the player collides, can be
hit, and interacts with blocks. Pair with `Visibility` and
`setCollidable(false)`. Any real game-mode change resends the truth.

## SilentContainer

```java
SilentContainer silentContainer();
InventoryView open(Player viewer, Inventory source, Component title, boolean editable);
void close(Player viewer);                   // if this plugin opened their mirror
void closeAll();                             // every mirror this plugin opened
```

Opens a mirror of `source`. No lid, no sound. The mirror follows the source
once a tick while open; when `editable`, only the slots a click or drag
changed are written back, so a change the owner makes at the same moment in
another slot survives. The write lands on the source's thread — its holder
entity, its block, or the global region — so it is safe on Folia. Read-only
mirrors cancel every click. Call `open` from the viewer's thread; `close` and
`closeAll` are safe from any thread.

Limits: changes on the source show a tick late; a source that is not a
multiple of nine slots is padded to the next row and the padding cannot be
touched (an item a shift-click lands there is handed back to the viewer);
the source's own slot rules (a furnace's fuel slot) are not enforced on an
editable mirror.

## SilentBroadcast (since 1.785.0)

```java
var frame = new WrapperPlayServerEntityEquipment(wearer.getEntityId(), pieces);
SilentBroadcast.send(wearer.getTrackedBy(), frame);   // the wrapper is spent afterwards
```

Sends one PacketEvents packet to many players, written once (each viewer gets
its own copy of the bytes, so a listener rewriting one viewer's packet cannot
corrupt another's) and past every packet listener, this library's
included: for a packet already in its final shape that a plugin sends often,
such as an animation frame. Behind a proxy, or for one viewer, it falls back
to one silent write each. Players who left and fake players without a
connection are skipped; without PacketEvents it does nothing. Any thread.

## WorldBorders

```java
WorldBorders worldBorders();
VirtualBorder create(Location center, double size);   // nobody sees it yet
VirtualBorder seenBy(Player viewer);                  // null while they see the world's own

// VirtualBorder
void show(Player viewer);                    // replaces whatever border they saw
void hide(Player viewer);                    // back to the world's own
void size(double size, Duration over);       // one packet; each client animates it
void size(double size);
void center(double x, double z);
void warning(int blocks, int seconds);       // when the screen turns red
void damage(double perBlock, double buffer); // zero hurts nobody
boolean contains(Location at);
double size();                               // right now, mid-resize included
Collection<Player> viewers();
void remove();                               // hides it from everyone
```

A border per arena, per match or per zone, in the same world, each with its
own edge and its own clock:

```java
VirtualBorder zone = Packets.of(this).worldBorders().create(arena.center(), 200);
match.players().forEach(zone::show);
zone.size(20, Duration.ofMinutes(2));
```

Every change is one initialize-border packet to each viewer. A resize is sent
as where it starts, where it ends and how long it takes, so the client draws
the whole animation and the server sends nothing while it runs; the width at
any moment is worked out from that clock when asked. The world's own border
packets are dropped on their way to a viewer who sees a virtual one in that
world, so a `/worldborder` elsewhere cannot overwrite it; a respawn, a world
change or any teleport (since 1.721.0, which covers Folia, where no world-change
event fires) resends the right border a tick later, and a viewer in another
world sees that world's border.

The client stops at the edge, but a modified client, an ender pearl or a
vehicle does not ask, so the server hurts viewers outside the way vanilla
does: every ten ticks, `perBlock` damage for each block past `buffer`, at
least one, with the `OUTSIDE_BORDER` damage type. Defaults are vanilla's —
warning at 5 blocks or 15 seconds, 0.2 damage per block past 5.

Limits: one border per player, across every plugin. Square only; a circle is
particles or `FakeBlocks`. The server's collision, block placement and portals
still follow the world's own border. `hide` sends the world's border as it
stands, without a resize it may be in the middle of. Without PacketEvents a
border can be created and shaped but shows to nobody and hurts nobody.

## ItemLines

```java
ItemLines itemLines();
void provider(ItemLineProvider provider);    // one per plugin, replaces its previous one
void clearProvider();
void refresh(Player viewer);                  // send their inventory and window again
void refreshAll();

// ItemLineProvider: (viewer, item, place) -> List<Component>, or null for none
// ItemPlace: container, holder; isMenu() for a window that is not a real container
```

Lines written under an item's lore on the packet that carries it to one
viewer: a price, a skin's name, uses left. The item on the server never
has them, so nothing reading its lore finds them and nothing has to take
them off again.

```java
Packets.of(this).itemLines().provider((viewer, item, place) ->
        place.isMenu() ? null : List.of(Text.of("{letters}Worth: {success}$" + worth(item)).build()));
```

Every plugin's lines are appended under the item's own lore, in the order
the plugins registered; a plugin's provider goes when it is disabled, and
the slots are sent again so its lines leave the screen. A line with no
italic of its own is drawn upright. A provider that throws writes nothing,
is reported once, and the others still write theirs.

Every slot the client is sent is asked about: the viewer's own inventory,
their cursor, and the window they have open. `ItemPlace` says which: a slot
of the window itself carries the window's holder, read on the server thread
when it opened, and `isMenu()` is true unless that holder is a block, a
double chest or an entity. A window opened without the server's open
event — one drawn with packets — counts as a menu in all its slots.

The provider runs on a packet thread for every non-empty slot: keep it
cheap, and read only what is safe off the server thread. Each provider gets
an independent copy with the real stack amount, so a stack total can use
`item.getAmount()` without changing the server's item or another provider's
input. This replaces the amount-of-one restriction introduced in 1.203.1.

### Clicks and client prediction

For click protocols with state IDs (1.17.1+), the library requests the
server's full authoritative container and cursor after the original click.
The click action and predicted item payloads are preserved, including the
hashed item payload introduced in 1.21.5. The existing next-tick, per-player
coalesced resend after Bukkit clicks and drags remains as a fallback for
cancelled actions and plugin changes. Older protocols retain that fallback.

**This repairs predictions, not the client's prediction algorithm.** Two
stacks with different totals have different client-side lore; the client
may briefly draw a different merge or total before the server response
arrives. Do not promise zero visual latency. Verify merges of unequal
stacks, splits, shift-clicks, double-click collection, drag distribution,
number-key swaps, cancelled menu clicks and cursor contents in-game.

A player in creative is never decorated: their client hands slots back to
the server, which would store the lines. Inventory is resent when entering
or leaving creative. A provider's changed answer appears when its slots are
sent again; call `refresh` or `refreshAll` when prices change independently.

## ChestLids

Since 1.272.0. Swings a container's lid for some players without opening it on
the server: the lid a crate lifts while its reward rises out.

```java
ChestLids.open(watchers, crate.getLocation());
// ... the reveal plays ...
ChestLids.close(watchers, crate.getLocation());
```

Chests, trapped chests, ender chests and shulker boxes swing through a block
event (PacketEvents); a barrel has no lid and is drawn open with a block change
(plain Bukkit). Each method answers whether the block had a lid it could move.
Nothing changes on the server — nobody is looking inside, comparators read a
closed chest — and no sound is played: pair it with `block.chest.open`. Reads
the block, so call it on the thread that owns the location. A client that
reloads the chunk sees the real state. In a sequence: `[LID] open` /
`[LID] close` (see [sequences.md](sequences.md)).

## HeldMaps

Since 1.352.0. A map in a player's main hand that exists only on their screen:
a QR code to scan, a picture.

```java
HeldMaps.show(player, QrCodes.mapPixels(Totp.uri("My Server", name, secret)));
// ... they scan it ...
HeldMaps.hide(player);   // the real item is drawn again
```

The picture is sent under a map id far above any real one and the held slot is
told it holds a filled map, both past the listeners so an overlay cannot
swallow them. Nothing is written: no map file, no item to drop or dupe. The
next time the server sends that slot (`hide`, using the item, scrolling away
and back) the real item returns, so show it to somebody standing still.
`show` is safe from any thread; `hide` calls `updateInventory()` and runs on
the player's thread. Clients from before 1.20.5 do not read the map id
component and see an empty map.

## ClientVersions

`ClientVersions.atLeast(player, ClientVersion.V_1_21_4)` is the version the player's
client really runs (PacketEvents' view at login, so an older client behind
ViaBackwards reads its own), compared with a minimum; `ClientVersions.of(player)`
is the version itself, `null` when unknown. Unknown (no PacketEvents, no user yet)
counts as the server's version. Spatial menus, the crate scene, dialogs and
locator-bar waypoints all ask it. Since 1.431.0.

## Lifecycle

What a plugin hid, froze, faked, opened or wrote under items is undone when that plugin is
disabled, and every border it created is removed. `Packets.releaseAll()` runs when the library disables and drops the
listeners. Nothing survives a player leaving.

## Threading

Every method is safe from any thread except `SilentContainer.open`, which is
an inventory open. Anything that touches an entity hops to that entity's
thread, so the module behaves the same on Folia.
