# Placeholder module

One registry for `%placeholders%`. There is exactly one kind of resolver and
one registry; PlaceholderAPI is an optional bridge, not a requirement.
Since 1.3.0.

Entry point: `net.exylia.lib.placeholder.Placeholders`.

## Registering

```java
Placeholders.group(this, "clan")
        .add("name", r -> clans.of(r.requireViewer()).name())
        .add("top", r -> clans.leaderboard().at(r.arg(0, 1)))
        .register();
```

A resolver is `(Request) -> Object`. The prefix is declared once, in the
group (`%clan_name%`). The whole group unregisters itself when the plugin
disables.

`Group` builder: `.async()` (a promise the resolver never touches the Bukkit
API — marking it wrong crashes the server later and elsewhere), `.verbatim()`
(since 1.249.0, see below), `.describe(text)`, `.add(name, resolver)`,
`.register()`.

### Prefixed-only names

A group whose prefix is the plugin's own name in lower case registers nothing
short: `Placeholders.group(plugin, "exyliashields").add("keys", ...)` holds the
bare name `exyliashields_keys`, so it never clashes with another plugin's
`keys`, and PlaceholderAPI still answers `%exyliashields_keys%` (the
expansion strips its identifier and finds the prefixed registration). This is
how a plugin migrating a hand-written expansion keeps short names private.

### Verbatim arguments

`.verbatim()` marks the names added after it: everything written after the
name reaches the resolver as **one** argument, exactly as written — no
splitting on `_`, no `:format`, no `|fallback`. For ids that may contain those
characters:

```java
Placeholders.group(plugin, "exyliashields")
        .verbatim()
        .add("unlocked", r -> r.argCount() == 0 ? total(r) : owns(r, r.arg(0, "")))
        .register();
```

`%exyliashields_unlocked_pattern:globe%` arrives with `["pattern:globe"]`,
`%exyliashields_unlocked%` with no argument, `%exyliashields_unlocked_%` with
`[""]`. The longest registered name wins as usual; when it is verbatim it takes
the whole rest, so do not register another name that starts with it.

## Syntax in configs

| Form | Meaning |
| --- | --- |
| `%clan_name%` | plain |
| `%eco_balance:comma%` | with a format — formatting belongs to the placeholder, not the plugin |
| `%clan_name|Sin clan%` | fallback when the resolver has no value |

Formats (`placeholder/internal/Formats.java`): `comma`, `compact`/`short`,
`percent`, `upper`, `lower`, `yesno`, `time`, `fixed1`, `fixed2`.

## Resolving

`Placeholders`:

| Method | Contract |
| --- | --- |
| `apply(text, viewer)` / `apply(text, viewer, data)` / `apply(text)` | resolve all placeholders in a string; `data` also **supplies** values, see below |
| `applyRelational(text, viewer, target)` | relational variant |
| `applySafe(text, viewer)` / `applySafe(text, viewer, data)` (1.785.0) / `applySafe(text, viewer, target)` (1.786.0) | as `apply`/`applyRelational`, but each resolved value keeps only its colours and styles and its line breaks become spaces (`Text.safe`): for text parsed whole afterwards (a chat format, a tab line), so a nickname or clan tag cannot add clicks, hovers or lines. The text's own tags stay live |
| `compile(text)` → `Template` | parse once, render many — a scoreboard line measured 3.4x faster than passing the string each tick |
| `isDynamic(text)` | whether the text contains placeholders |
| `has(name)` / `names()` | registry queries |
| `unresolved(text)` | placeholders nothing resolved |
| `resolveInto(text, viewer)` / `resolvePairs(template, request)` | key/value pairs, used by `Text.forPlayer` |
| `unregisterAll(pluginName)` / `releaseAll()` | cleanup |
| `logger(Logger)` | where resolver failures are reported |

`Template`: `render(viewer)`, `render(viewer, data)`,
`render(viewer, target)`, `renderSafe(viewer, target)` (1.786.0, values as `applySafe`), `render()`, `renderFor(request)`,
`placeholders()`, `isDynamic()`, `raw()`.

`Request` — what a resolver sees: `viewer`, `target`, `args`,
`requireViewer()`, `hasViewer()`, `arg(index, fallback)` (String/int/double),
`argCount()`, `get(key, type)` / `get(key, type, fallback)`,
`isRelational()`. `Request.EMPTY` exists.

## Values for one message

Most values a message needs exist only for that message — the class a player is
joining, the seconds left. Registering a server-wide resolver for those makes no
sense, so pass them with the render:

```java
Placeholders.apply(raw, player, Map.of("class", "Warrior", "time", "3"));
// or, keeping the parse cache, Text.of(raw).with("%class%", "Warrior")
```

- A **registered resolver always wins.** It is the considered, server-wide
  answer, and a value attached to one message must not shadow `%player_name%`
  by accident.
- `Text.with("%name%", value)` and `withFormatted(...)` deliberately override
  that exact token in their own prepared text. They are the explicit local
  substitution API; the `data` map keeps the resolver-first contract above.
- The map is consulted only when no resolver owns the name. A resolver that
  legitimately returned nothing is not overridden by stray data.
- Formats still apply: `%coins:comma%` with `coins = 1234567` gives `1,234,567`.

## Rules

- **A placeholder nothing resolves is left as written and reported once** to the
  console, naming the placeholder and how to supply it. Before this it failed in
  silence, and the first anyone knew was a player seeing `%class%` in chat.
- **Return `null` to say "no value".** The module applies the
  fallback (`%x|default%`) or leaves the placeholder visible so a typo shows.
  Return `""` only when empty is the real answer (an item without uses): it is
  written as empty, in Exylia text and through PlaceholderAPI alike.
- A resolver that throws is reported once and treated as no-value. Nothing
  else dies.
- **A name means one thing bare, and one thing per plugin.** Registrations are
  held twice: by name alone, which is what `%total_players%` written with no
  plugin in front of it resolves to, and by plugin and name, which is what
  `%exyliaffa_total_players%` asks. Two plugins registering `total_players` both
  keep answering under their own PlaceholderAPI identifier; only the bare name
  can have a single answer, and the last to register holds it. Same-plugin
  re-registration is silent — that is a reload replacing its own resolver — but a
  **different** plugin sharing a name is reported once, naming both plugins.
  Rename one of them to remove the ambiguity. Disabling the plugin that held the
  bare name hands it back to a plugin that still registers it, rather than to
  nobody.
- **A name written with its plugin in front resolves in ordinary text too.** The
  plugin that lost the bare name is still reachable from any config file by
  writing `%exyliasandbox_total_players%`, which asks that plugin and nobody
  else. This is the placeholder module reading it, not PlaceholderAPI: it works
  with PlaceholderAPI absent and with no player to render for, and arguments
  split off it the same way (`%exyliaffa_stats_top_kills_1%`). A plugin that
  genuinely registered that whole spelling keeps it — the bare name is looked up
  first.
- PlaceholderAPI, when installed, gets registered expansions through a bridge
  confined to `placeholder/internal/PapiBridge` + `PapiExpansion`; its external
  placeholders also resolve in `Template` and `Text` renders for a player.
- **An expansion answers from its own plugin's registrations, and only those.**
  The identifier in `%exyliaffa_total_players%` names the plugin being asked, so
  the answer comes from what ExyliaFFA registered whether or not another plugin
  also registered that name. Anything this plugin did not register is `null`, so
  PlaceholderAPI leaves the text alone and another expansion can answer.
  Arguments still work: the name is split from its arguments by longest **owned**
  prefix, so `%plugin_stats_top_kills_1%` finds that plugin's `stats_top_kills`
  and never another plugin's `stats_top`.
- **That fallback is main-thread only.** PlaceholderAPI runs third-party
  expansions, and those read the world; off the main thread the server answers
  with `IllegalStateException: Asynchronous ... access`, thrown through whoever
  was rendering. A scoreboard renders on an async timer, so one such expansion
  took the whole sidebar down. Asked off the main thread, an external
  placeholder shows the value the last main-thread pass got (as written the
  first time) — and is **not** reported as unregistered, because nobody was
  asked.
- **A line drawn once off the main thread calls `Placeholders.prefetch` first**
  (*since 1.708.0*): `prefetch(players, templates, timeout)` resolves what those
  templates ask PlaceholderAPI on each player's own thread and waits (about a
  tick), so a chat line rendered in the async chat event shows current values
  instead of `%vault_eco_balance%` on the first message and a stale value after.
- **It is only ever consulted for a name nothing else owns**, after the registry
  and the values attached to this render have both missed, so it can never
  answer for a placeholder ExyliaLib should have resolved itself.
- A PlaceholderAPI that fails — absent, half-loaded, or an expansion that throws
  — leaves the text as written and is reported once per server, with the stack.
  Text never disappears because of it.

## Built-in placeholders

Registered by the library itself:

- `player_*`: `name`, `displayname`, `uuid`, `world`, `health`, `level`,
  `food`, `gamemode`, `ping`, `x`, `y`, `z`, `activity`, `busy`. `activity` is
  the session (`net.exylia.lib.session`) the player is in, as its plugin names it
  (`Event`, `duel`, `FFA`), or empty while they are free; `busy` is whether
  any plugin holds them. `hud` (*since 1.591.0*) is whether a HUD is drawn for
  them (`Huds.visible`): false on Bedrock, on clients older than 1.20.2 and for a
  player who turned it off, so a sidebar or boss bar plugin can show its own only
  then.
- `target_*`: `name`, `uuid`.
- `server_*`: `online`, `max`, `playing`, `playing_<name>`, `tps`, `mspt`, `cpu_system`, `cpu_process`,
  `ram_used`, `ram_max`, `ram_percent`. `playing` counts the players some
  plugin holds in a session; `playing_<name>` only those held by that plugin
  or in that activity, ignoring case, with `_` for a space
  (`%server_playing_exyliaduels%`, `%server_playing_ffa_kit_editor%`). `mspt` is the average tick time in
  milliseconds, out of the fifty a tick has. The two loads are whole
  percentages, and both read `0` on a JVM without the extended operating
  system bean and on the first call, which is taken before there are two
  samples to compare. The three memory values are the heap — whole megabytes
  in use, whole megabytes the JVM may take, and the first as a percentage of
  the second — not the memory of the machine the server runs on.
- `network_*` (*since 1.578.0*): the proxy's view of the network, read from
  the cache `Proxy.servers()` keeps (refreshed every 3 s while anybody is on
  this server), so they never wait on the proxy and are safe off the main
  thread. `online` (and bare `players`) is everybody on the network — the
  servers' counts summed, never fewer than this server holds, so off a
  network it reads this server's own count. `players_<server>` is one
  server's count, `0` when the proxy does not list it. `state_<server>` is
  `{success}Online`, `{error}Offline` or `{muted}Unknown` (no bridge, a proxy
  older than ExyliaProxyUtils 2.2.0, or a name it does not have), in the
  server's language through `Phrases`; restyle them in
  `plugins/ExyliaLib/lang/<code>/phrases.yml`. `<server>` is the proxy's name
  for it (its `server-id`), ignoring case, `_` included:
  `%network_players_bed_wars%`, `%network_state_lobby%`. There is no "full":
  the proxy does not report a server's player limit. `status_<key>`
  (1.774.0+) is the line a server publishes with `NetworkStatus`
  ([network](network.md#status-lines-for-hubs-since-17740)), empty until known.

## Source and tests

- Public: `placeholder/Placeholders.java`, `Template.java`, `Resolver.java`,
  `Request.java`.
- Internal: `placeholder/internal/` (`Registry`, `TemplateCompiler`,
  `CompiledTemplate`, `TemplateCache`, `BuiltIn`, `Formats`, `PapiBridge`,
  `PapiExpansion`, `Part`, `Loggers`).
- Tests: `src/test/java/net/exylia/lib/placeholder/PlaceholderModuleTest.java`,
  `placeholder/internal/PapiExpansionTest.java` (ownership of PAPI answers,
  cross-plugin overwrite warning).
