# Screens design language

How every plugin's screens look and behave, so the whole network reads as one game and not as a set of admin panels
(1.729.0). The pieces ship in the library, so a screen gets them with no setup: the CSS is in `screens/base.css` under
"Kit", the templates in `screens/components/library.html` under "Kit". Reference implementation: **ExyliaClicker**
(`src/main/resources/screens/theme.css`, `components/ui.html`, `components/solo.html`; the design record is
`docs/screen-redesign.md` parts A and B and `docs/screen-redesign-2.md`; markup tests in `src/test/java/.../ui/*Test.java`).
See [Screens](screens.md) and [Screen markup](screens-markup.md) for the engine.

Plugin-defined classes and templates with the same names always win (the plugin's sheets are read after the kit, its
components after the library's), so a plugin that already carries its own copy keeps it unchanged.

## 1. Principles

1. **Every screen has a subject**: one thing drawn big (an `item3d`, a picture, a wheel) and set off-centre. A screen with
   no subject is a collection of tiles, never a table of identical rows.
2. **Read without hovering.** What a player needs to decide is drawn: what it gives, costs, what blocks it, what each click
   does. Hover only shows that something is clickable.
3. **Selection drives detail.** Left click selects, a panel shows everything and carries the costly buttons. Free, reversible
   actions run on one click.
4. **State is shape and words, never colour alone** (`c-badge` word plus tone).
5. **Fewer boxes.** Group with space, alignment and a `c-kicker`. A filled surface is only for something clickable, the detail
   panel, or a highlighted state. Outlines only for selected and "act now".
6. **Empty space is part of the layout.**
7. **One main action per screen, on Space**, its label starting with `⎵`.
8. **Motion shows that something happened.** Nothing loops except one pulse on an "act now" button.
9. **A currency keeps its colour everywhere** in one plugin.

## 2. Canvas and zones

`<screen size="480x270">`. Clickable things stay inside 4..476 x 4..266; decoration (`backdrop`, `scene`) may bleed, and no
layout depends on the bleed. Base unit 4 px; gaps 4/8/12/16. Text never under 6 px; numbers read at a glance 8 px+.

```
x: 0     36 44                                      472 480
   | RAIL  | HEADER  tabs ............ wallet chips  | y 6-24, hairline 26
   | 36 px | STAGE 428 x 234 (from y 30)             |
   |       |   stage-head: back chip / segment, chips|
   |       |   content                                |
   |       |   stage-foot: pager centre, c-hint right |
```

Standard splits inside the stage: collection 266 | gap 8 | detail 154; hero 200 | 12 | side 216; or a centred hero 160 with two
wings of 126.

## 3. Type scale

| Class | Size | Use |
|---|---|---|
| `t-display` | 22 bold | the one hero number (one `text-gradient` per screen at most) |
| `t-h1` | 13 bold | hero name |
| `t-h2` | 9 bold | panel and big-card titles |
| `small` | 7 | lines, stats |
| `t-label`, `c-kicker` | 6, `--letters-black` | kickers, key hints, units |

## 4. Surfaces and tones

Surfaces are **opaque** so the library's instant hover applies: `--s1` panel and rail, `--s2` clickable card, `--s3` hover and
selected fill, `--s4` pressed and ready, `--hair` the one neutral line. Defined on `:root` by the kit; a plugin retints them
in its own sheet.

Tones are the Exylia table: primary own/management, info browse/read-only, success buy/claim/positive, highlight
rewards/rankings, warning pending/limited, error destructive/back, accent cosmetics. Written `var(--token)` with an optional
hex alpha (`var(--primary)40`).

## 5. Shell

A left rail plus one header line. `c-app` (480x270 row) holds `c-side` (rail column, 36 wide) and `c-body` (`c-hdr` header
24 high, hairline `c-hair`, then `c-stage`).

```html
<row class="c-app">
  <column class="c-side">
    <c-rail name="farm" icon="wheat" action="open menu" label="nav.farm" on="grp == 'farm'" tone="success"/>
  </column>
  <column class="c-body">
    <row class="c-hdr"><c-tab name="home" action="open menu" label="nav.home" on="tab == 'home'"/></row>
    <box class="c-hair"/>
    <column class="c-stage"> ... </column>
  </column>
</row>
```

`on` is an expression true while the piece is shown; `label` is a words key; `tone` colours the rail bar and tab underline;
`badge` names a value holding a count (hidden at 0), `mark` its tone. `c-seg` (a row of `c-seg-item`) is the family switch
of a tab, `c-back` the `‹ Parent` chip of a drill-in. Shell cost: about 66 displays.

## 6. Kit components

| Piece | Markup | Cost |
|---|---|---|
| `c-hero` | `<c-hero icon="diamond_pickaxe" name="%tool_name%" kicker="TOOL" size="l"/>` (s 32, m 48, l 64, xl 80) | 3 |
| `c-stat` | `<small class="c-stat">{info}{icon:clock} {letters}Restock{letters_black}: {info}%t%</small>`; `.big` stacks | 1 |
| `c-token` | `<c-token icon="emerald" amount="12"/>` a reward or cost as an object | 2 |
| `c-bar` | `<c-bar value="3" max="10" label="XP" text="3/10" tone="ok"/>` (ok, warn, bad, gold) | 4 |
| `c-pip` | `<box class="c-pip on"/>` per level when max <= 10 | 1 each |
| `c-badge` | `<c-badge state="ready">Ready</c-badge>` (owned equipped ready running today new locked soldout maxed) | 2 |
| `c-act`, `c-act-main` | `<c-act-main action="..." can="coins >= 5" why="Need 5 coins">⎵ Buy</c-act-main>`; tones success, primary, highlight, danger, ghost | 2 |
| `c-why` | the reason under a disabled button (made by `c-act`) | 1 |
| `c-hint` | `<c-hint label="hint.inputs"/>` stage-foot right | 1 |
| `c-card` | `<column class="c-card" action="set pick_x %id%" selected="${pick_x == id}">`; `.wide` row 22 high, `.big` 88x110, `.dim` | 2-4 |
| `c-detail` + `c-pick` | `<c-detail><c-pick key="id" state="pick_x"> ... </c-pick></c-detail>` | content |
| `c-track` | `<row class="c-track"><box class="c-line" priority="low"/><column class="c-node done">...</column></row>`; `.v` vertical; node states done now next later | 1 + 3 per node |
| `c-seg`, `c-back` | see Shell | 1 each |
| `c-empty` | `<c-empty icon="chest" line="empty.line" hint="empty.hint"/>` ghosted icon, line, how to get some | 3 |
| `c-chip` | `<row class="c-chip" action="...">` a clickable stat | 1 |

Words that are `t=` keys (`label`, `line`, `hint`) come from the plugin's screen words file.

### Boutique (1.811.0)

The shop window of the cosmetic plugins (KillEffect, HitEffect, Arrows, ArmorSkin, ArmorTrims), classes only, inside
`.bq-room` (480 x 270): `bq-beam` with `bq-tabs`/`bq-tab` and `bq-crate` (top), `bq-shop` with `bq-name`, `bq-glass` and
`bq-sill` (the window, left), `bq-wall` with `bq-board`, `bq-shelf`, `bq-good`, `bq-halo`, `bq-n`, `bq-s` and `bq-foot` (the
shelves, right), `bq-lip`, `bq-ground`, `bq-read`, `bq-do` with `bq-act` and `bq-tune` with `bq-opt` (the ground), and
`bq-hall`, `bq-many`, `bq-pick`, `bq-reels`, `bq-reel`, `bq-cell` for a crate. Its colours are `--plate`, `--plate-2`,
`--plate-3`, `--lip`, `--wood`, `--wall`, `--act` and `--ink`: redefine them in the plugin's `:root`. The plugin's sheet adds
`small { font-size: 7px; }`, which is not in the library because it would reach every screen.

## 7. Interaction

Selection state key: `pick_<section>`, so picks do not leak across sections. The panel stays on the pick across pages.

| Input | Collection screens | Act screens | Hero screens |
|---|---|---|---|
| Left click | select | do the card's action | the button's action |
| Right click | the card's quick action, written on screen | the secondary action, labelled on the card | none |
| Space | panel's main button | the screen's main button | the screen's main button |
| A / D | pager | pager | pan (trees) |

Buttons say what they do, with price and key (`⎵ Hatch x3 · {success}{icon:gold} 1.2K`). A button that cannot run is shown
disabled with its reason under it (`c-why`); it never disappears. Destructive or run-resetting actions use `action-hold`
(fallback: `confirm ... dangerous`); the one under the cursor takes Space from the main button (1.811.0). Hover is a background step `--s2` to `--s3` on cards, chips, tabs; only a hero or the
main button may scale. Hover never changes the detail panel. Tooltips leave the screen except on icon-only controls.

## 8. Motion and budget

| Moment | Markup |
|---|---|
| Enter | `.c-stage > * { enter: translate(0,6px) 4t ease-out }`, hero `enter: scale(0.6) 6t back` (in `c-hero`) |
| Select | selected card rises 1 px with a primary outline (in `c-card`); panel content slides in (`c-detail > *`) |
| Purchase | `animate #<card> pop 6t`, `burst #<btn> 8 var(--success)`, sound `entity.experience_orb.pickup` |
| Claim | `animate #<id> jump 8t`, burst in `--highlight` |
| Refusal | `deny="animate shake; sound entity.villager.no"` |
| Ready | one `.lib-pulse` per screen |

Budget: one `text-gradient` per screen, at most 2 infinite animations, every live value a `Supplier` reading memory, no
`refresh` faster than `5t`. Reduced motion is honoured by the engine. Sounds short and quiet (see the project style guide).
See [Screen performance](screens-performance.md) for display and packet budgets.

## 9. Archetypes

**Hero** (one subject and its button), **Coll+Detail** (collection plus `c-detail`), **Act** (cards that act on click, no
panel; the card shows everything), **Track** (ordered progression, `c-track`), **Board** (ranking), **Game** (a minigame in
`game-frame`), **Tree** (nodes the player pans). Pick by the screen's job.

## 10. The second pass: each screen is its own composition

The shell, the kit classes, the surfaces, the input rule, `pick_<section>` keys, hold for destructive actions, the motion budget
and `c-hint` stay common. Everything else belongs to the screen: its composition (no shared grid-plus-side-panel skeleton),
its own class prefix (never shared with another screen), its own CSS file. The selection's information lives in the picture
(under the hero, on the open page, on the hanging tag) and the main button sits next to it, not in a fixed corner. Give
each screen a concept and a signature (the pasture, the cauldron, the ledger) and make no two alike. Every collection keeps a
`grid` window with `pager keys="a d"` inside its composition.

## 11. Redesigning an existing screen

**Keep every datum and every action the old screen had.** Nothing is dropped silently: values that lived in tooltips move
onto the screen, actions keep their ids, and the screen's Java values and actions stay as they are unless a missing value must
be added. Chest-menu fallbacks stay through `routes` (`<screen routes="player/queue:tab=play">`, see [Screens](screens.md)),
so a player on chest style, or without PacketEvents, still opens the same menu id.

## 12. Verify

1. **Offline markup and layout test**, like ExyliaClicker's `ui/*Test.java`: `ScreenMarkup.load(...)`, assert
   `problems()` is empty, render with a fake session, and assert node ids, texts, sizes and positions (nothing overlaps,
   everything clickable inside 4..476 x 4..266). Cover empty, owned, locked and selected states. The library's own
   `ScreenGameKitTest` shows the shape, including a check that plugin names win.
2. **A real-client capture** of every screen in its main states (the camera tool under `/root/videos/camera`, `kind: scene`
   stills), reading the render for wrapped text, overlaps and repeated icons before calling a screen done.
