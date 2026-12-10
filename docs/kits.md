# Kits

Since 1.768.0.

Kits a player claims on a cooldown, a preview of them, and each player's own
layout: they arrange a kit once and every later claim arrives that way.

```java
Kits kits = Kits.of(plugin);
Map<String, Kit> all = kits.read(config.getConfigurationSection("kits"));

kits.claim(player, kit).thenAccept(status -> switch (status) {
    case AVAILABLE -> messages.claimed(player, kit);           // handed over
    case COOLDOWN -> messages.wait(player, kits.remaining(player.getUniqueId(), kit));
    case NO_PERMISSION, USED, GONE -> messages.refused(player, status);
});
kits.preview(player, kit, () -> KitMenu.open(player));
kits.editLayout(player, kit, () -> KitMenu.open(player));
```

| Call | What it does |
| --- | --- |
| `Kits.of(plugin)` | the plugin's kits, one instance, released with the plugin |
| `read(section)` / `read(id, section)` | kits from YAML (format below), in file order |
| `status(player, kit)` | `AVAILABLE`, `NO_PERMISSION`, `COOLDOWN` or `USED`; memory only, fine per row of a list |
| `claim(player, kit)` | checks, starts the cooldown, hands it over; completes with `AVAILABLE` once given, `GONE` when the player left first (the cooldown is given back). Sends nothing |
| `give(player, kit)` | hands it over with no check and no cooldown (admin give, respawn, first join); completes with how many stacks did not fit, `-1` when the player left |
| `fits(player, kit)` | whether nothing would be left over; on the player's thread |
| `remaining(uuid, kit)` / `resetCooldown(uuid, kit)` | the cooldown |
| `preview(viewer, kit, back)` | the kit drawn as an inventory, in the viewer's layout; nothing moves; back at the bottom centre |
| `editLayout(player, kit, back)` | the player moves the kit's stacks; closing or Save keeps the layout |
| `resetLayout(uuid, kitId)` | forget a layout |

`Kit` is a record (`id`, `name`, `items` in `Loadout` order, `effects`,
`icon`, `permission`, `cooldown`, `oneTime`, `equipArmor`) with `Kit.of(id,
items)` and `with...` copies, so a plugin that keeps kits in its own table
builds one per call.

## YAML

```yaml
kits:
  starter:
    name: '{primary}Starter'
    icon: IRON_SWORD
    permission: ''            # blank: everyone
    cooldown: 10m             # 30s, 1h30m or bare seconds; 0 for none
    one-time: false
    equip-armor: true         # armour worn when the slot is free, else carried
    effects: ['SPEED|1|30']   # util.Effects notation
    items:
      helmet: IRON_HELMET               # icon source: material, bytes:, item:, basehead-...
      offhand: SHIELD
      hotbar-0: {material: IRON_SWORD}  # or an item section (items.md)
      storage-4: COOKED_BEEF
      12: ARROW                          # or a raw Loadout position 0-40
```

Slot names: `helmet`, `chestplate`, `leggings`, `boots`, `offhand`,
`hotbar-0`..`hotbar-8`, `storage-0`..`storage-26`, or a position.

## Rules

- **Cooldowns** are `Cooldowns.forPlugin(plugin)` under `kit:<id>`: memory,
  written to disk from five minutes up, per server. A one-time kit is a
  cooldown of a hundred years.
- **Delivery** puts each stack where the (layout's) loadout says; a taken
  place falls back to anywhere it fits, stacking. What still does not fit goes
  through `Rewards.of(plugin)`: configure it with `OverflowPolicy.QUEUE` and a
  `PendingRewards` store or it is dropped at the player's feet. Effects are
  applied after the items. All on the player's thread.
- **Layouts** are positions, not items: a claim always hands the kit's current
  items, in the player's places. A layout that no longer covers exactly the
  kit's stacks (one was added or removed) is ignored until saved again.
  Armour slots hold only the kit's own piece. Table `exylia_kit_layouts` in the
  plugin's database, `DataKind.ACCOUNT` with `@Owner`, so player resets cover
  it; read once per session.
- **The layout editor** is `LoadoutEditor.rearrangeOnly()`: the player's own
  inventory is locked, only left clicks move whole stacks, and a stack held on
  close goes back into the grid, so nothing leaves the window. A split or
  missing stack refuses the save with a message. The preview is
  `LoadoutEditor.viewOnly()`; both take a `label(item)` card.

Code: `kits/Kits`, `Kit`, `KitStatus`; `kits/internal/` (`KitLayout`,
`KitReader`, `KitDelivery`, `LayoutRow`). Tests: `KitLayoutTest`,
`KitReaderTest`.
