# Menus

Menus written in configuration, compiled once and opened cheaply.

```java
PluginMenus menus = Menus.of(this);

// on enable, and again on reload
MenuSet files = menus.files(MyPlugin.class).root("menus").owned("menus/admin").editable("menus/user");
files.load();

// when a player asks
menus.open(player, "user/kits");
```

## Three things kept apart

| | What it is | Lifetime |
| --- | --- | --- |
| `UiDefinition` | what the file says, compiled | one per menu, shared by everybody |
| `UiSession` | one player's open window | until they close it |
| `UiEntry` | one row of a list | until the list is replaced |

Reading a file is the expensive half and happens once. Opening a menu renders
the slots that are shown and nothing else.

What an item **looks like** is not here at all. That is
[`Item`](items.md), which ExyliaSpecialsV3, PracticeCore, Shields and
SurvivalCore all use without ever opening a menu. A `UiItem` is an `Item` plus
what clicking it does.

## Loading

### The files a plugin ships (`MenuSet`, 1.811.0)

One call installs, reads and registers every menu, the same on enable and on
reload:

```java
MenuSet files = menus.files(MyPlugin.class)   // a class packaged with the files
        .root("menus")                        // ids are written from here: user/shop
        .owned("menus/admin")                 // rewritten from the jar on every load
        .editable("menus/user");              // the owner's: Languages.refresh rules
files.load();

Reloads.of(this)
        .step("configs", () -> Configs.reloadAll(this))
        .checkedStep("menus", true, () -> files.load().problems());
```

Every `.yml` the jar ships under those folders is a menu, so there is no list of
ids to keep. The jar is what is listed, not the disk: a copy an owner leaves in
the folder is not a menu. Actions are registered first, and the set is kept in a
field: a new one on each reload does not know what was read before.

**A broken file costs only its own menu.** A syntax error, an empty or missing
file, a `size` that is not a row count, an item with no slot:

| When | What opens | State |
| --- | --- | --- |
| on a reload | the version in use, the last that could be read | `KEPT` |
| on a start, or in a language just changed to | the version in the jar | `BUNDLED` |
| the jar's does not compile either | nothing; every other menu does | `MISSING` |

The file is never changed, and the console says what to fix:

```
Menu "user/shop" of ExyliaX (en), lang/en/menus/user/shop.yml, line 12, items.back: Item "back" has no slot. The version in use stays until the file is fixed and reloaded.
```

While the jar's version stands in, a button the owner had removed is back. What a
button may do is decided by its action's permission, never by its absence.

**When the jar cannot be listed**, as after replacing it on a running server, or
a path given to `editable` is not in it, the menus already on disk are read all
the same. The report is not `ok()`: it has one more entry, with the folder as its
id and the reason, so a `checkedStep` tells whoever reloaded.

**A file that opens is told its mistakes too**, as warnings, when the owner
edited it: a key nothing reads and the one it was probably meant to be, a key
written twice, a value of the wrong kind, a material that does not exist, a block
left out for want of a slot. A key at the top of the file that resembles none is
not mentioned: a plugin may keep its own there.

| Also | |
| --- | --- |
| `editable(() -> paths)` | asked again on every load: the menus of the modules running now. One no longer listed is forgotten |
| `except(ids)`, `except(() -> ids)` | files under those folders that are not menus, or whose actions nobody registered: `except(modules::idleMenuIds)` |
| `prepare(id, section -> ...)` | changes a menu in memory before it compiles |
| `report()`, `LoadReport` | each menu's state, error and warnings, with line and key |

An id has one owner. Two files of one set with the same id are a warning, and the
last one is used. Two sets are not compared: the last to load is opened, and when
either stops listing the id the menu is gone for both. Give each set folders of
its own.

The new versions replace the old ones in one write, so on Folia a region opening
a menu during a reload always finds it. Menus on screen keep the version they
opened with. Menus registered in any other way are not touched; never call
`unload()` before `load()`, which throws away what a broken file falls back to.

Not for menus the owner writes (they are not in the jar) nor for menus built in
code: those go through `load(id, section)` and `register`.

### By hand

```java
menus.load(id, section);                 // reports bad parts to the console
menus.load(id, section, problems);       // reports them where you want
menus.register(definition);              // an already-compiled menu
menus.definition(id);                    // one back
menus.unload();                          // forget them all, for a reload
menus.sounds(UiSounds.DEFAULTS);         // what this plugin's menus sound like
menus.check(section);                    // the problems load would report, registering nothing (1.307.0+)
menus.check(text);                       // the same and more, from the file's text, with line numbers (1.811.0+)
```

Read the file with `new YamlConfiguration().load(file)` and catch what it throws.
`YamlConfiguration.loadConfiguration` turns a file with a typo into an empty one,
which `load` registers as a blank 54-slot chest over the good version. Give each
id its own `try`, `IllegalArgumentException` included, and do not call `unload()`
first: `load` replaces an id only once the new file compiled.

### Checking a file before it is written

`check(section)` compiles the section exactly as `load` would, against this
plugin's actions, and answers one `where: what` line per problem: a structural
mistake (a size that is not a row count, an unreadable slot) and every bad part
(an action that does not exist, a mistyped enchantment). Nothing is registered
and no open menu changes. An empty list means the menu compiles clean.

```java
List<String> problems = Menus.of(this).check(yaml);
```

Call it where menus load (the global thread). The web editor uses it to refuse a
discovered menu file that would not compile, with the namespace the plugin's
own `Menus.of(plugin, namespace)` call used.

### Refreshing bundled menus

At startup, refresh a directory of packaged defaults before loading its files:

```java
menus.refreshBundledDirectory(MyPlugin.class, "menus/admin");
```

The method discovers all regular files recursively from the plugin artifact and
atomically replaces only `plugins/MyPlugin/menus/admin`. A plugin with no
artifact on disk — one whose classes a bootstrap loader defined from bytes it
decrypted in memory — is read from its classloader instead, so the same call
works there. Files removed from the
artifact disappear from that directory; other data-folder files remain untouched.
The path must be relative and cannot be blank or escape the plugin data folder.
Failure leaves the previous directory intact and logs a warning; success is quiet.
The directory is remembered for the plugin's lifetime, and the web editor's
discovery leaves it out: the jar rewrites it on every start.

A part that will not compile — an action that does not exist, a mistyped
enchantment — becomes a dead button and a line in the console, and the other
fifty buttons still work. A file that does not describe a menu throws, because
guessing would hide the mistake.

### Refreshing versioned menus

`refreshBundledDirectory` suits a directory nobody is meant to hand-edit. For
menus players see, which a server owner is expected to reword, use
`refreshVersionedDirectory` instead of copying defaults by hand:

```java
menus.refreshVersionedDirectory(MyPlugin.class, "menus");
```

It is [`BundledFiles.refresh`](config.md#bundled-files) for a directory: missing
files are written, keys new in the plugin are added to the owner's files, and a
changed default — a slot moved, a lore line reworded — waits in
`/exylialib updates` instead of overwriting a value the owner may have chosen.
A new button whose slot an owner's item already uses does not break the menu:
the owner's item, listed first, is the one drawn.

## Opening

```java
menus.open(player, "kits");                                    // safe from any thread
menus.open(player, "leaderboard", Map.of("kit_name", name));   // with context
menus.openNow(player, definition, context);                    // returns the session
menus.back(player);                                            // where they came from
menus.close(player);
menus.session(player);                                         // the open one, if ours
```

`back` opens the menu they came from as they left it: its context, its rows and
its page. Rows handed over as a list are the ones they saw; rows from a lambda
are asked again. The player closing the menu themselves ends that trail: the
next menu opened starts a new one.

`open` moves itself onto the thread that owns the player, so a caller coming
back from a database query does not have to. `openNow` cannot, because it
returns the session it opened — call it on the player's thread.

The **context** fills placeholders everywhere the menu draws: the title, every
fixed slot, every row. A menu titled `%kit_name%` needs no resolver of its own.

Context values are **parsed**, unlike row values. A context value describes the
whole screen and was written by whoever wrote the menu — usually in the same
file — so `"{success}&lNEW SHIELD"` out of a config arrives as a green button
rather than as those characters. Row values stay literal unless asked otherwise,
because a list is full of names players chose; see
[literal values](#literal-values-and-the-ones-that-are-not). A row naming the
same key as the context shadows it, and keeps its own rule.

### The page in the title

A title may say which page is being read, and the menu answers on its own:

```yaml
title: '{primary}&lMY SHIELDS {muted}%current_page%/%total_pages%'
```

`%current_page%` and `%total_pages%` are supplied by the list itself — as are
the shorter `%page%` and `%pages%`. No plugin passes them in, because the
section already knows how many rows it has and which page it is showing; the
list is the authority, so a context value of the same name never shadows them.

The title **follows the reader through the list**. Bukkit cannot do this — a
title is an argument to `createInventory`, read once when the window is built —
so the new title goes out as a packet, which the client accepts as a retitle of
the container it already has open. The slots stay put and nothing flickers.

It is sent only when the title names a page *and* the text actually changed:
retitling makes the client re-request the window's contents, which is far too
much for a title that reads the same. A menu filled after it opened is retitled
too, since that is when the total stops being one.

A count that ends the title is left out while the list has one page, unless the
list shows it (see [one page](#a-list-with-one-page-18110)). A title that says nothing but the
page, or names it in the middle, is left as written.

This needs **PacketEvents**. Without it the title stays on the page it opened
at — what every menu did before — and paging, drawing and clicking are
unaffected.

### As screens (1.495.0)

Every `open*` here asks `MenuStyles` first. In `SCREEN` style (a player's own choice, the plugin's `menu-style`, or
`screens.yml`) the menu runs exactly as below but is drawn on a screen: the screen a `<screen routes>` names for
its id, or every slot as a card with its lore as a tooltip. `UiSession` behaves the same (`close()` closes the
screen, `isOpen()`, `entries`, `refresh`); menus with input slots and non-chest windows always stay windows. See
`screens.md`, *Chest windows or screens*.

## What kind of window

```yaml
type: SIMPLE     # a chest; the default
size: 54         # only a chest is resizable
```

The old `type` described the container and whether it paginated at the same
time. `SIMPLE`, `PAGINATION`, `MULTI_PAGINATION`, `ITEM_INPUT` and `STATIC` are
all chests — whether a menu paginates is decided by whether it has a list, which
is the only thing that ever really decided it. Existing files keep working
unchanged.

Any other container works too, and brings its own fixed size:

```yaml
type: HOPPER     # five slots, whatever size says
```

`BARREL`, `HOPPER`, `DROPPER`, `DISPENSER`, `ANVIL`, `ENCHANTING`, `FURNACE`,
`BREWING`, `BEACON`, `CRAFTING`, `MERCHANT`, `SMITHING`, `GRINDSTONE`,
`CARTOGRAPHY`, `LOOM`, `STONECUTTER`. A barrel looks like a chest and is not: it
is always twenty-seven slots.

Sizes are the server's own numbers, checked against Bukkit in `UiKindTest`.
Getting one wrong is not cosmetic — creating an inventory whose size disagrees
with its type throws, so the menu never opens at all.

With the library's [resource pack](pack.md) on (1.764.0), a chest opened by a
player whose client has the pack is drawn over a window in the palette, its
frame panes hidden; nothing in the file changes. Other types stay vanilla.

## Lists

A menu can have several paginated lists on one screen, each paging
independently. Configuration writes them two ways and both mean the same thing.

One list, which is how a hundred and fifty deployed files are written:

```yaml
pagination:
  slots: '10-16,19-25,28-34'
  item_template:
    material: "%kit_icon%"
    name: "{warning}&l%kit_name%"
    actions:
      - "practice:select %kit_id%"
  navigation:
    previous: { slot: 45, material: ARROW }
    next:     { slot: 53, material: ARROW }
```

An arrow under `navigation` **pages its own list** — the `actions` are implied,
because an arrow in a `navigation` block has no other job. Naming them anyway
works and is what most existing files do; an arrow that names something else
keeps what it named.

In a menu with several lists each arrow pages the section it is declared in, so
neither has to name it.

Several, which is how thirteen are:

```yaml
sections:
  players:
    slots: "1-7,10-16,19-25,28-34"
    player_template: { ... }
    navigation: { previous: { slot: 37 }, next: { slot: 43 } }
  stat_types:
    slots: "46-52"
    not_selected_template: { ... }
    selected_template:     { ... }
    navigation: { previous: { slot: 45 }, next: { slot: 53 } }
```

A `pagination` block becomes one section named `main`, so a menu with one list
never has to know section names exist.
A menu that adds `sections:` beside it (a one-slot back button) still pages and
titles `main`: bare `previous_page`/`next_page` and `%current_page%` follow it.

### A list with one page (1.811.0)

While everything fits on one page, neither arrow is drawn, muted ones included,
and the title has no page count: each slot shows what lies beneath it (a button of
the file, a panel, the background; `page_first`/`page_last` panels go with the
arrows). They come and go as the list crosses a page, without reopening.

```yaml
pagination:            # or any list under sections:
  slots: '10-16,19-25'
  single-page: show    # hide or show; without it, menu-single-page decides
  navigation: { ... }
```

`menu-single-page: show` in `plugins/ExyliaLib/config.yml` keeps the arrows and the
`1/1` in every menu whose file does not say. The default is `hide`.

### Centring an incomplete line (1.811.0)

```yaml
pagination:
  slots: '10-16,19-25'
  align: center        # center or left; left without it
```

Only the last line of a page moves, and only when its rows do not fill it, by the
rule of `spacing: split`: one row → 13, two → 12 and 14, three → 12-14. A line is the
list's slots on one line of the window. Clicks and fillers follow, on every page.

### Shelves (1.811.0)

`Shelves.of(section, rows, names, shelfOf)` lays rows out by state: each line opens
with a `shelf_<name>_template` card (`%shelf_count%`) and ends in `shelf_gap_template`.
`Shelves.goods(rows)` gives the rows back alone, for a 2D screen.

```java
UiSection shelves = definition.section(Shelves.SECTION);   // sections.shelves
session.entries(Shelves.SECTION, Shelves.of(shelves, rows, List.of("owned", "sale", "locked"),
        row -> row.template() == null ? "owned" : row.template()));
```

### Filling one

```java
session.entries(kits.stream()
        .map(kit -> UiEntry.of(kit)
                .with("kit_name", kit.name())
                .with("kit_icon", kit.icon())
                .template(kit.equals(selected) ? "selected" : "not_selected")
                .build())
        .toList());
```

A row can also bring its own item, for lists no template could describe — a kit
room showing the stacks it has stored:

```java
session.entries("items", stored.stream()
        .map(stack -> UiEntry.of(stack).item(stack).build())
        .toList());
```

`UiEntry.of(kit)` is the part ExyliaCommons lacked. A handler that needs to know
which kit was clicked reads it back:

```java
actions.registerSync("select", (context, args) -> {
    Kit kit = (Kit) context.require(UiKeys.ENTRY);
    ...
});
```

Before, a handler worked the kit back out from the item it was drawn as, which
is why menus kept static maps keyed by player — and why two menus open at once
could hand the wrong answer to the wrong click.

Replacing the rows keeps the reader where they were, clamped to what still
exists: a leaderboard refreshing under somebody on page three leaves them on
page three.

### Literal values, and the ones that are not

`with()` inserts a value as **text**. A kit somebody named `{error}&lX` shows
those characters rather than repainting the row, which is what you want for
anything a player typed.

`withFormatted()` parses the value instead, for values a server owner wrote and
that say what they look like:

```java
UiEntry.of(player)
        .with("player_name", player.getName())          // data
        .withFormatted("rank", config.rankDisplay())    // "{highlight}&lMVP"
        .build();
```

Getting this backwards is a bug either way: a display name printing `{highlight}`
to the screen, or a player called `<rainbow>` recolouring a menu.

The question to ask is **whose value it is**, not what type it is: the server
owner wrote it, or a player typed it.

### A line that only shows when it matters

Pass `Lines.OMIT` as a row value and every lore line mentioning it is not drawn.
Use it for lines that are noise most of the time (a discount of "none", an
"unlimited" stock) instead of printing a label beside nothing:

```java
.withFormatted("discount", discount > 0 ? Formats.percent(discount) : Lines.OMIT)
.with("has_status", anyStatus ? "" : Lines.OMIT)   // guards a header and its blank line
```

```yaml
lore:
  - " {letters_black}▎ {letters}Discount {letters_black}» {success}%discount%"
  - "%has_status%{secondary}Status:"
```

### A value that spans several lore lines

A value containing `<nl>` becomes several lore lines. `Lines.value` normalizes
real CRLF/LF/CR breaks and literal `\n` from configuration into that canonical
form. This is for descriptions that live in a config and are too long for one:

```java
.withFormatted("description", String.join("<nl>", effect.lore()))

// Straight from a config key that may be a String or a list:
.withFormatted("description", Lines.value(section, "description"))

// Prose with no breaks of its own, wrapped to the tooltip (1.387.0):
.withFormatted("description", Lines.wrap(description, 34))
```

```yaml
lore:
  - "{muted} ┃ {letters}%description%"     # one written line, two drawn
```

Each drawn line keeps whatever the template puts around the placeholder, so the
second line gets the same bullet as the first. Values beside it repeat on every
line rather than vanishing after the first, and only lines that actually mention
the multi-line value are stretched.

Supported separators written in the **file** are normalized and split when the
file is read, so they cost nothing at render time. In a **value**, the canonical
`<nl>` is split as the row is drawn — every expanded line comes from the same
template string, so they share one parse and the cost is a substitution per line,
never a parse per line. Reading your own config key into either shape is
[`Lines`](text.md#lines-written-for-several-lines).

An expanded value is still literal unless you asked for `withFormatted`:
expanding is not a second door into the parser.

**A colour on its own cannot be a value.** This does not work, and cannot:

```yaml
name: "%name_color%&l%kit_name%"    # no
```

Substitution happens on the parsed component tree — that is what lets a template
be parsed once and shared by every row drawn from it. A bare colour parses to an
empty component carrying a colour, and a colour on one node does not reach the
text beside it. Pass the whole coloured phrase, or say which state the row is in
and let the templates below decide how it looks.

### Templates by name

A row is not always drawn the same way. Any key ending in `template` is one,
named by what comes before it:

| Written | Named |
| --- | --- |
| `item_template` | the default |
| `selected_template` | `selected` |
| `no_permissions_template` | `no_permissions` |

There are a hundred and sixty-seven distinct names across the ecosystem, so they
are read by shape rather than from a list, and a plugin is free to invent
another. A name the file does not declare draws the ordinary row rather than
leaving an empty slot.

For a row that is only selected, equipped or enabled, `glow: "%worn%"` is enough: it shimmers while the value is `true`.

## Fillers

Three different jobs, not one list:

```yaml
filler:
  global:                      # everything left over
    material: BLACK_STAINED_GLASS_PANE
    hide_tooltip: true
  pagination:                  # a list's empty slots, when it is short
    material: LIGHT_GRAY_STAINED_GLASS_PANE
    name: "{muted}No kits available"
  custom:                      # named panels, each with its own slots
    header:
      material: GRAY_STAINED_GLASS_PANE
      slots: "0-8"
```

The `pagination` filler is worth being careful about: it is what a player sees
when a list has fewer rows than slots, and it usually **says something**.
Treating it as another background would tell somebody with an empty list
nothing at all.

Panels are drawn before the background, in file order, so the first one to claim
a slot keeps it where two overlap.

With several pages, a page button that has nowhere to go turns muted (1.505.0+): a grey arrow head
named "No previous page" or "No more pages", in the server's language. It does
nothing when clicked, and the bottom bar keeps its shape on every page. A list with
one page has [no arrows](#a-list-with-one-page-18110). A `muted` block under the
arrow restyles it:

```yaml
navigation:
  next:
    slot: 50
    material: 'basehead-...'
    name: "{letters}Page {letters_black}▸ <gradient:{success}:{success_light}>Next →</gradient>"
    muted:
      material: GRAY_DYE
      name: "{muted}No more pages"
```

A button the file itself put in that slot comes back instead, clicks included.
The `page_first`/`page_last` panels older files declare under the arrows stay
valid but are covered by the muted arrow.

## Redrawing

```java
session.invalidate("stats");   // only slots that said they depend on stats
session.invalidateSlot(13);    // one slot
session.refresh();             // everything — rarely the right answer
```

### Redrawing a menu from new values

`refresh()` redraws the snapshot the menu was opened with. When the values
behind it changed — a field was edited, a row was added — `update` writes the
new snapshot into the open session and redraws it:

```java
Map<String, Object> context = Map.of("mine_id", mine.id());
if (!menus.update(player, "mine_levels", context, rows)) {
    menus.openNow(player, definition, context, Map.of(UiSection.MAIN, rows));
}
menus.update(player, "mine_detail", context);   // a menu with no list
```

Opening the menu again would re-send every slot, replay the open sound and drop
a reader on page two back onto page one. `update` keeps the page, clamped to
what still exists, and writes only the context keys it is given; the rest stay.
`rows` replaces the main list, and `null` leaves it as it is.

It answers `false` and touches nothing when the player's open menu is not that
one — after a prompt closed it, for instance — which is the cue to open it. The
id is matched exactly, as it was loaded, never by suffix. Call it on the
player's thread; from any other the redraw moves onto it by itself. Since
1.253.0.

Only the slots that read something that changed are rendered, so a countdown on
one card costs that card. A slot that looks different for a reason no value
names (an item of your own you mutated, a service it asked while rendering) is
not looked at again: ask for it with `session.invalidateSlot(slot)` or
`session.refresh()`.

A slot declares what it is derived from:

```yaml
elo:
  slot: 22
  material: DIAMOND
  name: "{letters}Rating: {highlight}%elo%"
  depends-on:
    - stats
```

Nothing else on screen is touched: no full rebuild, no flicker, and no packets
for slots that did not change.

A menu can also ask to redraw itself:

```yaml
refresh:
  mode: SMART      # DISABLED | FULL | SMART | ON_CLICK
  interval: 20     # ticks, for the timed modes; 1s says the same thing
  click_delay: 4   # ticks after a click, for ON_CLICK and SMART
```

| Mode | When |
| --- | --- |
| `DISABLED` | only when a plugin asks — the default, except for a menu holding something live (below), which redraws every second as `SMART` unless the file writes `mode: DISABLED` |
| `FULL` | everything, on the interval |
| `SMART` | on the interval, but only slots that can actually differ, and after a click |
| `ON_CLICK` | after a click, once `click_delay` has passed |

`SMART` is the one to reach for: a timer that redraws static decorations is
packets for an identical item. The timer only starts if the menu has something
that could change, and it dies with the player.

### Values that move while the menu is open

Anything that changes while somebody is looking — a countdown, a stock, a
player count, the members of a list — is handed over as a lambda instead of a
value. The menu reads it again on every timed redraw and redraws only the slots
whose text came out different. A value is otherwise decided once, when the menu
opens, and stays frozen on screen.

```java
// A row: the lambda overloads of with / withFormatted / withVerbatim.
UiEntry.of(mine)
        .with("mine_name", mine.name())                              // read once
        .withFormatted("next_reset", () -> MineStatus.nextReset(mine)) // read every redraw

// The context: a Supplier value is live; a hub's header counts down.
menus.open(player, "mine_hub", Map.of(
        "mine_id", mine.id(),
        "next_reset", (Supplier<String>) () -> MineStatus.nextReset(mine)));

// A whole list: rows built again every redraw, so a mine created or deleted
// shows up without reopening. The reader keeps their page.
menus.open(player, "mine_list", Map.of(),
        () -> mines.all().stream().map(MineListMenu::row).toList());
// Or on a session: session.entries("mines", () -> rows());
```

The rules that keep it cheap:

- **The file needs nothing.** A menu holding a live value, a live context value
  or a followed list redraws every second as `SMART` when its file has no
  `refresh` block. A file that writes `mode: DISABLED` is obeyed.
- **A slot that would come out identical is not rendered.** Each slot remembers
  the definition, values and formatting it was drawn with; the same ones again
  skip the render. A list of forty rows with one countdown renders one item a
  second. A slot showing a placeholder nobody handed over (PlaceholderAPI, a
  ping) cannot be judged that way and is redrawn on every tick, as before.
- **A context lambda is read once per redraw**, however many slots show it.
  Live row values are read only for the page on screen.
- **Lambdas run on the viewer's thread every second.** Read what is already in
  memory — a map, a cached field — never a database or a file. Something
  expensive belongs in a cache the plugin keeps warm, and the lambda reads the
  cache.
- **Only what moves is live.** An id, a type or a name stays a plain value: a
  lambda for it is a call every second that never changes anything.
- **Titles are not re-sent for a live value.** A title reads it when it is
  sent (opening, turning a page); re-sending a title every second costs a packet
  and makes the client re-request the window.
- `live` / `liveFormatted` are the older spellings of the lambda overloads and
  keep working.

Deciding a slot's values costs nothing when the slot carries no row values,
which is what a fixed slot — a decoration, a button, a title bar — always is.
Measured by `SessionValuesBenchmark`, per drawn slot:

| Slot | ns | bytes |
| --- | --- | --- |
| fixed, no row values | 2.9 | 0 |
| list row, 2 values | 113 | 320 |
| list row, 1 formatted | 74 | 360 |

A row genuinely has to merge its own values over the menu's context, so it
allocates. A fixed slot does not, and no longer pretends to.

A click redraws **everything that can change**, not only the slot it landed on.
A button rarely changes just itself: adding a layer moves a counter, a preview
and a list, and none of those is the slot that was clicked. The redraw reads the
context as it is when it runs, so a plugin that redrew the menu itself in the
meantime is not undone.

## Conditions

```yaml
join:
  slot: 10
  material: LIME_DYE
  condition: "%lfc_state% == none"
```

Operators: `==` `!=` `>` `<` `>=` `<=` `contains` `startsWith` `endsWith`, and a
bare value read as a boolean. A slot whose condition fails is not blank — it is
**not there**, so clicking it does nothing.

A condition that cannot be read hides the slot. Failing the other way would hand
a button to somebody who should not have it.

### One slot, several states

Two entries may claim the same slot, and in every file that does it they are one
button in two states:

```yaml
create_posting:
  slot: 47
  material: WRITABLE_BOOK
  name: "{success}&lCREATE RECRUITMENT"
  condition: "%lfp_state% == none"
renew_posting:
  slot: 47
  material: LIME_WOOL
  name: "{success}&lRENEW RECRUITMENT"
  condition: "%lfp_state% == expired"
```

They are kept in file order and the **first whose condition passes** is the one
drawn; when none passes the slot is background, exactly as a single hidden
button would be. Writing them without conditions is a mistake the file made —
the first one wins and the rest are never seen.

### A row that closes ranks (`groups`, 1.282.0+)

Cards that hide themselves (a feature switched off) leave holes when each has a
fixed `slot`. Give them a `group` instead, and the visible ones are laid out
centred in the group's slots on every render:

```yaml
groups:
  sections:
    slots: "19-25"     # any slot expression; order is the layout order
    spacing: auto      # optional: auto (default), split, or a fixed gap such as 0 or 1
items:
  land:
    group: sections    # instead of slot:
    condition: "%land_enabled% == true"
  people:
    group: sections
```

- Members whose condition passes are placed **in file order**. With `auto`, they
  keep one empty slot between them while `2n - 1` fits the row, and sit side by
  side otherwise (7 slots: 1 → 22; 2 → 21,23; 3 → 20,22,24; 4 → 19,21,23,25;
  5 → 20-24; 6 → 19-24). A fixed `spacing` that does not fit falls back to 0.
  An odd leftover leans left.
- `spacing: split` follows the menu layout rule, per row of consecutive slots.
  An odd number of members sits together in the middle (7 slots, 10-16:
  1 → 13; 3 → 12-14; 5 → 11-15; 7 → 10-16). An even number splits into two
  equal halves around the free centre slot (2 → 12,14; 4 → 11,12,14,15;
  6 → 10,11,12,14,15,16). A group spanning two rows (`"10-16,19-25"`) fills the
  first row up to its width, and past that splits the members evenly between
  the rows, each laid out by the same rule (8 → 4+4, 9 → 5+4).
- Group slots left over are background, exactly like a hidden button.
- More visible members than slots: the extras are not drawn (reported at load
  when the members with no `condition`, plus one conditional, outnumber the
  slots). Several conditional members whose conditions exclude each other, such
  as one card per state of a feature, are expected to outnumber the slots.
- An item takes `slot`/`slots` **or** `group`, never both (an error). A `group`
  naming an undefined group is reported and the item skipped.
- Redraws, `refresh`, `PluginMenus.update` and click-redraws lay the group out
  again; a click resolves to the member actually drawn in that slot.
- Code that rebuilds a `UiDefinition` with the 13-argument constructor drops its
  groups; pass `definition.groups()` to the full constructor to keep them.

## Rules a file can write (1.548.0)

Four optional keys on a slot, in the words screens use, so a chest menu, a screen and a 3D menu read alike:

```yaml
vip_kit:
  slot: 13
  priority: 1                                # lowest first among the items of a slot; a tie keeps the file's order
  material: DIAMOND_SWORD
  if: "perm('kits.vip') and level() >= 5"    # the slot is only there while this holds
  require: "balance() >= 100"                # must hold for a click to run anything
  deny:                                      # interaction lines run when it does not
    - '[MESSAGE] {error}You need $100.'
  require-right: "has_item('diamond', 4)"    # also: -left, -middle, -shift-left, -shift-right, each with its deny-<click>
  click:                                     # interaction lines, with their click filters
    - 'left: [MONEY] take 100'
    - 'left: [CONSOLE] kit give vip %player_name%'
    - 'right: [MESSAGE] {letters}The VIP kit.'
```

- `if` and `require` are [screen expressions](screens-markup.md): `perm()`, `balance()`, `has_item()`, `level()`,
  `world()`, comparisons, `and`/`or`/`not`, `%placeholders%` (the row's and the context's first). `condition` keeps its
  old one-comparison grammar; a slot with both needs both. One that does not read is reported by `check` and tests false.
- `click` lines are [interaction lines](interactions.md): `[CONSOLE]`, `[PLAYER]`, `[MESSAGE]`, `[SOUND]`, `[MONEY]`,
  `[SERVER]`, `[TELEPORT]`, `[DELAY]`, `[ACTION]`... They run after `actions` and `commands`, and the menu redraws when
  they end. `require` stops all three.
- Priority orders [several states of one slot](#one-slot-several-states) and the members of a group.

`PluginMenus#windowsOnly()` keeps a plugin's menus in chest windows whatever the player's menu style: no routed screen,
no chest skin. For a plugin whose owner writes each form as a menu of its own.

## Built-in actions

Registered for every plugin that asks for menus, because turning a page is
nobody's feature:

| Action | What it does |
| --- | --- |
| `next_page`, `previous_page` | move the only list, or the one named: `next_page players` |
| `back` | the menu they came from, with its rows, at the page they left it |
| `close` | shut the window |
| `refresh` | redraw everything |

A plugin registering its own action by one of these names wins. Silently
replacing a plugin's handler would be worse than not having the convenience.

## Clicks

Every decision is made against the session, never against the item the client
says it clicked. A packet carries a slot number and a click type; the server
already knows what it drew there.

A button is never picked up, and a drag touching any button is refused. Slots
listed under `editable_slots` stay the player's, and `session.inputs()` returns
whatever they left in them. A redraw (`refresh()`, `PluginMenus.update(...)`)
never clears them: only the menu's own slots are wiped and drawn again.

### One click, one run (1.295.0+)

The vanilla client sends a burst for some single gestures: a shift-double-click
sends a `QUICK_MOVE` on press and another for every slot holding the same item
type on release, and a double-click follows its `PICKUP` with a `DOUBLE_CLICK`.
Every menu therefore goes through `ClickGuard`: a button runs at most once per
player per cooldown (150 ms by default, three ticks), and a `DOUBLE_CLICK` never
runs anything. A refused click is still cancelled, just not acted on.

```yaml
click_cooldown: 250   # milliseconds for this menu; 0 turns the guard off
```

`ClickGuard.cooldown(Duration)` changes the server-wide default. A plugin running
its own Bukkit inventory uses the same guard:

```java
event.setCancelled(true);
if (!ClickGuard.tryClick(event)) return;   // DOUBLE_CLICK or inside the cooldown
```

### A grid of editable slots is an editor

`editable_slots` plus buttons around them is how a kit layout, a shop's stock or
an arena loadout is edited: the admin puts real items in real slots, and the
slots themselves are the record. Nothing is paginated and nothing is retyped, so
armour stays in the armour slots and the hotbar stays the hotbar.

```yaml
size: 54
editable_slots: '0-4,9-44'
```

The buttons around them write into the same slots, which is what makes it an
editor rather than a drop box:

```java
session.input(slot, null);                          // clear one
session.inputs(fromInventory(player));              // fill from what they carry
Map<Integer, ItemStack> layout = session.inputs();  // read it back to save
```

Both writers refuse a slot that is not an input slot, and `inputs(map)` checks
every slot before writing any of them — a half-applied layout is one the player
cannot tell apart from the one they asked for.

Click kinds: `left`, `right`, `middle`, `shift_left`, `shift_right`, `drop`,
`control_drop`, `swap`, `double`, `number_key`, and `any` for a line with no
prefix.

```yaml
actions:
  - "left: practice:adjust_priority 1"
  - "right: practice:adjust_priority -1"
  - "left,right: practice:open_details"
```

## Sounds

```yaml
open_sounds:
  - "minecraft:block.ender_chest.open|1.0|1.4"
click_sounds:
  - "minecraft:block.note_block.hat|1.0|1.0"
```

Or, more tidily, a block naming each one — `open`, `close`, `click`, `denied`,
`failed`:

```yaml
sounds:
  open: "minecraft:block.ender_chest.open|1.0|1.4"
  denied: ""        # silence, which is not the same as absent
```

Both spellings work and the block wins where a file has both. `denied` and
`failed` play when a button refuses, so a click that did nothing sounds
different from one that worked — the single most common "the menu is broken"
report.

Anything not written falls back to the defaults: open
`minecraft:block.ender_chest.open|1.0|1.4`, click
`minecraft:block.note_block.hat|1.0|1.0`, close
`minecraft:block.barrel.close|1.0|0.7`.

A button can sound like itself instead of the click. Page arrows and back buttons
carry theirs:

```yaml
pagination:
  navigation:
    next:
      slot: 50
      sound: "minecraft:item.book.page_turn|1.0|1.0"
items:
  back:
    slot: 49
    sound: "minecraft:item.bundle.remove_one|1.0|0.5"
```

`sound: ""` makes a button silent; no `sound` means the menu's click.

Opening a menu while another is on screen — a button, a command, `back` — is one
screen changing, not a close and an open: the old menu's close sound and the new
one's open sound are both skipped, so the click, page turn or back sound is heard
on its own. Likewise a button whose action makes a menu sound — `close`, a
refusal — plays that sound instead of the click, not on top of it.

## Lifecycle

Nothing outlives its screen. An action sequence with a delayed step, started by
a button, is cancelled when the menu closes; disabling a plugin closes its
windows before releasing its tasks, because a button whose actions come from a
dying classloader must not answer another click.

Menus are found through the window's holder rather than a map keyed by player,
so a player opening a chest on top of a menu is not mistaken for one of ours.

## Where the code is

| | |
| --- | --- |
| Public API | `ui/Menus`, `PluginMenus`, `UiSession`, `UiDefinition`, `UiSection`, `UiEntry`, `UiItem`, `UiKeys`, `UiFillers`, `UiRefresh`, `UiSounds`, `ClickBindings`, `ClickGuard`, `ClickKind`, `ClickPolicy`, `Pages`, `Slots` |
| Internal | `ui/internal/MenuLoader`, `MenuRuntime`, `MenuListener`, `Session`, `MenuHolder`, `Rendered`, `Conditions`, `BuiltInActions` |
| Tests | `src/test/java/net/exylia/lib/ui/` |

`RealMenusTest` loads the sixty menu files ExyliaPracticeCore ships, unedited.
