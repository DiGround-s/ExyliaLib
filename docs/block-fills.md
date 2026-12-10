# Block fills

Writing many blocks without a stall: a mine refill, a collar around a mine, a floor. *Since 1.748.0.*
Entry point: `net.exylia.lib.block.fill.BlockFills`.

```java
Composition ores = Composition.builder().add(Material.STONE, 70).add(Material.COAL_ORE, 30).build();
FillBox box = FillBox.of(x1, y1, z1, x2, y2, z2);

BlockFills.of(plugin).box(world, box)
        .source(ores.roll(seed))   // or .block(data), or any schematic `BlockSource` (x, y, z) -> data or null
        .only(mined)               // optional: just these positions, numbered by box.index(x, y, z)
        .start()
        .thenAccept(result -> debug.log(result.written() + " blocks in " + result.nanos() / 1e6 + " ms"));
```

- The blocks are worked out off the server threads, grouped by chunk, and each chunk is written on the thread that owns it (its region thread on Folia) with physics off.
- Writes share a budget of 2.5 ms every 50 ms per server thread across every fill on that thread (pastes keep their own): about 50,000 blocks a second per thread. Fills in different Folia regions run in parallel.
- Unloaded chunks are loaded asynchronously and held by a plugin ticket while written.
- `Composition.roll(seed)` hashes the seed with the position, so a seed always gives the same blocks, any thread can roll any part, and nothing is kept per position. `shares()` reads the weights back as shares.
- A `BitSet` over the box (`FillBox.index`: x fastest, then z, then y) restricts a fill to some positions: a mine refilled after 200 breaks writes 200 blocks.
