# Models

3D models made in Blockbench, worn by living entities, drawn with nothing but
the blocks and items every client already has. No resource pack needed; an
optional one (since 1.728.0, see [Resource-pack mode](#resource-pack-mode-since-17240))
draws each bone as one display with its real textures.
Since 1.317.0; feet on the ground, real falls, fitted casts, phases, tweaks and
their editor since 1.321.0.

Entry point: `net.exylia.lib.model.Models`.

```java
PluginModels models = Models.of(this);

// On the mob's thread, as it spawns:
ModelInstance golem = models.attach(zombie, "stone_golem", ModelOptions.DEFAULT.withScale(1.3));

golem.onEvent(event -> {
    if (event.equals("impact")) shockwave(zombie.getLocation());
});
golem.play(ModelState.cast("slam"));
```

## What it is

A model is a `.bbmodel` saved by Blockbench into the plugin's own folder,
`plugins/<Plugin>/models/`. Its groups become bones and its cubes become
displays: blocks, items or player heads wearing the cube's own texture. Its
animations play the way Blockbench plays them.

The entity underneath, the carrier, is still the mob. Its AI, health, hitbox,
pathfinding and drops are untouched. It is made invisible, and its armour and
name are kept from every client by rewriting those two packets. A spectator, or
anybody in a camera view (killcam, replay, cinematic), draws an invisible
entity see-through, so those clients are never sent the carrier at all, and get
it back when they leave that view (since 1.475.0). A replay records a carrier as
absent: the model is packets the recording does not keep. The model is
drawn where the carrier is, turns with its body and walks when it walks.

A custom mob wears one by setting `MobTemplate.model` (see
[mobs.md](mobs.md#models-since-13170)). Then the mob engine plays the
animations for it, and the plugin writes nothing.

## Why there is no resource pack

A server that needs a download before its mobs look right is a server most
players see the wrong mobs on. Every cube is therefore something the client
already knows how to draw:

- a **block display** of one block,
- an **item display** of one item, or what the carrier holds,
- a **player head** wearing a picture of the cube's own texture, made once
  through Exylia Skins and shared with every server (see
  [ragdolls.md](ragdolls.md#the-real-skin)). This is the same path ragdoll
  bodies wear their skins through.

The result is not a resource-pack model and does not pretend to be one. It is
a voxel model with real depth, real light and real colour, shown to anybody
who joins. A server that wants pixel-perfect models anyway can turn on the
optional [resource-pack mode](#resource-pack-mode-since-17240): players with the
pack see Blockbench's own textures, everybody else still sees the cubes.

## Making a model

1. In Blockbench, make a **Generic Model** (any format works; Java block models
   are centred on their middle automatically). Build it from cubes, grouped into
   bones with their pivots where the joints are. The model stands on `y = 0`,
   centred on `x = 0, z = 0`, facing **north**, which is Blockbench's front.
2. Animate it in the Animate tab. Name the animations after what they are for:
   `idle`, `walk`, `run`, `attack`, `hurt`, `death`, `spawn`, or the name of a
   skill. `animation.golem.walk` also counts, by its last part, and so does a
   name holding the word (`golem_walk_cycle`).
3. Save the project (`File > Save Model`) with its textures embedded into
   `plugins/<Plugin>/models/<name>.bbmodel`. The model is called `<name>`.
4. It is read the next time the plugin asks for it. Saving again is the whole
   reload: the folder is checked at most once a second, by its files' names,
   sizes and times.

A Bedrock or GeckoLib animation file exported from Blockbench beside it adds
its animations to the model, matched to bones by name. It must be named after
the model: `golem.animation.json`, or `golem.json`.

Projects saved by Blockbench 4 and by Blockbench 5 both read as their author
saw them. Blockbench 5 stopped storing keys in the Bedrock convention (X and Y of
a turn and X of a move the other way round) and flips them only on a Bedrock
export, so a project whose `meta.format_version` is 5 or later has those keys
flipped back as it is read (Blockbench `js/formats/bbmodel.js`, the `< 5.0`
migration, and `Keyframe.compileBedrockKeyframe`). Groups and cubes turn in
Blockbench's own order, X then Y then Z about the fixed axes (`euler_order`
`ZYX`, the default of every format), and a model faces north.

A face's UV is measured against its texture's own size in the formats that have one per texture (`free`, `image`,
OptiFine and Bedrock) and against the project's resolution in every other, as Blockbench does (since 1.809.0;
before, a GeckoLib project whose textures carried a leftover `uv_width` was drawn blank).

### Naming for the engine

| Name | What it gets |
| --- | --- |
| `head` | turns towards what the carrier looks at |
| `leg`, `thigh`, `shin`, `calf`, `knee`, `foot`, `paw`, `hoof`, `toe`, `ankle`, as a word | its feet stand on the ground (see [Feet on the ground](#feet-on-the-ground-since-13210)) |
| a timeline key `release` (else `impact`) | the moment a cast strikes (see [On a skill's beat](#on-a-skills-beat-since-13210)) |
| an animation `walk_p2`, `golem_attack_p3` | what that state plays in a fight's second or third phase |

## The library (since 1.809.0)

ExyliaLib ships 65 finished models, so a mob or an NPC can wear one with no file anywhere. They are asked for by
name like any other, from any plugin:

```java
Models.of(this).attach(mob, "soulbound_knight", ModelOptions.DEFAULT);
ModelLibrary.entries();                 // name, kind, icon, cubes, animations, author, licence: for a picker
Models.of(this).available();            // its own names and the library's: for tab completion
Models.of(this).export("soulbound_knight"); // the Blockbench project, into plugins/<Plugin>/models
```

| Kind | Models |
| --- | --- |
| Bosses | `ashen_colossus`, `auditor`, `bombard`, `burial_guardian`, `dirge_lantern`, `eclipsed_knight`, `forgotten_watcher`, `rusted_guardian`, `shattered_oracle`, `soul_collector`, `soulbound_knight`, `tollkeeper` |
| Monsters | `ancient_vessel`, `boneguard`, `catacomb_rat`, `crypt_lurker`, `ember_servitor`, `fallen_standard_bearer`, `gear_diver`, `gear_knight`, `grave_skitter`, `gravebound_soldier`, `hollow_arbalist`, `hollow_sentinel`, `hootvalve`, `marrowhound`, `memory_wraith`, `palebow`, `relic_stalker`, `shardling`, `shroud`, `sickleghast`, `ticktick` |
| Characters | `bailiff`, `bellringer`, `clerk`, `lost_pilgrim`, `turnkey` |
| Animals | `crab`, `goose`, `griffin`, `mallard`, `mountain_goat`, `penguin` |
| Props | `arcane_core`, `arcane_torch`, `awning`, `bench`, `bunting`, `cafe_table`, `cargo_crates`, `flower_planter`, `gear_sign`, `gondola`, `grave_spikes`, `great_cog`, `handcart`, `market_stall`, `music_organ`, `spell_altar`, `spellbook`, `street_clock`, `street_lamp`, `water_pump`, `workshop` |

- **The plugin's own folder wins.** `model(name)` looks there first, so an exported or same-named file is the one
  drawn. `names()` and `models()` stay the folder's alone.
- **Unused models cost nothing.** Each is read from the jar the first time it is asked for, never at start. Listing
  them reads only `library.json`; do not call `model(name)` for every row of a screen.
- **Every creature has** `idle`, `notice` and `click`, and nearly all `greet`. Bosses and monsters add `attack`,
  `hurt`, `death`, their own skills and, except the few that float, `walk`: see `Entry.animations()`.
- **None draws more than 48 HD pictures**; the cubes with the least to show are marked `@flat`.
- **Licences.** Only CC0, CC-BY, MIT and Apache-2.0 work, credited in the jar's `model-library/CREDITS.md`. A model
  with no clear licence, a re-upload or somebody else's character never goes in.

Adding one: put it in the `LIST` of `tools/model-library/build.py` and its source's licence in
`tools/model-library/licenses/`, then run
`python3 -I tools/model-library/build.py <folder of cloned sources> src/main/resources/model-library`. It normalises the
project, renames its animations and writes the index and the credits. `ModelLibraryTest` reads every model back.

## What a cube is drawn with

In this order:

1. **A name ending in `@something`.** `body@stone` and
   `trim@minecraft:gold_block` are those blocks. `blade@diamond_sword` is that
   item. `grip@mainhand`, `grip@offhand` and `crown@helmet` show whatever the
   carrier holds or wears in that slot, updated when it changes;
   `live.equip(EquipmentSlot.HEAD, hat)` (since 1.728.0) sets what that slot
   shows instead, on a body with no carrier too (a pet's hat), and `null`
   gives it back to the carrier. `face@head`
   forces the cube's texture onto a head, even a plain one. `pivot@hide` draws
   nothing. A group's `@` applies to every cube in it that has none of its own.
   A name that is no block or item is reported, and the cube is drawn from its
   texture.
2. **Its texture.** When every texel of every face matches the same block, the
   cube is that one block. When it has a design, the cube becomes a textured
   head, drawn as the block most of its texels are until the head's texture
   arrives. With `ModelOptions.heads` off, it stays that dominant block.
3. **No texture at all.** Light grey concrete.

Blocks come from the same measured palette as ragdoll bodies: concrete,
powder, terracotta, wool and a few flat stones, compared the way the eye
compares colours. A head is eight texels to a face, so a cube with finer detail
than that would be averaged: since 1.728.0 such a cube has **HD faces** instead
(see [HD faces](#hd-faces-since-17240)): it is drawn as its dominant block, never
a head, with its detailed faces laid on it as pictures. Small cubes with a
design look best as heads; large flat areas look best as blocks; faces with
eyes, markings or fine fur look best HD.

## HD faces (since 1.728.0)

A face with more detail than a head's eight texels is drawn as a pixel
picture: a text display of full-block glyphs, the renderer Screens draws
`Node.image` with, laid flat on the face. Pets and small mobs are seen up close,
so their eyes and markings stay sharp, and the model needs no skin upload at
all.

**Which faces.** A textured face is HD when its texel rectangle is wider or
taller than 8 and at least two of its texels differ (by more than 48 in RGB
distance) from the mean of their cell when the face is cut into 8 by 8 cells:
what an eight-texel head would have averaged away. Flat or gently noisy faces
stay blocks. The `down` face is never HD on its own (it is rarely seen). A cube
with any HD face becomes its dominant block, and every face of it with a design
(two texels or more that stray from the face's mean, small faces too) gets a
picture; plain faces just show the block. Cubes without an HD face are drawn
exactly as before.

| Marker | Effect |
| --- | --- |
| `eye@hd` (cube or group) | every textured face of it is a picture, `down` included |
| `fur@flat` (cube or group) | never HD: drawn as before (block or head) |
| `face@head` | a head, as before; never HD |

**How it is drawn.** Each picture rides the root with its cube and is posed
with the cube's own transform: on the face, a hundredth of a block out (scaled
with the model) so it never flickers into the block, turned to face out, and
stretched so the glyph grid covers the face exactly, following the cube's
rotation, inflate, the model's scale and Blockbench's face UV (mirrored and
turned UVs included). It is lit by the world, so it darkens at night with the
blocks around it, and Minecraft's face shade (up 1.0, down 0.5, north and south
0.8, east and west 0.6) is baked into its colours, since text is lit flat.
Clear texels stay clear and show the block. Glow and flashes outline it, a fade
shrinks it with its cube, and a model coming apart simply loses its pictures.
A tweak that hides a bone or draws it in another material does the same to its
pictures. `ModelOptions.withHdFaces(false)` turns it off and draws every cube as
before 1.728.0.

**Authoring for it.** Paint at two or more texels per model pixel (a 16-pixel
texture at 32x32, or a higher project resolution) and put the detail where it
matters: eyes, noses, markings. Keep large fur areas flat or softly shaded so
they stay plain blocks. Up to 96 texels a side are drawn; larger faces are box
filtered down. Mark a cube `@hd` to force it, `@flat` to keep it a block.

## Wearing one

```java
ModelInstance live = models.attach(carrier, "wisp", ModelOptions.DEFAULT
        .withScale(0.8)
        .withState(ModelState.ATTACK, "animation.wisp.lash")
        .withHeads(true));
```

| Option | Default | What it does |
| --- | --- | --- |
| `scale` | 1 | Size it is drawn at. Multiplied by the carrier's own `scale` attribute, so a mob that grows takes its model with it |
| `states` | none | The animation each state plays; a state left out is matched by name |
| `lookAt` | on | A bone called `head` (or the first whose name holds it) turns towards the carrier's target, or the nearest player within ten blocks, up to 70° aside and 40° up or down |
| `heads` | on | Cubes with a design may be textured heads |
| `hdFaces` | on | Faces with more than eight texels of detail are drawn as pictures over the cube's block (since 1.728.0; see [HD faces](#hd-faces-since-17240)) |
| `viewRange` | 48 | How far away it is drawn, in blocks |
| `hitboxes` | on | A model more than a quarter bigger than its carrier gets boxes of its own |
| `nametag` | on | The carrier's name is drawn above the model rather than at the carrier's own height |
| `tweaks` | none | What this wearer changes about the model without touching its file (since 1.321.0; see [Tweaks](#tweaks-since-13210)) |
| `budgeted` | off | It takes part in each viewer's budget (since 1.728.0; see [A budget per viewer](#a-budget-per-viewer-since-17240)) |
| `owner` | none | The player who always gets it in full detail (since 1.728.0) |
| `audience` | everyone | Who may be drawn it at all, within `viewRange`: a private preview for one admin or one player's collection screen. Applies to carriers too. Tested from the model's thread and an async pass, so it must be thread-safe (since 1.728.0) |

`attach` is called on the carrier's thread. It returns `null` when the plugin
has no such model or the server has no PacketEvents. A carrier that already
wears a model takes the new one instead.

## Playing

| State | Played |
| --- | --- |
| `idle`, `walk`, `run` | By itself, from how fast the carrier moves, sped up and slowed down with it so the feet do not slide. A model with no `run` walks |
| `attack`, `hurt`, `spawn`, `cast:<skill>` | When asked: `live.play(ModelState.ATTACK)`. The mob engine asks by itself |
| `death` | By `die`, held on its last frame |

An action plays **on top of** the base and takes only the bones it keys. A
swing that animates the arms leaves the legs walking. It fades in over 120 ms,
and a one-shot hands the bones back over its last 180 ms. A looping or
held action keeps them until `stop()` or the next action. A new base fades over
the old one in 250 ms.

`play` also takes an animation's own name, so a plugin can play anything the
model has.

### On a skill's beat (since 1.321.0)

`play(state, strikeInMillis)` fits an action to a wind-up. The animation
strikes on its `release` timeline key, else its `impact` key, else at its end,
and it is sped up or slowed down so that moment lands exactly when asked:
between a quarter and four times its own pace. What follows the strike plays at
its own pace, so a follow-through never drags. The mob engine fits every cast to
its wind-up, so the fist meets the ground when the skill lands and the warning
circle fills.

### Fight phases (since 1.321.0)

`phase(n)` moves the model to a fight phase. From then on a state plays the
phase's own animation where the model has one, and the usual one where it does
not: the options' choice for `p<n>:<state>`, then an animation called
`<state>_p<n>` (by its last part too), then one holding both the state and
`p<n>` as words. A cast's word is the skill's name: `slam_p2`. The base fades
over to its new clip; an action under way plays on. A phase's walk is never
taken for the walk: `walk_p2` is not matched by name in phase 1.

`resize(multiplier)` grows or shrinks it over half a second, and `glow(rgb)`
outlines it until told otherwise, under any `flash`. The mob engine does all
three from the phase's `size` and `glow` (see [mobs.md](mobs.md)).

### Events

`onEvent` hears the scripts of the animation's timeline keyframes, and the names
of its sound and particle keyframes, at the moment the animation reaches them.
That is how a skill's damage lands on the frame the fist hits the ground. A
keyframe's script can hold several lines, and each is an event of its own.
Listeners are told on the carrier's thread.

Since 1.324.0 an event that names a sound or a particle the server knows is
also played, where it happens: a sound key (`entity.iron_golem.step`) or a
Bukkit name, or a particle that needs no data (`cloud`, `minecraft:flame`).
Written `name@bone` it plays at that bone (`entity.iron_golem.step@foot_l`),
otherwise in the model's middle. Words the server does not know as either
(`release`, `impact`) are only told to listeners.

### Its shadow (since 1.324.0)

The carrier is invisible, and an invisible entity casts no shadow, so the root
every cube rides casts one: round, about as wide as the model's footprint, at
the carrier's feet.

### Ending

| Call | What happens |
| --- | --- |
| `die(false)` | Lets go of the carrier, plays `death` where it fell, then shrinks away |
| `die(true)` | The same, then comes apart; at once when it has no death animation |
| `comeApart()` | Every cube flies out from the middle, tumbles, bounces off the floor and the walls around it, slides to a stop and melts (see [Coming apart](#coming-apart-since-13210)). These are the model's own cubes, handed to the display module, so no second model is involved |
| `comeApart(x, y, z)`, `die(apart, x, y, z)` | The same, the cubes also thrown that way, blocks a second: away from the blow that killed it. The mob engine throws them away from the killer |
| `remove()` | Off every client now. A living carrier is shown again, armour and name included |

A model goes by itself when its carrier dies (it comes apart), is removed or is
unloaded with its chunk, and when the plugin that attached it is disabled.

## Feet on the ground (since 1.321.0)

A model with legs stands on the ground it is over: a step, a slab, a slope.

- **Which bones are legs.** Any bone whose name holds one of the words in
  [Naming for the engine](#naming-for-the-engine). The end of a leg is such a
  bone with no such bone below it.
  - *Upper, lower, foot*: the end is a `foot`, `paw`, `hoof`, `toe` or `ankle`
    and hangs off two leg bones. The hip and the knee bend so the ankle reaches
    its spot, and the foot keeps the turn its animation gave it.
  - *Upper, lower*: the end hangs off one leg bone (`leg_0` → `leg_0_low`). The
    hip and the knee bend so the lowest point of the lower bone reaches its spot.
  - *One bone*: nothing bends; the leg still tells the body how far to sink and tilt.
- **What it does.** Each pose, every sole is found where its animation put it
  and the ground under it is read, within reach of the leg. The body sinks to the
  lowest and tilts towards them, up to 22° front to back and 15° side to side,
  and each bending leg reaches its own ground, keeping the lift its animation
  gave it. A knee keeps bending the way it already bends; a straight one bends
  forwards. The ground is followed a third of the way each pose, so stepping onto
  a slab is a movement, not a jump.
- **Planted.** While the carrier walks, a sole that is down stays on the spot
  it was put down on until the animation lifts it or the body has gone more than
  60% of the leg's length past it. A foot does not skate. Standing, nothing is
  planted, and a teleport lets go of every foot.
- **What it costs.** Two passes over the bones and one ground read per foot per
  pose, read through a half-second cache, only while somebody is within the
  near distance and the carrier is on the ground. It fades in and out over a few
  poses, so a jump or a fall does not snap the legs.

## How it moves (since 1.329.0)

The base is not only idle, walk and run. Each tick the carrier is read: on its
feet, going up or coming down off the ground, in water, in the air with no
gravity (a flyer), or climbing. Each way of moving plays the base of its name
when the model has one, and the ground's idle, walk or run when it does not:

| The carrier | Base | Without it |
| --- | --- | --- |
| going up, off the ground | `jump` | what it was doing |
| coming down | `fall` | what it was doing |
| touching down after a third of a second in the air | `land`, as an action | nothing |
| in water | `swim` | idle, walk, run |
| in the air with no gravity | `fly` | idle, walk, run |
| up a wall or a ladder | `climb` | idle, walk, run |
| standing and turning fast | `turn` | idle |

Swimming, flying and climbing are paced by the speed it moves at along the way
it goes, so a climb up a wall is not read as standing still.

A spider-like carrier climbing a wall stands the model up the wall: it tilts
over a few ticks until its front points up and its belly to the wall, and its
legs stand on the wall, each reaching along the model's own up to the face in
front of it as they reach for the floor. On a ladder a model plays `climb`
without tilting.

`ModelInstance.hover(amplitude)` floats the whole model up and down by that
much, slowly: the root rises and sinks, every cube along with it. A mob with a
`HOVER` body floats by 0.12 blocks.

## Coming apart (since 1.321.0)

Every cube's flight is worked out once, on the server, the moment the model
breaks: thrown out from the middle and up, lighter cubes further, and away from
the blow when there is one; tumbling about its own axis; bouncing off the floor
(38% of its speed kept) and the walls (30%); landing on a slab at the slab's
height; sliding to a stop; lying still a third of a second, then melting into
the ground. It is handed to the display module as poses a tenth of a second
apart that the client glides between, so a cube costs a couple of dozen packets
however far it flies, and the server spends nothing on it afterwards.

The blocks are read as a cube asks for them and only where the server owns
them. The 160 largest cubes are worked out; any beyond fly the simple arc.

## Tweaks (since 1.321.0)

`ModelTweaks` is what one wearer changes about a model without touching its
file. A custom mob stores them with its model.

| Part | What it does |
| --- | --- |
| `offset` | Moves the model, in blocks: its own right, up and back, before it turns with the carrier |
| `bones` | Per bone, by name: `hidden`, or a `material` (a block or item) its cubes are drawn in instead. Every bone below it that says nothing of its own follows |
| `speeds` | Per state or animation name: how fast it plays, `0.1-10` |
| `hitbox` | One box of this width and height instead of the ones the model works out for itself |

### The editor

```java
models.tweakEditor("stone_golem", template.model().options())
        .title("{primary}&lMODEL TWEAKS {letters_black}» {highlight}" + template.id())
        .onSave(options -> store.save(template.withModel(template.model()
                .withScale(options.scale()).withTweaks(options.tweaks()))))
        .onCancel(() -> ModelMenu.open(player))
        .open(player);
```

A list editor whose rows are the bones it changes (add asks which bone, hidden
or not, and what to draw it in), with four buttons: SIZE & PLACE (scale and
offset), SPEEDS (one field per state), HITBOX, and PREVIEW, which stands the
model in front of the viewer for 30 seconds, turning slowly and playing each of
its animations, as the edits stand. Every field opens on its current value.
Nothing is written until save; any other ending takes the preview down and calls
`onCancel`.

## Bigger than its carrier

The carrier's own hitbox keeps working. A model more than a quarter wider or
taller than it gets up to four boxes of its own, laid along its long axis and
turned with it. A mob with a body of its own (see
[mobs.md](mobs.md#a-body-of-its-own-since-13260)) has its carrier grown to fill
the model, so it only needs them where one box cannot cover its shape.

The boxes are packet-only interaction entities, and since 1.327.0 they are held
to what the server holds a hit on any entity to:

- **A hit** is handed to the carrier as that player's attack only if the box is
  within the player's interaction range (the `entity_interaction_range`
  attribute, 3 by default, plus 0.75 for the box having moved between the
  client's frame and the server's tick), nothing solid stands between the
  player's eyes and the box, and at most once a tick per player. The vanilla
  attack weighs the player's attack cooldown as it does on any mob.
- **A projectile** that flies into a box (an arrow, a trident, a snowball, a
  fireball) is handed to the carrier where it entered, through Paper's
  `Projectile#hitEntity`, as if the carrier's own box had stopped it. One the
  carrier's own box takes anyway is left to vanilla.
- **Size**: they grow and shrink with the model, a fight phase's size or a
  SIZE skill, and move every tick it moves or turns.
- **Right-clicks** on them are dropped, as a right-click on a mob is: the
  player was clicking the model, not the block behind it.

## Models with no entity (bodies) (since 1.728.0)

A pet, a statue, a showcase: a model that needs no AI, no health and no
server entity at all stands on a **body**, a carrier made of nothing but its
position, which the library moves. Hundreds of them cost the server no entity.

```java
ModelInstance pet = models.spawn(owner, owner.getLocation(), "fox", ModelOptions.DEFAULT
        .withBudgeted(true).withOwner(owner.getUniqueId()));
if (pet != null) {
    ModelBody body = pet.body();
    body.follow(owner);
    body.name(Component.text(owner.getName() + "'s fox"));
    body.onClick((player, left) -> openPetMenu(player));
    body.fallback(EntityType.FOX, "baby/snow");
}
```

| `PluginModels` | Contract |
| --- | --- |
| `spawn(at, model, options)` | a model on a body standing at `at`, facing its yaw; it ticks in the region where it stands (following itself into the next region on Folia). `null` without such a model, PacketEvents or displays |
| `spawn(anchor, at, model, options)` | the same, ticking on the anchor's thread, so a pet near its owner lives in the owner's Folia region; removed when the anchor is (a player: when they leave) |

`ModelInstance.body()` returns the `ModelBody` (`null` for a worn model), and
`carrier()` is `null` for a body. Every `ModelBody` method is safe from any
thread; changes apply on the body's next tick.

| `ModelBody` | Contract |
| --- | --- |
| `location()` | where it stands, facing its body's yaw |
| `teleport(to)` | there at once, ending any walk |
| `moveTo(target, blocksPerSecond)` | a straight walk; the future completes on arrival or when a newer walk, a teleport or a removal replaces it, on the body's thread |
| `follow(leader)` | a companion, like a tamed wolf: past 4 blocks it walks after the leader (faster the further behind, up to 10 blocks a second) and stops 2-3 blocks short, each body a little different; standing, it strolls a little every 4-8 s and its head watches the leader; it is teleported behind the leader past 12 blocks, in another world, or after 3 s without getting closer. `null` stops. A `moveTo` takes over until it ends |
| `station(side, back)` (1.804.0) | its own place in a pack: blocks to the leader's right (negative: left) and further behind, so several companions of one leader do not walk inside each other. Call it again when the pack changes |
| `lookAt(point)` | the head turns there; `null` goes back to the leader or the nearest player |
| `face(yaw)` | turns its body there, 10° a tick, while it stands |
| `flying(true)` | no gravity: it hovers about 1.2 blocks over the ground and glides as the ground rises and falls (base `fly`) |
| `onClick(handler)` | `(player, leftClick)`, on the player's thread |
| `fallback(type, variant)` | what Bedrock players see (see [Bedrock players](#bedrock-players-since-17240)) |
| `name(component)` | the nametag above it, when its options draw one |

**How it moves.** Each tick, on its own thread: it steers in a straight line
towards its target and turns its body that way, 20° a tick. It follows the
ground under it, steps onto anything up to 0.6 of a block (a slab, a stair)
and jumps a full block with vanilla's arc (a jump of 0.42, gravity 0.08, drag
0.98), so the model plays `jump`, `fall` and `land` as a mob would. It falls
off ledges under gravity and floats on water (`swim`). Its speed, motion and
turn rate reach the model exactly as an entity carrier's do, so walk, idle,
jump, fall, feet on the ground and the head all work. There is no
pathfinding: a wall taller than a block stops it, and a walk that gets no
closer for 3 s ends with a teleport to where it was going. Blocks are read
only where the thread owns them (Folia); where the ground cannot be read it
neither falls nor climbs. A body at rest reads the ground under it twice a
second.

**Clicks.** A body always has one packet box, the model's size (or the tweak
`hitbox`), so it can be clicked even with `hitboxes` off. A left or right
click on it goes to `onClick` on the player's thread, held to the same checks
as a hit on a carrier's box: the player's interaction range, nothing solid in
the way, once a tick. It never becomes an attack.

**Ending.** `die`, `comeApart`, `fade` and `remove` work as on a carrier: the
model lets go of its body (walks end, Bedrock mobs go) and dies where it stood.

## Placed models that react (since 1.800.0)

A model that stands somewhere and answers the players around it: a lobby statue that grows
while looked at, greets whoever walks up and plays an animation when clicked. No entity is
involved; every viewer is drawn a copy of their own (a [body](#models-with-no-entity-bodies-since-17280)
pinned in place), so what one player does to it shows only to them.

```java
PlacedModel knight = Models.of(this).place("practice", "knight", location,
        ModelOptions.DEFAULT.withScale(1.2).withViewRange(32),
        ModelReactions.DEFAULT.withHover(8, 1.18, -1, "ITEM_ARMOR_EQUIP_DIAMOND|0.8|1.2"));
knight.onClick((player, left) -> sendToServer(player, "practice"));
```

| Reaction | What happens |
| --- | --- |
| Hover | The player looks at its box (the model's width and height times its scale) from within `hoverRange`, with no block in the way: it grows to `hoverScale` over half a second, outlines in `hoverGlow`, plays `hoverAnimation` (`notice` by default) and the player hears `hoverSound`. It shrinks back as they look away. |
| Greet | A player walks within `greetRange`: it plays `greetAnimation` (`greet`) for them, at most once per `greetCooldown`, and not while they look at it. |
| Click | A click on the model, or a swing anywhere while hovering it: it plays `clickAnimation` (`click`), the player hears `clickSound`, then the handler runs on their thread. |

- The model's own `idle` plays all the time, and its head turns to the viewer when the options
  have `lookAt`. An animation the model lacks is skipped.
- `moveTo`, `glow`, `reactions` and `visibleIf` change it without drawing it again; `update`
  (another model or other options) draws every copy again.
- `paused(true)` stops its hover, greeting and click animation; clicks still reach the handler.
- Bedrock players are never drawn one: show them an NPC or a mob of your own.
- Every copy is a whole model: a placed model costs its cube count per viewer within the view
  range. Keep lobby statues to the few that matter, or lower `viewRange`.

Source: `PlacedModel`, `ModelReactions`, `internal/PlacedModelImpl`, `internal/PlacedModelRuntime`.

## A budget per viewer (since 1.728.0)

A spawn with forty pets would send every player forty full models. A model
with `withBudgeted(true)` takes part in each viewer's budget instead. Four
times a second (one async pass), per viewer, the budgeted models within their
view range are ranked by distance, the viewer's own (`withOwner`) first:

| Rank | Drawn |
| --- | --- |
| the first `model-budget-full` (default 6) | in full, at their distances, as any model |
| the next `model-budget-head` (default 10) | only the head: the cubes of the bone called `head` and every bone below it, or the 6 largest cubes when there is none, a pose every fourth tick |
| the rest | not at all, for that viewer |

A player's own model is always in full, even with `model-budget-full: 0`. A
model keeps the level it holds against one up to 2 blocks nearer per level
(4 to stay in full), so two at about the same distance do not swap back and
forth. Both keys are in `plugins/ExyliaLib/displays.yml`, beside
`max-model-parts`; servers with the file gain them with these defaults. A
head counts as its own cubes in the ceiling, and nothing about it changes for
models without `budgeted` (mobs).

## Bedrock players (since 1.728.0)

Bedrock clients (Geyser, `Clients.isBedrock`) draw no display entities, so a
body sends them no displays at all. With `fallback(type, variant)` each Bedrock
viewer in range is sent a [client mob](clientmobs.md) of that vanilla type
instead, which walks after the body (the client gliding it), turns to its
facing when it stops, and is teleported when it falls 6 blocks behind. The
variant is Minecraft's own name as in `ClientMob.variant`; a part `baby`
(`"baby/snow"`) draws it as a baby; the body's name is its name. A click on
it goes to the body's `onClick`. With no fallback type Bedrock players see
nothing. A worn model still shows Bedrock players the carrier's own body.

## What it costs

- **One teleport a tick for the whole model, while it moves.** Every cube rides
  one invisible root display, and the client glides the root after the carrier
  over two ticks. A cube's pose is sent only when it changed, with an
  interpolation as long as the gap to the next one, so the client draws every
  frame in between.
- **Three distances.** Within 16 blocks a viewer gets a pose every other tick,
  within 32 every fourth, and beyond that every eighth, with only the larger
  third of the cubes (at least six). A viewer moves to the next distance only
  two blocks past its edge, so standing on one does not swap the small cubes in
  and out.
- **A ceiling, counted in viewers.** `max-model-parts` in
  `plugins/ExyliaLib/displays.yml` (default 30 000) is cubes multiplied by the
  players drawing them. Past three quarters of it every viewer is drawn one
  distance further away, and past all of it two. Nothing is refused: a crowded
  fight loses detail, not models. `0` removes the ceiling.
- **Who is drawn it is who tracks the carrier.** On Paper the model's audience is
  the carrier's own tracker, read every five ticks, so a player sees the model
  exactly when the server would show them the mob. On Spigot it is everyone in
  the world within `viewRange`, and somebody already watching keeps it until
  they are eight blocks further than that, so walking along the edge does not
  blink it.
- **What a turn costs (since 1.329.0).** A display turns with its own pose, not
  with what it rides, so every cube is sent again when the model turns. A slow
  turn is sent three degrees at a time, the client gliding between, and the
  exact facing once it stops; a turn as fast as the pose period still sends
  every cube each pose.
- **The real count**, per near viewer, for a model of `n` cubes: walking in a
  straight line with a walk animation that moves every bone, `n` pose packets
  every other tick plus one teleport a tick (`10n + 20` a second; 620 for 60
  cubes). Standing and breathing, only the cubes of the bones the idle animation
  moves. Standing still with no animation, nothing at all. A middle viewer gets a
  quarter of that and a far viewer a sixteenth, of the larger cubes only. A
  hovering body adds one teleport a tick for its float.
- **A body (since 1.728.0)** costs no entity on the server, and per viewer the
  same packets as a worn model plus one box. A budgeted model past a viewer's
  budget costs that viewer nothing; a head costs its own cubes.
- **Counting (since 1.728.0).** `ModelRuntime.packets()` is the number of model
  packets sent since start, each counted once per viewer (a spawn counts two),
  and `ModelRuntime.models()` the models on now. Debris handed to the display
  module and Bedrock fallback mobs are not counted. Read them from a debug
  command to measure many models.
- **HD faces (since 1.728.0)** are drawn only to viewers within 16 blocks;
  further away the cube's block is all there is. Each face is four text
  displays (a glyph is eight font pixels in a nine by ten cell, and four nudged
  copies close the gaps), counted in `max-model-parts` like cubes. Their text
  is sent once, when they spawn for a viewer: about 30 bytes a run of one
  colour (texels within a hair of their run's colour join it, so fur noise does
  not cost a run each). The ember fox's 14x12 face is 45 runs, about 2 KB a
  copy and 8 KB a face; its whole HD head (four faces) about 26 KB, once per
  viewer who comes within 16 blocks. Every pose after that is transform only,
  about 70 bytes per copy, sent with its cube and only when its cube moved.
  A typical 24-cube pet with 8 HD faces is 25 displays (cubes plus root) and
  32 pictures: 57 for a near viewer, 25 further away. The picture is built
  once per texture face, when the file is read, and shared by every wearer. A
  budgeted model's head tier draws no pictures, only its blocks.
- **Measured (2026-12-09, ExyliaPets, Paper 1.21.4 with about 50 plugins, uvideo):**
  30 mineflayer players wandering within 8 blocks of each other, each with 3
  pets out (90 bodies, budget 6 full + 10 heads, HD faces on). Server MSPT
  average over one minute 8.0 ms (TPS 20) against 2.2 ms for the same 30
  players with no pets: about 0.065 ms of tick per pet. One observer in the
  middle held about 180 block, 30 item and 140 text displays within 40 blocks
  (the budget, not 90 pets), receiving about 2 800 metadata, 430 teleport and
  250 move packets a second against near zero without pets. Bot scripts:
  `test-servers/bot/pets-load.js` (`PREFIX`, `COUNT`, `PETS`, `HOLD`).
  Other numbers here are design figures.

## Resource-pack mode (since 1.728.0)

Optional, off by default. With it, a player whose client has the pack is drawn
**one item display per bone** holding all that bone's cubes with their real
textures, exactly as in Blockbench; everybody else (Bedrock, clients older than
1.21.4, players who declined the pack) keeps the cubes, decided per viewer.

### What it costs

| A 20-cube pet (ember fox) | Entities per near viewer |
| --- | --- |
| Without the pack | 21 (cubes and root), plus up to 32 HD pictures |
| With the pack | 12: 10 bones, the `@helmet` cube, the root |

Plus its click box and nametag either way. A bone is one display at every
distance, so far viewers are sent every bone (there are few) and only the
larger of the cubes left outside the pack. Poses cost the same per display as
cubes, so a walking pet sends about half the packets. The pack is built in the
background from the models already read; the server pays nothing per tick.
`max-model-parts` counts pieces like cubes.

### Setting it up

Since 1.764.0 the models are one part of the library's [resource pack](pack.md): turn it on in
`plugins/ExyliaLib/pack.yml`. The keys below, in `plugins/ExyliaLib/models.yml` (`ModelPackSettings`,
`/exylialib reload` applies it), still apply while `pack.yml` is off:

| Key | Default | What it does |
| --- | --- | --- |
| `model-pack` | `off` | `off`, `send` or `external` |
| `model-pack-port` | `8163` | `send`: the port the library serves the pack on |
| `model-pack-url` | empty | `send`: the address players download it from, `http://host:port`. Nothing is offered while empty |

- **`send`**: the library serves the zip itself (the JDK's
  `com.sun.net.httpserver`, two daemon threads, only the pack, at
  `<url>/<sha1>.zip`) and offers it to every Java 1.21.4+ player as they join
  with `Player#addResourcePack(id, url, sha1, null, false)`: optional, never
  forced. A player is drawn the pack's models once their client reports
  `SUCCESSFULLY_LOADED` for that pack's hash; declining or failing keeps the
  cubes. Open the port to players.
- **`external`**: the zip is written to `plugins/ExyliaLib/model-pack.zip` for
  you to merge into the server's own pack. Every Java client of 1.21.4 or newer
  (`ClientVersions`; Bedrock never) is then assumed to have it, so merge it
  again whenever a model changes.
- Needs a **1.21.4 or newer server** (the `item_model` component); on 1.21.1
  it reports once and stays off.

The pack holds every model in every plugin's `models` folder. It is built a
couple of seconds after the last change (a plugin registering its models, a
`.bbmodel` saved in Blockbench) and, when its hash changed, offered again to
everyone (`send`, replacing the old one by its id) or written again
(`external`). Each live model compares a fingerprint of its own files with the
pack's: a model saved again is cubes for everybody until the new pack reaches
them, never a missing model. Models put on before the mode was turned on keep
their cubes until they are put on again.

`Models.pack()` (`ModelPack`): `mode()`, `isReady()`, `hash()`, `models()`,
`pieces()`, `report()` (what each model could not put in the pack), `has(player)`,
`rebuild()`, `file()`.

### The files

Per model, `exylia:<plugin>/<model>/<piece>` in lower case:

- `assets/exylia/items/<plugin>/<model>/<piece>.json`, the 1.21.4 item
  definition the display's `item_model` names;
- `assets/exylia/models/model/<plugin>/<model>/<piece>.json`, the bone's cubes
  in the bone's own space, Blockbench's UVs (scaled to 0-16), face turns and
  inflate kept;
- `assets/exylia/textures/item/model/<plugin>/<model>/<index>.png`, the
  project's embedded textures. Under `item/` because the blocks atlas already
  reads every namespace's `textures/item`; no atlas file to merge.
- `pack.mcmeta`: `pack_format` 46 with `supported_formats` 46-99 and
  `min_format`/`max_format` for 1.21.9+. Entries are sorted and time-stamped
  alike, so the same models always make the same bytes and hash.

### Limits

- **Coordinates.** Minecraft keeps an element within -16..32. A bone is laid
  out about its pivot at the model's middle; one that reaches more than 24
  pixels from its pivot is written smaller and its display grows it back.
- **Turns.** An element turns about one axis in 22.5° steps up to 45°. A cube
  turned any other way (30°, or about two axes) gets an item model of its own,
  laid out about its own pivot, and its display carries the turn: one display
  more, still textured. `report()` counts them per model.
- **What stays a display of its own**: named cubes (`@stone`,
  `@diamond_sword`), equipment (`@mainhand`, `@helmet`), untextured cubes and
  faces whose texture is not embedded. `@hide` draws nothing, as ever.
- **Tweaks.** A bone a tweak hides or draws in another material is not drawn
  from the pack: its cubes are drawn as the tweak says, for everybody.
- **Everything else works the same**: animations, feet, the head, glow and
  flashes (the outline is the display's), equipment, fading, coming apart (a
  bone flies as one piece), the budget's head tier (only the head bone's
  pieces) and HD faces for viewers without the pack (the pack needs none).
- Meshes are still left out.

## Molang (since 1.728.0)

A keyframe value may be an expression, in a Blockbench project or a Bedrock
animation file. It is compiled once and evaluated every time the clip is
sampled, then interpolated like a number (linear, catmull-rom, bezier, step).

- Numbers, `+ - * /` (division by zero is 0), unary `-` and `!`, parentheses,
  `< > <= >= == !=`, `&& ||`, `?:`, `??` (the left side when it is a set
  variable, else the right), `true`, `false`.
- `math.sin cos asin acos atan atan2` in **degrees**, and `abs clamp lerp
  lerprotate pow sqrt floor ceil round trunc mod min max exp ln sign pi random
  random_integer die_roll hermite_blend`.
- `query.anim_time` (seconds into the clip), `query.life_time` (seconds the
  model has existed), `query.ground_speed` (blocks a second); `q.` is short for
  `query.`.
- `variable.x` / `v.x` (unset reads 0), `temp.x` / `t.x`, statements split by
  `;`, assignments `v.x = expr;` and `return expr;`. Without a `return` the last
  statement is the value. Names are case-insensitive.
- A game plugin sets a variable with `ModelInstance#variable(name, value)`.

Unknown functions or queries read 0 and a parse error makes the key read 0; both
are reported once with the file and the animation. Evaluating never throws.

```
breathing (rotation x):  math.sin(query.anim_time * 120) * 0.4
```

Not supported: `anim_time_update`, `blend_weight`, loop and start delays, loops,
strings, arrays, structs and `geometry.`/`texture.` names.

## What it does not do

- **No meshes.** A mesh element is reported once and left out, in the
  resource-pack mode too. Locators and null objects are left out silently.
- **Only a Molang subset** (see below). A keyframe whose expression uses
  anything else reads 0 for that part and is reported once. `anim_time_update`,
  `blend_weight` and the loop and start delays are reported and ignored. Ragdoll
  animations still report and leave out Molang keyframes.
- **Boxes do not grow.** A model resized by a phase keeps the boxes it was
  given; the carrier's own hitbox grows with its scale attribute as ever.
- **Feet read the ground under them, not beside them.** A foot over the edge of
  a block stands on whatever is below its sole's middle.
- **No shear.** A bone scaled unevenly that also turns a child by something
  other than right angles is drawn with the child's rotation and the scale
  multiplied axis by axis. Blockbench shears there, and a display entity cannot.
- **Bedrock players** (Geyser) see the carrier's vanilla body: their client has
  no display entities. A body shows them its fallback mob, or nothing (since 1.728.0).
- **Bodies do not pathfind** (since 1.728.0). They walk straight, step up one
  block, and are teleported when walled off; they do not collide with entities,
  climb ladders or swim down.
- **`rideOn` displays on a carrier** are replaced by the model's own passenger
  list for that carrier.

## Threads and lifecycle

- `Models.of`, `model`, `names` and `reload` are safe from any thread. The
  folder is read on whichever thread asks first after it changed.
- `attach` runs on the carrier's thread. `spawn` is safe from any thread; a body
  ticks on its anchor's scheduler, or at the place it stands.
- Every `ModelInstance` method is safe from any thread. Requests are queued and
  done on the carrier's next tick.
- Each model ticks on its carrier's scheduler. Once it lets go of the carrier,
  it ticks on the scheduler of the place where it fell. A sweep once a second
  takes off every client any model whose ticks stopped: the carrier went away
  in a way no event reported.
- On Folia no block is read outside the carrier's own region: the ground under
  a foot, the wall a climber stands on, the blocks a cube bounces off when it
  comes apart and the line of sight of a box hit are each skipped where the
  region is not the thread's own (a foot then keeps its animation's height).
  A mob with a body drops a target in another region.
- `Models.release(plugin)` runs in `ExyliaLib.onPluginDisable`, and
  `Models.releaseAll()` on shutdown. Nothing outlives its plugin.
- Reload: nothing here is derived from the palette, so there is no
  `invalidateAll`. The folder reloads itself.

## Source and tests

- Public: `model/` — `Models`, `PluginModels`, `Model`, `ModelInstance`,
  `ModelOptions`, `ModelState`; `util/mob/MobModel`, `MobTemplate.model`,
  `MobCodec.encodeModel`/`decodeModel`.
- Internal: `model/internal/` — `BbModelReader` (the project, textures, looks,
  in-file and Bedrock animations), `Rig`, `Look`, `Clip`, `Poser` (every pivot
  and convention, in one place), `Controller` (layers, fades, events, death),
  `LiveModel` (drawing, distances, boxes, heads, ending), `ModelRuntime`
  (registry, ceiling, sweep), `ModelFolder`, `ModelPackets` (the only class
  naming PacketEvents). Shared with ragdolls: `util/internal/KeyTrack`
  (sampling, catmull-rom, bezier), `util/internal/BedrockKeys` (the Bedrock
  keyframe walker), `ragdoll/internal/SkinCubes.painted`, `BlockPalette`,
  `RagdollTextures`, `SkinTextureQueue`. Display packets come from
  `DisplayRuntime.sink()`.
- Since 1.321.0: `ModelTweaks`, `ModelTweakEditor`, `PluginModels.tweakEditor`,
  `ModelInstance.play(state, millis)`/`phase`/`resize`/`glow`/`comeApart(x, y, z)`/
  `die(apart, x, y, z)`, `Model.animationFor(state, options, phase)`; internal
  `Legs` (limbs, two-bone IK, planting), `Debris` (the flight integrator), and
  `Poser.bones`/`parts`/`reworld`/`sole`. `effect/internal/LiveBars` keeps the
  boss bars of [mobs](mobs.md).
- Since 1.728.0: `ModelBody`, `PluginModels.spawn`, `ModelInstance.body`,
  `ModelOptions.budgeted`/`owner`/`audience`, `DisplaySettings.modelBudgetFull`/
  `modelBudgetHead`, `ModelRuntime.packets`/`models`/`budget`; internal `Body`
  (the body's walking, following, clicks and Bedrock mobs), `BodyPhysics`
  (ground, steps, jumps, falls, water, hover, the follow rules) and `Budget`
  (the per-viewer ranking). `BodyPhysicsTest` covers flat walking, arriving,
  slab steps, the one-block jump arc, a two-block wall stalling, falling off a
  ledge, unreadable ground, floating, hovering and the follow distances and
  speeds; `BudgetTest` the ranking, the owner first and the hysteresis.
- Since 1.728.0 (resource-pack mode): `ModelPack`, `ModelPackSettings`
  (`models.yml`), `Models.pack()`; internal `PackBuilder` (plan, item models,
  zip; pure), `PackRuntime` (build, serving, who has it), `PackItems` (the
  1.21.4 `item_model` item), `Poser.pieces`, `Look.Skin`, `Rig.textures`.
  `PackBuilderTest` covers the plan (bones, turned cubes, named cubes left out),
  the 22.5° rule, UV scaling and turns, a golden item model, the -16..32 limit
  with shrinking, that a piece's display puts every cube exactly where its own
  display goes (an animated, turned, scaled model), zip determinism and
  `pack.mcmeta`, and every ExyliaPets model (skipped when that checkout is
  absent; it writes `build/model-pack/pets-pack.zip`).
- Tests: `LegsTest` covers leg names, the two-bone solve (reach, bone lengths,
  knee direction, out of reach), flat ground changing nothing, a step under one
  foot and a planted foot staying put while the body walks on. `DebrisTest`
  covers determinism, never falling through the floor, lower bounces, walls,
  a blow's direction and slabs. `ControllerTest` covers fitted casts, the
  fitting's limits, per-state speeds and a phase's own walk. `ModelReadTest`
  pins the Blockbench 5 keys, the `ZYX` order and the facing to Blockbench's
  source, and the phase lookup. `ModelBudgetTest` covers the distance
  hysteresis. `MobCodecTest` covers tweaks and a phase's size and outline.
- Tests (1.317.0): `ModelReadTest` checks pivots and rotations against hand-worked
  Blockbench numbers, the yaw, the scale, the Bedrock signs, linear and bezier
  sampling, Molang reports, events, markers, colour matching, heads, state
  matching, block models and Bedrock exports. `ControllerTest` covers walk and
  run with hysteresis, fades, actions keeping the bones they don't key, one-shot
  hand-back, events once per pass, and death. `ModelBudgetTest` covers the
  ceiling's pressure. `MobCodecTest.modelRoundTrip` covers storage.

## Shape checks for display models (1.688.0+)

`net.exylia.lib.model.ShapeCheck` is for a plugin's tests over models it builds from block displays (not Blockbench
models): `stretched(box, 2.4)` (a part far out of proportion; thin plates pass), `floating(parts, floorY)` (parts that
reach the floor through no chain of touching parts; check at rest and at both ends of every animation), and
`overlaps(things, box, allowed)` / `Box.outsideFlat(bounds)` for footprints of placed things. Pure arithmetic, no
server. Reference: ExyliaTycoon `ModelShapeTest` and `base/Footprints`.
