# Config module

YAML files declared and read as Java records. The file is generated from the
record — the YAML is output, not input. Since 1.1.0.

Entry point: `net.exylia.lib.config.Configs`.

## Declare and use

```java
public record Storage(
        @Comment("Connections kept open. Rule of thumb: cores x 2.")
        int poolSize,

        @Comment("Where player data lives.")
        String host) {

    public Storage() {
        this(10, "localhost");
    }
}

ConfigFile<Storage> storage = Configs.define(this, "storage", Storage.class).load();
int pool = storage.get().poolSize();
```

The no-arg constructor is the default the file is generated from. Nested
records become nested YAML sections.

## Annotations

- `@Key("old-name")` — the YAML key differs from the record component name.
- `@Comment("...")` — written above the value in the file; repeatable via
  `@Comment.Comments`. Comments are the server owner's manual: say what the
  value changes, in what unit, in what range.
- `@Time(unit)` — the number is a length of time, written in that unit. Since
  1.171.0; see below.

## Lengths of time

Anywhere a length of time is configured, the owner may write it out:
`30s`, `1m30s`, `500ms`, `2d`, `40t`, `1w`, `1mo`, `2.5h`. Two ways to declare
one:

```java
record Settings(
        java.time.Duration lasts,              // the shape for anything new
        @Time int timeoutSeconds,              // a number that was already there
        @Time(Time.Unit.TICKS) long interval
) { }
```

```yaml
lasts: 1m30s
timeout-seconds: 5m      # 300, as far as the record is concerned
interval: 1s             # 20, because this key is written in ticks
```

**A bare number never changes meaning.** `@Time` declares the unit the key has
always been written in, and that is both what a unitless number means and the
unit the record is handed. `interval: 20` stays twenty ticks in every file that
already says it. A `Duration` needs no annotation: its bare number is seconds,
and it is written back out as `1m30s`.

A rewrite of the file — the one that adds new keys — normalises an annotated
number back to its number, so `5m` becomes `300`. A `Duration` keeps its
notation. That is the reason to prefer `Duration` in anything new.

## Sections that do nothing

A record implementing `Sparse` decides for itself whether it has anything to
say. While `isEmpty()` answers `true`, the section is **left out of the file**
and reading it back is silent: the defaults are used, nothing is reported
missing, and the block does not grow back on the next load. An empty block a
previous version wrote is removed the next time the file is saved.

This is what stops an effect with one boss bar from also writing an empty
title, action bar, sound, particle and firework, each with a comment per key.

Omitting only happens when the **default is empty too**. A section that ships
with something in it is read back as that default the moment it is absent, so
leaving it out would not mean "off", it would mean "reset": an owner who
cleared a title got the shipped one back on the next boot. Such a section is
written out empty and stays empty.

`Sparse` is still meant for sections whose defaults are empty by nature — a
section with real defaults must stay in the file, or nobody can find out it
exists.

Blank lines separate the **top-level** groups only. Inside a block, comments
sit directly above their key: a blank line between every one of seven keys
doubles the height of the block without making it easier to read.

## API

`Configs`:

| Method | Contract |
| --- | --- |
| `define(plugin, name, type)` → `Builder<T>` | starts a definition; `Builder.version(int)`, `Builder.migration(fromVersion, Migration)`, `Builder.load()` |
| `reloadAll(plugin)` → `List<ConfigIssue>` | reload every file that plugin defined; one file that cannot be read or bound is reported as a `BROKEN_FILE` issue and the rest still reload |
| `release(pluginName)` / `releaseAll()` | drop the cache |
| `loaded()` | all loaded files |

`ConfigFile<T>`:

| Method | Contract |
| --- | --- |
| `get()` | the current snapshot; a field access, never a re-parse |
| `reload()` → `List<ConfigIssue>` | re-read the file; empty list means clean |
| `onReload(Consumer<T>)` | run after each successful reload |
| `save()` | write the current snapshot to disk |
| `update(UnaryOperator<T>)` | change and persist in one step |
| `updateAsync(UnaryOperator<T>)` → `CompletableFuture<Void>` | change at once, write off the caller's thread; see [Writing off the main thread](#writing-off-the-main-thread) (since 1.299.0) |
| `set(String key, Object value)` | write one dotted key (or remove it with `null`) and reload, for in-game editors; returns the reload's issues (since 1.257.0) |
| `issues()` | problems found on the last load |
| `name()` | the file's name |
| `schema()` → `Schema` | a read-only description of the record type; never `null`. Since 1.50.0 |

`MutableConfig` (low-level, path-based): `get(path)`, `set(path, value)`,
`remove(path)`, `contains(path)`.

## Schema projection

Since 1.50.0. A config file can describe its own record — keys, declared types,
`@Comment` lines, nesting — so a UI can be generated from it without the caller
reflecting over the record or reaching into `config.internal`.

```java
for (Schema.Field field : storage.schema().fields()) {
    render(field.key(), field.type(), field.comments());
}
```

`Schema` is a record: `Schema(Class<?> type, List<String> comments, List<Field> fields)`.

| Accessor | Contract |
| --- | --- |
| `type()` | the record class described |
| `comments()` | the section's `@Comment` lines, in declaration order; empty when undocumented |
| `fields()` | the components, in canonical-constructor order |

`Schema.Field` is a nested record:
`Field(String name, String key, Class<?> type, Type generic, List<String> comments, Schema nested)`.

| Accessor | Contract |
| --- | --- |
| `name()` | the Java component name — what an error message should quote |
| `key()` | the YAML key: the `@Key` value, or the kebab-case form of `name()` |
| `type()` | the declared type, erased |
| `generic()` | the declared generic type, so the element type of a `List<String>` is recoverable |
| `comments()` | this key's `@Comment` lines, in declaration order |
| `nested()` | the nested `Schema` when the component is a record, otherwise `null` |
| `isSection()` | `nested() != null`, named for the question a caller is actually asking |

Contracts:

- **It is a value, not a handle.** A schema describes the *type*, never the
  values. Two `ConfigFile`s of one record type holding different settings project
  **equal** schemas, and a schema taken before a `reload()` is unchanged after
  it. Reading values stays `get()`; writing stays `update(...)`.
- **Nothing live leaks.** It holds no reference back to the file, the backing
  YAML, or the canonical constructor. `SchemaNode` stays package-private; a
  reflection sweep over the package's public signatures enforces it.
- **Deeply immutable.** Every list is copied on construction and rejects
  mutation with `UnsupportedOperationException`. `nested()` is the only accessor
  that can answer `null`.
- **Any thread.** Building one touches no Bukkit API, no server and no
  filesystem, so it is identical on Spigot, Paper, Purpur and Folia.
- **Exempt from `invalidateAll()`.** It caches nothing derived from the palette,
  so it has nothing to invalidate on reload.
- The projection deliberately carries no current values, no defaults, no
  `FileConfiguration`, no migration history and no `ConfigIssue` state.

## Migrations

Changing a layout version runs the registered migrations in order. Factories
on `Migration`:

- `Migration.rename(from, to)` — move a value.
- `Migration.remove(path)` — drop a key.
- `Migration.transform(path, UnaryOperator<Object>)` — rewrite a value.
- `Migration.retag(path, old, new)` — swap a text line's leading tag (`[sound:...]`) while it still starts with the shipped one (since 1.428.0).
- `Migration.swapSound(path, oldName, oldVolume, oldPitch, name, volume, pitch)` — swap a sound section (`name`/`volume`/`pitch`) only while all three are as shipped (since 1.428.0).
- `Migration.all(steps...)` — compose.

Renaming a key without a migration silently loses what the owner configured.
Do not do it.

## Blocks the owner names

Since 1.63.0. A component declared `Map<String, V>` is a section whose keys the
server owner chooses — worlds, regions, materials — rather than keys the code
decided on.

```java
public record Limits(
        @Comment("Per-world multiplier. Add the worlds this server has.")
        Map<String, Double> worlds,
        Map<String, Item> items) {

    public Limits() {
        this(Map.of("world", 7.0), Map.of("ender-pearl", new Item()));
    }

    public record Item(double cooldown, int maxUses) {
        public Item() {
            this(14.0, 1);
        }
    }
}
```

```yaml
worlds:
  arena: 2.5
  survival: 9.0
items:
  ender-pearl:
    cooldown: 14.0
    max-uses: 1
```

`V` may be a leaf (`String`, a number, `boolean`, an enum, a `List`) or a
record, which becomes a block per entry. The key type must be `String`, because
YAML keys are text; anything else is rejected at declaration. A `Map` of `Map`
is rejected too — nest a record instead, so the inner block gets a name,
comments and defaults of its own.

Contracts:

- **Nothing inside is pruned.** This is the point: the keys belong to the
  owner, so [Housekeeping](#housekeeping) does not apply inside the block.
  Keys *within* a record entry are still the code's, and are pruned normally.
- **The no-arg constructor's entries are examples**, written once when the file
  is generated. They are not re-added afterwards: an entry the owner deleted
  stays deleted, and an emptied block stays empty.
- **An entry the owner invented gets the record's own defaults** for whatever
  it left out.
- **One unreadable entry costs that entry, not the block.** It is reported as
  an `INVALID_VALUE` issue at its own path, and the rest load.
- **Insertion order is kept**, so the file does not reshuffle on every save.

## Writing off the main thread

`update` reads, renders and writes the whole file on the caller's thread. For a
file an in-game editor saves on every click, `updateAsync` publishes the new
values at once (`get()` sees them before it returns) and leaves the write to
the plugin's async scheduler:

```java
holograms.updateAsync(current -> current.with(name, edited))
        .thenRun(() -> watcher.remember());
```

- Writes of one file run one at a time. Changes made before the queued write
  starts join it: it writes the latest values once, and they all get the same
  future.
- `save()`, `update`, `set` and `reload()` write a pending change first, so a
  synchronous call never overtakes or loses an async one.
- What is still pending when the plugin is disabled is written as the library
  lets go of its files, and while the plugin is not enabled the write happens
  before `updateAsync` returns.

## Housekeeping

A config outlives the code that wrote it: fields get renamed, features get cut.
A key no record declares is **removed from the file on load**, and each removal
is reported as an `UNKNOWN_KEY` issue so the log says exactly what left and from
where. This is the strict cleanup ExyliaCommons performed. Three guarantees:

- Migrations run first, so a migration can still read the old layout before it
  goes.
- The library's own `config-version` marker is never touched.
- Nothing inside a `Map` block is touched — see
  [Blocks the owner names](#blocks-the-owner-names).

## Default changes

Since 1.158.0. A value still equal to its old default may be exactly what the
owner wants, so a plugin update never rewrites one on its own. Every config
remembers the defaults its owner last reviewed, in `.defaults/configs/` inside
the plugin's data folder, and compares them on each load:

- **A new key** is added, as it always was.
- **A changed or removed default** on a key still at its reviewed value is left
  as it is and listed in `/exylialib updates`.
- **A text in a bundled file that now shows more data** (since 1.680.0): when the
  new default of a key still at its reviewed value has a `%placeholder%` the old
  one lacked, it is written at once instead of listed. A bundled file's texts and
  the screens or code shipped with them change together: a screen whose price or
  count moved into its translated text would show nothing while the old text
  waited for review. Record configs are not affected.
- **A value the owner changed** is theirs and is never listed. Numbers compare by
  value (since 1.441.0): a file written back from a record says `0.0` where the
  shipped one says `0`, and that is no change of the owner's.

For a player, `/exylialib updates` opens a menu: plugins, then their files,
then each change with the current value and the new default in its lore. Left
click applies, right click keeps; shift-clicking a plugin or file decides all of
it, and the buttons at the bottom decide everything the screen shows. The
console gets the same list as text:

```
EXYLIALIB updates
▎ ExyliaFFA [Apply all] [Keep all]
▎ config.yml
▎  cooldown » 30 → 35 [Apply] [Keep]
```

`apply <number|plugin|all>` writes the new default into the file, reloads the
file and runs the plugin's latest `Reloads`, so it is live at once. `keep`
records the change as reviewed and leaves the value alone; it is never listed
again. A file edited by hand after the list was shown is left alone and reported
as stale.

A server that predates this has nothing reviewed, so on its first load every
value counts as the owner's and nothing is listed. Pending changes are announced
once in the console after startup, and a player with `exylialib.updates`
(default: op) is told on join, once per batch of changes.

## Settings with texts in the server's language

Since 1.571.0. A settings file that holds some player-visible text (button names, hotbar lore, join
messages) keeps its place and its config screens, and takes the defaults of those texts from the server's
language:

```java
Configs.define(this, "modules/hotbar/config", HotbarSettings.class).localizedDefaults().load();
```

- **The language file goes in the jar** at `src/main/resources/lang/<code>/<name>.yml`
  (`lang/es/modules/hotbar/config.yml`) and holds only the keys it translates. Every key it leaves out
  keeps the record's default, a map entry included: listing `buttons.selector.name` changes that name
  and leaves `slot`, `lore` and every other button as the record has them. A list is one value.
- **A new file is written in the server's language.** An existing one is never rewritten: its texts still
  at their old default are listed in `/exylialib updates` (*Default changes* above), each map entry's keys
  one by one, and a text the owner edited is theirs.
- **Changing `language` on a running server** rebuilds the defaults on the next reload. The file stays in
  English (or whatever it held), and every text still at the old language's default waits in
  `/exylialib updates`; `apply all` switches them. Nothing is lost or moved.
- **Resets in the config screens** (`ConfigEdits`, shift-right-click) put back the localized default.
- `translated()` is for whole message files: it moves the file to `lang/<code>/` and out of the config
  screens, and already implies this.

## Bundled files

Since 1.158.0. Files a plugin ships for the owner to edit, rather than generates
from a record — menus, catalogues of effects, cosmetics or items — follow the
same rules through `BundledFiles`:

```java
BundledFiles.refresh(this, MyPlugin.class, "menus");        // a directory
BundledFiles.refresh(this, MyPlugin.class, "effects.yml");  // one file
```

To ask whether a plugin ships a file or directory, use
`BundledFiles.packaged(MyPlugin.class, "menus")` (1.544.0+), never `getResource`: the licence
loader keeps the jar in memory and answers `getResource` for none of its files.

Call it before reading the files, on enable and on reload. Missing files are
written. For YAML, a key new in the plugin is added to the owner's file with its
comments — nobody can have chosen something that did not exist — and a changed or
removed default waits in `/exylialib updates`. A key the owner deleted is not
added back, but a missing file always is: deleting one from the data folder gets
it back on the next start, and removing it for good means removing it from the
plugin. On a server from before
tracking, a key missing from a file may be one the owner deleted, so it is listed
as **new** in `/exylialib updates` rather than added. Reviewed defaults live in
`.defaults/files/`.

- A file on disk that does not parse is left untouched and reported.
- A packaged `menu-version` (or `defaults-version`) higher than the file's
  marks a change the old layout cannot survive. An untouched file is replaced
  at once; an edited one is left alone and waits in `/exylialib updates` as one
  change. Applying it replaces the file and keeps the old one as
  `<name>.v<old version>`; keeping it only raises the file's version, and the
  owner's layout stays as it is.
- A bundled file that is also read as a record (a spatial layout) never equals
  its reviewed defaults once the record has filled in its keys, so a raised
  `menu-version` was only ever offered. `BundledFiles.recordWrote(plugin, anchor,
  resource, schema, earlierDefaults)` (since 1.452.0), called before `refresh`,
  records the reviewed defaults as the record writes them when the file on disk
  is exactly that (values an older library wrote for a key included), so an
  untouched file is replaced as any other. `SpatialMenus.register` does it.
- Adding a key rewrites the file through YAML, which keeps comments but may
  re-quote strings. A file with nothing new is never rewritten.
- A file that is not YAML is only written when missing.

### A catalogue per language

Text a player reads in a catalogue (an item's lore, a job's perks) is translated like a menu: one real
file per language under `plugins/<Plugin>/lang/<code>/`, the owner's to edit. ExyliaSpecials' `items/`
is the reference.

```java
Languages.adoptCatalogue(plugin, MyPlugin.class, "items");   // only when moving an existing catalogue
Languages.refresh(plugin, MyPlugin.class, "items");
File[] files = Languages.file(plugin, "items").listFiles();
```

The jar holds `items/<id>.yml`, the whole entry, and `lang/<code>/items/<id>.yml` with only the text.
`refresh` installs the two laid together at `lang/<code>/items/<id>.yml`, for the language in force, and
then follows the usual rules above: new keys arrive, changed defaults wait in `/exylialib updates`.

- **How they combine.** Key by key, the language wins and a key only the base has is added, in the base's
  order and with its comments. A file no language translates arrives in English.
- **A list is one value.** A translated list replaces the base's whole, so a list of maps (`rewards`) has to
  repeat every key, not just `name`. Add a test that those keys still equal the base.
- **Each language is its own copy.** Switching language installs that language's files; edits stay in the
  folder they were made in, and a switch does not carry them over. An entry the owner added exists only in
  the language it was added under. A plugin that keeps data by entry id must tolerate one going missing.
- **A missing file comes back.** A shipped file the owner deleted is written again on the next refresh. If
  the plugin has a delete button, refresh file by file and skip what it marked as removed (ExyliaJobs:
  `<id>.yml.deleted`).
- **Everything that writes** (editors, importers, the web editor) goes through `Languages.file` or
  `Languages.path`. Nothing keeps a path to the old folder.

Test each language file in the plugin with `CatalogueCheck` (1.534.0): only keys the base has, every text key
translated, every `%placeholder%`, `{token}` and `<tag>` of the base line still there and none added, and no
description or lore line wider than you allow.

```java
assertEquals(List.of(), CatalogueCheck.problems(MyPlugin.class, "effects.yml", List.of("es", "fr", "pt", "ru", "tr"),
        Pattern.compile("^(categories|effects)\\.[^.]+\\.(name|description)$"), 40));
```

### A language file holds only words

Menus follow the same rule as catalogues: `lang/en/menus/hub.yml` is the whole menu and `lang/es/menus/hub.yml` only
its texts. The server still gets a whole file, because `refresh` and `replace` lay the language over English, so a slot,
a material, an action or a `menu-version` is changed once and reaches every language.

```yaml
# lang/es/menus/hub.yml
title: '{primary}&lCENTRO'
items:
  info:
    name: '{letters}Centro {letters_black}▸ <gradient:{primary}:{secondary_light}>Información</gradient>'
    lore:
      - '{letters_black}Tu progreso'
```

- **Text** is `name`, `title`, `lore`, `description` and `to` (where a back button leads), plus what the plugin declares.
  A text that reads the same as English stays written, so it is not taken for a forgotten one.
- **A lore is one value.** A line added to the English lore does not appear in a translation until it is translated.
- **`menu-version` lives in English only**, and never goes below the highest any language shipped: a server that has
  version 3 installed ignores a version 2.
- **Nobody reads `lang/<code>/` from the jar.** Code that opens such a file itself gets half a menu; go through
  `Languages.refresh` and `Languages.file`. A file the plugin copies as it is (ExyliaJourney's example journeys) stays whole.

`CatalogueCheck.textOnly` (1.811.0) keeps structure from coming back. It names each key that is not text, each file that
is not valid YAML and each language that is not packaged:

```java
assertEquals(List.of(), CatalogueCheck.textOnly(MyPlugin.class, "menus", List.of("es", "fr", "pt"), "subtitle"));
```

A test that looks at a translated menu's slots or actions reads it with `CatalogueCheck.installed(MyPlugin.class,
"menus/hub.yml", "es")` (1.811.0), which lays the files over one another as a server does.

Words the code writes in English but a server may keep as they ship (a rarity's `Common`, `Rare`) go through
`Phrases.tr` at the point they are shown: a word the owner changed has no phrase and stays theirs.

Words a plugin seeds into its database (a first shop category, a first reward) cannot be a catalogue: the owner edits
the row in game. They ship as `lang/<code>/seeded.yml`, English line to translation, and are read through
`Phrases.seeded(plugin, MyPlugin.class)` wherever they are shown (1.542.0+).

**Moving an existing catalogue.** Which call adopts the files depends on whether `config.yml` already has
a `language` key:

| The plugin's `config.yml` | What to do | Where the server's files end up |
| --- | --- | --- |
| has no `language` yet | `Languages.ADOPT_EXISTING` migration, then just `refresh`/`file` | `lang/custom/`, and the plugin moves to it |
| already has `language` | `Languages.adoptCatalogue` before the first `refresh`/`file` | the language in force |

Without `adoptCatalogue` in the second case, `Languages.path` still moves the old files to `lang/custom/`
while the plugin reads the language it is on: every edit is kept on disk but out of force. A file equal to
the jar's is dropped so it installs translated. An edited one keeps every edit, and the jar's copy becomes
its reviewed defaults, so its untranslated text is offered in `/exylialib updates`; a key the owner deleted
stays deleted. A plugin with a delete button marks what its old folder was already missing as removed before
adopting, or those files come back.

### Wording overlays

Since 1.779.0. A named variant of a plugin's wording, such as a clans plugin that can say town, mayor and
resident instead of clan, leader and member (ExyliaClans' `towns-mode` is the reference). The variant is not a
language of its own: it holds only the keys it rewrites and is read on top of the language in force.

```java
// on enable and on every reload, after config.yml and before the files that follow the language
if (Languages.overlay(plugin, MyPlugin.class, "towns", settings.townsMode())) {
    Configs.reloadAll(plugin);                                     // what was already read
}
YamlConfiguration menu = Languages.yaml(plugin, "menus/main.yml"); // menus the plugin reads itself
```

- **Files.** The jar ships `lang/<code>/overlays/<name>/...` with the same paths as the language folder and
  only the rewritten keys (`lang/es/overlays/towns/messages.yml`, `.../menus/main.yml`,
  `.../screens/clan_hub.yml`). `lang/en/overlays/<name>/` is laid under every other language, as usual.
  Turning the overlay on installs them at the same path in the data folder like `refresh` does, so the owner
  may edit them, and changed defaults wait in `/exylialib updates`.
- **What reads through it.** Translated configs (`translated()`), screen words, `Phrases.seeded` and
  `Languages.yaml` (in place of `YamlConfiguration.loadConfiguration(Languages.file(...))`). `Languages.overlaid`
  lays them over a file already read; `Languages.overlayFiles` lists them. Key by key, section by section:
  a key the overlay has replaces the base's, **a list is one value**, and every other key, an owner's edit
  to the base included, comes from the base.
- **Never written into the base.** A translated config keeps writing what its own file holds; the overlay
  is only on the values it hands out.
- `Languages.code` stays the base language, so the library's own lines (`Phrases`) keep it.
- `Languages.overlay(..., false)` turns it off; both directions return whether anything read changed. A
  plugin that never calls it reads exactly what it did before.

## When the file is wrong

A typo in the user's file never crashes the plugin: each problem becomes a
`ConfigIssue` (`type`, file, path, expected, actual, `describe()`) and the
default value is used.

## Files with owner-made keys: `YamlStore` (since 1.785.0)

A few files cannot be records: a map of blocks named whatever the owner chose
(`default`, `vip`, `resource_drop`) or a price per material. The config module
removes keys no record declares, so a record over such a file would empty it.
`YamlStore` reads them by hand under the same promise: defaults are written
once, when the file does not exist, and never over an owner's edits.

```java
YamlStore store = YamlStore.of(plugin);
store.writeDefaults("worth", List.of("Price per material."), yaml -> yaml.set("prices.DIAMOND", 100));
ConfigurationSection prices = store.sections("worth", "prices");   // null when absent
store.update("worth", yaml -> {                                     // carry a changed shipped default
    if (yaml.getInt("prices.DIAMOND") != 100) return false;          // the owner changed it: keep theirs
    yaml.set("prices.DIAMOND", 120);
    return true;
});
```

Names are paths under the data folder without `.yml`. Write failures are logged
through the plugin. Use it only for such files; everything else is a record.
Moved from ExyliaMarket and ExyliaSurvivalCore. Test: `config/YamlStoreTest`.

## Source and tests

- Public: `config/Configs`, `ConfigFile`, `MutableConfig`, `Key`, `Comment`,
  `Migration`, `ConfigIssue`, `Schema` (with `Schema.Field`).
- Internal: `config/internal/` (`Binder`, `Coercions`, `ConfigFileImpl`,
  `SchemaCache`, `SchemaNode`, `SchemaProjection`, `YamlMutableConfig`).
- Tests: `src/test/java/net/exylia/lib/config/ConfigModuleTest.java`,
  `SchemaProjectionTest.java`, `PublicSignatureSweepTest.java`.
