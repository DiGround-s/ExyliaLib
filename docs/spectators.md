# Spectators (1.763.0)

Spectators watching a game: a player knocked out of a hunt, or an outside viewer. The game says who can be watched;
the library keeps the viewer in spectator mode, follows a subject and, with the auto-director, cuts to the best moment.

```java
Spectators.Watchers watchers = Spectators.of(plugin).hold(Duration.ofSeconds(6));
watchers.watch(viewer, () -> hunt.alivePlayers());    // spectator mode, first person, read every second
watchers.mode(viewer, Spectators.Mode.THIRD_PERSON);  // FIRST_PERSON, THIRD_PERSON or FREE
watchers.next(viewer);                                // previous(viewer), follow(viewer, uuid)
watchers.auto(viewer, true);                          // the auto-director picks the subject

watchers.moment(runner, 50, Duration.ofSeconds(8));   // the game reports: fight 50, portal 40, dragon 80...

watchers.watching(viewer.getUniqueId());              // Optional<UUID>; viewers(), isWatching(uuid), mode(uuid)
watchers.unwatch(viewer);                             // the game restores mode and place (PluginStays.leave)
```

- **Subjects** are the supplier's players that are online and alive, in its order. When the subject dies, logs out
  or leaves the list, the viewer moves to the one after it, or stays free when none is left.
- **First person** rides the subject's camera. A subject in another world or more than 48 blocks away is reached
  first through `Teleports` (`warmup(0)`), then the camera is set two ticks later.
- **Third person** is a free camera 4 blocks behind and 2 above the subject, looking at them, put back only when it
  drifts more than 6 blocks away. **Free** follows nobody.
- **Sneak:** vanilla leaves the spectator camera on shift. In first person the exit is refused while the viewer
  sneaks and the subject is alive (`PlayerStopSpectatingEntityEvent`), so sneaking does nothing; changing subject is
  the game's buttons (`next`/`previous`). Every second the camera is put back anyway if anything slipped.
- **Auto-director:** once a second the subject with the best live moment wins. A cut happens only when it scores
  more than the current subject, and the current one has been held at least `hold` (6 s), unless the new score is at
  least double the current one (a subject with no moment scores 0, so any moment beats it at once). Ties keep the
  current subject; with no moments at all nothing changes. A weaker moment never replaces a live stronger one of the
  same subject. A manual `next`/`follow` restarts the hold.
- `unwatch` only clears the camera: game mode and location stay the game's job.

**Folia:** the director decides on the global thread and schedules each change on the viewer's thread; the subject's
position is a snapshot read, never written. Work per second is O(viewers). `Spectators.release(plugin)` on disable.

Source: `spectate/Spectators.java`, choosing logic in `spectate/Director.java`.
