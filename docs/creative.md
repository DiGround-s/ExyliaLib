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
`attribute_modifiers`) or serialises to more than 8 KB,
and clamps stacks to the item's own stack size. Names, lore, dyes, banners and
trims set up in game pass untouched.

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
