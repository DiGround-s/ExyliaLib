# Terrain

Building a playable map out of a vanilla world: judging seeds by their biomes before anything is generated, a
coarse height grid of the surface read once, and level pads cut into the land with a rim that blends back into it.
Lifted from ExyliaUhcCore's map factory; used by UHC templates and HCF worlds.

Package `net.exylia.lib.terrain` (since 1.759.0). Pregeneration of the square itself is `Pregeneration`, in the
match worlds module (`net.exylia.lib.util.world.match`, 1.757.0, see [World](world.md)): its per-chunk step is where a
`HeightGrid` is recorded.

## Judging a seed (`BiomeSurvey`)

```java
World world = ...;                       // created with the seed, nothing generated yet
BiomeSurvey survey = BiomeSurvey.of(world, 0, 0, 1500, 32);
boolean usable = survey.share(BiomeSurvey.OCEAN) < 0.25
        && !survey.any(BiomeSurvey.OCEAN, 100)                 // no sea at the centre
        && survey.biomes(BiomeSurvey.OCEAN.negate()).size() >= 5;
```

- Reads the world's vanilla biome provider, which answers from the seed alone: **no chunk is generated or loaded**.
  Safe from any thread; run it async when the square is large (`radius / step` squared lookups).
- Samples every `step` blocks at `SAMPLE_Y` (90), above lowland ground and inside mountains' own surface biomes, so
  cave biomes under a mountain do not read as the surface.
- Biomes are keys without namespace (`plains`, `deep_ocean`); `BiomeSurvey.key(Biome)` works on 1.21.1 and 1.21.4.
- `share(predicate)`: fraction of samples; `any(predicate, distance)`: any sample that close to the centre (round);
  `biomes(predicate)`: the distinct keys. `of(Lookup, ...)` surveys any other source (a fake in tests).
- The policy (what share of ocean is too much, which biomes are banned) stays in the plugin.

## The height grid (`HeightGrid`)

```java
HeightGrid grid = new HeightGrid(1000);  // square -1000..1000 around 0,0, one sample every 4 blocks
Pregeneration.start(plugin, tasks, world, 1000, Pregeneration.Settings.DEFAULTS, chunk -> {
    grid.record(chunk.getChunkSnapshot(), world.getMinHeight());
    return CompletableFuture.completedFuture(null);
}).future().thenRun(() -> {
    int y = grid.flat(300, -200, 12, 3);                     // MIN_VALUE unless flat, dry and safe
    List<int[]> spawns = grid.spots(random, 40, 64, 100, 900); // {x, feetY, z}
});
```

- Each sample keeps the ground height, the map colour seen from above and a kind: `SAFE`, `WATER`, `UNSAFE` (lava,
  magma, cactus, powder snow, dripstone, campfire) or `UNKNOWN` (not recorded). Ground is what a player stands on:
  leaves, logs and plants are looked through; `HeightGrid.ground`, `isGround`, `kindOf` and `colour` expose the same
  rules for a plugin that reads columns itself and calls `set`.
- `record` reads only the snapshot; chunks recorded from several regions touch distinct cells. Read once every chunk
  is in.
- `groundAt`, `kindAt`, `flat` (median when flat), `median` (median whatever the shape, water included: the level for
  a pad), `spots` (random flat safe spots, spaced, inside a ring), `block` (mark a pasted footprint unsafe).
- `write`/`read` keep heights and kinds in a small gzipped file so spots can be found later without the world;
  `writePreview` draws a top-down PNG shaded like a vanilla map.
- Memory: about 7 bytes a sample, 1.75 MB for a 2000×2000 map.

## Level pads (`Pad`)

```java
int y = grid.median(0, 0, 60);
Pad.square(0, 0, 60, 24, y).apply(tasks, world).thenRun(() -> pasteSpawn(world, y));
```

- Within `radius` the ground becomes `y`: hills cut, trees and plants on it cleared, holes and water filled. The
  next `blend` blocks ease (smoothstep) from `y` back to the natural ground; trees there are kept unless the ring cuts
  under them. `Pad.round` or `Pad.square`; `target(x, z, natural)` is the pure height rule.
- Each column keeps its own surface (grass stays grass with dirt under it, sand over sandstone); a column whose ground
  was water, lava or a thin block gets grass. Blocks are set without physics.
- `apply` shapes one chunk a tick, each on the thread that owns it, loaded with `getChunkAtAsync` (`Chunks.at`).
  Callable from any thread. The future completes when every chunk in reach is done, exceptionally on the first chunk
  that failed; cancelling it stops after the chunk in hand.

## Reload

Keeps nothing derived from the palette or config; reload not applicable.
