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
