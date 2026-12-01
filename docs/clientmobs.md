# Client mobs

Mobs of any vanilla type that only one player sees, which walk, look around and
animate, sent as packets: the helpers that work a player's farm, a pet that
follows them. Since 1.634.0.

Entry point: `net.exylia.lib.clientmob.ClientMobs`. Needs PacketEvents; without
it mobs are created and do nothing (`ClientMobs.isAvailable()` says so).

## Using

```java
ClientMobs mobs = ClientMobs.of(this)
        .range(32)                                     // sent within 32 blocks (default)
        .onClick((player, mob, click) -> pet(player, mob));

ClientMob golem = mobs.spawn(player, EntityType.IRON_GOLEM, spot);
golem.name("<gradient:#8a51c4:#b48fd9>Helper</gradient>");
golem.moveTo(crop, 2.5).thenRun(() -> { golem.swing(); harvest(crop); });
golem.lookAt(player.getLocation());
golem.sitting(true);                                    // waiting
mobs.clear(player);                                     // this plugin's mobs for one player
```

| Method | Contract |
| --- | --- |
| `of(plugin)` | the plugin's mobs; every call shares one handler and one range |
| `spawn(viewer, type, at)` | a mob facing the yaw and pitch of `at`; `PLAYER` and unspawnable types throw |
| `onClick(handler)` | runs on the viewer's thread, only for the viewer and only within 8 blocks of their eyes |
| `range(blocks)` | how close a viewer must stand to be sent a mob; it stays sent 4 blocks further |
| `clear(viewer)` | removes this plugin's mobs for one player |

`ClientMob`: `viewer()`, `location()`, `moveTo(target, blocksPerSecond)`,
`follow(Location)`, `teleport(Location)`, `lookAt(Location)`, `swing()`, `status(byte)`,
`name(miniMessage)`, `glow(Color)`, `sitting(boolean)`, `baby(boolean)`, `variant(name)`,
`clickThrough(boolean)`, `remove()`, `isRemoved()`. Every method may be called
from any thread.

`clickThrough(true)` (since 1.655.0) is for companions that wander in front of
what the player clicks: a click on the mob goes to the nearest of the viewer's
[client nodes](nodes.md) along their line of sight within node reach,
as if the node had been clicked, and the `onClick` handler is not told. A
click whose line meets no node does nothing.

`moveTo` walks a straight line (height included), turning body and head the
way it goes, and returns a future completed on arrival, or as soon as a newer
`moveTo`, a `teleport` or a removal replaces the walk (check `isRemoved()` or
the location if it matters which). The future completes on the ticker thread.
There is no pathfinding and no gravity: the caller picks a clear line.

## Real mobs

`spawnReal(viewer, type, at)` (since 1.679.0) returns the same `ClientMob`,
backed by a real server entity that only its viewer sees (`setVisibleByDefault`
plus `showEntity`). Use it for companions that walk among blocks: pets,
helpers, anything that follows a player.

- Its vanilla goals are removed and its AI sleeps (`setAware(false)`) while it
  stands: no wandering, and a brain type's brain is idle.
- `moveTo` (since 1.686.0) wakes the AI and hands the target to the type's own
  vanilla navigation (`Pathfinder.moveTo`), so it walks, hops (rabbits, slimes),
  climbs, swims or flies the way that mob does, legs and head animated by the
  client. The speed modifier is worked out from the type's walking speed to land
  near the asked blocks per second, capped at about 11. On arrival the AI sleeps
  again. A walk that stalls for 1.5 s, ends far from its target, or takes far
  longer than its distance allows, ends with a teleport to the target, so it
  never stays behind.
- `follow(leaderLocation)` (since 1.700.0) makes it a companion, like a tamed
  wolf: past 5 blocks it walks after the leader on its own navigation and stops
  2-3 blocks short (each mob a little different, so a pack spreads), strolls
  around the leader every few seconds and turns to watch them while they stand.
  It is teleported to the leader only past 12 blocks, in another world, or after
  3 s walled off; its walks never end in a teleport otherwise. Call it again as
  the leader moves (every few ticks); `follow(null)` stops. A `moveTo` takes over
  until it ends (with its usual teleport when stuck), then following resumes.
  Packet mobs follow too, in straight lines, jumping to the leader past 12 blocks.
- Vexes, bats, blazes, ghasts, phantoms, the dragon and shulkers, and any target
  no path reaches, are steered in a straight line instead (fliers with no
  gravity). Allays, bees and parrots fly by their own navigation, no gravity.
- Invulnerable, silent, not collidable, never saved, does not burn in the sun,
  and cancels every block change (no trampled farmland).
- Clicks, `clickThrough` and the outline colour go through packets as for
  packet mobs. `name`, `sitting`, `baby` and `swing` use the real entity.
- Calls are queued and applied on the entity's thread on its next tick.
- Only `Mob` types: an armour stand or a player throws.

## Per type

- `swing()`: iron golem, ravager, hoglin, zoglin and warden play their own
  attack (status 4); every other mob gets the main-arm swing, which only
  mobs with an arm animation (zombie, skeleton, villager, piglin...) show.
- `sitting(true)`: wolf, cat and fox sit; camel gets the sitting pose; every
  other type crouches (pose and flag; a mob with no crouch animation shows
  nothing, so use `name` to say "waiting" there).
- `baby(true)`: animals, villagers and zombies. Other types ignore it.
- `name`: the vanilla custom name above the head, which every type shows.
- `glow`: the nearest of the sixteen chat colours, through a per-viewer team.
- `status(byte)`: the raw status; what each number does depends on the type.
- `variant(name)` (1.688.0+): Minecraft's own variant names, any case, spaces or underscores. Returns `false` for
  a name the type does not have and leaves the mob as it was; `null` puts the type's plain look back. Compound
  variants are parts split by `/`. Every name per type:

  | Type | Names | Since |
  | --- | --- | --- |
  | sheep | wool colour: `white orange magenta light_blue yellow lime pink gray light_gray cyan purple blue brown green red black` | 1.688.0 |
  | axolotl | `lucy wild gold cyan blue` | 1.688.0 |
  | frog | `temperate warm cold` | 1.688.0 |
  | llama, trader llama | `creamy white brown gray` | 1.688.0 |
  | parrot | `red blue green cyan gray` | 1.688.0 |
  | fox | `red snow` | 1.688.0 |
  | rabbit | `brown white black black_and_white gold salt_and_pepper the_killer_bunny` | 1.688.0 |
  | mooshroom | `red brown` | 1.692.0 |
  | cat | any entry of the server's `cat_variant` registry; vanilla: `tabby black red siamese british_shorthair calico persian ragdoll white jellie all_black` | 1.692.0 |
  | wolf | any entry of the server's `wolf_variant` registry; vanilla: `pale ashen black chestnut rusty snowy spotted striped woods` | 1.692.0 |
  | horse | `colour[/markings]`: colour `white creamy chestnut brown black gray dark_brown`, markings `none white white_field white_dots black_dots` (`chestnut/white_dots`) | 1.692.0 |
  | villager, zombie villager | type, profession and level `1`-`5`, any order, each optional (plains, no profession, level 1): type `desert jungle plains savanna snow swamp taiga`, profession `none armorer butcher cartographer cleric farmer fisherman fletcher leatherworker librarian mason nitwit shepherd toolsmith weaponsmith` (`desert/librarian/3`); a zombie villager shows no level | 1.692.0 |
  | tropical fish | `pattern[/body colour[/pattern colour]]`, colours are the sheep's, white and gray by default: pattern `kob sunstreak snooper dasher brinely spotty` (small) `flopper stripey glitter blockfish betty clayfish` (large) (`clayfish/red/white`) | 1.692.0 |

  Cats, wolves and villagers are registry entries: their names and network ids are read from the running server's
  registries (data-driven ones included, so a datapack's wolf works), never from a table in the library. A cat
or wolf goes on the wire as the server's own serializer encodes it (a plain id since 1.21.5, a holder, id + 1, for
wolves up to 1.21.4), read back from a buffer once per entry. Packet mobs
  read the metadata slot (index and serializer) from the server's own entity class, so a version that moved or
  retyped it is followed (the mooshroom's type was a string up to 1.21.4 and an int since). When the field is
  missing, has a serializer this does not send, a registry cannot be read or PacketEvents does not know a villager
  entry, the plain mob is drawn rather than a packet the client would refuse; nothing throws on the ticker.
  ViaVersion translates the rest for older clients. Real mobs use the server's API.

## How it works

A mob is one entity on its viewer's client and nothing on the server; its own
hitbox is the click box. One async pass, four times a second, sends a mob when
its viewer comes within range and takes it off past range plus a margin; changes
made while it is off screen are kept and sent with it. A walk keeps advancing
off screen, so a helper arrives whether anyone watches or not.

One shared async ticker moves walking mobs every 2 ticks with relative-move
packets (the client interpolates between them), the last step a teleport so
rounding never piles up, and stops when nobody walks. Idle mobs cost nothing.

Just after a mob is sent, it is nudged a hundredth of a block aside and back
(two passes, its yaw in each packet): the client turns a standing mob's body
on its own and ignores rotation packets for it, but sets it to the packets'
yaw while the mob moves. Without the nudge a mob that never walks (a showcase
on a pedestal) can stand sideways (1.691.0).

A respawn or world change drops every entity on the client, so mobs are sent
again on the next pass. A player who leaves loses their mobs, and a plugin's
mobs go away when it is disabled.

Mobs do not collide, take damage or exist for other players. For farms, see
[client nodes](nodes.md).
