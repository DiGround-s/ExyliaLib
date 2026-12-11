# World module

Creating and deleting worlds through the Worlds plugin
(net.thenextlvl.worlds), on a server where Bukkit's own `WorldCreator` cannot be
driven safely from an arbitrary thread — which on Folia is every thread.
Since 1.36.0.

Entry point: `net.exylia.lib.util.world.Worlds`.

```java
if (Worlds.isAvailable()) {
    Worlds.create(Key.key("myplugin", "arena"), "arena_1").thenAccept(world -> {
        if (world == null) {
            return; // the plugin declined; fall back to a vanilla path
        }
        // the world is loaded and ready
    });
}
```

## API

| Method | Contract |
| --- | --- |
| `isAvailable()` | whether a compatible Worlds is installed and bound |
| `backendName()` | `"Worlds 4.x"`, `"Worlds 4.0.x"`, `"Worlds 3.x"` or `"none"` — diagnostics |
| `create(key, name)` | void world (no terrain, no structures); the same as `create(key, name, true)` |
| `create(key, name, voidWorld)` | `false` leaves the world for your own generator |
| `delete(world)` | `true` on success |
| `persistentVoid(plugin, key, name)` | a void world kept across restarts: loaded, read from its folder, or created (1.714.0). Call it on every start; sets no rules |
| `persistent(plugin, key, name, generator)` | a world drawn by your own `ChunkGenerator`, kept across restarts: loaded, read from its folder, or created; call it on every start so new chunks always get the generator. Folia: Worlds 3.x with the level marked not to load by itself (1.737.0) |
| `folder(name)` | where a world keeps its files on any version: a loaded world's own folder, else `<world container>/<name>` on 1.21.x and `<level-name>/dimensions/minecraft/<name>` on 26.x (falling back to a 1.21.x folder that alone exists) (1.791.0) |
| `folders()` | the folders holding worlds by name: the container, plus `<level-name>/dimensions/minecraft` on 26.x (1.791.0) |
| `copy(source, name)` | copies a world folder to `folder(name)` without `session.lock`/`uid.dat` (26.x: `data/paper/metadata.dat`, the world UUID); blocking I/O, call it async (1.715.0) |
| `load(plugin, key, name)` | loads the existing world in `folder(name)` from its own saved level, nothing regenerated; `null` on failure (1.715.0) |
| `unload(plugin, world, save)` | unloads on the thread the platform needs; `false` when refused (1.715.0) |
| `discard(plugin, world)` | unloads without saving, then deletes the folder now (1.715.0) |

`key` is a `net.kyori.adventure.key.Key` identifying the level; `name` is the
legacy world folder and name it is exposed under.

## Behavior

- **Nothing throws.** Without a compatible Worlds installed, `isAvailable()` is
  `false`, `backendName()` is `"none"`, `create` completes with `null` and
  `delete` with `false`. A failure inside the plugin is logged and collapses to
  the same answer, so a caller can fall back to a vanilla Bukkit path.
  `isAvailable()` is what tells "Worlds is not usable here" apart from "Worlds
  tried and refused this particular world".
- **One probe per server run.** The backend is detected at first use — deferred,
  so it happens after the Worlds plugin has enabled — and remembered, negative
  answers included. A server without Worlds pays the classloading once.
- **Detection is by capability, not by version string.** Each backend is
  constructed in turn, newest generation first, and the first one that binds
  every member it needs wins. A Worlds release that renamed a method is turned
  away during that probe rather than throwing mid-creation.
- **Two generations, two backends.** 3.12.x (MC 1.21.x) puts the void in a
  preset and creates through a `WorldsProvider` service; 4.x (MC 26.x) puts it
  in a flat generator type and creates through `WorldsAccess`. They are not the
  same shape, so they do not share a reflective path.
  `Level.Builder#legacyName` only exists from 4.1.0, which is what
  `"Worlds 4.0.x"` reports.
- **Everything is reflection, and it has to be.** 4.x ships as Java 25 bytecode
  while this library targets Java 21, so it cannot go on the compile classpath at
  all. No Gradle dependency is added for this module.

## Copies of a ready-made world (1.715.0)

For a world made once and played many times (a pregenerated UHC map, a
template arena): copy its folder, load the copy, throw the copy away.

```java
tasks.runAsync(() -> {
    Path folder = Worlds.copy(templateFolder, "uhc_12");          // blocking I/O, off-thread
    Worlds.load(plugin, Key.key("myplugin", "uhc_12"), "uhc_12")
            .thenAccept(world -> { if (world != null) startMatch(world); });
});
// at the end, with every player moved out:
Worlds.discard(plugin, world);
```

- **Paper:** `WorldCreator` on the server thread, with the copy's own seed,
  generator and terrain. **Folia:** the Worlds plugin (3.x) reads the folder's
  `level.dat` and loads it under the given key and name; the template's own key
  stored in that file is replaced, so many copies of one template load side by
  side. Folia without Worlds: `load` logs and completes with `null`.
- **Not loaded again at the next start** on Folia (the level is marked
  disabled for Worlds); on Paper Bukkit never reloads a runtime world. A copy a
  crash left behind is just a folder: delete leftovers on start.
- **Nether and End copies** (1.716.0): a Paper world folder whose terrain sits
  under `DIM-1/` or `DIM1/` loads on Paper as that dimension.
- **Spawn chunks** follow the level's own `spawnChunkRadius` game rule: save the
  template with it at 0 and a copy loads without any.
- **`discard` vs `delete`:** `delete` lets Worlds put the deletion off until the
  server stops; `discard` unloads (no save) and deletes the folder before its
  future completes. Both refuse a world that still has players in it.
- **26.x (1.791.0).** Every world lives inside the main one, under
  `dimensions/minecraft/<name>` when `WorldCreator` made it; never build a
  world path from `getWorldContainer()`, ask `Worlds.folder(name)`. There is no
  `level.dat` or `DIM-1/` per world: `load` reads the level from
  `data/minecraft/world_gen_settings.dat`, loads it under `minecraft:<name>`,
  and takes a `_nether`/`_the_end` name suffix as the dimension. On Folia with
  Worlds 4.x `load` and `unload` still complete with `null`/`false`.

### Making the template: a seeded world (1.719.0)

`Worlds.create(plugin, key, name, seed, environment, generator)` creates a
vanilla-terrain world from a seed, with no spawn chunks kept and nothing that
loads it again on the next start: generate it, shape it, `unload(..., true)`,
then move its folder into your store.

- **Paper:** `WorldCreator` on the server thread. **Folia:** the Worlds plugin
  (3.x: `seed`, `levelStem`, `spawnChunkRadius 0`, `enabled false`); without it,
  or on a generation without those members (4.x), it logs and completes with
  `null`.
- `generator` is optional; a `ChunkGenerator` that delegates every stage to
  vanilla and only fixes the spawn point skips Paper's spawn search.
- The future completes wherever the creation finished: touch blocks through
  `Chunks.at` or `runAtLocation`.

## Two reflection constraints

Both were paid for with a real failure:

- **Classes load through the Worlds plugin's own classloader.** Paper gives each
  plugin its own, so a plain `Class.forName` reports "not installed" on a server
  that has it installed.
- **Members resolve with `MethodHandles.Lookup`, never `Class#getMethod`.**
  `getMethod` makes the JVM resolve the descriptor of *every* method on the
  class, and `WorldsProvider` declares
  `default GroupProvider groupProvider()` — a return type from the separate,
  optional PerWorlds plugin. On a server without PerWorlds, asking for an
  unrelated method throws `NoClassDefFoundError`. `findVirtual`/`findStatic`
  resolve only the one descriptor asked for.

## Threads

Every method is safe from any thread and none of them blocks. The futures
complete on whichever thread the Worlds plugin finishes on, so a caller that
then touches the game hops back first:

```java
Worlds.create(key, "arena_1").thenAccept(world -> {
    if (world != null) {
        tasks.runAtLocation(world.getSpawnLocation(), () -> setUpArena(world));
    }
});
```

## Reload

Nothing derived from the palette is cached here, so the module has no
`invalidateAll()` and is deliberately absent from `ExyliaLib.loadPalette`. What
it does remember is the detected backend, dropped by
`WorldsBackendDetector.reset()` — internal, for a reload flow that has to pick up
a Worlds plugin enabled after the first probe.

## The temporary world

`TemporaryWorld` (1.229.0) is the one throwaway world every plugin pastes its
arena copies into — PracticeCore's duel clones and Events' brackets and build
plots share it.

```java
TemporaryWorld.world(); // from onEnable: create it now, not on the first match

TemporaryWorld.reserve(width, depth).thenAccept(plot -> {
    if (plot == null) {
        return; // no world on this server: fall back to the original arena
    }
    schematics.paste(name, plot.origin(64));
});
```

- **Never kept.** Its folder is deleted when the library enables (load
  `STARTUP`, before any world loads, so a crash leaves nothing behind) and
  again when it disables. Folia cannot unload a world while stopping, so there
  it goes at the next start. Created on first use only.
- **Where it lives.** 1.21.x: `exylialib_temporary` beside the main world.
  26.x stores every world inside the main one by key:
  `<level-name>/dimensions/exylialib/temporary` when Worlds creates it (Folia),
  `<level-name>/dimensions/minecraft/exylialib_temporary` when `WorldCreator`
  does. All three are checked, and nothing else is ever deleted. Until 1.614.2
  only the 1.21.x path was, so on 26.x the world survived every restart and
  came back with every old arena copy in it.
- **Where a plot lands.** The world is cut into 64-block cells, searched ring by
  ring from the origin. A plot is chunk aligned and keeps an empty gap to its
  neighbours wider than the server's view distance, so no copy sees another.
  A cell is never handed out twice in one run: every plot lands on untouched
  void, and there is nothing to release or clear.
- **Rules.** Void, hard, PvP on, frozen at noon; no weather, mobs, fire spread,
  mob griefing, random ticks, phantoms, advancement or death announcements, or
  spawn area kept loaded (1.402.0).
- **It saves.** Like any world, though nothing in it is kept: on Paper's chunk
  system a world that never saves never unloads a chunk either, and until
  1.402.0 every chunk a plot or a visitor touched stayed in memory until the
  server stopped. What it writes goes with the folder.
- **Shared.** Other plugins use the same world. A listener that scopes itself
  to "the temporary world" scopes itself to everybody's arenas; scope to your
  own plots instead.
- Creation goes through Worlds on Folia and `WorldCreator` elsewhere.

## Reading a chunk (`Chunks`)

`Chunks.snapshot(tasks, world, chunkX, chunkZ)` (1.466.0) hands back a
`ChunkSnapshot` of one chunk, blocks only, without ever loading it on a server
thread. `world.getBlockAt(...).getType()` on an unloaded chunk loads it
synchronously, and on Folia a region waiting on that load is a region the
watchdog reports as not responding.

```java
Chunks.snapshot(tasks, world, x >> 4, z >> 4).thenAccept(chunk ->
        tasks.runAsync(() -> scan(chunk.getBlockType(x & 15, y, z & 15))));
```

- An unloaded chunk is loaded with `getChunkAtAsync`; the snapshot is taken on
  the thread that owns the chunk, which is where the future completes. A
  snapshot is immutable: scan a large area off that thread.
- Fails, never hangs, when the load fails or the chunk unloads again before it
  is read, three loads in a row.
- Only a server without `getChunkAtAsync` (plain Spigot) loads synchronously.
- Keeps nothing; reload not applicable.
- **The live chunk** (1.719.0): `Chunks.at(tasks, world, cx, cz, chunk -> ...)`
  runs the function on the chunk's owner with the chunk loaded (inline when
  the caller already is that owner and it is loaded) and completes with its
  result there. For edits, structures and entities; same load rules as above.

## The ground under a point (`Ground`)

`Ground.below(location)` (1.667.0) lowers or raises a copy of a point onto the top of the first solid block under it
(one block up, five down; `below(location, up, down)` for another range), slabs, farmland and paths at their real
height. Use it for anything placed near a player that should stand on the floor: a mob that walks in, frost, a
splash. Placed at the player's own height, it floats when they jump or fly. It reads blocks, so call it on the
thread that owns the point; off it, or in an unloaded chunk, it returns the point unchanged.

```java
Location from = Ground.below(player.getLocation().add(4, 0, 7));
```

## Nether portals between plugin worlds on Folia (`Portals`, 1.723.0)

Folia only links a Nether portal between worlds it knows as a pair: in a world loaded at runtime (a Worlds-plugin
copy, a minigame map) a player can stand in a portal forever, and no `PlayerPortalEvent` fires. The Worlds plugin's
own Folia portal listener cancels every Nether portal enter at HIGH and only follows the links set in Worlds;
`Portals` reads the enter at LOWEST, before that.
`Portals.link(plugin, router)` fills that in:

```java
Portals.link(this, (player, portal) -> {
    if (!portal.getWorld().equals(matchOverworld)) return null;       // not ours, or refused: left alone
    return new Location(matchNether, portal.getX() / 8, portal.getY(), portal.getZ() / 8);
});
```

- The router runs on the player's thread once the vanilla wait is over (4 s in survival, at once in creative;
  spectators never travel), once per stay in a portal. `null` leaves the player where they are.
- The nearest Nether portal within 16 blocks (Nether) or 32 blocks (elsewhere) of the returned spot is used; with
  none, a 2×3 obsidian-framed portal with a ledge either side is built there, on the first floor within 16 blocks
  below, inside one chunk so one region owns every block. Searching reads chunk snapshots off-thread.
- The move goes through `Teleports` (no countdown). The player has to step out of the exit portal before it takes
  them back. `Router#arrived(player)` runs on their thread after the landing (refresh what a world change refreshes:
  Folia fires no `PlayerChangedWorldEvent`).
- On Paper `link` registers nothing: Paper fires `PlayerPortalEvent` for these worlds; keep `setTo(...)` and
  `setCanCreatePortal(true)` there.

## End portals into plugin End worlds (`Portals.linkEnd`, 1.757.0)

A minigame that copies an End (a Manhunt, a speedrun) needs its overworld's End portal to lead into *its* End, and
the End's exit portal back out. Folia moves nobody through an End portal of a world loaded at runtime, and Paper
sends them to the server's main End. `linkEnd` works on both:

```java
Portals.linkEnd(this, (player, portal) -> {
    Hunt hunt = hunts.byWorld(portal.getWorld());
    if (hunt == null) return null;                                           // not ours: left to the server
    if (portal.getWorld().equals(hunt.end())) return hunt.exitFor(player);  // the exit portal
    return new Location(hunt.end(), 100.5, 49, 0.5, 90, 0);                  // vanilla's arrival spot
});
```

- End portals move at once, as in vanilla. On Folia through `EntityPortalEnterEvent` (once per stay in the portal),
  on Paper by cancelling the `PlayerPortalEvent` (cause `END_PORTAL`) the router claims.
- A target in an End world gets vanilla's platform first: obsidian 5×5 under the spot and three blocks of air above,
  each chunk written on its own region. The move goes through `Teleports`; `Router#arrived` runs after the landing.
- A copied End keeps its dragon fight: the server scans it once a player is near the island, and the dragon
  spawns (measured on Paper and Folia, ExyliaManhuntCore M0).

## Match worlds: templates made in the background (`MatchWorlds`, 1.757.0)

Fresh vanilla worlds for every match, without generating anything while players wait. A factory turns seeds into
templates in the background, and a pool hands each match its own copy (every dimension the template holds), loaded
in about a second and thrown away afterwards. Lifted from ExyliaUhcCore's map factory.

```java
MatchWorlds worlds = MatchWorlds.of(plugin)
        .names("mh_", "mhfactory_")                    // copies mh_1, mh_1_nether, mh_1_the_end
        .store(localFolder, sharedFolder, produceShared)  // optional: a folder the network shares
        .server(() -> serverId)                         // names this server's legacy use count file
        .diskBudget(5L << 30)                           // stop making templates past 5 GB
        .kind(MatchWorlds.Kind.of("classic")
                .dimension(World.Environment.NORMAL, 384)
                .dimension(World.Environment.NETHER, 160)
                .dimension(World.Environment.THE_END, 192)
                .target(2).warm(0).maxUses(10).format(1)
                .recipe(new MyRecipe()))
        .start();

worlds.acquire("classic", "hunt", null).thenAccept(copy -> {
    World overworld = copy.world(World.Environment.NORMAL);
    ...
});
worlds.release(copy);   // after the match, with nobody left in it
worlds.stop();          // on disable
```

**Making a template.** Every 30 seconds the factory checks each kind: below its `target` (and under the disk
budget), it makes one. Each dimension is created from the seed with a fixed spawn (no spawn search on the main
thread) and handed to `Recipe#check`, which may read structures and biomes without generating anything; a rejection
throws every dimension away and tries the next seed (`attempts`), unless the seed is `curated`. Then, one dimension
at a time: `Pregeneration` (radius plus `margin`, pace halving while ticks are slow, `Recipe#shape` for each chunk),
`Recipe#finish` (paste, measure, fill `Build#data()`), save without a long tick (`close`), move into the template.
`Recipe#files` adds files, and the template is published atomically into the local or shared folder.

**The pool.** `acquire` takes a warm copy or copies the least used template (never the one the same `requester` got
last time, when another exists), reserves one of its uses before handing the copy out and retires the template at
`maxUses`; the factory replaces it. A use is reserved with `WorldTemplates#reserveUse` (1.793.0): one empty
`uses-<n>.claim` file per use, created exclusively, so servers sharing the folder never both take the last use; the
loser throws its copy away and takes another template. A plugin with its own pool calls `reserveUse` before it hands
a copy out (`recordUse`, which counted afterwards, is deprecated). `warm(n)` keeps copies loaded in advance; `ahead(kind -> n)` adds more for matches about
to start. `available(kind)` says whether one can be handed out now; `status()` and `progress()` feed an admin line
or a "preparing worlds" bar.

**Files.** A template is a folder with `world/`, `nether/` and `the_end/` and its `template.yml`: `id`, `kind`,
`seed`, `format`, `bytes`, `score`, `radius`/`nether-radius`/`end-radius`, `timings` and the plugin's own keys from
`Build#data()`, read back through `WorldTemplate#data()`. Raising a kind's `format` retires its older templates.
Copies and half-made templates a crash left behind are deleted on the next start.

**Alone.** `MatchWorlds.createSeeded`, `Pregeneration.start` and `MatchWorlds.close` serve a plugin with its own
pipeline; `WorldTemplates` is the folder store (staging, atomic publish, read locks, per-server use counts).

On Folia the factory needs the Worlds plugin (`MatchWorlds.supported()`).

## Source and tests

- Public: `util/world/Worlds.java`, `util/world/TemporaryWorld.java`, `util/world/Chunks.java`, `util/world/Ground.java`,
  `util/world/Portals.java`, `util/world/match/` (`MatchWorlds`, `Pregeneration`, `WorldTemplate`, `WorldTemplates`).
- Internal: `util/world/internal/` (`WorldsBackend`, `WorldsBackendDetector`,
  `WorldsReflection`, `Worlds3Backend`, `Worlds4Backend`, `PlotGrid`).
- Tests: `src/test/java/net/exylia/lib/util/world/WorldsTest.java` — the
  degradation contract, which is the path every server without Worlds takes,
  and `copy` leaving the lock and uid behind.
  `ChunksTest.java` — a loaded chunk is read as is, an unloaded one only
  asynchronously, and a load that fails or never sticks fails the future.
  `PlotGridTest.java` — plots never overlap, keep their gap and stay compact.
