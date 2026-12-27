# Reloading

There is no reload *system*, because none is needed: each side reloads what
it owns, and nothing else. Since 1.14.0 the library's half of that is
reachable from in-game.

## The library: `/exylialib`

Registered through Lamp (`io.github.revxrsal:lamp.*:4.0.0-rc.17`, the
framework the whole ecosystem standardises on). Every subcommand sits behind
`exylialib.admin`, including the read-only ones — server admin commands are
conventionally gated by one node. The exception is `wipe`, behind
`exylialib.admin.wipe`: it is the only subcommand that destroys data, and a
server handing the admin node to a moderator should be able to hand it without
that one.

| Subcommand | What it does |
| --- | --- |
| `/exylialib reload` | Reloads the library's own runtime settings |
| `/exylialib` (since 1.318.0; was `status`, `info`, `stats`) | Settings, a live ping of the proxy bridge, module counters, databases and dependent plugins |
| `/exylialib update` (since 1.65.0) | Checks GitHub now and stages a newer release |
| `/exylialib export <plugin>` (since 1.36.0) | Writes that plugin's tables to a dump |
| `/exylialib import <plugin> <file> [force]` (since 1.36.0) | Reads one back; `force` **merges**, it does not replace |
| `/exylialib wipe <plugin> <table\|*> [code]` (since 1.76.0) | Empties one table or all of them (`*` or `all`), after a typed confirmation and an automatic dump |
| `/exylialib wipe [<plugin\|all> <@kind\|@preset\|table\|all> [code]]` (since 1.439.0) | No arguments: the wipe screens. Presets and kinds across every plugin: [wipes.md](wipes.md) |
| `/exylialib resetplayer <player> [plugin\|all] [@kind ...] [code]` (since 1.439.0) | Deletes one player's rows in every plugin: [wipes.md](wipes.md) |
| `/exylialib logs <player\|*> [plugin] [action]` (since 1.296.0) | The staff audit log every plugin records into: a menu in game, the newest lines in the console. Its own permission, `exylialib.logs`; see [logs.md](logs.md) |
| `/exylialib editor [plugin]`, `editor apply <code> [confirm]`, `editor trust <code> <challenge>` (since 1.304.0) | The browser editor: open a session, bring its changes down, trust a second browser. Its own permission, `exylialib.editor`; see [web-editor.md](web-editor.md) |

When `/exylialib reload` finds a plugin's language changed (`language: default` following a new library language),
it runs that plugin's whole declared `Reloads` once, so its menus, messages and catalogues read the new language
without a second command (1.534.0+). Plugins take turns, one every few ticks, so the server keeps running while the
language spreads (1.542.0+); each logs its own `Reloaded ... in ...ms` line when its turn comes.

### `/exylialib reload`

Reloads **five files**, not just `colors.yml`: `config.yml`
(`LibrarySettings` — debug, small text, auto-update, fallback head),
`colors.yml` (the palette), `formats.yml`, `economy.yml` and `input.yml`. All
five are the library's own shared configuration, and a server owner running
one reload command means all of it — see `ExyliaLib.reloadPalette()`, whose
name is a holdover from when the palette was the only file, kept for the
smaller diff.

The chain, verified in code:

```
/exylialib reload
  → LibrarySettings.reload()                   config.yml: debug, small text, auto-update, fallback head
  → TextEngine.smallText(...)                  applied before the palette, so nothing renders stale
  → SkullRuntime.fallback(...)                 before ItemCache is invalidated below
  → palette.reload()
      → Colors.apply(new palette)              palette tokens mean new colours
      → TextEngine cache dropped               nothing stale is re-shown
      → BoardManager.invalidateAll()           scoreboards re-send themselves
      → HologramRuntime.invalidateAll()        holograms too
      → EffectRuntime.invalidateAll()          static effects re-draw
      → ItemCache.invalidateAll()              rendered items are built again
  → formats.reload()                           formats.yml
  → economy.reload()                           economy.yml
  → input.reload()                             input.yml
```

### `/exylialib` (since 1.318.0)

One read-only panel, printed by the bare command. Until 1.318.0 it was
`status` (aliases `info`, `stats`) and the bare command listed subcommands. Sections, top to bottom:

- **Library**: `Platform.current()`, and the `config.yml` switches from
  `LibrarySettings.get()`.
- **Network**: `Redis.isActive()`/`stats()`, this server's `server-id`, and the
  proxy bridge. The bridge line is a `ping` sent to ExyliaProxyUtils when the
  command runs and timed, not the cached `Proxy.isAvailable()` flag: it shows
  the bridge's name and version with the round trip, "off" when no plugin turns
  Redis on, "no answer" after five seconds of silence, or a warning for a proxy
  too old to know `ping`. With an answer it also shows `Proxy.players()`.
- **Modules**: `BoardManager.activeCount()`, `HologramRuntime.count()`,
  `Effects.active()`, `Menus.registered()`, `Actions.registered()`,
  `Regions.registered()` and `Configs.loaded()`.
- **Database**: `Databases.engine()`/`isReady()`, then one line per plugin with
  its own status, so one unreachable database is not hidden by the others.
- **Depending plugins**: the union of `plugin.yml` `depend`/`softdepend` on
  `ExyliaLib` and `Debug.registeredPlugins()` (every plugin that called
  `Debug.of(this)`), so a plugin that never names the library is still listed.

The panel is sent once the ping ends: immediately without Redis, at most five
seconds later when the proxy is silent.

### `/exylialib export` and `/exylialib import` (since 1.36.0)

The transfer module behind a command, so a server owner moves a plugin's
database without anybody writing code. Both sit behind `exylialib.admin` like
the rest, and the plugin argument suggests only plugins that actually store
something — `Databases.registeredPlugins()`, so a name that is suggested is a
name that resolves.

Dumps live in one folder for the whole server, `plugins/ExyliaLib/dumps/`,
rather than one per plugin: a migration moves several plugins at once, and an
owner should be able to copy one directory. The import argument is a **file
name inside that folder**, not a path — it arrives from a chat box, and
`Path.resolve` on `../../server.properties` leaves the folder entirely.

`export` prints the tables it found **by name** before it starts. A plugin
appears to the library only once it has asked for its first repository, so one
that registers a record type lazily exports fewer tables than it owns, and the
names against what somebody expected are the only way that is visible.

`import` refuses by default when a target table already holds rows, names which
and how many, and hands back the exact command to re-run — together with the
sentence that `force` **merges rather than replaces**. It also warns when Redis
is active and the target was non-empty, which is the one case the module's
known limitation actually bites. See [transfer.md](transfer.md).

### `/exylialib wipe` (since 1.76.0)

The per-plugin table syntax below is unchanged. Presets (`@season`, `@players`),
kinds (`@progress` …), `all` plugins, the in-game screens (`/exylialib wipe` with
no arguments) and `/exylialib resetplayer` are in [wipes.md](wipes.md) (1.439.0).

Empties a plugin's tables. There is no undo, so the command is built around
that fact rather than around the deletion:

```
/exylialib wipe Practice practice_stats
» WIPE Practice
» This deletes rows. There is no undo.
» Target » practice_stats
» Backup » a dump is written into dumps first, and the wipe is cancelled if it fails
» ➥ Confirm within 60s:
»   /exylialib wipe Practice practice_stats a1b2c

/exylialib wipe Practice practice_stats a1b2c
» WIPE Practice … Rows » 4213 … Backup » Practice-h2-2026-08-31.exyliadump.gz
» ➥ Restart the server to apply it.
» ➥ Restore it with: /exylialib import Practice Practice-h2-2026-08-31.exyliadump.gz true
```

Both arguments complete as you type: the plugin argument offers only plugins
that actually store something, and the table argument offers that plugin's own
tables plus `*` and `all` — it reads the plugin already typed out of the
command context, so it never offers another plugin's tables. The code is never
suggested; it has to be read off the panel.

Three things make that safe, and each of them is there because of a specific
way this goes wrong:

- **The first run deletes nothing.** It names what would go and issues a code.
  A confirmation that is merely "run it again" is confirmed by an arrow-up and
  an enter, which is how the accident actually happens.
- **The code is bound to one sender, one plugin and one table, is spent when
  it is used, and expires after 60 seconds.** Editing the plugin name on a line
  being re-sent changes what the command does, and the code was never shown
  for that.
- **An export runs first, always.** A wipe whose backup export failed does not
  happen, and a wipe that succeeded prints the `import … true` line that puts
  the rows back.
- **The wiped tables stop accepting writes until the server restarts** (since
  1.108.0). A wipe that only emptied the tables looked like it had done
  nothing: the plugin still held every row in memory and wrote them back on
  its next save — a stats flush on quit, a periodic tick, and on a server stop
  every online player's quit at once. So the command freezes the wiped
  repositories: writes complete as if they worked and store nothing, reads
  find the empty table. The panel says to restart; the plugin is rebuilt on
  the way up and reads empty tables. Several tables or plugins can be wiped
  before that one restart. An `import` into the plugin lifts the freeze, since
  a restored table is one you want written to. The Redis copies of the rows go
  in the same wipe (see [redis.md](redis.md)); before 1.108.0 they lived on
  for their TTL and answered `find` with rows the database no longer had.

`*` in place of a table name (or the word `all`, which is accepted and
suggested too) means every table the plugin has registered — typed, not
defaulted, so "wipe these tables" cannot become "wipe everything" because a
name was left off. A name the plugin does not have is refused with
the list of names it does, before anything is deleted.

The rows go; the tables stay. Nothing is dropped, no schema changes, and the
plugin keeps working on an empty table exactly as it did on its first start.
See [transfer.md](transfer.md) for the API behind it.

## Staying up to date (since 1.30.0)

The library updates itself. A newer release is downloaded, checked to be the
release it claims, and written to `plugins/update/`, which the server applies
while it discovers plugins — so the update costs one restart, not two.

Four moments trigger a check:

| When | Why |
| --- | --- |
| Startup | Covers a server that was killed rather than stopped |
| Every 30 minutes | Covers a server that crashes before it can stop cleanly |
| Shutdown | Runs inline, so the very next start is already up to date |
| `/exylialib update` | Covers the admin who published a release a minute ago |

On a clean stop (since 1.704.0) the library does not leave the staged jar to
the server: last thing in its shutdown it moves the newest ExyliaLib jar in
`plugins/update/` over its own jar in `plugins/`, sets any second ExyliaLib jar
aside as `<name>.duplicate`, and clears staged jars that are not newer. The
update folder is not applied everywhere (Spigot and hybrids match it by file
name, Paper fails with two ExyliaLib jars), and a server where it never applied
kept the old library while plugins built for a newer one waited "for a restart"
on every start. A killed server still relies on the update folder, as before.

### `/exylialib update` (since 1.65.0)

Does exactly what the automatic passes do — same release, same checks, same
staged jar — but when asked rather than on a timer, and it answers the sender
instead of the console:

```
/exylialib update
  → Checking » asking GitHub for the newest release...
  → Staged » 1.65.0 downloaded and verified.
    ➥ Restart the server to apply it
```

Two things it deliberately does not do. It does not honour `auto-update:
false`: that switch governs the checks nobody asked for, and this one was
typed by somebody holding `exylialib.admin`. And it never reports success as
"done" — a staged jar is applied by the next start, and no reload can swap a
library every plugin on the server is already bound to.

The check runs off the main thread. It is an HTTP round trip and, when there
is something to fetch, a two-megabyte download.

Without the periodic check, a server that dies to a crash, a `kill -9` or a
host reboot never reaches `onDisable` and sits on an old jar until someone
stops it properly.

```yaml
# plugins/ExyliaLib/config.yml
auto-update: true
update-check-minutes: 30   # 0 leaves only the startup and shutdown checks
auto-update-major: false   # true lets 2.0 install itself over 1.x
```

A new major is announced once in the console and not downloaded, not even by
`/exylialib update`, until `auto-update-major` is `true`: it is the only number
allowed to break the plugins on the server. Meanwhile the server keeps getting
the fixes of the major it runs: the updater reads `latest.major1` from the
`lib-manifest.json` of the newest release and stages that version, with the
same checks as any other. A release withdrawn after this
server staged it is removed from the update folder on the next check.

**Several releases before one restart is the normal case.** Each check
compares against the version *running*, not against the jar already staged,
so the newest release always wins and simply overwrites what is waiting. A
staged jar that already declares the release being offered is left alone
rather than downloaded again.

Polling is cheap and does not touch any rate limit. Everything the updater
reads comes from one URL — `releases/latest/download/ExyliaLib.jar` — which
every release publishes under that fixed name. Asked with `HEAD` and without
following the redirect, it answers with the release it currently points at
(`.../releases/download/v1.64.3/ExyliaLib.jar`) and no body at all: the
newest version is read out of that header for the cost of a round trip. It is
neither the GitHub API nor a cached branch file, so the
60-requests-per-hour limit does not apply and a release is visible the moment
it exists. At 30 minutes that is 48 round trips a day.

The download then uses the versioned URL the redirect named rather than
following `latest` a second time, so a release published in between cannot
swap the bytes underneath a download already running. What arrives is opened
as a jar and has to declare exactly that version before it replaces anything
staged: a download cut short is not a readable jar, and one that answered
with something else does not carry the version. Both leave the staged jar
untouched.

**Backwards is always refused.** A build ahead of the newest release — what a
developer running a local jar has — is left alone.

## A plugin: `Reloads` (since 1.15.0)

A consumer reloads **itself** and never touches the library. `Reloads`
declares what that means, as named steps:

```java
private final Reloads reloads = Reloads.of(this)
        .step("configs", () -> Configs.reloadAll(this))
        .step("debug",   () -> debug.enabled(config.get().debug()))
        .stepAlsoOnLibraryReload("menus", menus::rebuild);

@Subcommand("reload")
@CommandPermission("myplugin.admin")
public void reload(CommandSender sender) {
    reloads.run(sender);   // Reloaded 3 steps in 12ms
}
```

| Method | Contract |
| --- | --- |
| `Reloads.of(plugin)` | starts a declaration |
| `.step(name, action)` | runs on the plugin's own reload, in declaration order |
| `.checkedStep(name, alsoOnLibraryReload, problems)` | the same for a step that can fail in part: what it answers is named in the report (1.811.0+) |
| `.stepAlsoOnLibraryReload(name, action)` | that, and also when the library reloads |
| `.run()` | runs everything, returns a `Report`, prints nothing |
| `.run(sender)` | that, plus a one-line summary to the sender and the console |
| `.stepCount()` | how many steps are declared |

`Report`: `steps()`, `failed()` (names, in order), `millis()`, `ok()`,
`describe()` — `Reloaded 3 steps in 12ms`, or
`Reloaded 2/3 steps in 12ms — failed: menus`.

**A failing step does not stop the ones after it.** It is caught, reported by
name through the debug module, and the next step runs. A half-reloaded plugin
is worse than one that says plainly which part failed.

Reloading is synchronous: reading small YAML files and re-sending packets does
not need futures or an orchestrator.

Placeholders need no re-registration — resolvers read live state.

## When the library reloads, plugins are told

The gap `Reloads` closes: a plugin that parsed something **once** and kept it
(a menu built at startup) holds the old colours after a recolour, because
nothing re-parses it.

```java
Reloads.onLibraryReload(this, menus::rebuild);
```

Runs after `/exylialib reload`. It is a **notification, not an invocation**:
the library announces that shared configuration changed, and each plugin
decides what that means. A listener that throws is reported against its own
plugin and does not stop the others. Listeners are dropped when the plugin
disables.

`.stepAlsoOnLibraryReload(...)` is the shorthand: the same action, registered
both as a step of the plugin's reload and as a library listener. An ordinary
`.step(...)` is **not** a listener — re-reading a plugin's own files is not
what a recolour means.

## Changing colours: which command?

**Only `/exylialib reload`.** Everything the library renders — scoreboards,
holograms, effects, and any `Text` built on the fly — picks up the new
palette, because `Text` re-parses after the cache drop.

The honest exception: what a plugin parsed *once* and kept as state (a GUI
built in `onEnable`, say). That is plugin state with old colours baked in;
the convention is that such things are rebuilt in the plugin's `onReload`.

## What a palette reload actually refreshes

Audited module by module, and covered by `PaletteReloadTest`. The pattern
that matters: **anything that caches a parsed component must be invalidated,
and anything that re-parses per render was never at risk.**

| Module | State it keeps | On `/exylialib reload` |
| --- | --- | --- |
| text | `TextEngine` component cache | Dropped by `Colors.apply` — every later parse uses the new colours |
| scoreboard | last rendered lines per board | `BoardManager.invalidateAll()` re-sends every board in full |
| hologram | last text sent per viewer | `HologramRuntime.invalidateAll()` re-sends every hologram |
| effect (static) | the component, drawn once and left alone | `EffectRuntime.invalidateAll()` re-parses and re-draws — **added in 1.16.0; this was silently stale before** |
| effect (dynamic) | nothing; rebuilds each cycle | Picks up new colours on its own |
| item (static) | the rendered `ItemStack`, name and lore already parsed | `ItemCache.invalidateAll()` drops it, so the next render parses again |
| item (dynamic) | nothing; only static items are held | Rendered per viewer anyway |
| placeholder | compiled templates (structure, not colour) | Nothing to do — templates hold the raw text, and rendering goes through `Text` |
| input | the prompt text, held as the string the plugin passed | Nothing to hold: a prompt is parsed when it is drawn, so the next question already uses the new palette |
| clan / client / cooldowns / util | no rendered text | Nothing to do |
| nametag | a colour and a derived team name per viewer | Nothing to do — a `NamedTextColor` is one of sixteen values the client resolves, not something the palette produces |
| combat | whether a player is tagged, and their stats | Nothing to do — numbers and booleans, expiring on their own in seconds |
| world | the detected backend | Nothing to do — no rendered text, and the Worlds plugin is not hot-swappable |
| transfer | nothing at all, between transfers | Nothing to do — rows move in storage form, which is text and numbers a codec never touched, and a transfer in flight owns only its own streams |
| plugin state | whatever a plugin parsed once and kept | Told through `Reloads.onLibraryReload` — the plugin rebuilds it |

### The rule for new modules

If a module holds a `Component` — or anything derived from the palette —
beyond a single render, it **must** expose an `invalidateAll()` and be called
from the palette listener in `ExyliaLib.loadPalette`. The cheap-static-path
optimisation is exactly what creates this bug: an effect drawn once and left
alone is the one that keeps last week's colours.

Anything else a module caches (clan lookups, parsed potion strings, cooldown
state) has nothing to do with the palette and is deliberately left alone.

## Why not "reload lib → reload plugin"

That order is backwards and harmful: the plugin needs nothing from the
library to reload, and the palette is everyone's — reloading it from one
consumer's command would re-send every scoreboard and hologram of every
plugin on the server. `/exyliaffa reload` recolouring the whole server would
be a bug with good intentions.
