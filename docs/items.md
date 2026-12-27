# Items

Items described in configuration, read once and drawn per player.

A menu icon, a special item, a kit entry, a lobby hotbar slot and a shield are
the same block of YAML. They were being parsed by five copies of the same code;
this is the one copy.

```java
PluginItems items = Items.of(this);

// when the file loads, once
Item icon = items.parse(section);

// when somebody looks at it
ItemStack stack = items.render(icon, player);
```

## The split that matters

`Item` is a definition, not an `ItemStack`. It holds its placeholders
unresolved, is shared by every player who sees it, and can be compared, cached
and tested without a running server. Turning one into an item is per-viewer work
and happens at render time.

That is the whole point of the module. Reading a file is expensive and happens
once; building an item is cheap and happens constantly. ExyliaCommons did both
together on every render.

## Entry points

| Call | What it does |
| --- | --- |
| `Items.of(plugin)` | the reader belonging to a plugin |
| `Items.parse(section)` | read an item with no owner |
| `Items.parse(section, problems)` | the same, reporting bad parts |
| `Items.icon(source)` | build the item an icon string names |
| `Items.banner(base64)` | decode a saved banner design |
| `Items.encode(banner)` | encode one |

On a `PluginItems`:

| Call | What it does |
| --- | --- |
| `parse(section)` | read a definition, reporting problems to the console |
| `parse(section, problems)` | read one, reporting problems where you want them |
| `render(item, viewer)` | build the `ItemStack` |
| `render(item, viewer, problems)` | the same, reporting where you want |
| `render(item, viewer, values)` | the same, with extra placeholder values |
| `render(item, viewer, values, formatted)` | the same, naming the values that carry formatting |
| `build(section, viewer)` | read and build in one call |
| `values()` | values stored on live items, under this plugin's namespace |
| `plugin()` | the plugin these belong to |

`viewer` may be `null`, which means nobody in particular: placeholders are left
visible rather than lost.

A value is inserted as text unless its name is listed in `formatted`. That is
the safe default — a player called `{error}X` shows those characters instead of
recolouring the line — and the other door is for values a server owner wrote,
such as a rank display name written `{highlight}&lMVP`. A colour with no text
of its own cannot travel as a value at all; see the note in
[menus.md](menus.md).

A registered placeholder (`%lobby_visibility_state%`) keeps its colours in a
name or lore line since 1.568.1, as on a scoreboard or hologram: palette tokens,
`&` codes, colours and styles are drawn, clicks and hovers stay text.

### Why it is per plugin

Values written with `nbt` are stored under the owning plugin's namespace, so two
plugins can both write `id` onto an item without colliding. ExyliaCommons held
one static plugin reference for this, which in a shared library would file every
value under ExyliaLib's own name.

`Items.parse` without a plugin is fine for definitions that carry no stored
values, which is nearly all of them. One that does keeps them in the definition
and drops them when rendered, because there is no namespace to file them under.

## What a file can say

Everything ExyliaCommons accepted, spelled the same way. Where two spellings
exist, either works.

### The object

`material` decides what the item is, and carries more than a material name:

| Written as | Means |
| --- | --- |
| `DIAMOND_SWORD` | a material |
| `%kit_icon%` | a material the viewer decides |
| `basehead-<base64>`, `headbase-<base64>` | a head, by texture |
| `urlhead-<url>`, `headurl-<url>` | a head, by skin URL |
| `playerhead-Notch` | a head, by player name |
| `playerhead-%player_name%` | a head, whose owner depends on the row |
| `bytes:<base64>` | a serialised item |
| `nexo:<id>`, `oraxen:<id>`, `itemsadder:<ns>:<id>` / `ia:`, `craftengine:<ns>:<id>` / `ce:` | a resource-pack plugin's item (1.328.0) |

Both `-` and `:` separate a prefix from its payload, and the prefix is matched
case-insensitively. Heads go through [`Skulls`](skulls.md): a texture or a URL
never touches the network, and a player head that has not been fetched comes
back plain rather than blocking.

### Resource-pack plugins

Since 1.328.0. A server running Nexo, Oraxen, ItemsAdder or CraftEngine writes
its items by id wherever a `material` goes — menus, kits, icons, rewards, loot
lines, hologram `<item:…>` lines — and gets that plugin's own item: model,
components, its name and lore. Whatever the file writes (`name`, `lore`,
`glow`…) lands on top, exactly as on a diamond sword.

```yaml
icon:
  material: "nexo:ruby_sword"
  name: '{primary}&lRUBY SWORD'
```

- **None of them is a dependency.** Each is reached by reflection over two or
  three static calls of its public API (`item/internal/CustomItems`), only once
  the plugin is enabled. An API that changes shape is reported once and treated
  as absent.
- **Late loaders are handled.** ItemsAdder and Oraxen load after the server
  starts, so an item drawn earlier is paper. When a provider fires its load or
  reload event, the item cache and every hologram are dropped and the library
  reload is announced, so menus rebuild with the real item.
- **Not found is paper**, reported as `Nexo has no item "ruby", or it is not
  running`, never stone.
- **Icon pickers store the id.** `Source.of(ItemStack)` on a held Nexo item
  answers `nexo:ruby_sword` rather than `bytes:`, so the icon follows the pack.
  `Source.whole` still stores bytes: a reward hands over that exact item.
- **Loot lines keep the id** and build the item when it is rolled, so a table
  read before ItemsAdder finished loading still works.
- Ids are tried as written, then lower case, since loot and rewards upper-case
  what they store. `Source.OfMaterial.isCustom()` tells one apart.
- **The same id names the placed block.** `CustomBlocks.id(block)` answers
  which of these blocks (or furniture) sits in the world, spelled exactly as
  above, and `PlacedBlocks.trackCustom` records who placed them, since 1.478.0
  ([blocks.md](blocks.md#custom-blocks-since-14780)).

Glyphs and emojis need nothing from here: their PlaceholderAPI placeholders
(`%img_…%`, `%nexo_…%`, `%oraxen_…%`) resolve in every `Text` render, async
boards included, and small capitals leave `:shortcode:` alone so the plugin's
own packet replacement still finds it.

**A placeholder is read again once it resolves.** `material: "%arena_icon%"` is
a material when the file is read, because that is all it can be before anybody
fills it in — but what a row hands back is very often a head, since that is what
an icon picker stores. So the resolved text goes through the same table above
rather than straight to the registry, and `%arena_icon%` holding
`headbase-eyJ0…` draws the head. Only values that carried a placeholder are read
twice; a literal material was decided when the file was loaded.

### Storing an item somebody is holding

The other direction, for an icon picker: `Source.of(ItemStack)` returns what to
store, and what it returns is always something the table above can read back.

```java
String icon = Source.of(player.getInventory().getItemInMainHand()).raw();
```

A plain item is stored as its material name — `STONE`, not four hundred
characters of base64 — so the common case stays short enough for a column and
legible enough to edit by hand. Anything carrying meta, which is to say a
textured head or a custom model, is stored whole as `bytes:`, because that is
the only spelling that keeps it. An empty hand is `AIR`.

### Storing an item that *is* the reward

Since 1.111.0. `Source.whole(ItemStack)` is the same reading with nothing
thrown away: the name it was given, the lore under it, its enchantments and its
attributes.

```java
String payload = Source.whole(inserted).raw();
```

Use it whenever the stored item is handed back to a player — a reward, a kit
slot, a shop's stock — and `of` whenever it is only drawn. The difference is one
line long and it is the difference between a legendary sword and a plain diamond
one. What it costs is length: a name and lore written in gradients serialise as
component JSON, so the column has to have room for it (`RewardDescriptor` allows
4096 characters).

**The name and the lore are dropped.** Everything the item looks like is kept —
model, colour, patterns, glint — but the two things an icon never draws are not
stored: whatever draws it writes its own name and lore from its own
configuration. They are also nearly all of an item's size. A kit sword's name
and lore are gradients and palette tokens, which serialise as component JSON and
run past the 512 characters an icon column allows, so keeping them meant a real
kit item could not be used as an icon at all.

### Naming a stored icon

An admin screen that lets somebody choose an icon has to say which one is set,
and the stored string is not it: `NETHER_STAR` is a registry key, and a head is
four hundred characters of base64.

```java
Source.of(config.icon()).label();      // "Nether Star"
```

| Stored as | Reads as |
| --- | --- |
| `NETHER_STAR` | `Nether Star` |
| `playerhead-Notch` | `Notch's Head` |
| `basehead-eyJ0…`, `urlhead-…` | `Custom Head` |
| `playerhead-%player_name%` | `Player Head` |
| `bytes:…` | the material inside it, or `Custom Item` |
| `%arena_icon%` | `%arena_icon%` |

It is for a person, never for storage — `raw()` is what goes back into a config
or a column. A source whose object depends on the viewer is named by what kind
of thing it is, because nobody is looking yet: prettifying `%icon_material%`
into `Icon Material` would name a material nobody chose.

A `bytes:` snapshot is decoded when it is asked, not when the file is read: an
icon is drawn far more often than it is named, and the drawing path already has
the item. One that will not decode reads as `Custom Item` rather than throwing
while a lore line is being built.

### Drawing a stored icon

The round trip's other end. `Source.of(ItemStack)` gives you the string to
store; `Items.icon(...)` gives you the item back:

```java
ItemStack icon = Items.icon(home.icon());
```

One call, the whole grammar, nothing written on it. No plugin, no viewer and no
section, because a column holding `DIAMOND_SWORD` or `bytes:...` has none of
those. It is what every editor row in the library is drawn with.

**A menu icon does not need this.** Write `material: "%home_icon%"` in the file
and the row resolves it with the viewer, the placeholders and whatever traits
the definition asks for. `Items.icon` is for the caller holding a bare string
and nothing else — a `Material` for a comparison, an item for an inventory.

Two answers are worth knowing before relying on them. A string that names
nothing, or a `bytes:` value that cannot be decoded, comes back as **paper**
rather than as nothing at all: an unreadable row is still a row somebody has to
be able to see and delete, and paper reads as "this could not be read" where a
stone block reads as somebody's configuration. And a head whose owner is written
as a placeholder comes back plain, since there is no viewer here to resolve it
against — render the definition instead if you need the finished one.

### Text

| Key | Meaning |
| --- | --- |
| `name` | the name painted on the item |
| `display-name` | the name in plain form, for messages and logs |
| `lore` | the tooltip lines; `<nl>`, real CRLF/LF/CR, and literal `\n` split one entry into several, in the file or in a substituted value ([`Lines`](text.md#lines-written-for-several-lines) reads the same shape from your own keys) |
| `amount` | the stack size, as a number or a placeholder |

`name` and `display-name` are **separate**, not a fallback pair. `name` is what
is painted on the item — bold, gradient-filled, with a counter in it — and
`display-name` is what a plugin quotes back to a player. `Item.label()` returns
the second, falling back to the first.

Everything goes through [`Text`](text.md), so palette tokens, MiniMessage and
legacy codes all work, and italics are off unless asked for.

### Appearance

| Key | Meaning |
| --- | --- |
| `glow`, `glowing` | the enchantment shimmer, with no line in the tooltip |
| `hide-tooltip`, `hide_tooltip` | hides the tooltip entirely |
| `hide-attributes`, `hide_attributes` | hides everything vanilla writes by itself; on unless the file says `false` |
| `unbreakable` | marks it unbreakable |
| `custom-model-data`, `custom_model_data` | the model number |
| `max_stack_size`, `max-stack-size` | the stack limit |
| `flags`, `item-flags` | `ItemFlag` names to hide |
| `item_model`, `item-model` | an item model key, `namespace:key` |
| `tooltip_style`, `tooltip-style` | a tooltip style key |
| `enchantments` | a section of `NAME: level`, or a list of `NAME:level` |
| `keep_own_text`, `keep-own-text` | draws a real item as itself: its own name stays (the file's `name` is ignored) and the file's lore goes beneath its own lore (1.470.0+) |

`keep_own_text` is for screens that show a player's actual item, such as a
market listing drawn from `Source.whole`: enchantments, a renamed name and the
item's lore read exactly as in the inventory, with the screen's lines added
underneath. Pair it with `hide_attributes: false` so damage, potion effects and
trims stay too.

`hide-attributes` is on unless a file writes `false`, and covers the whole of
what the client writes on its own: the damage and speed lines on a tool, and the block a smithing template, a potion, a
firework or a banner adds to describe itself. A menu asking for a clean tooltip
means all of it — a smithing template in a list otherwise still says *"Applies
to: Armor"*.

Up to 1.21.4 the damage and armour lines need one more step. There
`HIDE_ATTRIBUTES` is a field of the `attribute_modifiers` component, and a sword
or a chestplate that only has its type's modifiers carries no such component,
so the flag was dropped and menus kept "When in Main Hand: 7 Attack Damage". The
renderer writes the type's own modifiers onto the item first (the stats stay as
they were), after any `attributes` the file adds. Code that builds its own items
calls `net.exylia.lib.platform.AttributeLines.hide(meta, type)` (since 1.475.0)
instead of adding the flag by hand.

The trim and dye lines (*"Upgrade: …"*, *"Dyed"*) have the same trap up to
1.21.4: `HIDE_ARMOR_TRIM` and `HIDE_DYE` are fields of the trim and the dye, so
since 1.811.0 they are written together with `armor_trim` and `color`. A menu
icon hides them unless its file says `hide-attributes: false`. An item a player
is given (`render`) hides them when its file writes `hide-attributes: true` or
names the flag in `flags`; the default alone leaves it as it was.

That needs both an item flag and a data component, and the flag alone is not
enough: an `ItemFlag` is only persisted alongside the data it hides, and a
smithing template holds none — its block comes from the item *type*. So the
flag was set, and the tooltip stayed. The component is defined against the type,
which is what reaches it.

The component is looked up by name, because the versions this library runs on do
not agree on it: it is `hide_additional_tooltip` on 1.21.4, and gone by 1.21.11
where `tooltip_display` replaced it. Both are handled. On a server that knows
neither, the flags are the whole of what happens — the block may stay visible,
the menu opens either way, and it is said once rather than once per item. A
tooltip is not worth a screen that fails to draw.

On `tooltip_display` versions the component is written as a set of the
components to hide, and an `ItemFlag` is nothing but an entry in that same set.
Writing it replaces what the flags put there, so the set names the flagged
components too — `attribute_modifiers`, `trim`, `dyed_color` — and merges onto
whatever the item already hides. Without that, armour, weapons and trims kept
their extra lines on 1.21.5+ while the flags looked correctly set.

Two item types are beyond all of this. A smithing template and a disc fragment
write their block from neither a component nor anything a plugin can reach —
`hide_additional_tooltip` was checked before the item was asked to describe
itself, and `tooltip_display` hides components instead — so since 1.21.5 vanilla
offers no way to hide *"Applies to: Armor"* short of hiding the whole tooltip,
name included. Paper closed it as an upstream limitation.

Menu icons take the way out that leaves: a slot asking for a clean tooltip is
drawn as a sheet of paper wearing the template's model, which looks the same and
says nothing. Only icons — `PluginItems.renderIcon`, which the menus use for
every slot they draw. `render` never disguises anything, because a kit handing
out a smithing template has to hand out a smithing template. On 1.21.4 and
earlier nothing is disguised at all: the component reaches it there.

It leaves enchantments alone. ExyliaCommons applied every flag here, so an item
hiding its attributes also lost the enchantment lines it meant to show; hiding
those stays something a file asks for, through `flags` — and the merge is what
keeps that flag alive next to `hide-attributes`.

### Traits

Only some materials have these, and fewer than twenty configured items across
the ecosystem use any of them. They are kept in a separate `Traits` record so
the other few thousand items carry one shared reference instead of six null
fields each.

```yaml
potion:
  base_type: HEALING
  upgraded: true            # STRONG_HEALING
  color: "#ff4d4d"
  custom_effects:
    - type: SPEED
      amplifier: "%level%"  # resolved per viewer
      duration: 600         # ticks, or written out: 30s

armor_trim:
  pattern: "%helmet_trim_pattern%"
  material: "%helmet_trim_material%"

banner_patterns:
  base_color: WHITE
  patterns:
    - pattern: STRIPE_BOTTOM
      color: LIGHT_GRAY

banner_design: "<base64>"   # the same thing, as an editor saves it
banner_design: "%shield_preview%"   # or a design computed per viewer

force-consumable: true
consumable-time: 1.0
consumable-nutrition: 6
consumable-saturation: 14.4
consumable-sound: ITEM_HONEY_BOTTLE_DRINK

attributes:
  - "attack_damage|8"
  - "movement_speed|0.05"

nbt:
  kind: special
  uses: 3
```

A trait that does not fit its material does nothing. Setting a potion on a sword
is a leftover key in a config file, not a reason to fail while drawing a menu.

### A banner design computed per viewer

`banner_design` also takes a placeholder, for a row whose design is not known
until there is somebody looking at it:

```yaml
material: SHIELD
banner_design: "%pattern_preview%"
```

```java
session.entries("patterns", patterns.stream()
        .map(id -> UiEntry.of(id)
                .with("pattern_preview", Items.encode(previewOf(design, id)))
                .build())
        .toList());
```

This is a different thing from a placeholder *inside* a design, which
`banner_patterns` already allowed. There the shape is known when the file is
read and only the values arrive later; here the whole design arrives at once,
base colour and an unknown number of layers together, so there is nothing to
read at load time at all. A shield editor previewing *"your current design, plus
the layer this row would add"* needs the second, and no arrangement of the first
expresses it.

An item whose design is a placeholder is **dynamic**: it is rendered per viewer
rather than once and shared. Without that a menu of twenty different shields
would draw whichever one was built first, twenty times.

A placeholder nothing resolves, or a value that is not a design, draws no banner
and is reported. A row that quietly loses its picture is a bug somebody has to
notice; a reported one is a bug somebody can find.

## Values on a live item

Since 1.63.0. `Items.of(this).values()` is the runtime half of the `nbt` block:
a use counter, a stat track, which tool an `ItemStack` is.

```java
ItemValues values = Items.of(this).values();

values.set(sword, "kills", kills + 1);
long kills = values.number(sword, "kills", 0);
boolean ours = values.has(sword, "id");
```

| Call | Answers |
| --- | --- |
| `has(item, key)` | whether a value is there, of any type |
| `text(item, key)` | the value as text, or empty |
| `text(item, key, fallback)` | the value as text, or the fallback |
| `number(item, key, fallback)` | a `long` |
| `decimal(item, key, fallback)` | a `double` |
| `flag(item, key, fallback)` | a `boolean` |
| `keys(item)` | every key this plugin stored, without the namespace |
| `set(item, key, value)` | store text, a `long`, a `double` or a `boolean` |
| `clear(item, key)` | remove one |
| `plugin()` | whose namespace this is |

Contracts:

- **The namespace is the plugin's**, the same one `nbt` writes under. A value
  declared in a file is readable here, and a value written here survives a
  restart. An item written by an ExyliaCommons-era build of the same plugin is
  found where it was left: Commons keyed by the consumer plugin too.
- **Reading does not insist on the type it was written as.** `text` on a stored
  number answers with its digits, `number` on `"5"` answers `5`. The
  declarative writer picks the type from what the value *looks* like, so
  `uses: 3` in a file is an integer while the same key set from code might be a
  string. Commons was strict here and the mismatch read as "the key is
  missing" — indistinguishable from a fresh item, and it cost players their
  charges.
- **It will not invent one.** `number` on `"banana"` gives the fallback, not
  zero.
- **`null` and air are no-ops**, read and written without complaint. These calls
  sit on interact and block-break paths where the hand is often empty.
- **Nothing is cached.** An `ItemStack` is a value the caller holds; a cache
  keyed on one is wrong the moment it is copied.
- Main-thread work, like anything that touches an inventory.

## Problems are reported, not swallowed

An item is many independent pieces, and one bad enchantment should not cost the
other twenty. A part that cannot be read is skipped and named:

```java
Item icon = items.parse(section, (where, problem) ->
        getLogger().warning(where + ": " + problem));
```

`PluginItems.parse` reports to the console by default. `Items.parse` without a
handler ignores them.

Commons agreed with the first half and skipped the second: a mistyped
enchantment simply did not appear, so a broken item looked exactly like a
working one until somebody counted the levels.

## What it costs

An item that cannot look different for different players is rendered once and
copied thereafter, which is what makes a menu full of decorations free to
redraw. Anything with a placeholder, a head template or a placeholder-driven
trim is built per viewer, because it has to be.

Items carrying `nbt` are never cached: those values go under the owning plugin's
namespace, so two plugins sharing a definition are two different items.

The cache is bounded and expiring, and dropped whenever the palette changes —
its entries hold text already parsed, so what they say stays right and what
colour they say it in does not. See [reloading](reload.md).

Nothing here touches the network, and nothing blocks. Rendering must happen on
the thread that owns the viewer, like anything else that builds an inventory;
parsing is pure and safe anywhere.

## Four bugs that are fixed rather than reproduced

Migrating a plugin to this module changes four behaviours. All four are cases
where the file said one thing and the server did another.

**`flags` was parsed nowhere.** Fifteen files in ExyliaSpecialsV3 have asked to
hide their enchantment lines for years and been showing them.

**`hide-attributes` could not be turned off.** Commons wrote
`getBoolean(a, true) || getBoolean(b, true)`, whose value is `true` whatever the
file says. Writing `false` now turns it off. Saying nothing still hides, as it
always did: no file in the ecosystem was written expecting the vanilla block,
and defaulting it off left menus showing *"Applies to: Armor"* and damage lines
under names their author chose. Items built in code rather than read from a file
start from `Appearance.PLAIN` and hide nothing until asked.

**`upgraded` was dropped.** `PotionConfig` stored it and `PotionProcessor` never
read it, so a refill kit configured for Instant Health II handed out Instant
Health I. `HEALING` with `upgraded: true` is now `STRONG_HEALING`.

**`display-name` was treated as a fallback for `name`.** A plugin quoting an
item back to a player quoted its bold, gradient-filled tooltip name.

## Items inside items, and items as words (1.276.0)

Two static helpers that read only the item, so both are safe on any thread:

- `item/Containers` — `isContainer`, `contentsOf` (positions kept, `null` for an
  empty slot), `isFilled`, `count`, path navigation (`resolve(items, "6.13")`,
  `parentOf`, `child`, `depth`), `nameOf`, and `isBlocked(stack, names)`: whether a
  stack or anything it carries, at any depth, is on a list of material names
  (a shulker box or bundle is no way around a block list). `withContents(item,
  contents)` returns a copy holding other contents (since 1.320.0), for code that
  takes things out of a box and puts the rest back.
- `item/ItemTexts` — `describe` (display name as plain text, or `Diamond sword`),
  `nameOf`, `enchantments` (a book's stored ones included), `enchantmentName`, and
  `summary` for an audit line: `1x "Loot" Shulker Box{3x Diamond}`.

A display name is a player's words: insert it with `Values.putText`, never as
parsed text.

## Which shelf an item goes on (1.281.0)

`ItemGroup.of(material)` answers one of `BLOCKS`, `TOOLS`, `ARMOUR`, `FOOD`,
`REDSTONE`, `ENCHANTED_BOOKS`, `POTIONS` or `MISC`, so a market's category tabs
and a price list's filter agree on where a diamond pickaxe lives. `id()` is the
config spelling (`enchanted-books`), `byId` reads it back (`armor` too). A
plugin that wants another answer for a material keeps its own overrides in
front of it.

## Where the code is

| | |
| --- | --- |
| Public API | `item/Items`, `PluginItems`, `ItemValues`, `Item`, `Source`, `Appearance`, `Traits`, `Potion`, `Trim`, `Banner`, `Consumable`, `Modifier`, `Problems`, `ItemGroup` |
| Internal | `item/internal/ItemReader`, `ItemRenderer`, `TraitApplier`, `Registries`, `BannerCodec`, `ItemCache` |
| Tests | `src/test/java/net/exylia/lib/item/` |

`RealItemsTest` loads the seventy-seven item files ExyliaSpecialsV3 and
ExyliaShields ship, unedited. A parser that handles the examples somebody
thought to write down is not the same as one that handles what is deployed.
