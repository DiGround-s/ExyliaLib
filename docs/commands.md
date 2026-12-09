# Commands — `ExyliaLamp` (since 1.730.0)

Every Exylia command is a Lamp command built from `command.lamp.ExyliaLamp`. It is
`BukkitLamp.builder(plugin)` with the arguments fixed: players read the way the
server names them, ids are suggested and checked, and every suggestion is cut
down to what is being typed.

```java
Lamp<BukkitCommandActor> lamp = ExyliaLamp.of(plugin)
        .ids("species", () -> catalogue.ids())        // @Ids("species") String species
        .ids("pet", sender -> ownedPets(sender))      // per sender
        .suggest("source", sender -> importers())     // suggested, not checked
        .configure(builder -> builder.dependency(Core.class, core))   // anything else Lamp's builder takes
        .build();
lamp.register(new PetsCommand(core), new PetsAdminCommand(core));
```

## One step first: Lamp comes from ExyliaLib

`ExyliaLamp` hands Lamp objects to the plugin, so both must use **one** copy of
Lamp. Remove every `io.github.revxrsal` line from the plugin's `libraries:`
(`src/main/resources/plugin.yml` **and** the Lukittu loader's
`src/loader/resources/plugin.yml`), and keep Lamp `compileOnly` in Gradle
(`lamp.common`, `lamp.bukkit`, `lamp.brigadier`, all `4.0.0-rc.17`). Paper then
finds Lamp in ExyliaLib's `libraries:` (its plugin class loaders look into each
other's libraries), the same way ExyliaPets, Clicker, Jobs and Spawners already
load it.

A plugin that still declares its own Lamp and calls `ExyliaLamp` fails with
`LinkageError: loader constraint violation` on enable. Until a plugin is
migrated it keeps `BukkitLamp.builder` and its copied `PlayerArguments`; both
keep working.

## What each argument type does

| Parameter | Suggests | Accepts | Refuses with |
| --- | --- | --- | --- |
| `Player` | players online here the sender can see | exact name in any casing (`*Bedrock`, `.Bedrock` included) or UUID | `players.not-here` when the network knows them, else `players.not-found` |
| `OfflinePlayer` | this server's and the network's players | anyone the directory knows, from memory (never Mojang) | `players.not-found` |
| `ExyliaPlayer` | same | same | `players.not-found` |
| `PlayerTarget` | same | any word; the handler resolves it (`target.then(sender, ...)`) | — |
| `@Ids("x") String` | the set, filtered | a member, in any casing; the handler gets the set's spelling | `arguments.unknown` + `arguments.did-you-mean` |
| `String` (one word) | what `@Suggest`/`@SuggestWith` give | anything up to the next space, or a quoted string | — |
| `String` (last, greedy) | same | the rest of the line | — |
| `Entity`, `EntitySelector<T>` | Lamp's own: vanilla selectors | selectors | Lamp's |

No player argument accepts or suggests `@a @e @p @r @s @n`. Only a command
that genuinely targets entities declares `Entity` or `EntitySelector`.

### Why the client stops drawing names in red

Lamp tells the client what each argument is. For `Player` it said "entity", so
the client offered selectors and refused `*Steve` ("Invalid name or UUID")
before the server heard of it; for `String` it said "word", which stops at
anything but letters, digits and `_-.+`. `ExyliaLamp` declares all of these
as `TokenArgument` instead: read to the next space, drawn as a name, and the
suggestions asked from the server. Lamp itself always read them that way, so
the handler receives exactly what it did before.

A parameter that needs something else keeps `@BType(...)`, which wins over
this (`KeyArgument` for `tag:heart` still works).

## Ids

`@Ids("name")` on a `String` parameter names a set registered on the builder:

- `ids(name, Supplier<Collection<String>>)`: the same set for everybody.
- `ids(name, Function<CommandSender, Collection<String>>)`: depends on who types (their pets, their homes).
- `suggest(name, Function<...>)`: offered, but anything typed reaches the command.

The set is read on every keystroke and every run, so ids a reload adds or
removes are right at once. Keep the supplier cheap: it runs on the tab thread,
so it reads memory, never a database. An `@Ids` name nothing registered
throws when the command is registered, on enable.

A fixed list that never changes can still use Lamp's `@Values({"skin", "hat"})`,
and an enum parameter is suggested and checked by Lamp on its own.

## Permissions and what the tab list shows

Lamp turns `@CommandPermission` into Brigadier's `requires`, so a root,
subcommand or parameter the sender may not use is **not sent to their client**
at all: it does not appear in the tab list and typing it is "Unknown command".
Put the permission on the class for a staff root (`/<plugin>admin`), on the
method for a single staff subcommand under a player root.

## Messages

| Key in `plugins/ExyliaLib/messages.yml` | When |
| --- | --- |
| `players.not-found` | no player answers to the name |
| `players.not-here` | the player exists but is not on this server (a `Player` argument) |
| `arguments.unknown` | an `@Ids` value outside its set (`%value%`) |
| `arguments.did-you-mean` | under it, the closest members (`%matches%`) |

Lamp's own errors (missing argument, a number out of range, no permission) are
still Lamp's English lines.

## Testing a command

1. Compile and run the plugin's unit tests; `Choices` holds the reading rules
   and is covered by the library's `ChoicesTest`.
2. In game, for each argument: press Tab on an empty argument (the full list,
   no `@` entries), type two letters (filtered), type a wrong value (the
   library's line, with close matches), type it in another casing (accepted).
3. With a Bedrock prefix (`*name`) on a Floodgate server, or by checking
   that `*x` is not drawn red in the chat box.
