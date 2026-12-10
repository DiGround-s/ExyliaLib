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

## Whichever Lamp the plugin loads

`ExyliaLamp` works with any copy of Lamp the calling plugin sees (since 1.731.0).
No method of it names a Lamp type in its compiled signature (`build()` and
`builder()` are generic: assign them to `Lamp<BukkitCommandActor>` /
`Lamp.Builder<BukkitCommandActor>`), and the code that builds Lamp
(`command/lamp/internal/`) is defined again for each plugin whose Lamp is not
this library's, against the plugin's own copy. Nothing links across two copies,
so there is no `LinkageError`.

That matters for premium plugins: a server keeps the Lukittu loader jar it
installed, and a loader built before the migration still lists Lamp in its
`libraries:` (or downloads it in its `loader:`), so the plugin it loads keeps
its own copy even after the plugin itself updates.

Recommended, not required: drop the `io.github.revxrsal` lines from the
plugin's `libraries:` (both `plugin.yml`s) and keep Lamp `compileOnly`
(`lamp.common`, `lamp.bukkit`, `lamp.brigadier`, all `4.0.0-rc.17`); Paper then
finds ExyliaLib's copy and nothing is defined twice.

Because `build()` is generic, give the variable its type (never `var`, which
makes it an `Object`) and do not chain on the call:

```java
Lamp<BukkitCommandActor> lamp = ExyliaLamp.of(plugin).build();
lamp.register(new PetsCommand(core));
// or, when nothing else is needed from Lamp:
ExyliaLamp.of(plugin).ids(...).register(new PetsCommand(core));
```

Inside `configure(builder -> ...)` the builder is the plugin's own Lamp's, so
anything the plugin adds there (its parameter types, exception handlers) just
works.

## What each argument type does

| Parameter | Suggests | Accepts | Refuses with |
| --- | --- | --- | --- |
| `Player` | players online here the sender can see | exact name in any casing (`*Bedrock`, `.Bedrock` included) or UUID | `players.not-here` when the network knows them, else `players.not-found` |
| `OfflinePlayer` | this server's and the network's players | anyone the directory knows, from memory (never Mojang) | `players.not-found` |
| `ExyliaPlayer` | same | same | `players.not-found` |
| `PlayerTarget` | same | any word; the handler resolves it (`target.then(sender, ...)`) | — |
| `@Ids("x") String` | the set, filtered | a member, in any casing; the handler gets the set's spelling | `arguments.unknown` + `arguments.did-you-mean` |
| `List<Player>` (1.733.0+) | `all`, `*`, then players online here | one player as `Player` does, or `all`/`*` for everyone online the sender can see | as `Player`; `arguments.nobody-online` |
| `@Ids("x") List<String>` (1.733.0+) | `all`, `*`, then the set | one member (a list of one), or `all`/`*` for the whole set | `arguments.unknown` + `arguments.did-you-mean` |
| `String` (one word) | what `@Suggest`/`@SuggestWith` give | anything up to the next space, or a quoted string | — |
| `String` (last, greedy) | same | the rest of the line | — |
| `Entity`, `EntitySelector<T>` | Lamp's own: vanilla selectors | selectors | Lamp's |

### All of them: `all` and `*`

A command that gives, sets or resets something takes a list wherever doing it to
everyone, or with everything, makes sense: `/petsadmin give pet all all`,
`/kitsadmin give * starter`. `*` alone is never a Bedrock name (`*Steve` is), so
it takes no name away. Report a bulk run with one line, not one per item:

```java
@Subcommand("give pet")
public void give(CommandSender sender, List<Player> targets, @Ids("species") List<String> species) {
    boolean bulk = targets.size() > 1 || species.size() > 1;
    for (Player target : targets) {
        for (String id : species) {
            core.give(sender, target, id, bulk);   // bulk: skip the per-item line to the sender
        }
    }
    ExyliaLamp.summary(sender, targets.size(), species.size());
}
```

The player who receives something keeps their own message; when they receive a
whole set at once, send them one line too.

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

## Configured console lines with no player online

`Commands.of(plugin).runConsole(lines, Map.of("name", "Steve"))` (1.787.0+) runs
compiled `console:` lines when nobody is there to run them as (a ban for a
player who has just been kicked, a vote party). Values fill `%placeholders%`
through the same `CommandLine.asArgument` rule as `run`, dispatch is on the
global thread, and `player:` or proxy lines are rejected.
