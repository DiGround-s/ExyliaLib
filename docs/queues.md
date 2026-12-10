# Queues (1.757.0)

Forming groups of players from a queue: a minimum and a maximum, a countdown that starts at the minimum and is cut
when the group is full, parties kept together, and a preference per entry (a role, a team) the plugin reads when it
forms. Built for ExyliaManhuntCore; meant for every core that forms matches (SkyWars, BedWars, UHC).

```java
Queues.Queue classic = Queues.of(plugin, "classic",
        () -> new Queues.Settings(2, 8, 30, 10),      // min, max, countdown, countdown when full
        formed -> hunts.start(formed));                 // global thread; its players left the queue
classic.ready(() -> worlds.available("classic"));      // hold at 0 while no world is ready

switch (classic.join(player, "runner")) {
    case JOINED, UPDATED -> ...;
    case NOT_LEADER -> ...;   // in a party and not its leader: only the leader queues the party
    case TOO_MANY -> ...;     // the party does not fit in one group
}
```

- A leader's join queues the party's online members as one entry; an entry is never split across groups. Entries that
  do not fit the group being formed keep their place for the next one.
- A player waits in one queue of a plugin at a time: joining another moves them (`Queues.queued(plugin, uuid)`).
  Leaving the server drops only that player from their entry.
- `seconds()` is the countdown (-1 when not counting), `waiting()`, `entries()`, `preference(uuid)` and `held()` feed
  screens; hand them over as lambdas so the menu keeps them live. `force()` forms now with whoever waits.
- The settings supplier is read every second, so a config reload applies. `Queues.release(plugin)` on disable.

Messages are the plugin's: the library sends none.

Source: `queue/Queues.java`. Tests: `QueuesTest` (countdown, cut when full, parties whole, one queue per player,
holding while not ready).
