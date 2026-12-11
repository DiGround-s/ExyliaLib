# Tab list module

The player list (Tab): header, footer, how each player is listed and in what
order. Resolved per player, sent only when the rendered text changes.
Since 1.633.0.

Entry point: `net.exylia.lib.tablist.TabLists`.

```java
TabLists.of(this)
        .header(p -> "{primary}&lMY SERVER<nl>{letters}Welcome, " + p.getName())
        .footer(p -> "{letters_black}Ping {info}" + p.getPing() + "ms")
        .name(p -> "{highlight}[R" + rank(p) + "] {letters}" + p.getName())
        .order(p -> rank(p))
        .every(Duration.ofSeconds(1));
```

## API

`TabLists`: `of(plugin)` returns the plugin's `PluginTabList`;
`release(plugin)` drops it (done by ExyliaLib when the plugin is disabled).

`PluginTabList` (every setter returns the handle):

| Method | Contract |
| --- | --- |
| `header(Function<Player, String>)` / `footer(...)` | MiniMessage + palette text; `<nl>` or a newline breaks a line; per viewer |
| `name(Function<Player, String>)` | how a player is listed; one per listed player, not per viewer |
| `header(String)` / `footer(String)` / `name(String)` (1.785.0) | a template with placeholders, resolved per player; each value keeps only its colours (`Placeholders.applySafe`) |
| `order(ToIntFunction<Player>)` | rank in the list, **higher first** |
| `every(Duration)` | re-resolve period, default 1s, minimum one tick |
| `grid(Function<Player, List<List<String>>>)` / `grid(List<List<String>>)` (1.796.0) | fills the whole list: 4 columns of 20 cells, per viewer; see [Grid](#grid-since-17960) |
| `remove(Player)` | stop managing that player; back to vanilla or another plugin's values |

**Player-chosen values.** A function's text is parsed whole, so a value spliced into it with
`Placeholders.apply` (a nickname, a clan tag) can add lines or tags to every player's list. Pass a
template instead, or build the text with `Placeholders.applySafe(text, player)` / `Text.safe(value)`.

## Behavior

- **Folia-safe.** Every update runs on the player's entity thread, so a
  function may read the player freely. One global timer fires per interval;
  there is no per-tick work.
- **Only changes are sent.** The rendered text is compared with what the player
  already has. An unchanged tab list costs the resolve and a string compare and
  zero packets. Header and footer go in one packet.
- **Several plugins: the last one registered wins each field**, so one plugin
  can own the header and another the names. The fastest `every` among plugins
  sets the timer. When a plugin is disabled its fields fall back to the next
  plugin's, or to vanilla, for players who are still online.
- **A function that throws** is logged once per plugin and the field keeps the
  value it last showed.
- **Cleanup**: quit, `remove(player)` and plugin disable.
- Text is parsed as the server's own, like a scoreboard line: escape what a
  player typed (see [text](text.md)) before putting it in the template.

## Moving lines (since 1.659.0)

Every line of the header and footer (and a listed name) can start with the
[moving text](text.md#moving-text-since-15790) tags, each line on its own:

```yaml
header:
  - '<flow><gradient:{primary}:{secondary_light}>&lEXYLIA NETWORK'
  - '{letters}Online: {info}%server_online%'
footer:
  - '<frames:6>{info}dc.exylia.net||{info}tienda.exylia.net||{info}/vote'
  - '<shine:highlight,speed=12,pause=2>{letters}Open the menu with /clicker'
```

- The text is still resolved every `every`; the frame is drawn from the clock
  ten times a second, from the text resolved last. Placeholders do not move
  faster than `every`, the effect does.
- Only players whose tab list has a moving line are redrawn between resolves,
  and only when the frame actually changed the line.
- A text with no moving line is parsed whole, exactly as before.
- A **name** is sent to every player on the server, so it does not animate
  between resolves (since 1.661.0): a moving tag in it shows a new frame each
  `every`, not ten times a second. Keep effects to the header and footer.

## Order and server versions

`order` uses `Player#setPlayerListOrder`, which exists on Paper 1.21.2+, behind
`Features.playerListOrder()`. **On 1.21.1 the order is ignored.** The only
fallback would be sorting through scoreboard teams, which collides with the
[nametags](nametags.md) module and with any other plugin owning the teams, so
it is not attempted. Header, footer and names work on every supported version.

## Grid (since 1.796.0)

The classic HCF tab: all 80 slots of the list are text, in 4 columns of 20.

```java
TabLists.of(this).grid(List.of(
        List.of("{primary}&lYou", "{letters}Kills {success}%stats_kills%"),   // column 1, top to bottom
        List.of("{primary}&lFaction", "%faction_member_1%"),                 // column 2
        List.of("{primary}&lServer", "{letters}Online {info}%server_online%"),
        List.of("{primary}&lTop")));
```

- Each inner list is a column, top to bottom. Missing columns or cells, and a
  cell whose placeholder answers `Lines.OMIT`, are blank (nothing shifts up).
  The template form keeps only the colours of each value, as `header(String)`;
  the function form may answer `null` for no grid for that viewer.
- It is 80 fake entries per viewer (profile names `!00`..`!79`, one fixed id
  each). Every client lists at most 80 entries, fills them top to bottom then
  left to right, and sorts these first (list order on 1.21.2+, otherwise no
  team and a name before any player's), so the real players drop off the end.
  The header and footer stay.
- Resolved every `every`, like the rest; only the cells whose text changed are
  resent (one packet for all of them). A moving tag in a cell shows a new frame
  each `every`, not ten times a second.
- Works through ViaVersion/ViaBackwards down to 1.8: the text is a display
  name and the profile name is 3 characters.
- Ping bars are full on every cell (a client always draws one; a red cross
  would read as a lost connection). No skin is sent: heads only show on an
  online-mode (encrypted) connection, and then each cell shows a default skin.
- Needs PacketEvents; without it the grid is not drawn and the rest works.
- Taken down (the real players come back) when the plugin is released, on
  `remove(player)` or when the function answers `null`.
