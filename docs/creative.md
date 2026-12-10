# Creative guard

Since 1.746.0. `net.exylia.lib.creative.CreativeGuard` keeps hand-crafted items
out of creative play (plot worlds, build contests, creative minigames).

```java
CreativeGuard.watch(plugin, player -> inPlotWorld(player) && !player.hasPermission("x.safety.bypass"));
ItemStack safe = CreativeGuard.clean(item);   // anywhere else an item arrives
```

A creative client can put any item it wants in its inventory, with any data.
`clean` resets an item to a plain stack of its type when it carries data the
creative inventory never gives on its own (`entity_data`, `block_entity_data`,
`attribute_modifiers`, and since 1.783.0 `bees`, `food`, `consumable`,
`use_remainder`, `death_protection`) or goes past one of its limits, and
clamps stacks to the item's own stack size. Names, lore, dyes, banners and
trims set up in game pass untouched.

Since 1.783.0 the limits are `CreativeGuard.Limits`, and items inside bundles,
containers (shulker boxes) and crossbows are held to them too:

| Limit | Default | Why |
| --- | --- | --- |
| `maxSize` | 16384 | characters of the item's data, uncompressed (the old 8 KB was measured gzipped, so repetitive books, names and lore slipped through) |
| `maxDepth` | 4 | items nested inside items (bundle in a bundle in a shulker) |
| `maxEnchantLevel` | 0 | 0 means each enchantment's own maximum |
| `maxEffectAmplifier` | 1 | custom potion, arrow and stew effects up to level II |
| `maxEffectTicks` | 9600 | 8 minutes, the longest brewable; infinite effects never pass |
| `maxFlight` / `maxExplosions` | 3 / 7 | what a crafting table can make |
| `clickEvents` | false | click events in names, lore and written book pages run with the reader's permissions |

Everything survival can make fits the defaults, so the guard resets the item
rather than trimming it. A game that hands out stronger items changes only what
it needs:

```java
CreativeGuard.watch(plugin, applies, CreativeGuard.Limits.DEFAULT.withMaxEnchantLevel(10));
ItemStack safe = CreativeGuard.clean(item, limits);
```

A book written in game longer than 16 KB is reset too; raise `maxSize` where
long books matter.

`watch` registers one listener on `InventoryCreativeEvent` for the plugin's
lifetime and cleans what the player takes while the predicate holds.

### Blocked items

Since 1.784.0 `Limits` also carries a `blocked` set: items no survival player
can hold, refused from the creative inventory and when placed (blocks and
the command block minecart), unless the player has the permission
`blockedPermission + <material in lower case>` or `blockedPermission + "*"`.

| Limit | Default | Why |
| --- | --- | --- |
| `blocked` | command, chain and repeating command blocks, command block minecart, structure block, structure void, jigsaw, barrier, light, debug stick (and test blocks on 1.21.5+) | run commands, load structures, or make walls nobody sees |
| `blockedPermission` | `exylialib.creative.item.` | `null` allows no one; ops pass undeclared nodes |

`watch` refuses them with the `DEFAULT` limits too, so a plugin already
watching gets the block without a change. A plugin names its own permission
and hears refusals to say why (the callback can fire on every click, so
throttle a message):

```java
CreativeGuard.watch(plugin, applies,
        CreativeGuard.Limits.DEFAULT.withBlockedPermission("exyliaplots.safety.item."),
        (player, material) -> tellOnce(player, material));
limits.withBlocked(Set.of(Material.BARRIER));   // a list of your own
limits.allows(material, player::hasPermission); // the same check anywhere else
```

`clean` and `isSafe` are about an item's data and do not look at `blocked`.

## Own inventories per world group

Since 1.784.0. `WorldInventories` gives a group of worlds its own inventory,
so creative items never reach survival, shops, auctions or trades.

```java
WorldInventories.group(plugin, "exyliaplots", world -> plotWorlds.contains(world));
```

Every world no group claims is the `default` group (the survival worlds).
When a player's world changes group, the state they carry is stored under
the group they leave and the one stored for the group they enter is put on
them; a group visited for the first time starts empty.

| Swapped | Not swapped |
| --- | --- |
| inventory, armour, off hand, cursor, ender chest, level and experience, health (not its maximum), absorption, hunger and saturation, potion effects, fire and freeze ticks | game mode, flight, attributes: the plugin owning the world sets them |

- **Stored durably.** One row per player, server and group in ExyliaLib's own
  database (`exylia_world_inventories`, `PROGRESS` with an owner, so
  `/exylialib wipe` and `resetplayer` cover it), read once on join and kept in
  memory while the player is online, written off the server thread.
- **Write first, then swap.** The state being left is written, and only once
  the write is durable is the other one put on. A failed write swaps nothing
  and is retried after 5 seconds. Rows are never deleted by a swap.
- **The player file knows its group.** Which group the live inventory belongs
  to is a tag in the player's data, saved by the server with that inventory.
  Quitting needs nothing (the file holds the state and its group); joining in
  a world of another group swaps then. A player with no tag carries the
  default group, which is what everyone carried before the first group
  existed: their survival inventory is stored, never cleared.
- **Crash safety.** A crash leaves either the old player file with its old tag
  or the new one, and the row of every group they are not holding, so nothing
  is lost and nothing is handed out twice. A default row that is missing when
  a player comes back (a wipe, a database moved without its rows) leaves them
  empty, with a console warning, rather than keeping the other group's items.
- **Detection.** `PlayerChangedWorldEvent` on Paper, the arrival of every
  move made through the library's teleports, and a check every 5 ticks on the
  player's own thread for moves that fire no event (Folia).
- **The window.** Until the swap lands (one database write; up to 5 ticks more
  on Folia for a move not made through the library) the player still carries
  the group they left. `settling(player)` is true then, and drops, pickups,
  containers, item frames and armour stands, block and entity placing,
  buckets, item use, eating, creative picks, inventory clicks and commands
  are refused; a death keeps its items and levels. Anything another plugin
  hands the player in that window is replaced by the swap.
- **Turning it off.** A group is never removed. A plugin whose feature is off
  declares the group with `world -> false`: players still carrying it are
  given their default state back on their next check.

**Per server.** Rows carry the server id, so servers sharing ExyliaLib's
database keep their own. Network groups do not apply: an inventory is where
the player stands. A sync plugin that carries inventories between servers
(HuskSync and the like), Multiverse-Inventories or PerWorldInventory must not
run on a server with groups; two systems swapping one inventory disagree.

`WorldInventories.groupOf(world)`, `held(player)` and `settling(player)`
answer from memory on any thread.

## Edit limits

Since 1.753.0. `EditLimits` keeps WorldEdit and FastAsyncWorldEdit inside the
area a player may build in.

```java
EditLimits.register(plugin, (player, world) -> {
    if (!isPlotWorld(world) || player == null || bypass(player)) return EditLimits.UNLIMITED;
    return (x, y, z) -> canBuild(player, world, x, z);
});
```

The rule is asked once per edit session; the area it returns is asked for every
block on whatever thread WorldEdit or FAWE writes from, so it reads memory only.
Blocks, biomes and entities outside the area are dropped; bulk writes
(`setBlocks`) are walked block by block so a fast path cannot skip the check.
Returns `false` and does nothing when neither WorldEdit nor FAWE is enabled.

With FastAsyncWorldEdit the area is not used: FAWE refuses extents it does
not know, and its own `region-restrictions` limit edits instead. Since 1.758.0
a rule feeds them by overriding `editBox(player, world, x, y, z)`: the box
(whole blocks, `BoundingBox.of(block, block)`) the player may edit while
standing at that block, such as their plot, or `null` for none. FAWE asks it
before every edit; the lib registers `fawe.<plugin name>` with default true so
every player gets it. Players with `fawe.bypass` skip FAWE's restrictions, as
they do with every region plugin.

## Build votes

Since 1.760.0. `BuildVotes<K>` collects scores from 1 to a maximum on builds
(a Build Battle round, a plot contest) and ranks them.

```java
BuildVotes<String> votes = BuildVotes.upTo(5);
votes.vote(voter, plotId, 4);                  // again replaces the score
List<String> route = votes.order(entries, voter); // fixed per voter, different between voters
List<BuildVotes.Result<String>> best = votes.results(true); // best first
```

`results(true)` normalises: each vote counts by how far it sits from that
voter's own average, around the average of all votes, so a voter who gives
everything 5 weighs the same as one who gives everything 2. `forget(voter)`
throws out every vote of an alt. Memory only and thread-safe; a plugin that
must survive a restart stores the votes and replays them. The static
`normalized(...)` and `average(...)` serve plugins that keep votes in their own
maps (ExyliaEvents' Build Battle).
