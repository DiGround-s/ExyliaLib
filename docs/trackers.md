# Trackers (1.757.0)

A compass that points at a player across dimensions: a manhunt tracker, a bounty compass, a UHC tracker scenario.

```java
Trackers.Tracker tracker = Trackers.of(plugin)
        .bands(64, 192, 512)                                   // CLOSE, NEAR, FAR bounds; then VERY_FAR
        .namer(reading -> text.compassName(reading));          // the item name, set only when it changes
tracker.track(hunter, () -> hunt.aliveRunners(), Trackers.Rule.LIVE);   // LIVE, CLICK or PULSE (pulse(30))
tracker.give(hunter);                                          // again after every respawn
Trackers.Reading reading = tracker.reading(hunter.getUniqueId());       // target, band, distance, where, jammed
tracker.jam(hunter.getUniqueId(), 20_000);                     // the needle spins for 20 s
```

- **Overworld** (any `NORMAL` world): the needle follows the player's compass target, one small packet with no item
  change, sent when the point moved more than two blocks.
- **Nether and End:** a lodestone compass, rewritten only while held and only when the point moved more than two
  blocks.
- **Another world:** the compass points where the target was last seen in the holder's world (the portal they took),
  and the reading's band is `ELSEWHERE` with `where()` naming the world they are in.
- Left click cycles the candidates; under `CLICK` right click updates it. The compass cannot be dropped, put in a
  container or dropped on death (give it back after the respawn).
- Positions are read on each target's own thread once a second and compasses written on the holder's thread (safe on
  Folia). `clear(players)` forgets a finished match; `Trackers.release(plugin)` on disable.

Source: `tracker/Trackers.java`.
