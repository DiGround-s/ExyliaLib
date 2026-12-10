# Resource pack

The library's one optional resource pack. Every system that can draw with
fewer entities when the client has a few textures puts them in it: model
bones (one item display per bone instead of one per cube), screen and HUD
pictures (one character instead of one per pixel) and chest menu backgrounds
(the client's own cursor over a window in the server's palette). *Since
1.764.0; models since 1.728.0.*

Everything works without it. Whether to draw from the pack is decided per
viewer: Bedrock players, clients older than 1.21.4 and players who declined
the pack are drawn the vanilla way, always.

## Turning it on

`plugins/ExyliaLib/pack.yml` (`PackSettings`), applied by `/exylialib reload`:

| Key | Default | What it does |
| --- | --- | --- |
| `mode` | `off` | `off`, `send` or `external` |
| `port` | `8163` | `send`: the port the library serves the pack on |
| `url` | empty | `send`: the address players download it from, `http://host:port`. Nothing is offered while empty |
| `prompt` | empty | `send`: the line the client's download prompt shows |
| `pictures` | `true` | Screen and HUD pictures drawn from the pack (below) |
| `chest-backgrounds` | `true` | Chest menus drawn over the pack's backgrounds (below) |

- **`send`**: the library serves the zip itself (the JDK's
  `com.sun.net.httpserver`, two daemon threads, only the pack) and offers it
  to every Java 1.21.4+ player as they join with `Player#addResourcePack`:
  optional, never forced, and stacked beside any pack the server already
  sends. A player is drawn from the pack once their client reports
  `SUCCESSFULLY_LOADED` for that pack's hash. Open the port to players.
- **`external`**: the zip is written to `plugins/ExyliaLib/pack.zip` and
  unzipped into `plugins/ExyliaLib/pack/`, for the server's own pack:
  - **Nexo**: the folder is copied into
    `plugins/Nexo/pack/external_packs/ExyliaLib/` by itself; run
    `/nexo reload pack` to send it with Nexo's pack.
  - **ItemsAdder**: add `plugins/ExyliaLib/pack` under
    `resource-pack.zip.merge_other_plugins_resourcepacks_folders` in its
    `config.yml`, then `/iazip`.
  - **Oraxen, CraftEngine or a hand-made pack**: merge its `assets/exylia`
    folder.

  Every Java 1.21.4+ client that did not decline or fail a server pack is
  then assumed to have it, so merge it again whenever it changes (the console
  logs every new build with its hash).
- Needs a **1.21.4 or newer server**; on 1.21.1 it reports once and stays off.
- While `mode` is `off` in `pack.yml`, the `model-pack`, `model-pack-port`
  and `model-pack-url` keys of `models.yml` still apply, exactly as before
  this file existed. A server that already wrote `model-pack.zip` keeps it
  updated beside `pack.zip`.

The pack keeps the model pack's id, so a client that held the old model pack
has it replaced, never stacked twice.

## What it draws

| System | Without the pack | With it |
| --- | --- | --- |
| [Models](models.md#resource-pack-mode-since-17280) | One display per cube | One item display per bone, Blockbench's own textures |
| [Screen](screens.md) and [HUD](hud.md) pictures | Every pixel a `█` glyph, four text displays a picture | One character of the `exylia:ui` font, one text display, real transparency |
| Chest menus | The vanilla chest | A window in the server's palette behind the title, frame panes hidden; the client's own cursor and tooltips |

### Pictures

Every PNG in a screen's picture folder (the markup's own folder, or the one
given to `ScreenMarkup#images`) is put in the pack, read when the pack is
built, never before: a server with the pack off reads nothing more. An
`<img src>` (on a screen or a designed HUD widget) whose pixels are exactly
one of those pictures is drawn as one character for a viewer who has the
pack. Anything made at run time stays drawn pixel by pixel for everyone:
skins, turning bodies, outfits, tinted copies, item sprites, the cut of a
background picture or scene, and the screen's own arrow (it moves every
frame, so it stays one small pixel-drawn display).

A picture drawn as a character lands on the same screen pixels as its
pixel-drawn version (checked in 1.21.4 and 1.21.11 clients), so a viewer who
gets the pack mid-session sees nothing move.

A folder first read while players are online (an admin opening the gallery,
a screen set loaded late) makes a new pack, offered again: keep screens in
the plugin's screen set, read on start, so the pack is complete before
anybody joins.

### Chest menus

A chest menu (every YAML menu, and every screen's chest version) opened by a
player with the pack:

- shows a window drawn in the palette (`primary` edge and rules,
  `letters_black` wells) behind its title: a background character shifted to
  the window's corner by space characters, then the title back in its place;
- draws its frame panes (any glass pane whose tooltip is hidden, the frame of
  every layout in *Menu layouts*) with an empty model, so the window shows
  through; the light filler of an empty list keeps its hint;
- keeps the client's cursor, clicks, drag and tooltips: nothing is drawn with
  entities.

The background is built for every chest size from 9 to 54 slots and drawn
again when the palette changes. Other window types (hoppers, dispensers)
stay vanilla. Items, the hover highlight and tooltips draw over the
background in 1.21.4 and in 1.21.11 clients (the 1.21.6 report MC-299025 of a
title glyph covering items does not happen with this layout).

## When it changes

The pack is built off the main thread two seconds after the last change (a
model saved in Blockbench, a plugin registering its content). The same
content always makes the same bytes and the same hash, so a restart sends
nothing new. Only a new hash is offered again (`send`) or written again
(`external`); offering a new pack makes the client reload its resources for
about a second.

## `/exylialib pack`

The mode, hash and size, the contributors, how many pictures, how many online
players have it, and what the last build could not hold.
`/exylialib pack rebuild` builds it again now.

## For plugin code

```java
// Put something in the pack, under an id that sorts it among the others.
ResourcePacks.contribute("myplugin:badges", out -> {
    out.glyph("myplugin/badge", badgePng, 16, 12);      // a picture as one character
    out.put("assets/exylia/items/myplugin/orb.json", orbJson);
    out.asset("myplugin/orb", orbFingerprint);          // what version of it the pack holds
});

// Draw from it only for a viewer whose client holds it.
PackGlyph badge = ResourcePacks.glyph(viewer, "myplugin/badge");
Component shown = badge != null ? badge.component() : pixelBadge;

if (ResourcePacks.holds(viewer, "myplugin/orb", orbFingerprint)) { /* the item model */ }
```

| Method | What it answers |
| --- | --- |
| `contribute(id, contributor)` / `withdraw(id)` | Adds, replaces or removes a contributor; the pack is built again soon |
| `rebuildSoon()` | Content changed: build again in a couple of seconds |
| `mode()`, `isReady()`, `hash()`, `contributors()`, `report()`, `file()` | The pack's state |
| `has(player)` | This player's client has the current pack |
| `holds(player, key, fingerprint)` | It has it, and the pack holds this asset at this version |
| `glyph(player, key)` | The picture written under this key, for this player; `null` when they would not see it |

- A contributor runs off the main thread on every build and reads what its
  system already holds in memory. It writes the same files for the same
  content: the hash, and so whether players are sent the pack again,
  depends on it.
- Write only under the `exylia` namespace, so nothing replaces another
  pack's files.
- `out.glyph(key, png, height, ascent)` puts a picture in the `exylia:ui`
  font. Characters are handed out in key order from `U+E000`, so the same
  pictures always get the same characters. `height` is how tall it is drawn
  in font pixels (a line of text is 8), `ascent` how far above the baseline
  its top sits.
- `holds` and `glyph` compare with the pack the player has, so a changed
  asset is drawn the vanilla way until the new pack reaches them, never as a
  missing texture.

## What it does not do

- No core shaders: they break between Minecraft versions and under shader
  packs.
- Nothing it draws is required: a player without the pack sees the same
  thing the vanilla way.
- It never edits another plugin's configuration; for Nexo it only writes into
  the folder Nexo reads for external packs.
