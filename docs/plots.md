# Plots

Worlds of plots, one per player: private mines, islands, bases. *Since 1.748.0.*
Entry point: `net.exylia.lib.plot.Plots`.

```java
Plots.define(plugin, "mines")
        .world("exylia_mines")
        .pitch(1024)                                   // blocks between plot centres, a multiple of 512
        .pool(16, plot -> themes.paste(plot))          // prepared ahead for new owners
        .onActive(plot -> mines.open(plot))            // somebody entered an empty plot (plot's region thread)
        .onDormant(plot -> mines.close(plot))          // empty for 60 s
        .onReleased(plot -> data.forget(plot))
        .start()
        .thenAccept(world -> this.plots = world);

plots.claim(owner).thenAccept(plot -> {                // theirs, a pool plot, or one prepared now
    if (plots.needsRebuild(plot)) rebuild(plot).thenRun(() -> plots.markBuilt(plot));
});
```

## Layout

- A plot's centre is the centre of one region file (`r.X.Z.mca`), 256 blocks into its 512-block square. At the default pitch of 1,024 the other three region files of the square are never written, so Folia never merges two plots into one region and dropping a plot's contents is deleting one file.
- Plots are numbered along a square spiral from the origin (`PlotWorld.cell(index)` / `PlotWorld.index(x, z)`); a plot's place is a formula of its number, so nothing stores coordinates and two owners can never get the same spot. Released numbers are reused before the spiral grows. 10,000 plots fit within 50 cells of the origin.
- The world is void, peaceful, at noon, without mobs, weather, fire spread or spawn chunks, with view distance 8 and simulation distance 4 (`distances(view, simulation)`; Folia keeps distances server-wide). It is loaded through `Worlds.persistentVoid`, so Folia needs the Worlds plugin.

## States

| State | Meaning |
| --- | --- |
| `FREE` | never prepared, or released; prepared again before use |
| `PREPARING` | the preparer is running (a restart turns it back into `FREE`, or `ARCHIVED` for an owner's) |
| `POOL` | prepared, waiting for an owner |
| `OWNED` | an owner's, contents on disk |
| `ARCHIVED` | the owner was away longer than `archiveAfter` (45 days by default, zero never); `needsRebuild` answers true until `markBuilt` |

- **Pool.** Every two seconds, while the pool is short and the average tick time is under `poolMspt` (40 ms), one plot (`concurrentPreparations`) is prepared off the server threads by the `PlotPreparer`. A claim with an empty pool prepares one on the spot.
- **Presence.** Moves across chunk borders, teleports, world changes, joins and quits keep the occupants of each plot. The first one in makes the plot active (`onActive`); 60 s (`dormantAfter`) after the last one leaves it goes dormant (`onDormant`). `activate(plot)` makes it active ahead of a teleport.
- **Archive.** Checked every ten minutes. The region, entity and POI files of archived and released plots are deleted at the next start, before the world loads. On Folia the Worlds plugin loads the world before any plugin does, so the files stay there and the plot is simply rebuilt over.
- **Wipes.** A player reset (`/exylialib resetplayer`) releases the player's plot. The table is `exylia_plots` (`DataKind.WORLD`), scoped per server by default (`scope(...)` takes what `NetworkGroups.scope` reads).

Every plot of the world is one small row held in memory (tens of thousands cost a few megabytes); contents load only where somebody is.
