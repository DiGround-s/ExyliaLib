# Screen markup reference

Every tag, attribute, CSS property, expression function and built-in action the screen markup accepts. The API
and the long explanations stay in [Screens](screens.md); recipes are in [Cookbook](screens-cookbook.md), numbers
in [Performance](screens-performance.md).

The lists below come from `Compile.TAGS`, `Compile.ATTRIBUTES` and `Css.PROPERTIES`. Anything else is a problem
(`unknown tag`, `unknown attribute`, `unknown property`) reported once with its `file:line:col`; `data-*`
attributes and `--custom` properties are always allowed.

**Cost** is what one element costs at render time. A "display" is one packet text/item display entity on the
viewer's client; a screen may draw 400 ([budget](screens-performance.md#budget-and-detail)). Layout-only
elements cost nothing themselves, but a box with a `background` or an `outline` is a display of its own.

## Tags

| Tag | What it does | Example | Since | Cost |
| --- | --- | --- | --- | --- |
| `screen` | The root: size, backdrop, wheel, keys, scene, parallax, routes | `<screen size="400x225">` | 1.485.0 | free (layout only); `backdrop`/`scene` see attributes |
| `panel` | Themed column | `<panel>...</panel>` | 1.485.0 | background: ~1 display |
| `column`, `row`, `box` | Plain boxes down, across, and a spacer / block of colour | `<row><box class="spacer"/></row>` | 1.485.0 | free (layout only); ~1 display if it has a background or outline |
| `text`, `h1`, `h2`, `b`, `small`, `p`, `span`, `label` | Text; an element with only text is one text box. `p` wraps (base theme `white-space: normal; max-width: 220px`, 1.496.0) | `<h1>Practice</h1>` | 1.485.0 | 1 text display per box (a wrapped line is part of it) |
| `button` | Themed box with an `action` | `<button action="close">Close</button>` | 1.485.0 | ~1 display (background) + 1 text |
| `tabs`, `tab` | Option group; a `tab value="x"` sets the group's `state` on click and gets `[selected]` | `<tabs state="tab" default="play">` | 1.485.0 | ~1 text per tab, plus its background |
| `chips`, `chip` | Same as tabs, styled as chips | `<chips state="cat" default="all">` | 1.485.0 | ~1 text per chip, plus its background |
| `grid` | Repeats its children over `source`; `columns`/`rows` make a window the wheel and a `pager` move | `<grid source="kits" columns="4" rows="2">` | 1.485.0 | children x rows in the window only (not the whole source) |
| `list` | Same, one column | `<list source="players">` | 1.485.0 | children x rows in the window only |
| `card` | Themed box, usually a grid cell | `<card action="queue %kit_id%">` | 1.485.0 | ~1 display + its children |
| `empty` | Shown by a repeating parent when the source has no rows (several may carry `if`); outside a repeat a centred note | `<empty>No kits</empty>` | 1.485.0 | 1 text display, only while shown |
| `toggle`, `checkbox` | On/off: `state="key"` flips local state, or `checked="%f%"` + `action`; `on`/`off` set the words | `<toggle checked="%open%" action="party_open" on="Open" off="Private"/>` | 1.485.0 | 1 text display |
| `pager` | `for="<source>"`: previous, `page / pages`, next. Its page is state `page.<source>` (1.678.0, 1-based, read and written): `set page.kits 14` jumps there, a route can open on a page; `scroll.<source>` still works and wins when it is the one that changed. `keys="a d"` binds movement keys (with two pagers on the same keys, the one whose list is under the cursor turns, else the first; 1.811.0); `previous`/`next` change the arrows. With one page it draws nothing and its box stays, empty (its CSS size and the gap around it), unless `single-page="show"` | `<pager for="kits" keys="a d"/>` | 1.485.0 (`keys` 1.492.0) | 3 text displays; a missing grid is a problem |
| `icon` | Item sprite by `material=` or text; `glyph=` stands in below 1.21.9 | `<icon>diamond_sword</icon>` | 1.485.0 | 1 display on 1.21.11+ (sprite glyph), otherwise 4 (pixel picture) |
| `item` | Real item model, flat, 16 px: `material=`, `head=`, `texture=` or `url=` | `<item head="%player_name%"/>` | 1.488.0 | like `icon`: 1 sprite glyph, else 4 pixel copies; heads/chests fall back to the 3D item (1) |
| `item3d` | Lit 3D model with glint; `spin` turns it (36 degrees a second, or `spin="72"`): a block leans towards the viewer and turns round, a flat item (a sword, a totem, cake, a sapling) stands upright and swings 40 degrees either way (1.520.0) | `<item3d material="diamond_sword" spin/>` | 1.499.0 | 1 item display; a spin is 1 transform a second (client interpolation) |
| `img` | Picture: `src="img/x.png"` (markup folder), `skin="<player>"` (body 16x32), `face="<player>"` (8x8, 1.490.0); `turn` (1.492.0), `wearing` (1.498.0); `map="40"` the ground around the viewer turned to where they face, `zoom` blocks a pixel, `round` a disc edged by `ring` (1.585.0) | `<img face="%player_name%"/>` | 1.489.0 | `src`/`face`/`map`: 4 displays whatever its size; flat `skin`: 4; `skin turn`: 96 displays (stands still at detail level 2) |
| `window` | A hole in the screen looking at a preview played for real behind it, for this viewer alone: `preview="<value>"` (a `SpatialPreview`) or `wearing="<outfit>"`; its children stand in when there is nothing to show; size from CSS, `background` colours the back wall | `<window preview="effect_preview" class="window"/>` | 1.538.0 | up to 5 pieces per box it cuts, 1 wall, 1 floor; what plays costs what it costs in the world |
| `canvas` | Sprite layer the plugin moves from Java (`session.scene("id")`); size from CSS `width`/`height` | `<canvas id="table"/>` | 1.500.0 | the sprites on it: item 1, picture 4, rect 1-2 |
| `progress` | Bar: `value` of `max` (default 100), filled with CSS `color`. The fill glides to a new value (6 ticks ease-out unless the bar has a `transition`; 1.671.0). `orient="vertical"` fills bottom-up (sized by `progress[vertical]`, base 4x40); `segments="N"` draws N-1 hairlines over it in `--segment` (default `#120e1a`) | `<progress value="%xp%" max="100" segments="5"/>` | 1.488.0 (`orient`, `segments`, glide 1.671.0) | 1-2 displays (filled part, rest); a glide is 2-4 packets per change; `segments` +N-1 |
| `modal` | Dialog over everything while its `if` holds; `dismiss="<action>"` | `<modal if="confirm" dismiss="clear confirm">` | 1.488.0 | dimmer + its content; drawn first, so it survives a tight budget |
| `search` | Field showing the search sprite and the value; click asks for text (screen stepped aside); `state`, `prompt`, `hint`, `max` | `<search state="q" prompt="Search a kit" max="16"/>` | 1.496.0 | ~2 text displays |
| `fragment` | Groups children without a box of its own | `<fragment if="x">...</fragment>` | 1.494.0 | free (layout only) |
| `for` | Repeats children per row of a source or a range, in place (no window/pager); `each="kit in kits"`, `each="i in 1..5"` (up to 256) | `<for each="i in 1..5"><box class="star"/></for>` | 1.494.0 | children x iterations |
| `detail` | Its children once, in the scope of one row of `source` (`%x%` and bare names, as in a grid cell): the row whose `key` field equals state `state`; when that is unset or names a row that is gone, the first row `prefer` matches, else the first row (`default="none"`: nothing until a pick). An `<empty>` child shows when no row is chosen. Buttons inside run with that row as `event.row()`. Each child without an `id` is keyed by the row, so a new pick arrives as new boxes (their `enter` plays) | `<detail source="pets" key="pet_uid" state="pick_pets" prefer="row_template == 'ready'">...</detail>` | 1.671.0 | free (only its children cost) |
| `switch`, `case`, `default` | `on="expr"`; `case value="a\|b"`; only the match is drawn | `<switch on="tab"><case value="play">...</case></switch>` | 1.494.0 | free (only the chosen branch costs) |
| `else` | Element form of `else`; must follow an element with `if` | `<else>...</else>` | 1.494.0 | free (layout only) |

`include`, `template` and `slot` are handled while compiling and are not drawn: see
[Components](screens.md#components).

## Attributes

Attributes any tag may carry (a template's own props are accepted on its uses too).

| Attribute | What it does | Example | Since | Cost |
| --- | --- | --- | --- | --- |
| `id`, `class` | For CSS; an `id` also keeps a box's display between renders. `class` may hold `${...}` | `class="card ${owned ? 'owned' : 'locked'}"` | 1.485.0 (dynamic class 1.503.0) | free; a stable `id`/`track` avoids resending |
| `if`, `else` | Expression gate; `else` (bare or with an `if`) follows an element with `if` | `if="tab == 'play'"` | 1.485.0 (expressions 1.494.0) | free; a hidden element draws nothing |
| `t`, `t-<attr>` | Words per language; `t` element holds only text | `t="play.title"`, `t-on="party.open"` | 1.494.0 | free (read at compile) |
| `track` | On `grid`/`list`/`chips`: row identity, so reordering glides instead of redrawing | `track="%kit_id%"` | 1.494.0 | cheaper updates: moved rows send transforms only |
| `key`, `keybind` | Movement key (`w a s d space`) clicks the box | `key="space"` | 1.492.0 (`keybind` 1.494.0) | free |
| `action` | Click. Steps split by `;` (see [Actions](#built-in-actions)) | `action="set tab duels"` | 1.485.0 | free |
| `action-right`, `action-shift`, `action-hover` | Right click; click with sprint held; once each time the cursor enters | `action-hover="set wear %kit_wearing%"` | 1.494.0 / 1.496.0 / 1.498.0 | free; `action-hover` re-renders on each pass |
| `require`, `deny` (+ `-right`, `-shift`) | Expression gating each click; `deny` runs when false (else a quiet refusal sound) | `require="balance() >= 250"` | 1.501.0 | free |
| `selected`, `disabled`, `checked` | CSS flags (bare or after placeholders); `disabled` refuses clicks | `disabled="${balance() < 250}"` | 1.485.0 (bare `disabled` 1.494.0) | free |
| `state`, `default` | What an option group remembers / shows before a pick (`tabs`, `chips`, `toggle`, `search`) | `state="tab" default="play"` | 1.485.0 | free |
| `persist` | `persist="player"` next to `state`: kept across sessions and restarts | `<tabs state="tab" default="play" persist="player">` | 1.503.0 | one player-data write per change |
| `source` | Repeat over a registered source (or the menu's rows of a routed screen) | `source="kits"` | 1.485.0 | rows in the window |
| `columns`, `rows` | Window of a `grid` (`columns x rows` cells) | `columns="4" rows="2"` | 1.485.0 | bounds the cells drawn |
| `each` | On `for`: `name in source` or `i in 1..10` | `each="kit in kits"` | 1.494.0 | iterations x children |
| `skip` | On `grid`, `list`, `for`: leaves out the first N rows (an expression may say how many); the window, `pager` and `loop.*` count the rest | `<list source="top" skip="3" rows="7">` | 1.671.0 | free |
| `layout` | On `grid`/`list`: `free` places each cell of the window by its own CSS `left`/`top` (px from the grid box's top-left), so a page reads as a path, ring or constellation; `:nth-child(n)` counts the window's cells, and `pager`, wheel, `track`, `skip`, `stagger`, `loop.*` work as without it. A cell with neither keeps its place in the lines (in a `list`, the unplaced cells close up). Size the grid with `width`/`height`: placed cells take no room in it | `<grid source="stars" columns="4" rows="3" layout="free">` + `.sky > :nth-child(1) { left: 22px; top: 6px }` | 1.677.0 | free |
| `key`, `prefer` | On `detail`: the row field its `state` holds; the expression that picks the row shown before any pick | `key="pet_uid" prefer="affordable"` | 1.671.0 | free |
| `orient`, `segments` | On `progress`: `vertical`; hairlines splitting it into N parts | `orient="vertical" segments="25"` | 1.671.0 | see `progress` |
| `for` | On `pager`: the grid's `source` or `id`. With several grids of a source on screen, the one in the pager's nearest box: the last before it, else the first after it (1.811.0) | `for="kits"` | 1.485.0 | - |
| `single-page` | On `pager`: `show` keeps `‹ 1 / 1 ›` when the list has one page (its arrows do nothing and leave their keys free); `hide` is the default | `<pager for="kits" single-page="show"/>` | 1.811.0 | 3 text displays |
| `on`, `off` | Words of a `toggle` (on `switch`, `on` is the expression) | `on="Open" off="Private"` | 1.485.0 | - |
| `material`, `glyph`, `head`, `texture`, `url` | Item choice for `icon`/`item`/`item3d`; `material` takes what a chest template's does (a `bytes:` snapshot, `basehead-...`, a custom item; 1.518.0); `glyph` is the sub-1.21.9 stand-in | `head="%player_name%"` | 1.488.0 | a skin lookup runs on an async task the first time |
| `row` | On `item`/`item3d` inside a repeat over `UiEntry` rows: the row's own item, as the chest menu draws it (template filled, banner patterns, dyes, a stored stack); `material=` etc. are the fallback | `<item row material="shield"/>` | 1.506.0 | the chest's item render, once a render per row shown |
| `preview` | On `window`: the name of a value holding a `SpatialPreview` | `preview="effect_preview"` | 1.538.0 |
| `mob` | On `window`: a packet-only mob of that entity type (`wolf`, `minecraft:iron_golem`, a placeholder) standing on the stage facing the viewer, turning its head now and then; no AI, no sound, default baby/variant. Not a living type (or `player`): the children stand in. `preview=` wins when it shows something | `<window mob="%pet_mob%"><item3d material="bone"/></window>` | 1.677.0 | 1 entity for this viewer; a head turn every 2-3.5 s |
| `tint` | On `item`/`icon`/`img`: on an `img` (`face`, `skin`, `src`; 1.678.0) every pixel is multiplied by the colour, alpha kept, so `#000000` draws a silhouette (an unknown opponent, an empty pad; `turn` bodies ignore it). On `item`/`icon`: `#rrggbb` multiplies the sprite (near black is a dark shape, for what is not found yet). 1.21.11+ client: the sprite glyph in that colour. Older client (and a server without sprite text): the 4-display pixel picture with each pixel multiplied, at every detail level; an `<icon>` there shows its `glyph=` in that colour. An `<item>` with no flat sprite (a block, a head, a chest) shows as itself, untinted, so do not use one for a secret | `<item material="%fish%" tint="#120d1a"/>` | 1.677.0 | `item`: as untinted; on old clients 4 displays even at the lowest detail |
| `vanish` | On `window`: the mannequin disappears while an effect plays | `<window preview="x" vanish/>` | 1.538.0 |
| `src`, `skin`, `face`, `turn`, `wearing`, `spin` | Pictures and bodies, see tags `img` and `item3d` | `wearing="diamond_helmet diamond_sword"` | see tags | see tags |
| `max`, `value` | `progress` (`max` default 100); `max` on `search` is the longest text (default 32); `value` on options/`case` | `max="16"` | 1.485.0 | - |
| `prompt`, `hint` | Texts of a `search` | `prompt="Search a kit"` | 1.496.0 | - |
| `dismiss` | On `modal`: action on a click outside | `dismiss="clear confirm"` | 1.488.0 | - |
| `priority` | `priority="low"`: decoration, the first thing left out when over budget | `priority="low"` | 1.496.0 | frees displays when the screen is full |
| `refresh` | Redraw this often while shown (2 ticks at least; default every second) | `refresh="5t"` | 1.496.0 | re-renders every N ticks for that viewer: use sparingly |
| `tooltip` | Panel beside the box while hovered; lines separated by `<nl>` | `tooltip="%kit_name%<nl>{letters_black}%mode%"` | 1.495.0 | 3 displays, only while hovered |
| `tooltip-item` | Inside a repeat over `UiEntry` rows: the tooltip is the row's own item as a chest shows it over the slot (name, enchantments, a book's stored ones, lore); `tooltip` lines follow it | `<row tooltip-item action="...">` | 1.569.0 | the chest's item render, once a render per row shown |
| `count` | On `item`/`icon` (1.678.0): the stack number at the item's bottom right as a slot draws it (white, shadowed, scaled with the item); `count="%n%"` or bare `count` to read the row item's own amount (with `row` or inside a `UiEntry` repeat); 0 and 1 draw nothing. An `<icon count>` is drawn as the item model, not the text sprite. `screens check` flags it on any other tag | `<item row count/>` | 1.678.0 | 1 text display when above 1 |
| `tooltip-item` + `tooltip-style="hint"` | The hint is the item's name alone (first tooltip line); enchantments and lore stay out of it (tested, 1.678.0) | `<item row tooltip-item tooltip-style="hint"/>` | 1.678.0 | 2 displays while hovered |
| `tooltip-style` | `hint`: the tooltip is its first line alone, small (scale 0.6, at most 90 px), centred above the box (under it at the top edge), on the tooltip fill with no outline; `panel` is the default item-style panel beside the box. For chips, icons and gear buttons that need one word | `<chip tooltip="Coins" tooltip-style="hint">` | 1.672.0 | 2 displays while hovered (a panel is 3) |
| `routes` | On `screen`: chest menu ids this screen stands for, with state | `routes="player/queue_kit:tab=play"` | 1.495.0 | free |
| `command`, `aliases`, `permission` | On `screen`: read by the plugin that opens screens by command (ExyliaScreens) | `command="hub" aliases="lobby"` | 1.502.0 | free |
| `style` | The element's own declarations, over every rule; `${...}` and `%placeholders%` allowed, `--x` reaches its children | `style="background: ${owned ? '{success}' : '{neutral}'}30"` | 1.565.0 | free |
| `count-up` | On a text holding a number: when the number changes, it steps from the old value to the new one over this time, written as the new one is (`1.2K`, `1,234`, `12.5`; the first number outside tags). Never on first draw; jumps under reduced motion. Keyed by the text's `id` (or its row's `track`, or where it is written), so give one inside an untracked repeat | `<b id="coins" count-up="8t">%coins%</b>` | 1.671.0 | one text update every 2 ticks while it counts |
| `on-change` | Plays keyframes once on the element when its text (its `value` on a `progress`, the words inside it on a box) differs from the last frame's; never on first draw, not under reduced motion | `<row id="wallet" on-change="pop 6t"><small>%coins%</small></row>` | 1.671.0 | one played animation (a few transforms) |
| `cooldown`, `deny-cooldown` | Wait between clicks of `action`: `5s` (keyed by the id) or `daily 24h` (its own key, read by `cooldown('daily')`); 5 minutes or more survives restarts. `deny-cooldown` runs while it waits (else a refusal sound and "Ready again in …" toast) | `cooldown="daily 24h"` | 1.565.0 | free |
| `action-hold`, `hold-label` | Turns `action` into a hold: the box's `key` (or Space with the cursor on it) held this long runs it, while a 2 px bar in the box's `color` (else its outline's, opaque; else `{primary}`) grows along its bottom edge and `hold-label` replaces its first text (`t-hold-label` for a translated one); let go early and nothing runs. Under the cursor it takes Space before a `key="space"` box, disabled too (1.811.0). Key-only: a mouse click on it just says which key to hold. `screens check` flags one without `action` | `<button key="space" action="ns:rebirth" action-hold="24t" hold-label="Keep holding…">Rebirth</button>` | 1.672.0 | 1 rect, animated, while held |

Attributes on `<screen>` only:

| Attribute | What it does | Example | Since | Cost |
| --- | --- | --- | --- | --- |
| `size` | Layout area `WxH` (default 400x225) | `size="400x225"` | 1.485.0 | free |
| `backdrop` | `{token}` or `linear-gradient(...)` behind everything, to the view edges | `backdrop="{primary}0e"` | 1.485.0 (gradient 1.497.0) | 1 display; a gradient is 1 per band (see [Backgrounds](screens.md#backgrounds-14970)) |
| `wheel` | `"true"` keeps the real game mode so the wheel scrolls (hand and crosshair show) | `wheel="true"` | 1.485.0 | free |
| `keys` | `"navigate"`: W A S D move the cursor between clickable boxes, Space clicks | `keys="navigate"` | 1.496.0 | free (keys are read only while held across a tick) |
| `scene`, `parallax` | Picture behind everything (`img/x.png`); drift against the cursor, 0 to 16 px | `scene="img/stars.png" parallax="2"` | 1.497.0 | scene: 4 displays, sent once; parallax: 4 transforms per cursor move |
| `tooltips` | `"hint"`: every tooltip on the screen is a hint (see `tooltip-style`) unless its box says `tooltip-style="panel"` | `tooltips="hint"` | 1.672.0 | 2 displays while hovered |

`version` is in the attribute allow-list but nothing in the screen code reads it.

## CSS properties

Selectors: tag, `#id`, `.class`, `[selected]`/`[disabled]`/`[checked]` (`[vertical]` on a vertical `progress`, 1.671.0), `:hover` (`:focus` is the same), `:active`
(1.496.0), `:root`, `:first-child`, `:last-child`, `:only-child`, `:nth-child(odd|even|n)`, `:not(...)`,
`:selected`/`:disabled`/`:checked`, descendants, `a > b`, comma lists, `*`. Specificity then order; the base theme
first, then each sheet; `@import "sections/home.css";` reads a file of the screen's folder before the sheet's own rules (never outside it, 4 deep at most; 1.672.0). `var(--x, fallback)` and `--x: value` inherit. `@keyframes name { 0% {...} to {...} }`
for `animation`.

**Colours are written as in CSS** (1.592.0): `#rgb`, `#rgba`, `#rrggbb` or `#rrggbbaa`, with the alpha last
(`#8a51c440` is the primary at a quarter). The server palette is there as variables, `var(--primary)`,
`var(--letters-black)`, `var(--error-light)` and so on, so a palette change restyles every screen; a hex alpha may
follow one (`var(--primary)40`, `var(--tone)30` when `--tone: #ff0000`). A sheet that sets `--primary` itself
overrides the palette for its elements. The older `{primary}` and `{primary}40` still read the same, but new
screens use the CSS spellings. Before 1.592.0 an eight-digit hex was `#aarrggbb`.

| Property | What it does | Example | Since | Cost |
| --- | --- | --- | --- | --- |
| `flex-direction` | `row`, `column` (default) | `flex-direction: row;` | 1.485.0 | free |
| `display` | `none` hides the element | `display: none;` | 1.485.0 | removes its displays |
| `gap`, `width`, `height` | Pixels (`6px` or `6`) | `gap: 6px;` | 1.485.0 | free |
| `padding` | One to four pixel values | `padding: 4px 10px;` | 1.485.0 | free |
| `flex-grow` | Share of the room left | `flex-grow: 1;` | 1.485.0 | free |
| `align-items` | `start`, `center`, `end`, `stretch` | `align-items: center;` | 1.485.0 | free |
| `justify-content` | `start`, `center`, `end`, `space-between` | `justify-content: space-between;` | 1.485.0 | free |
| `background` | `#rrggbb`, `#rrggbbaa`, `var(--primary)`, `var(--primary)20`, `none`, `linear-gradient(...)` | `background: var(--primary)20;` | 1.485.0 (gradient 1.497.0) | 1 display; gradient: 1 per 5 px band (2 to 12) |
| `background-image` | `url(img/x.png)`: cover-fit picture over the background colour | `background-image: url(img/banner.png);` | 1.497.0 | 4 displays |
| `outline`, `border` | `1px {primary}`: a line outside the box | `outline: 1px {success};` | 1.485.0 | ~1 display; a hover outline adds it only while hovered |
| `border-radius` | Corners cut as pixel steps (1 cuts the corner pixel; 2 to 4 round it). **HUD only**: a screen keeps square corners | `border-radius: 2px;` | 1.585.0 | on a HUD, about 5 rects a filled box, about 11 with an outline |
| `color` | Text colour (inherited); the fill of `progress` | `color: {letters};` | 1.485.0 | free |
| `font-size` | `14px` is 1.4 lines (inherited) | `font-size: 14px;` | 1.485.0 | free |
| `font-weight` | `bold` (inherited) | `font-weight: bold;` | 1.485.0 | free |
| `text-align` | `left`, `center`, `right` (inherited) | `text-align: center;` | 1.488.0 | free |
| `margin` | One to four pixel values, outside the box | `margin: 4px 0;` | 1.496.0 | free |
| `position`, `top`, `right`, `bottom`, `left` | `position: absolute` pins to the parent's edges, out of the flow | `position: absolute; top: 4px; right: 4px;` | 1.496.0 | free |
| `z-index` | -4 to 8 | `z-index: 2;` | 1.496.0 | free |
| `max-width` | On text: wraps onto lines at most that wide | `max-width: 220px;` | 1.496.0 | text stays 1 display |
| `white-space` | `normal` wraps, `nowrap` keeps one line (inherited) | `white-space: normal;` | 1.496.0 | free |
| `text-shadow` | `none` or anything else for the vanilla shadow (inherited) | `text-shadow: 1px;` | 1.496.0 | free |
| `transform` | `translate(x, y)`, `translateX`, `translateY`, `scale(s)`; also in `:hover`/`:active` | `transform: translateY(-2px);` | 1.496.0 | client interpolation, no packets per frame |
| `transition` | `[transform\|background\|all] <duration> [easing]` | `transition: transform 3t ease-out;` | 1.496.0 | client interpolation: 2 to 4 packets per glide |
| `enter`, `leave` | Arrival / departure tween; `none` turns the built-in off | `enter: scale(0.9) 5t back;` | 1.496.0 | a few frames per arrival (test: under 60 packets) |
| `animation` | `<keyframes> <duration> [easing] [delay] [count\|infinite] [alternate]`; transforms only. The first duration is one play, a second one the delay, a bare number the plays | `animation: float 60t ease-in-out 10t infinite alternate;` | 1.496.0 (delay, count, alternate 1.565.0) | re-sampled every 2 to 10 ticks while shown; capped by `motion-ceiling` |
| `animation-delay`, `animation-iteration-count`, `animation-direction` | Longhands that win over the shorthand's words | `animation-delay: 1s;` | 1.565.0 | free |
| `stagger` | On a container: its children arrive one after another, this many ticks apart (rows of a grid count through), and their animations start as far apart; the wait is capped at 40 ticks | `stagger: 2t;` | 1.565.0 | the same packets as arriving together, spread over time |
| `text-reveal` | Words type themselves out, ticks per character, on first show and whenever they change; inherited, so a container types all its text (with `stagger`, one after another). `none` turns it off | `text-reveal: 1t;` | 1.565.0 | one text update every 2 ticks while typing |

Durations: `4t` or `4` ticks, `200ms`, `0.3s`. Easings: `linear`, `ease-in`, `ease-out` (`ease`), `ease-in-out`,
`back`, `bounce` and `elastic` (1.565.0). Palette tokens (`{primary}`) go inside values, never hex in shipped files.

Keyframes every screen has (base theme, 1.565.0): `shake`, `pop`, `pulse`, `float`, `nudge`, `jump`, `flip`,
`drop-in`, and the classes `.anim-float`, `.anim-pulse`, `.anim-nudge` that loop them. A sheet's own keyframes of
the same name win. Since 1.610.0 also `.lib-pulse`, `.lib-float`, `.lib-nudge`, `.lib-shimmer`, `.lib-rainbow` and
`.lib-wave`, and the property `text-gradient` ([Motion](screens.md#motion-14960)).

## Expressions and functions

Detail in [Expressions](screens.md#expressions-14940). Functions: `min`, `max`, `abs`, `round`, `floor`, `ceil`,
`len`, `upper`, `lower`, `plural(n, 'one', 'many')`, `t('key', 'fallback')`, `fmt.number`, `fmt.percent`,
`fmt.time`; about the viewer (1.501.0): `perm('node')`, `balance()`, `balance('points')`, `has_item('diamond', 16)`,
`level()`, `world()`; 1.552.0: `contains(text, 'part')`, `matches(text, 'regex')`, `chance(30)`; 1.565.0:
`cooldown('key')` (seconds left on a button's `cooldown="key ..."`, 0 when ready), `players('survival')`
(players on that server as the proxy last counted, `players()` the whole network), `online('survival')`; 1.566.0:
`health()` (0-20, half hearts) and `food()` (0-20); 1.585.0: `exp()` (0 to 1 into the current level); 1.671.0:
`pick('state')` (the `key` of the row the `<detail>` keeping that state shows, default pick included, so a card can say
`selected="${pick('pick_pets') == pet_uid}"`; without such a detail, the state itself); and any a plugin
registered through `ExpressionFunctions`. Cost: free; evaluated on the viewer's thread each render, so keep them to memory.

## Built-in actions

Detail in [`action`](screens.md#attributes-on-any-tag) and
[Commands, messages and requirements](screens.md#commands-messages-and-requirements-15010).

| Action | What it does | Since |
| --- | --- | --- |
| `close` | Closes the screen | 1.485.0 |
| `set <key> <value>`, `toggle <key>`, `clear <key> ...` | Session state | 1.485.0 |
| `toast <text>` / `toast <success\|error\|info\|warning> <text>` | Short note at the top | 1.488.0 / 1.496.0 |
| `back` | The dialog, then the screen before; closes at the root | 1.496.0 |
| `sound <key> [volume] [pitch]` | A UI sound to the viewer | 1.496.0 |
| `confirm '<question>' [dangerous] [yes=..] [no=..] then <actions>` | In-screen dialog; what follows `then` runs only on yes | 1.496.0 |
| `input text <key> '<prompt>' [hint=..] [max=n] then <actions>` | Asks for a line of text into state `<key>` | 1.496.0 |
| `animate [#id] <keyframes> [duration] [easing] [count] [alternate]` | Plays keyframes once on the box of that id, or on the clicked one (it needs an `id`); 10 ticks unless given. `deny="animate shake; sound entity.villager.no"` | 1.565.0 |
| `burst [#id] [count] [colour...]` | Up to 12 small squares fly out of the box of that id (or the clicked one) over the page and are gone in about 10 ticks; colours `{token}`, `var(--token)` or `#rrggbb` in turn (the theme's by default). Nothing under reduced motion or past the motion ceiling. `action="ns:upgrade %u_id%; burst #buy 8 var(--success)"`. Java: `ScreenSession#burst(id, count, colours...)`. Cost: one display per square, about 3 packets each, for 10 ticks | 1.673.0 |
| `[console]`, `[player]`, `[MONEY]`, `[MESSAGE]`, `[TITLE]`, `[SERVER]`, `[TELEPORT]`, `[ACTION]`, `[DELAY]` | [Interaction lines](interactions.md) | 1.501.0 |
| `name args` | The markup's own `action(...)`, then a namespaced ExyliaLib action (`practice:join_queue boxing`) | 1.485.0 |

Actions cost no displays; a handler redraws the screen once (coalesced).
