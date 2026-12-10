# Eliminations

Timed or permanent exclusion of a player from one plugin's game: HCF deathbans,
LifeSteal eliminations, hardcore losses. Since 1.752.0.

Entry point: `net.exylia.lib.elimination.Eliminations`.

```java
PluginEliminations bans = Eliminations.of(plugin, NetworkGroups.scope(plugin, setting))
        .gate(PluginEliminations.Gate.ADMIT)   // REFUSE (default) kicks at login with screen(...)
        .screen(row -> Component.text("Deathbanned"))
        .bypass("myplugin.deathban.bypass");

bans.eliminate(uuid, name, Duration.ofHours(1), "Slain by Bob", "Bob"); // null length = permanent
bans.active(uuid);       // memory, any thread: the players on this server
bans.lookup(uuid);       // database, anyone, any server
bans.revive(uuid);
bans.all();              // every one still in force, for a staff list
bans.onEliminate(row -> ...);
bans.onRevive(row -> ...);   // also when a timed one runs out
```

| | |
| --- | --- |
| Table | `exylia_eliminations` in the plugin's database, `DataKind.PROGRESS`, `@Owner` on the player, so wipes and player resets cover it |
| Scope | the plugin name plus the scope given: two modes or network groups never share a ban |
| Login | read in `AsyncPlayerPreLoginEvent` with a 3 s budget; a database that does not answer lets the player in. Operators always pass |
| Gate | `REFUSE` disconnects with the screen; `ADMIT` lets them in and the plugin keeps them somewhere (a lounge, spectator) by reading `active` |
| Expiry | a timed row that ran out is deleted on the next read and fires `onRevive` |
