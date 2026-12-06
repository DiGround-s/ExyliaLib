# Crate module

A crate a plugin gets by handing over its catalogue: one key in, one random
reward out. The roll, the keys, the reels, the payout, the blocks that open it
and the player rows are shared. What a reward is stays with the plugin.
Available since 1.189.0; importing a plugin's own crate data, legacy key items,
placeholder aliases and item icons since 1.190.0.

Entry point: `net.exylia.lib.util.crate.Crates`.

## Using

```java
private PluginCrates crates;

@Override
public void onEnable() {
    PluginMenus menus = Menus.of(this, "trims");
    PluginActions actions = Actions.of(this, "trims");
    menus.load("crate", YamlConfiguration.loadConfiguration(new File(getDataFolder(), "menus/crate.yml")));
    menus.load("crate_open", YamlConfiguration.loadConfiguration(new File(getDataFolder(), "menus/crate_open.yml")));

    crates = Crates.of(this).start(new CrateCatalogue<Trim>() {
                public Collection<Trim> all() { return registry.all(); }
                public String id(Trim trim) { return trim.id(); }
                public String tier(Trim trim) { return trim.tier(); }
                public String name(Trim trim) { return trim.displayName(); }
                public String icon(Trim trim) { return trim.icon(); }
                public String description(Trim trim) { return trim.description(); }
                public ItemStack token(Trim trim, Player viewer) { return null; } // no token items
                public boolean ownsOtherwise(Player player, Trim trim) { return player.hasPermission(trim.permission()); }
            },
            () -> config.get().crate(),
            () -> messages.get().crate(),
            bound -> config.update(c -> c.withCrate(c.crate().withBlocks(bound))),
            menus, actions, "crate", "crate_open");

    crates.onChange(uuid -> redrawWardrobe(uuid));
}

// Reload: the settings and the catalogue are read on every opening; only the
// bound blocks need rebuilding.
crates.rebuild();

// Admin commands stay in the plugin and call the API.
crates.addKeys(target, 5).thenAccept(keys -> tell(sender, keys));
crates.unlock(target, "sentry").thenAccept(isNew -> ...);
crates.bindBlock(admin.getTargetBlockExact(6));
crates.giveKeyItems(player, 3);
```

The settings nest in the plugin's configuration as a `CrateSettings` section,
and the messages in its messages file as a `CrateMessages` section:

```yaml
crate:
  enabled: true
  start-keys: 0            # given once, when the player's row is first created
  duplicate-refund: 1      # keys back when a reel lands on something already owned
  reward: UNLOCK           # UNLOCK, ITEM or BOTH
  blocks: []               # server,world,x,y,z,yaw,pitch — written by bindBlock
  max-at-once: 4           # capped at 7, the width of the opening screen
  spin-frames: 34          # faces the first reel runs through, capped at 200
  stagger-seconds: 2.0     # the gap between one reel landing and the next
  on-spin: { ... }         # EffectConfig: a hat note by default
  on-win: { ... }          # EffectConfig: an orb pickup at 0.7 (since 1.428.0; a level-up before)
  on-duplicate: { ... }    # EffectConfig: a bass note
  key-item:
    material: TRIPWIRE_HOOK
    name: '{primary}&lCRATE KEY'
    lore: [ ... ]
    glow: true
  tiers:
    common:    { name: Common,    color: '{muted}',     chance: 60.0, priority: 1 }
    rare:      { name: Rare,      color: '{info}',      chance: 25.0, priority: 2 }
    epic:      { name: Epic,      color: '{accent}',    chance: 12.0, priority: 3 }
    legendary: { name: Legendary, color: '{highlight}', chance: 3.0,  priority: 4 }
```

```yaml
crate:
  won: '%prefix%{success}You unboxed %tier% {highlight}%reward%{success}.'
  duplicate: '%prefix%{warning}%tier% {highlight}%reward% {warning}again. {highlight}%refund% {warning}%refund:key|keys% back.'
  no-keys: '%prefix%{error}That costs {highlight}%amount% {error}%amount:key|keys% and you have {highlight}%keys%{error}.'
  busy: '%prefix%{warning}Your crate is still opening.'
  empty: '%prefix%{error}There is nothing in the crate yet.'
  disabled: '%prefix%{error}The crate is off on this server.'
  keys-received: '%prefix%{success}You received {highlight}%amount% {success}crate %amount:key|keys%.'
  rewards-claimed: '%prefix%{success}{highlight}%amount% {success}%amount:reward was|rewards were% waiting for you.'
```

`%prefix%` is the plugin's own, as `Prefixes` holds it. A line left blank is not
sent.

### Every word a player reads belongs to the plugin

The library ships no menu file and no message file, and creates none: it reads
the plugin's two menus by the ids passed to `start`, and every line, item name,
lore and rarity name comes from the `CrateSettings`, `CrateMessages` and
`CrateCatalogue` the plugin hands over. The record defaults above are a
starting point, not the product. The plugin writes them into its own
`config.yml` and `messages.yml` — nested as the sections shown, or mapped from
keys it already has (see *Moving a plugin's own crate onto this module*) — so
its server owners translate and restyle them where they edit everything else,
and a library update never rewrites what they wrote.

## What is shared and what is not

| The crate | The plugin |
| --- | --- |
| The roll: a rarity by weight among those that hold anything, then a reward inside it, each equally likely | The catalogue: `CrateCatalogue<T>` |
| Keys on the account and key items in the hand | The commands that give, take and check them |
| The two screens, their animation and their sounds | The two menu files, in its own `resources` |
| The duplicate refund and the three reward modes | Its token item, if it has one |
| The bound blocks and their protection | The admin command that binds them |
| The player rows | Its placeholders, which read `keys`, `owns`, `count`, `odds` |

## The screens

The plugin ships two menu files and loads them into its `PluginMenus` under the
ids it passes to `start`. The crate reads them by id on every opening, so a
menu reload needs no call. Buttons are written against the namespace of the
`PluginActions` passed to `start`, where the crate registers two actions:

| Action | Does |
| --- | --- |
| `<namespace>:crate` | Opens the question: how many crates |
| `<namespace>:crate_open <amount>` | Spends that many keys from the account and opens the reels |

The question's `amounts` section always gets seven rows, one per reel column,
with the choices spread where their reels will fall and the unused columns
drawn with `blank_template`. A choice the player cannot afford is drawn with
`empty_template`.

The opening screen's `reels` section is one list of seven columns of six cells,
read down one column before the next. Its templates:

| Template | Drawn for |
| --- | --- |
| `item_template` | a face going past |
| `middle_template` | the face crossing the landing row |
| `winner_template` | where a reel stopped on something new |
| `duplicate_template` | where a reel stopped on something already owned |
| `near_template` | what a stopped reel came within a slot of |
| `lane_template` | the landing row in a column no reel uses |
| `blank_template` | every other cell of an unused column |

The `again` section is drawn with `waiting_template` until the last reel lands,
then with `item_template`.

### Placeholders

| Where | Placeholders |
| --- | --- |
| `reels` rows | `%reward_id%`, `%reward_name%`, `%reward_material%`, `%reward_description%`, `%reward_tier%` (colour and name), `%reward_tier_id%`, `%reward_tier_color%`, `%refund%` (keys a duplicate gave back); the same seven under the catalogue's `placeholderPrefix()` as well, such as `%effect_id%` |
| `amounts` rows | `%amount%`, `%keys%`, `%missing%` (keys that choice still needs) |
| anywhere | `%keys%`, `%unlocked_count%` (also `%owned_count%`) (catalogue rewards owned, unlocked or `ownsOtherwise`), `%catalogue_count%`; `%amount%` on the opening screen |

The winner and duplicate templates' clicks are the plugin's own actions — wear
it, preview it — so they are only YAML. Every row value above reaches a
template's `actions` as well as its name and lore, so
`left: killeffect:choose %effect_id%` on `winner_template`, `duplicate_template`
or `near_template` gets the reward that cell shows; a click's `UiKeys.ENTRY` is
the reward itself.

### Drawing a reward as its real item

`material: "%reward_material%"` is the icon string `CrateCatalogue.icon(reward)`
answers. A reward a material cannot show — a banner with a shield's patterns, a
trimmed or dyed armour piece, a token with its own model — answers
`icon(reward, viewer)` with the item instead. It is carried in
`%reward_material%` as a `bytes:` snapshot, the same form a stored icon uses:
the item's look survives (patterns, trim, colour, model, glint) and its own
name and lore are dropped, so the template's `name`, `lore`, `glowing` and
`hide-attributes` are drawn on top of it. It is asked once per reward per
opening. A template that writes a literal material ignores it.

### Reference `menus/crate.yml`

```yaml
# The crate, and the only question it asks: how many at once.
#
# One key opens one crate. Picking four spends four keys and opens four reels
# side by side on the next screen, menus/crate_open.yml.
#
# "amounts" always fills its seven slots and spreads the choices across them
# the way the reels are spread on the next screen, so where you click is where
# that reel will fall. The slots it does not need are drawn with
# "blank_template".
#
# Placeholders in "amounts": %amount%, %keys%, %missing%
# Placeholders anywhere: %keys%, %unlocked_count%, %catalogue_count%

title: "{primary}&lCRATE"
size: 27

open_sounds:
  - "minecraft:block.ender_chest.open|1.0|1.4"
click_sounds:
  - "minecraft:block.note_block.hat|1.0|1.0"
close_sounds:
  - "minecraft:block.barrel.close|1.0|0.7"

filler:
  global:
    material: BLACK_STAINED_GLASS_PANE
    hide_tooltip: true

sections:

  amounts:
    slots: "10,11,12,13,14,15,16"

    item_template:
      material: ENDER_CHEST
      glowing: true
      hide-attributes: true
      amount: "%amount%"
      name: "{primary}&lOPEN %amount%"
      lore:
        - "{secondary}Cost:"
        - " {letters_black}▎ {highlight}%amount% {letters}%amount:key|keys% of your {info}%keys%"
        - ""
        - "{warning}➥ Click to open"
        - ""
      actions:
        - "<namespace>:crate_open %amount%"

    empty_template:
      material: GRAY_DYE
      hide-attributes: true
      name: "{muted}&lOPEN %amount%"
      lore:
        - "{secondary}Cost:"
        - " {letters_black}▎ {highlight}%amount% {letters}%amount:key|keys% of your {info}%keys%"
        - ""
        - "{error}🔒 %missing% more %missing:key|keys% needed"
        - ""

    blank_template:
      material: BLACK_STAINED_GLASS_PANE
      hide_tooltip: true

items:

  keys:
    slot: 4
    material: TRIAL_KEY
    glowing: true
    name: "{primary}&lYOUR KEYS"
    lore:
      - "{secondary}Holding:"
      - " {letters_black}▎ {highlight}%keys% {letters}%keys:key|keys%"
      - ""
      - "{secondary}Collection:"
      - " {letters_black}▎ {success}%unlocked_count%{letters_black}/{info}%catalogue_count% {letters}unboxed"
      - ""

  # The plugin's own main menu, if it has one.
  back:
    slot: 22
    sound: "minecraft:item.bundle.remove_one|1.0|0.5"
    material: 'basehead-eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvMjIzZmI2NzQyOTcxNmIyMWJjNmU4ZTdkNjY5Y2VkZGY2NWIxM2UwNzkwYTVjZTU1YjJlMDc3YjgyZDE5ZTEyNCJ9fX0='
    name: "{error}&lBACK"
    lore:
      - ""
      - "{warning}➥ Click to go back"
      - ""
    actions:
      - "<namespace>:open"
```

### Reference `menus/crate_open.yml`

```yaml
# The crates opening: one reel per crate, falling down its own column.
#
# Each reel has its own faces, its own prize and its own finishing line,
# crate.stagger-seconds after the one before it, so they land one at a time.
# Where they sit is worked out from how many there are and is always centred.
#
# The prize lands on the third row down - the row the two markers point at and
# the row "lane_template" draws right across.
#
# Nothing is cleared when a reel stops. What it came within one slot of stays
# on screen under "near_template".
#
# "reels" is one list covering seven columns of six, read down one column
# before starting the next: 1,10,19,28,37,46 then 2,11,20,29,38,47 and so on.
# Moving those slots moves the reels; keep them column by column.
#
# "again" is drawn as "waiting_template" until the last reel lands.
#
# Nothing here spends anything. The keys were spent and the prizes written down
# before the first frame, so closing this window mid-fall costs nothing.
#
# Placeholders in "reels": %reward_id%, %reward_name%, %reward_material%,
#   %reward_description%, %reward_tier%, %reward_tier_id%, %reward_tier_color%,
#   %refund%
# Placeholders anywhere: %amount%, %keys%, %unlocked_count%, %catalogue_count%

title: "{primary}&lOPENING &8» {highlight}%amount%"
size: 54

open_sounds:
  - "minecraft:block.ender_chest.open|1.0|1.4"
click_sounds: []
close_sounds:
  - "minecraft:block.barrel.close|1.0|0.7"

filler:
  global:
    material: BLACK_STAINED_GLASS_PANE
    hide_tooltip: true

sections:

  reels:
    slots: "1,10,19,28,37,46,2,11,20,29,38,47,3,12,21,30,39,48,4,13,22,31,40,49,5,14,23,32,41,50,6,15,24,33,42,51,7,16,25,34,43,52"

    # A face going past.
    item_template:
      material: "%reward_material%"
      hide-attributes: true
      name: "%reward_name%"
      lore:
        - "{secondary}Rarity:"
        - " {letters_black}▎ %reward_tier%"
        - ""
        - "{secondary}Information:"
        - " {letters_black}▎ %reward_description%"
        - ""

    # The face crossing the row the prize will land on.
    middle_template:
      material: "%reward_material%"
      hide-attributes: true
      glowing: true
      name: "%reward_name%"
      lore:
        - "{secondary}Rarity:"
        - " {letters_black}▎ %reward_tier%"
        - ""
        - "{secondary}Information:"
        - " {letters_black}▎ %reward_description%"
        - ""
        - "{warning}➥ On the line"
        - ""

    # Where a reel stopped: something new. The actions are the plugin's own.
    winner_template:
      material: "%reward_material%"
      hide-attributes: true
      glowing: true
      name: "%reward_name%"
      lore:
        - "{secondary}Rarity:"
        - " {letters_black}▎ %reward_tier%"
        - ""
        - "{secondary}Information:"
        - " {letters_black}▎ %reward_description%"
        - ""
        - "{success}✔ It is yours for good"
        - ""
        - "{warning}➥ Left click to wear it"
        - "{muted}➥ Right click to preview"
        - ""
      actions:
        - "left: <namespace>:choose %reward_id%"
        - "right: <namespace>:preview %reward_id%"

    # Where a reel stopped: something already owned.
    duplicate_template:
      material: "%reward_material%"
      hide-attributes: true
      name: "%reward_name%"
      lore:
        - "{secondary}Rarity:"
        - " {letters_black}▎ %reward_tier%"
        - ""
        - "{secondary}Information:"
        - " {letters_black}▎ %reward_description%"
        - ""
        - "{warning}You already owned this one"
        - " {letters_black}▎ {highlight}%refund% {letters}%refund:key came|keys came% back"
        - ""
        - "{warning}➥ Left click to wear it"
        - "{muted}➥ Right click to preview"
        - ""
      actions:
        - "left: <namespace>:choose %reward_id%"
        - "right: <namespace>:preview %reward_id%"

    # What a stopped reel came within a slot of.
    near_template:
      material: "%reward_material%"
      hide-attributes: true
      name: "{muted}%reward_name%"
      lore:
        - "{secondary}Rarity:"
        - " {letters_black}▎ %reward_tier%"
        - ""
        - "{secondary}Information:"
        - " {letters_black}▎ %reward_description%"
        - ""
        - "{error}✖ This one went past"
        - ""
        - "{muted}➥ Right click to preview"
        - ""
      actions:
        - "right: <namespace>:preview %reward_id%"

    # The landing line, where no reel is falling through it.
    lane_template:
      material: LIME_STAINED_GLASS_PANE
      name: "{success}&lTHE LINE"
      lore:
        - " {letters_black}▎ {letters}What stops here is yours"

    # A column no reel is using.
    blank_template:
      material: BLACK_STAINED_GLASS_PANE
      hide_tooltip: true

  # The way back, once there is something to go back from.
  again:
    slots: "45"

    item_template:
      material: ENDER_CHEST
      glowing: true
      hide-attributes: true
      name: "{primary}&lOPEN MORE"
      lore:
        - " {letters_black}▎ {letters}Back to the crate"
      actions:
        - "<namespace>:crate"

    waiting_template:
      material: BLACK_STAINED_GLASS_PANE
      hide_tooltip: true

items:

  # The two markers capping the row the prizes land on.
  marker_left:
    slot: 18
    material: LIME_STAINED_GLASS_PANE
    name: "{success}&l▶"
    lore:
      - " {letters_black}▎ {letters}What stops here is yours"

  marker_right:
    slot: 26
    material: LIME_STAINED_GLASS_PANE
    name: "{success}&l◀"
    lore:
      - " {letters_black}▎ {letters}What stops here is yours"

  keys:
    slot: 0
    material: TRIAL_KEY
    name: "{primary}&lYOUR KEYS"
    lore:
      - "{secondary}Holding:"
      - " {letters_black}▎ {highlight}%keys% {letters}%keys:key|keys%"
      - ""
      - "{secondary}Collection:"
      - " {letters_black}▎ {success}%unlocked_count%{letters_black}/{info}%catalogue_count% {letters}unboxed"
      - ""
```

## The opening in the world (since 1.418.0)

`opening: SPATIAL` in the crate's settings plays the opening as a [crate scene](crate-scene.md) in
front of the player instead of `crate_open`: a reel slowing onto the prize, the reveal and the prize
tried on, then OPEN ANOTHER and DONE; sneaking skips and hands everything over. The roll, the keys, the
payout, duplicates and the quit path are the ones described here, unchanged. The catalogue says how a
prize is tried on with `preview(reward, viewer)` and `previewVanishes()`. `CrateSettings` gained the
component `opening` (INVENTORY by default); the 13-argument constructor plugins already call stays.

Since 1.462.0 a spatial menu's crate button always opens the scene (`spinSpatial`), whatever
`opening` says; `opening` still decides for the commands, the inventory menus, the blocks and key items.

## The admin menu

Since 1.342.0 every crate comes with an admin menu, the same in every plugin,
so a cosmetic plugin's admin command opens it instead of printing lists:

```java
crates.admin()
        .permission("exyliaarrows.admin")              // <plugin>.admin by default
        .showcases(showcases)                          // a SHOWCASES card
        .preview((viewer, id) -> preview(viewer, id))  // a PREVIEW button
        .equipped(uuid -> players.cached(uuid).effect(), players::clearEffect)
        .favourites(players::clearFavourites)
        .activity(() -> lines().menu().emotingNow(), stage::performing);  // optional, 1.450.0

// The admin command with no arguments, for a player; console keeps the chat output.
crates.admin().open(player);
```

| Screen | Does |
| --- | --- |
| Hub (45) | Cards for the catalogue, the players, the showcases and the crate blocks |
| Catalogue (54) → cosmetic (27) | Give yourself its token item, give crate key items (1 or a typed amount), preview it |
| Players (54) → player (45) | Crate keys (+1, −1, typed amount), unlocks, equipped (take off), favourites and unlocks cleared after a dangerous confirm |
| Unlocks (54) | Every cosmetic as unlocked, by permission or locked; a click grants or revokes it |
| Showcases / crate blocks (54) | Teleport, remove (confirmed), add where you stand or bind the block you look at, remove all (confirmed) |

A plugin that keeps its showcases in a class of its own passes
`showcases(all, add, removeNear, clear)` instead of a `PluginShowcases`.

Every hook is optional; a button whose hook is missing is not drawn, and the
token button only shows when `CrateCatalogue.token` answers an item. The hooks
are read on every opening. `equipped`'s lookup runs every second on the
viewer's thread while a screen shows it, so it reads memory only; taking off
and clearing favourites run on the target's own thread.

The hub's numbers only ever describe the plugin, never the server (1.450.0).
With `equipped` the header reads **In use 12 of 40** and the PLAYERS card
**Wearing one now 12 of 40**: online players with something on, of everyone
online. `activity(label, count)` puts the plugin's own live number in the
header instead (and adds it to the PLAYERS card), such as Emotes' **Emoting
now**: the label is the plugin's own message, read on each opening; the count
is read every second, from memory only. With neither hook those lines are not
drawn. `%admin_online%` still holds the players online for a restyled screen.

The screens are the library's, under `plugins/ExyliaLib/lang/<code>/menus/cosmetics/`
(admin screens: rewritten from the jar on every start), and their prompts are
library phrases. Their buttons call one library action, `exylialib:cosmetics
<verb>`, and the session names the plugin whose crate they act on. Lists that
move while open (players, unlocks, places, the counts) are lambdas over memory.

## API

| Method | Contract |
| --- | --- |
| `Crates.of(plugin)` | The plugin's crate, one instance per plugin |
| `start(catalogue, settings, messages, saveBlocks, menus, actions, menu, openingMenu)` | Registers the two actions and the listeners, binds the blocks, reads everybody online. Again: stops first, then starts over |
| `rebuild()` | Registers the bound blocks again from the settings |
| `stop()` | Pays out the reels in the air the quit way; takes down its actions, blocks and listeners |
| `onChange(uuid -> ...)` | After a player's keys or unlocks change; only players online here, on their thread |
| `load(player)` | Done once their row is in memory — for a plugin that strips what they no longer own on join |
| `isLoaded(uuid)`, `owns(uuid, id)`, `unlocked(uuid)`, `keys(uuid)` | From memory; `false`, empty or `0` for a player not in memory |
| `ownedCount(player)` | Catalogue rewards owned, unlocked or `ownsOtherwise` |
| `fetchKeys(uuid)` | The keys of a player here or not |
| `unlock`, `lock`, `clearUnlocks`, `addKeys`, `setKeys` | For a player here or not; answer whether it was new, whether they had it, how many there were, the keys afterwards |
| `open(player)`, `spin(player, amount)` | The question, or the reels with keys from the account |
| `spinSpatial(player, back)` | One crate in the 3D scene whatever `opening` says, keys from the account else a key item in the hand; `back` runs once the scene is over, every prize handed over (not on a quit, and after the last scene OPEN ANOTHER chained). `false`: refused at once, the crate's line sent. What a spatial menu's crate button calls (1.462.0) |
| `keyItem(viewer)`, `isKey(item)`, `giveKeyItems(player, amount)` | Key items that can be held, traded and dropped |
| `tierIds()`, `tierId(written)`, `tier(id)`, `count(tierId)`, `odds(tierId)` | The rarities, how many rewards each holds, and the odds an opening honours |
| `bindBlock(block)`, `unbindBlock(block)`, `boundBlocks()`, `clearBlocks()` | The blocks that open it, saved through `saveBlocks` |
| `importing(uuid -> future)` | Seeds a row from the plugin's own table, once, when the row is created (1.190.0) |
| `admin()` | The admin menu's hooks and `open(player)` (1.342.0) |
| `legacyKeys(key, value)` | Also accepts key items tagged `key=value` in the plugin's item values (1.190.0) |
| `access(player -> ...)` | Who may open the crate, asked before anything is spent on the menu, a command and a bound block; the check tells the player why not (1.426.0) |
| `atOnceByPermission(prefix)` | `max-at-once` per player: the highest `<prefix><n>` they hold, still capped at seven (1.426.0) |

And on the catalogue, both optional (1.190.0):

| Method | Default | Does |
| --- | --- | --- |
| `icon(reward, viewer)` | `null` | The real item a reel draws, instead of the `icon(reward)` string |
| `placeholderPrefix()` | `null` | A second spelling for the reel placeholders and the `%reward%` of `won` and `duplicate` |

## Contracts

- **The roll.** A rarity by weight among the rarities that hold at least one
  reward, then a reward inside it, each equally likely. A rarity with nothing
  in it takes no share; weights need not sum to 100. A reward naming a rarity
  that is not declared falls in the first one. An empty crate charges nothing.
- **Reward modes.** `UNLOCK` writes the id to the player's row; `ITEM` hands the
  catalogue's token over and unlocks nothing, so it is never a duplicate;
  `BOTH` unlocks and hands the token over only when it was new. A catalogue
  whose `token` answers `null` makes `ITEM` and `BOTH` behave as `UNLOCK`.
- **Duplicates** refund `duplicate-refund` keys. A permission that grants a
  reward (`ownsOtherwise`) does not make it a duplicate: the unlock is written
  anyway, so it outlives the rank.
- **Keys** are spent before the first frame and never go below zero. Two
  clicks in one tick cannot spend the last key twice. A key item held in the
  main hand, right-clicked on a bound block, opens one crate on the spot; any
  other click on the block opens the question. Key items are inert: they are
  never placed, eaten or thrown, whatever they are drawn as.
- **One spin at a time** per player; a second is refused with `busy`.
- **Payout** is written before the first frame, in one transaction (since
  1.663.0): the keys spent, the unlocks, the duplicate refunds, a ledger row
  for the opening and one pending reward row per token item land together or
  not at all. The reels only reveal what was written. Each token is taken off
  the pending rewards as its reel lands (a delete only one caller wins) and
  given on the player's thread. A crash, a quit or a disabled plugin
  mid-animation leaves the unrevealed tokens pending, and the next join hands
  them over through `claimOnJoin`. Nothing is paid twice; the one window in
  which a prize can be lost is a crash between a token's delete and the give
  that follows it on the same tick.
- **Operations happen once** (since 1.663.0). Every opening, and every grant
  given an id (`addKeys(uuid, n, operationId)`), writes a row to
  `exylia_crate_operations` keyed by the player and the id in the same
  transaction as the keys, so the database itself refuses a replay: a retry
  after a timeout, the same purchase delivered to two servers. A retry is
  answered with what the first one did. An opening the database did not answer
  is tried three times, then the player is told `failed` and the opening is
  aborted by writing an aborted row under the same key, so a late commit can
  never land after the refusal. Ledger rows are deleted after 30 days
  (`-Dexylia.crates.ledger-days=N`), checked every six hours.
- **Scoped servers.** Keys granted on a server with its own scope go to that
  scope's row; a grant with an id still counts once network-wide. An opening
  spends this scope's keys first and the global ones after, in the same
  transaction.
- **Standalone MongoDB.** A MongoDB server that is not a replica set has no
  transactions. ExyliaLib logs one warning the first time and writes an
  opening's rows one after another (the keys first, then the ledger row, then
  the pending tokens): openings keep working, but a crash between those writes
  can leave keys spent without the prize. Run MongoDB as a replica set (one
  node is enough) for the guarantees above.
- **Mixed versions.** Every write seals the row. A server on an ExyliaLib
  older than 1.663.0 writes whole rows without the seal; the next newer
  server that reads such a row logs an error naming it. Its writes can still
  undo another server's change while it runs, so update every server that
  shares the database together.
- **Rewards** go through the plugin's `PluginRewards`, which `start` sets to
  `OverflowPolicy.QUEUE` into `PendingRewards.database(plugin)`, claimed on
  join with the `rewards-claimed` line. A plugin that sets its rewards up
  differently after `start` changes the crate's too.
- **Ids** are stored trimmed and lower-cased; `owns`, `lock` and `unlock`
  normalise what they are given. An id with a comma is refused.
- **Bound blocks** are protected and answer only through the crate. A block in
  a world that is not loaded yet is registered when that world loads. The
  plugin's own clickable blocks are left alone.
- **Folia.** Player work runs on the player's entity scheduler, the blocks on
  their region. Nothing touches the database on a game thread.

## Storage

Table `exylia_crate_players`, in the plugin's own database (`database.yml`):

| Column | Type | |
| --- | --- | --- |
| `id` | `VARCHAR(128)`, key | `<plugin>:<uuid>` |
| `plugin` | `VARCHAR(64)` | the plugin's name |
| `uuid` | `VARCHAR(36)` | the player |
| `keys` | integer | keys on the account |
| `unlocked` | unbounded text | unlocked ids, comma separated, in the order they came |
| `created_at`, `updated_at` | `BIGINT` | epoch milliseconds; `updated_at` is also the row's version |
| `seal` | `BIGINT`, nullable | what the last 1.663.0+ write left, to spot an older server's write |

Table `exylia_crate_operations` (since 1.663.0): `id` (`<plugin>:<uuid>|<operation>`,
key), `plugin`, `uuid`, `entry` (what it did), `day` (indexed, for the retention).
Token items wait in the plugin's `exylia_pending_rewards` under
`crate:<operation>:<reel>`.

A row is read when its player joins; the copy in memory is only for showing.
Every change is a compare-and-set on `updated_at` against the row as the
database holds it, so a stale copy on any server never overwrites a newer
row: it loses, reads again and works the change out again. Openings and grants
with an id go through `PluginDatabase#atomic`, together with their ledger and
pending rows. The start keys are written on the row a join creates, so they
are given once ever. One written by an admin before the player ever joined
carries no start keys.

Upgrading from an older version needs nothing: the new column and table are
added on start, and every existing row keeps its keys and unlocks.

With `importing`, the row a join, an edit or a read creates is seeded from what
the importer answers instead of the start keys, and written at once; the
importer is never asked again for that player, because the row now exists. An
importer that answers `null` leaves the row as it would have been. One that
fails creates nothing: the join tries again five seconds later and an edit or a
read fails, so nothing is lost to a database that blinked.

## Moving a plugin's own crate onto this module

For ExyliaKillEffect, ExyliaHitEffect, ExyliaArrows and ExyliaEmotes, which each
carry a copy of the crate this module was ported from. Nothing moves in the
server's files: `config.yml` keeps its top-level `tiers:` and `key-item:` and
its `crate:` section, `messages.yml` keeps its flat `crate-*` keys, the menus
keep their `%effect_*%` placeholders, and the players' table keeps its columns.

**Delete** `crate/Crate.java`, `crate/CrateBlocks.java`, `menu/CrateMenu.java`,
`crate/CrateReward.java` (the `crate.reward` field of the plugin's record takes
the library's `CrateReward` instead: same values in the file, and ExyliaEmotes'
`UNLOCK`/`ITEM` are a subset), the rolling half of `Tiers` (`roll`, `shareOf`;
`resolveId`, `get` and `colorOf` still serve the placeholders), the `crate` and
`crate_open` actions the plugin registered itself, its
`Rewards.of(plugin).claimOnJoin(...)` (the crate sets the same one up in
`start`), and every use of `crate_keys` and `unlocked` in
`PlayerStore`/`PlayerData` other than the import's read — spendKey, addKeys,
setKeys, keysOf, unlock, lock, clearUnlocked, unlockedOf.

**Keep** the `PlayerData` record's `crate_keys` and `unlocked` columns as they are,
never written again. Dropping them is a destructive migration for nothing: the
import reads them once per player, and a rollback to the previous version reads
them again.
Keep the `Tier` record (its `material` is still the plugin's own lore), the key
item's look, the token item, the admin commands and the placeholders.

**Pass**:

```java
crates = Crates.of(plugin)
        // The keys and unlocks every player already had, carried across once.
        .importing(uuid -> players.find(uuid).thenApply(old -> old
                .map(row -> new CrateImport(row.crateKeys(), row.unlockedIds()))
                .orElse(null)))
        // The key items already in inventories: EffectItems tags them item=key.
        .legacyKeys(EffectItems.KEY_ITEM, EffectItems.KIND_KEY)
        .start(new CrateCatalogue<EffectDefinition>() {
                    public Collection<EffectDefinition> all() { return registry.all(); }
                    public String id(EffectDefinition e) { return e.id(); }
                    public String tier(EffectDefinition e) { return e.tierId(); }
                    public String name(EffectDefinition e) { return e.name(); }
                    public String icon(EffectDefinition e) { return e.icon(); }
                    public String description(EffectDefinition e) { return e.description(); }
                    public ItemStack token(EffectDefinition e, Player viewer) { return items.token(e, viewer); }
                    public boolean ownsOtherwise(Player p, EffectDefinition e) { return e.mayUse(p); }
                    // %effect_id%... in the menus, %effect% in crate-won and crate-duplicate.
                    public String placeholderPrefix() { return "effect"; }
                },
                this::crateSettings, this::crateMessages,
                bound -> settings.update(c -> c.withCrateBlocks(bound)),
                menus, actions, "crate", "crate_open");
```

The importer reads the plugin's own row off the main thread and answers
`null` when there is none, so a newcomer gets the start keys. Any row it does
find is imported as it is, even with no keys and nothing unlocked: an old
player who spent everything is not a newcomer. A store whose read makes up a
blank row for somebody it never saw must say so rather than answer that blank
row as an import.
Pass `0` as the old store's starting keys from now on: the crate's `start-keys`
is the one that is handed out. ExyliaEmotes passes `"emote"` as the prefix and
its `EmoteItems` constants. The two suppliers build the library's records from the
plugin's own, which is all the mapping there is:

```java
private CrateSettings crateSettings() {
    KillSettings s = settings();
    KillSettings.Crate c = s.crate();
    Map<String, CrateTier> tiers = new LinkedHashMap<>();
    s.tiers().forEach((id, t) -> tiers.put(id, new CrateTier(t.name(), t.color(), t.chance(), t.priority())));
    KillSettings.ItemLook key = s.keyItem();
    return new CrateSettings(c.enabled(), c.startKeys(), c.duplicateRefund(),
            c.reward(), c.blocks(), c.maxAtOnce(), c.spinFrames(),
            c.staggerSeconds(), c.onSpin(), c.onWin(), c.onDuplicate(),
            new CrateSettings.KeyItem(key.material(), key.name(), key.lore(), key.glow()), tiers);
}

private CrateMessages crateMessages() {
    KillMessages m = lines();
    return new CrateMessages(m.crateWon(), m.crateDuplicate(), m.crateNoKeys(), m.crateBusy(),
            m.crateEmpty(), m.crateDisabled(), m.givenKey(), m.rewardsClaimed());
}
```

They are asked often — several times a frame while reels spin — so a plugin
that would rather not rebuild them keeps the last result and rebuilds only when
its config snapshot changes (`settings.get() != last`). Note the key-items line:
the crate's `keys-received` is what it says when it hands key *items* over, which
is the plugin's `given-key`, not its own `keys-received` about keys on the
account; that one stays with the admin command.

**Then** point what is left at the crate:

| Was | Now |
| --- | --- |
| `crateMenu.open(player)`, `openCrate` in the API service | `crates.open(player)` |
| `players.keysOf(uuid)`, `keys(uuid)` in the service | `crates.keys(uuid)` |
| `players.addKeys(player, n)`, `setKeys` | `crates.addKeys(uuid, n)`, `crates.setKeys(uuid, n)` |
| `players.unlock(player, id)` (answered `boolean`) | `crates.unlock(uuid, id)`; `.getNow(false)` answers at once for a player in memory |
| `players.isUnlocked(uuid, id)`, `%..._unlocked_<id>%` | `crates.owns(uuid, id)` |
| `unlockedOf(uuid)`, `%..._unlocked%` | `crates.unlocked(uuid)`, filtered by what the registry still declares |
| `%..._tier_count_<id>%` | `crates.count(tierId)` |
| `items.key(viewer)` and the `item key` command | `crates.keyItem(viewer)` or `crates.giveKeyItems(player, n)` |
| `items.isKey(stack)` | `crates.isKey(stack)` |
| `crateBlocks.add/remove/all/clear` | `crates.bindBlock/unbindBlock/boundBlocks/clearBlocks` |
| `crateBlocks.rebuild()` on reload | `crates.rebuild()` |
| `players.onChange` redrawing the crate | the crate redraws its own screen; `crates.onChange` for the plugin's other menus |
| `owns(player, effect)` reading the row | `effect.mayUse(player) \|\| crates.owns(uuid, effect.id())` |

**What changes for players**, all of it on purpose:

- `%unlocked_count%` on the two screens counts what the player owns, unlocked or
  through `ownsOtherwise`, where the old screens counted only what a crate had
  unlocked.
- ExyliaEmotes' `reward: ITEM` meant "unlock nothing and refund the key". Here
  a catalogue with no token item treats `ITEM` as `UNLOCK`, because a key must
  never buy nothing. An emote server that wants a sink sets `enabled: false`.
- A reel still falling when a player leaves pays out the way the effect crates
  already did: unlocked on the row, and a token (for plugins that have one)
  kept for the next join.
- A held legacy key opens the crate as before; what is handed back for a key a
  crate could not use is the crate's own key item.

## Lifecycle

`Crates.release(plugin)` runs when the plugin is disabled, before its menus,
blocks, actions and tasks go: reels in the air are cancelled and paid out
onto rows the plugin's database, released a tick later, still writes.
`releaseAll()` does the same on shutdown. Nothing is derived from the palette,
so there is nothing to invalidate on reload.

## Where the code is

| | |
| --- | --- |
| Public API | `util/crate/Crates`, `PluginCrates`, `CrateAdmin`, `CrateCatalogue`, `CrateSettings`, `CrateMessages`, `CrateTier`, `CrateReward`, `CrateImport` |
| Internal | `util/crate/internal/AdminScreens`, `CrateStore`, `CrateRow`, `Prizes`, `TierTable`, `Reel`, `CrateScreens`, `CrateFaces`, `BoundBlocks` |
| Tests | `util/crate/internal/AdminScreensTest`, `util/crate/CrateReelTest`, `CrateTierTest`, `CratePrizesTest`, `CrateSettingsTest`, `CrateMigrationTest` |
