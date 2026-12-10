# Network

Messages from a plugin to the same plugin on one other server, or on the
server a player is on, and the wait for players the proxy is sending here.

*Since 1.347.0.*

## What it is for

[Channels](redis.md#channels) tell *every* server that something happened.
A network game needs to talk to *one*: the server a challenged player is on,
the arena server a match is starting on. That is this module, on the same
channels, with the address in front of the payload and the receivers that
are not addressed dropping it.

Entry point: `net.exylia.lib.network.Network`.

```java
PluginNetwork network = Network.of(this);

network.on("duel-request", message -> Tasks.of(this).run(() ->
        showRequest(message.payload(), message.sender())));

network.send(targetId, "duel-request", requesterId + "|" + kit)
       .thenAccept(delivery -> {
           if (delivery == Delivery.NO_PLAYER) { /* not online anywhere */ }
       });
```

| Call | What it does |
| --- | --- |
| `Network.of(Plugin)` | The plugin's view. Cheap; the channels behind it are cached and closed with the plugin. |
| `send(String server, String channel, String payload)` | Delivers to this plugin's `on(channel)` handlers on that server. Returns `Delivery` at once; one Redis round trip on the calling thread, like `Channel.publish`. Server names are not case sensitive. |
| `send(UUID player, String channel, String payload)` | The same, on whichever server the player is on. Here: at once. Elsewhere: `Proxy.find` first, then the send; completes on the Redis subscriber thread, never exceptionally. |
| `sendLarge(String server, String channel, String payload)` | `send` for a payload too big for one pub/sub message (a schematic). Since 1.786.0. The payload goes to a Redis key that expires after 5 minutes and only the key is published; the addressed server takes it (reads and deletes) before its `on` handlers run, so the same handlers receive the full payload. At most `PluginNetwork.MAX_LARGE` (64 Mi characters), `IllegalArgumentException` above. Two Redis round trips on the calling thread: async only. To this server: delivered here directly. Without Redis keys (`cross-server: database`): sent inline like `send`. A key that expired before it was read is dropped with a warning. |
| `on(String channel, Consumer<Message> handler)` | Handlers for messages addressed to this server. Subscriber thread, never the main one: `Tasks` before touching Bukkit. `Message.sender()` is the sending server, the address to answer to. Returns a `Channel.Subscription`. |
| `awaitArrival(Collection<UUID> players, Duration timeout)` | Completes with an `Arrival(arrived, missing)` once every player is online here, or when the timeout passes with whoever is. Players already here count at once. Checked every five ticks off the main thread. |
| `serverId()` | This server's name as the proxy addresses it (the `server-id` otherwise). |

`Delivery`:

| Value | Meaning |
| --- | --- |
| `SENT` | Published, or delivered here when the target is this server. Pub/sub has no receipt: it left, nobody promised to read it. |
| `NO_NETWORK` | The target is another server and nothing reaches it: no Redis, or (for a player) no proxy bridge to say where they are. |
| `NO_PLAYER` | The bridge answered and the player is on no server. |

## Contracts

- **Scoped by plugin and channel**, like channels: ExyliaDuels on the lobby
  talks to ExyliaDuels on the arena server and to nothing else.
- **Single server works.** Without Redis a send to this server is delivered
  here; a send anywhere else is `NO_NETWORK`, never a silent drop.
- **Events, not state.** A server that was restarting misses the message.
  What has to be *known* afterwards (a match result, an Elo) goes to a
  repository; the message only says "go and look".
- **An `awaitArrival` belongs to the plugin's tasks**: a plugin that disables
  leaves it uncompleted. A player who arrived and left again before it ends is
  missing.
- Nothing to close by hand; reload: not applicable.

## A match on another server

What a network duel needs, as three sends and two library calls. No new
proxy module: moving players is the [teleport module](teleport.md)'s.

**1. The request.** The lobby addresses the challenged player wherever they are;
their server shows the clickable request and answers to the sender.

```java
network.send(target, "request", requester + "|" + kit);              // lobby-1
network.on("request", m -> tasks.run(() -> prompt(m)));              // lobby-2
network.send(m.sender(), "accepted", requester + "|" + target);      // lobby-2, on accept
```

**2. The match.** Whoever accepted picks the arena server, tells it who is
coming and from where *first*, then sends them. The arena waits for both.

```java
// lobby-1
network.send("arena-1", "match", matchId + "|" + a + "|" + homeA + "|" + b + "|" + homeB);
teleports.toServer(playerA, "arena-1");
network.send(b, "go", "arena-1");   // b's server runs teleports.toServer(b, "arena-1")

// arena-1
network.on("match", m -> network.awaitArrival(List.of(a, b), Duration.ofSeconds(20))
        .thenAccept(arrival -> tasks.run(() -> {
            if (arrival.complete()) startMatch(...);        // Stays, kit, arena teleport
            else cancelAndSendHome(arrival.arrived());
        })));
```

The message is published before the `connect`, and the arrival counts
players already here, so it does not matter which lands first.
`toServer` rather than `to(player, ExyliaLocation)`: the arena server places
them itself once they are all there, through `Teleports` as always.

**3. Home.** The arena kept each player's home from the match message.

```java
teleports.toServer(player, home);
```

Inventory on the arena server is that server's own; a plugin that dresses
players there keeps them in a [stay](stays.md) on the arena server and
releases it with `leaveHere` before sending them home.

## Instances: one plugin on several servers as a pool

*Since 1.383.0.* Several servers running the same game (every RandomKits
server of a group) publish their head count on a heartbeat and send each new
player to the best one. Entry point `Instances.of(plugin, group)`, one per
plugin and group, made once in `onEnable`.

```java
PluginInstances instances = Instances.of(this, "randomkits")
        .publish(() -> Instances.status(!routerOnly,
                new Instance.Load(game.playing(), 80),               // total, soft cap (0 = none)
                Map.of("castle", new Instance.Load(game.count("castle"), 40))))
        .onArrival((player, note) -> game.join(player, note));    // their thread, after the join

Optional<Instance> best = instances.pick(Instances.Mode.FILL_FIRST, "castle");
best.filter(found -> !instances.isThisServer(found.server()))
    .ifPresent(found -> instances.handover(player, found.server(), "castle"));
```

| Call | What it does |
| --- | --- |
| `publish(Supplier<Status>)` | Sends this server's `Status(accepting, total, parts)` every period (2 s) on an async timer, and stops with the plugin. The supplier reads memory: it runs off the main thread, and on every read of the pool for this server's own entry. |
| `period(Duration)` | The heartbeat period, at least 1 s; an instance is forgotten 3 periods after its last heartbeat. Same value on every server of a group. |
| `instances()` | Every live instance: this server's own first, read from its supplier now, then each other one heard within 3 periods. A map read, safe from any thread and from a menu's supplier. |
| `pick(Mode, part)` | The best instance for one more player, `Instances.pick` over `instances()` with this server preferred on a tie. |
| `players(part)` | Players in one part (or in total for `null`) across the group. |
| `handover(player, server, note)` | Sends the note to that server, then `toServer`; a move that fails withdraws the note there (1.383.1), so a normal join within the wait is not taken for the arrival. To this server: no move, the arrival runs here. `CROSS_SERVER_UNAVAILABLE` when no Redis carries the note. |
| `onArrival(BiConsumer<Player, String>)` | Runs for a player handed over here once they are online (up to 30 s), on their thread, with the note. |
| `expected(UUID)` | The note of a player on their way here, for a join listener that would otherwise place them itself. |
| `stop()` | Stops publishing and tells the group at once, so nobody is sent to a server that is shutting down. From `onDisable`. |

`Instances.pick(instances, mode, part, preferred, now, maxAge)` is the pure
choice: instances seen within `maxAge`, `accepting`, with room under their
total cap and, when a part is named, having that part with room under its
cap. `LEAST_PLAYERS` takes the emptiest, `FILL_FIRST` the fullest (players of
the part when one is named). Ties: `preferred`, then the higher TPS, then the
name.

Contracts:

- **Heartbeats are stamped with the receiver's clock**, so clock skew between
  servers never makes one look stale or immortal.
- **No Redis, no pool**: the heartbeat stays on this server and `instances()`
  is this server alone, so `pick` answers this server or nothing.
- **The note travels before the move**, like a match: the arriving server
  knows why they came before they join. A failed move sends `!<uuid>|<note>`
  after it, which drops that note (1.383.1); older servers ignore the line.
- **Nothing is carried but the note.** Inventories, stays and snapshots stay
  with their server: a plugin that keeps players in [stays](stays.md) hands
  over only players it is not keeping, and recovers with `recoverLocal`.
  Player data stored as deltas under `RowLocks` should be saved before the
  handover, so the arriving server reads it current.

## Seats: a lobby sends a group to a match with held seats (since 1.785.0)

The protocol every lobby-and-game-server core needs, on top of `Instances`:
the lobby picks the server whose forming match of the mode is fullest, asks it
to hold the group's seats, waits up to five seconds for the yes, then moves
everyone through the proxy; the game server holds the seats, waits for the
group with `awaitArrival` and hands the plugin whoever arrived.

```java
PluginInstances pool = Instances.of(plugin, "skywars").publish(this::status);
Seats seats = Seats.of(plugin, pool, this::seatSettings, () -> messages.get().network())
        .onReserve(reservation -> {                   // game side, global thread
            Match held = matches.reserve(reservation.mode(), reservation.players().size());
            if (held == null) return null;            // refused: the lobby tells the group
            return here -> {                          // once the wait ends, global thread
                matches.unreserve(held, reservation.players().size());
                if (!here.isEmpty()) matches.place(here, reservation.mode(), held);
            };
        });

// status(): per mode, the forming queue (queued plus held seats) against the mode's max
parts.put(Seats.queue(mode.id()), new Instance.Load(matches.queued(mode.id()), mode.maxPlayers()));

// lobby side, /skywars join
if (seats.route(leader, mode.id(), mode.name(), group, null)) return;  // handled: sent, or told why
matches.join(group, mode);                                             // plays here
```

- `SeatSettings(lobby, game, returnHome, arrivalWait)` is the server's role;
  the plugin keeps it in its own `network.yml`, worded for its game, and passes
  a supplier so a reload applies. `SeatMessages` holds the four lobby lines
  (`sending`, `noServer`, `failed`, `busy`), embedded in the plugin's messages.
- `route` returns `false` when the group plays here: not a lobby, this server
  is the best choice, or no other server is known. A second `route` for a
  leader already being placed is refused with `busy`.
- `Seats.pick` (pure): the fullest forming queue that still fits the whole
  group; else the emptiest accepting server with room; ties by TPS, then name.
- The `Reservation` carries an optional `note` (a role preference); it may not
  contain `|`.
- `expecting(uuid)` tells a join listener not to move a player who is on their
  way to a match; `sendHome(player)` returns them to the lobby that sent them
  when `returnHome` is on. Both forget a player who quits.
- Channels: `seats:reserve` and `seats:reserved` on the plugin's network.

Generalised from the `network/` packages of SkyWarsCore, UhcCore and
ManhuntCore. Test: `network/SeatsTest`.

## Groups: which servers share what (since 1.576.0)

A network is rarely one game: two survivals share their money and their
auction house, a boxpvp server keeps its own, the lobby has neither. Each
server says its group once, in ExyliaLib's `config.yml`:

```yaml
network-group: survival   # empty: no group
```

Every plugin reads it through `net.exylia.lib.network.NetworkGroups`, and
offers, per thing it keeps, the same four words:

| Setting | Means |
| --- | --- |
| `default` (or blank) | this server's group; every server when it has none |
| `global` | every server on the database |
| `server` | this server alone, by its `server-id` |
| any other name | that group, whatever this server's own is |

| Call | What it does |
| --- | --- |
| `NetworkGroups.current()` | This server's group as a scope, `""` when none. An unusable name is reported once and read as none. |
| `NetworkGroups.hasGroup()` | Whether it has one. |
| `NetworkGroups.scope(plugin, setting)` | The database scope a setting names, for `repository(type, scope)`; `""` is the shared tables. Never throws. |
| `NetworkGroups.matches(plugin, list)` | Whether this server is one of a list of groups and `server-id`s; empty is every server. For "this exists only on survival and boxpvp". |

Names compare the way [database scopes](database.md) do: lower case, `-` is
`_`, letters, digits and `_`, at most 24. A plugin never adds a group setting
of its own for the server: it reads this one, so one line in one file moves a
server between groups for every plugin. Data written under one group stays
there when a server changes group.

### Layers: one server, several games (since 1.774.0)

A server that switches between games on the same group (HCF and Kitmap) keeps
each game's data apart with a **layer**. While one is set, `current()` is the
group with the layer after it (`hcf` + `kitmap` → `hcf_kitmap`; a server with
no group uses the layer alone), so every `default` and `server` scope, and
every plugin that keys rows by its group (ExyliaEconomy's group currencies),
follows it without knowing it exists. A group named on purpose (`hcf`) and
`global` are never layered: that is how a plugin shares across games.

| Call | What it does |
| --- | --- |
| `NetworkGroups.layer()` | The layer this run started with, `""` when none. |
| `NetworkGroups.group()` | The group as configured, without the layer: for telling servers apart (`matches`, heartbeats), never for storage. |
| `NetworkGroups.setLayer(owner, name, plainTablesOf)` | Writes `plugins/ExyliaLib/layer.yml` for the **next** start and says whether it differs from this one. The caller restarts. Names: letters, digits and `_`, at most 12; blank for none. |
| `NetworkGroups.layersPlainTables(plugin)` | Whether a plugin named in `plainTablesOf` keeps even its unscoped tables under the layer: its `repository(type)` becomes `repository(type, current())`. For plugins that keep season data unscoped (ExyliaClans' clans). |

- **Read once, at start**, before any plugin opens a table, and logged. Nothing
  moves mid-run: a change needs a restart, or rows would split between two
  scopes.
- **A layer's tables start empty.** `repository(type, scope, true)` does not
  copy plain rows into a layered table: one game's data never shows in another.
- **Data stays where it is.** Removing the layer (blank) finds the unlayered
  tables exactly as they were; ExyliaHCFCore runs its first mode unlayered and
  every other mode in a layer, so nothing written before layers existed moves.
- Scopes are at most 24 characters: a long group is shortened with a hash so
  the layer always fits.

### Status lines for hubs (since 1.774.0)

`NetworkStatus.publish(plugin, key, text, ttl)` stores one line about this
server in Redis (`<key-prefix>:status:<key>`) until `ttl` runs out; any server
with ExyliaLib shows it as `%network_status_<key>%`, read from memory and
refreshed in the background at most every 5 s. A server that stops publishing
fades to empty. Without Redis the line is seen only where it was published.

## Server names are unique (since 1.581.0)

Ownership on a network is by `server-id`. Off H2, every server writes its row
to `exylia_servers` (id, process, group, last seen) once a minute. A server
that finds another live process under its own name logs a severe error, and
the setup refuses a name a running server uses. When a server is renamed, the
setup keeps the old name in `redis.previous-ids`.

## What a network needs configured

- `database.redis.enabled: true` in the consumer's `database.yml`, the same
  Redis and `key-prefix` on every server, and a different `server-id` on each.
- [ExyliaProxyUtils](proxy.md) on the proxy for sending to a *player* and for
  `toServer` to report whether the proxy moved them, with **server names on the
  proxy equal to the backends' `server-id`s** (the address messages and moves
  share).

## Where the code lives

| | |
| --- | --- |
| Public | `network/Network`, `PluginNetwork`, `Delivery`, `Arrival`, `Instances`, `PluginInstances`, `Instance`, `Seats`, `SeatSettings`, `SeatMessages`, `Reservation` |
| Transport | `redis/Channels`, channel `net:<name>` per plugin, frame `<target server>` + pipe + payload |
| Transport (instances) | channel `instances:<group>` for heartbeats (tab-separated lines), network channel `instances-arrive:<group>` for notes |
| Tests | `network/NetworkTest` — addressing, case, payload pipes, no Redis, no bridge, the arrival split; `network/InstancesTest` — picking per mode, caps, parts, staleness and ties, the heartbeat wire form; `network/InstanceNoteTest` — notes and their withdrawal; `network/SeatsTest` — picking a server for a group, the reservation wire form, holding seats and handing over arrivals |
