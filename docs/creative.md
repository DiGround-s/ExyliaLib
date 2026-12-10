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
