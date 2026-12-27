# Menu components

A block that every menu repeats — the back button, the page arrows, the background — can be named instead of copied.
The menu says `use: back` and the library puts the rest of the block under it. *Since 1.811.0.*

```yaml
title: "{primary}&lMINES {letters_black}» {highlight}Boosts"
size: 54

filler:
  global: { use: fill }

pagination:
  slots: '0-35'
  navigation: { use: pager }

items:
  back:
    use: back
    slot: 49
    to: "Mines"
    actions:
      - "exyliamines:open_list"
```

It is a step over the YAML before the menu compiles, not a second kind of menu: what comes out is the same
`UiDefinition` as with the whole block written, and nothing of `use` is left when the menu opens. A file that names no
component is not touched at all.

## The components

| Name | Block it goes in | Takes | Gives |
| --- | --- | --- | --- |
| `back` | `items.<id>` | `to`: the screen it leads to | slot, icon, sound, name, lore and the `back` action |
| `close` | `items.<id>` | — | slot, icon, name, lore and the `close` action |
| `pager` | `pagination.navigation`, `sections.<id>.navigation` | — | `previous` and `next`, each bound to its own list |
| `fill` | `filler.global` | — | the background pane |
| `empty` | `filler.pagination`, a list's `filler` | — | the pane of a slot with no row; the menu writes its name and lore |

> **The look is not decided.** The values shipped today are the ones most menus already wrote, measured, so that a menu
> can move to a component and look the same. They live only in `menu-components.yml` (slots, icons, sounds) and
> `lang/<code>/menu-components.yml` (words); the visual direction changes those files and no menu.

A back button may take any tone: on a screen (the chest skin) the bottom centre button reads `Back` rather than the
name of the parent when its item is called `back`, it uses the `back` component, it says `role: back`, or the `back`
action is all it does. A name in the error tone still counts too.

`close` exists for the menus that have one; a new screen needs none, since ESC closes it.

## Rules

| | |
| --- | --- |
| Where it works | The blocks a menu reads an item or its arrows from: `items.<id>`, `filler.global`, `filler.border`, `filler.pagination`, `filler.custom.<id>`, and in a list its `navigation`, each arrow, `filler` and row templates. Anywhere else, values stored on the item included, `use` is the plugin's own key |
| What wins | The menu, then the server's words, the server's file, the library's words in the plugin's language, its English words, its look |
| A block inside | Merges key by key: `next: { slot: 53 }` moves one arrow and keeps the rest |
| A list | Replaces the component's list whole |
| A key left out | Is inherited |
| `[]` | Means none: `sound: []` drops the component's sound (the menu's click plays), `next: []` drops an arrow. `sound: ""` is a silent button |
| Keys that mean the same | Any accepted spelling counts as the key: `hide_tooltip` in the menu beats `hide-tooltip` in a component, `glowing` beats `glow`. Writing `slots` or `group` drops the component's `slot`; writing `click` or `commands` drops its `actions`; in a potion, writing `extended` drops `upgraded`, even as `false` |
| Parameters | Declared under `params` with a default, written beside `use`, read as `${to}` |
| `slot: bottom+4` | In a component, the fifth slot of the last row whatever the menu's size. A window of one row, such as a hopper, counts from its first |
| One inside another | Refused: a component is one step deep. The inner `use` is reported and ignored |

**Write the `slot` of an item even when the component gives one.** A library older than 1.811.0 does not know `use`. With
the slot written it draws a bare item there; without the slot it refuses the whole menu. The arrows and the background are simply
missing on it. A plugin that adopts components asks for the version that has them.

## When something is wrong

The menu opens and the console names the key:

```
In menu "boosts", items.back.use: there is no component called "bak"; did you mean "back"?
In menu "boosts", items.back.too: component "back" takes no "too"; did you mean "to"?
In menu "boosts", items.help: has no slot, and its component gives none; skipped
```

With an unknown component the block keeps what the file wrote, and an item with no slot of its own is left out rather than
costing the menu. `PluginMenus#check` reports the same lines.

## On a server

`plugins/ExyliaLib/components.yml` is read when it exists. **The library does not install it yet:** no shipped menu names a
component, so it would be a file that does nothing. What is written there changes every menu that uses the
component, in every plugin, once that plugin reloads its menus:

```yaml
fill:
  material: BLACK_STAINED_GLASS_PANE
back:
  material: ARROW
  sound: []
```

Text written in it shows in every language. `plugins/ExyliaLib/lang/<code>/components.yml`, the same shape, is for one
language, or for one the library does not ship. A component of the server's own can be added in either and used in any menu
the server edits:

```yaml
rules:
  params:
    page: "1"
  material: BOOK
  name: "{letters}Rules {letters_black}▸ ${page}"
```

A changed default of the library does not wait in `/exylialib updates`: it reaches every menu that uses the component with
the update, so it is announced as a visual change.

## Moving a menu to components

- Convert the block in **every language of the plugin at once**. A translation is laid over the English file, so a block still
  written in full there beats the component, and one converted only in Spanish takes the English file's extra keys. `to` is a
  text, translated in each language.
- Raise the file's `menu-version`. Untouched files follow and edited ones wait as one entry in `/exylialib updates`.
- Code that reads the menu's YAML itself (`config.getString("items.back.material")`) sees `use`, not the block. Look for it
  first.

### The first release that ships converted menus

Turns the install on, in the same change. The file is already packaged, comments only (`src/main/resources/components.yml`);
one line in `ExyliaLib#onEnable`, before `loadScreens()`, writes it:

```java
net.exylia.lib.config.BundledFiles.refresh(this, ExyliaLib.class, "components.yml");
```

A file an owner wrote before that release is kept as it is. Replace the paragraph above that says it is not installed.

## What is not a component

- **On/off, selected, locked.** Which one shows is known when the menu is drawn, and a component is gone by then. The plugin
  picks a row's template, or fills `%x_glow%` and `%x_material%`; `if`, `require` and `deny` cover the rest
  ([Menus](menus.md)). A template can still take its look from a component (`locked_template: { use: locked }`) once the
  catalogue has one.
- **Click hints and what a button does.** The line is part of a lore that is each card's own, and a list is replaced whole.
- **Headers, cards, create and delete buttons.** Their text is what they are.
- **Screens and spatial menus.** They have their own kit.
