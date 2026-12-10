# Display module

Solid objects that move by themselves, sent as packets. Swords that fall out of
the sky, shockwaves of real blocks, a body that comes apart into the floor it was
standing on — the effects particles cannot do.

## Using

Almost nobody touches the API. A display effect is written in the same
`effects` list every other effect is written in, and the sequence module draws
shapes out of displays exactly as it draws them out of particles:

```yaml
effects:
  # Twelve swords that fall out of the sky in a ring, spinning as they come.
  - '[CIRCLE] NETHERITE_SWORD;as:item;radius:2.6;points:12;from:0,9,0;to:0,0,0;spin:2;axis:x;life:0.9;face_out:true;light:15'
  # The floor buckling: a ring of blocks, flattened, growing outwards.
  - '[CIRCLE] CRYING_OBSIDIAN;as:block;radius:0.3;points:20;size:0.1;size_to:1.4;to:0,0.2,0;life:0.5;light:15'
  # One item, thrown up, tumbling, falling back down.
  - '[DISPLAY] TRIDENT;from:0,0.5,0;to:0,4,0;gravity:14;spin:3;axis:z;life:1.4;size:1.5'
```

The API, for the cases configuration cannot describe:

```java
PluginDisplays displays = Displays.of(this);

DisplayModel blade = DisplayModel.item(new ItemStack(Material.NETHERITE_SWORD))
        .glow(0xFF6B9D)
        .light(15);

DisplayMotion thrown = DisplayMotion.builder()
        .life(1200)
        .from(0, 7, 0).to(0, 0, 0)
        .spin(Rotation.Axis.Z, 3)
        .build();

displays.show(blade, thrown, where, observers);
```

Two movements with their own easing go one after the other with
`DisplayMotion.chain(rise, fall)` (since 1.197.0). Each segment writes its
offsets relative to the spawn point, so a segment starts where the previous one
ended by being written that way. An effect whose shape is only known when it
plays (a line to a target, a warning circle on the ground, a number rising out
of a hit) is built with `Vfx`, `Telegraphs` and `Indicators`: see
[vfx.md](vfx.md).

## The client does the animating

A display is told a pose and how long it has to get there, and draws every frame
in between at the viewer's own frame rate. A two-second animation is about six
packets a viewer, and it is smooth on a server running at fifteen ticks a
second, because the smoothness never depended on the tick rate.

That is the whole reason this module exists. Moving something by sending its
position every tick is a twenty-frames-a-second animation that gets worse under
load, and it is what a particle trail pretending to be an object looks like.

## Not a replacement for particles

Displays give an effect weight, silhouette and shadow. Particles give it light,
smoke and atmosphere. Effects that look expensive are both: a shockwave of block
displays with dust around its edge reads as an impact, and either half on its own
reads as a tech demo.

## Written in a sequence

Any shape line becomes a display line by naming what it is drawn with:

```
[CIRCLE] NETHERITE_SWORD;as:item;radius:2;points:12
[CIRCLE] FLAME;radius:2;points:12
```

Everything the shape already understood still applies — `radius:`, `points:`,
`ticks:`, `interval:`, `rotate:`, `face:`, `scale:`, `y:` — because the geometry
never knew what it was being drawn with. `[DISPLAY]` is the same thing with one
point, for a single object.

### What to draw

| `as:` | The head of the line is |
| --- | --- |
| `item` | an item name, `NETHERITE_SWORD` |
| `block` | a block name, or a full block state like `oak_stairs[facing=east]` |
| `head` | a base64 texture, or `{killer}` or `{victim}` for a face |
| `text` | the line itself, in the usual formatting; `%name%` values of the play are filled in when it plays (since 1.272.0) |

Since 1.272.0 an `as:item` head can be `{item:reward}`: the item is whatever
the play supplied under that name with `SequenceTarget.item("reward", stack)`
(the reward a crate rolled, the face an orb lands on). A play that supplied no
such item draws nothing for that line.

`{killer}` and `{victim}` are resolved from players who are on the server, so
they cost no lookup and never wait on anything. A player who has already gone
leaves a plain head rather than delaying the effect.

### How it moves

| Parameter | What it does | Default |
| --- | --- | --- |
| `life:` | seconds it exists | `1` |
| `from:x,y,z` | where it starts, relative to its point | `0,0,0` |
| `to:x,y,z` | where it ends | `0,0,0` |
| `rise:` | shorthand for `to:0,n,0` | |
| `gravity:` | falls at this many blocks per second squared, on top of the line | `0`; vanilla is about `32` |
| `ease:` | how the movement is spread over its life: `in`, `out`, `in_out`; since 1.197.0 also `back` (overshoots and settles), `bounce` and `elastic`; since 1.272.0 every curve `DisplayMotion.Easing` names (`anticipate`, `snap`, `hold`, `quart_out`, `easeInOutSine`, ...) | `linear` |
| `spin:` | turns over its whole life; `x,y,z` for a tumble on three axes at once | `0` |
| `axis:` | which axis a single-number spin turns around: `x`, `y` or `z` | `y` |
| `orbit:` | turns each point carries round the anchor over its life | `0` |
| `vary:` | how much the pieces differ in size from each other, as a fraction | `0` |
| `size:` | size it starts at; one number, or `x,y,z` for a plate, a pillar or a blade | `1` |
| `size_to:` | size it ends at | same as `size` |
| `tilt:` `roll:` `turn:` | a fixed rotation, in degrees | `0` |
| `face_out:` | each point faces away from the centre | `false` |
| `pull:` | how far towards the centre each point travels: `1` reaches it, a negative number throws it outwards | `0` |
| `glow:` | outline colour: a name, `#rrggbb` or a `{palette}` token; since 1.272.0 also a value of the play, `glow:%tier_color%` | none |
| `light:` | fixed light level, `0` to `15` | the light where it stands |
| `model:` | custom model data, for a resource pack model | none |
| `billboard:` | `FIXED`, `VERTICAL`, `HORIZONTAL` or `CENTER` | `FIXED`, `CENTER` for text |
| `hold:` | item display context: `0` the model itself, `5` head, `7` dropped, `8` item frame | `0` |
| `view_range:` | how far away it is drawn, as a multiple of the client's entity distance (since 1.272.0) | `1` |
| `cull:` | the box tested against the screen edge, `w` or `w,h` in blocks; give a wide piece one or it vanishes when its centre leaves the screen (since 1.272.0) | none |
| `background:` | text only: panel colour (name, `#rrggbb`, `{palette}`) or `none`; `background_alpha:` 0-255 (64) (since 1.272.0) | none (the client's panel before 1.311.0) |
| `opacity:` `see_through:` `text_shadow:` `align:` `line_width:` | text only: text alpha 0-255, drawn through walls (`true`), drop shadow (`false`), `left`/`center`/`right`, wrap width in pixels (200) (since 1.272.0) | |

`gravity:` is added to the straight line rather than replacing it, so "throw it
four blocks east and let it drop" is two independent numbers instead of one
solved trajectory. An effect is choreography, not physics.

`orbit:` is the movement a straight line cannot express, and the one that
separates a shape that appears from a shape that is alive: a ring that turns as
it closes, a swarm that circles, debris that curves away instead of leaving on a
rail. With `face_out:` the models turn with it, so a blade stays tangent.

`vary:0.4` gives the pieces of one shape sizes that differ by up to two fifths.
A dozen fragments cut to exactly the same size read as a pattern; the same dozen
varying read as rubble. It is a hash of where each point is, not a random
number, so the effect is the same every time it plays.

`spin:0.5,2,1` tumbles on three axes at once. One axis is a wheel and reads as
machinery; nothing thrown in the world spins about exactly one axis, and the eye
knows it even when it cannot say why.

`face_out:` is what turns twelve swords into a ring of blades rather than twelve
swords lying the same way, and `pull:` is what sends them inwards: together they
are a ring that closes on whatever is in the middle.

`pull:` read backwards is the other half of the module's range. A tight sphere of
block displays with `pull:-8` is every fragment of a floor thrown outwards from
where it stood, and with `gravity:` on top of it, thrown outwards and falling —
which is what an explosion looks like and what a particle cannot be. `turn:` is next to it because which way a model's own
geometry points is a fact about that model: a resource pack whose blade reads
sideways is corrected with a number, not a rebuild.

### Following whoever set it off

Since 1.148.0. A display normally stays where it was drawn, which is right for a
crater, a rift or a sigil written on the floor — the place is the effect. An
effect that belongs to a **player** says so:

```
[CIRCLE] REDSTONE_BLOCK;as:block;radius:1.5;points:18;y:0.04;orbit:0.45;life:6;follow:true
```

| `follow:` | Carried by |
| --- | --- |
| `true`, `source` | whoever set the sequence off |
| `victim`, `target` | whoever it happened to |
| absent, `false` | nothing; it stays where it was drawn |

The pieces are **seated on that entity**, so the client carries them along with
it: nothing is sent while the player runs, the effect is never a tick behind
them, and it costs exactly what a still one costs. Reading the player's position
every tick and teleporting every piece would be an order of magnitude more
packets and, on Folia, a read of an entity the drawing thread does not own.

The shape keeps its shape: a ring's own points and whatever the anchor had over
the mount are folded into each piece's motion, so a ring of twelve is still a
ring of twelve, around the player, wherever they go.

Two things are worth knowing before using it:

- **Everything it rides is relative to the mount point**, which is where the
  client seats a passenger — near the feet. `y:` is how a line is raised to sit
  around the chest or over the head.
- **Particles never follow.** They are drawn once, where they are drawn. A
  following effect is displays, with particles as the light around the moment it
  starts.

### Repeating a line on a beat

Any line at all — a shape, a sound, a ring of blades — takes `repeat:` and
`every:`, and a shape also takes `turn_each:`.

```
[CIRCLE] NETHERITE_SWORD;as:item;radius:3;points:6;repeat:5;every:0.1;turn_each:12
```

Five rings a tenth of a second apart, each twelve degrees further round. Written
out by hand that is five copies of a line with four delays threaded between
them, which is why nobody tunes a rhythm once they have written one.

### Making a movement land

A straight line at a constant rate is a thing sliding. Three parameters turn it
into a blow, and effects that feel weak are usually missing all three.

- **`ease:in`** holds the movement back and then spends it. A sword that covers
  a tenth of its distance in the first half of its life and the rest in the
  second half reads as a wind-up and a strike, from the same two numbers.
- **`gravity:`** is for debris, not for slams. It is added to the line rather
  than replacing it, so `from:0,9,0;to:0,1,0;gravity:40` descends eight blocks
  *and then* falls another twelve, straight through the floor. Aim a slam with
  `ease:in` and leave gravity for things thrown outwards, where a gentle drop
  reads as weight: half of `gravity` times the life squared is how far it falls,
  so a second in the air wants a `gravity:` of about `5`, not `50`.
- **`size:3,0.15,3`** is a block flattened into a plate. Grown outwards from
  nothing it is a shockwave; stretched the other way it is a pillar or a blade
  far too large to be an item. The models are blocks the server already has.
- **`size_to:`** slightly larger than `size:` on impact, or slightly smaller on a
  wind-up. A few percent is enough; it is the difference between an object
  arriving and an object being placed.

Then give the impact a second line at `ease:out` — dust, a ring, a block
shockwave settling — and the whole thing has a beginning, a middle and an end.

### Which way a model points

Worth knowing before writing rotations, because it is not guessable:

- An item model is a flat plate standing in the model's **XY plane**, facing
  **south**. A sword's tip points up and to the right, at forty-five degrees.
- So a blade is aimed with **`roll:`**, which turns it within its own plate, not
  with `tilt:`, which tips the plate over. `roll:135` puts a sword tip-down;
  `roll:315` puts it tip-up; `roll:225` lays it point-first along its own face.
- The turn runs the opposite way from the one the right-hand rule suggests for a
  viewer looking at the face, which is worth stating because getting it backwards
  is invisible in review and obvious in game: every blade comes out horizontal.
  If a model reads upside down, add 180; if it reads sideways, add or take 90.
- `face_out:` and `turn:` are applied **after** `roll:` and `tilt:`, so a blade
  is aimed in its own axes first and swung into place second. That is the order
  a ring needs; the other way round tips every blade of the ring differently.
- A block display is a cube and needs none of this.

`light:15` is worth setting on nearly every effect. A display lit by the world is
black at night and black in a cave, and an effect that disappears after sunset is
an effect players report as broken.

## Animations that change while they play (since 1.272.0)

What a lottery reveal needs: something that keeps moving while the server
decides, and then lands where the server decided.

### Changing what it draws

A `DisplayHandle` changes its look without a respawn. Each call is one metadata
packet per viewer, and the client keeps interpolating whatever pose it was
drawing towards.

```java
orb.showing(nextFace);                       // an item display's item
label.text(Text.of("{success}%reward%").build());
label.text(viewer -> viewer.equals(opener) ? youWon : theyWon);
orb.glow(0xFFD700);  orb.glow(-1);           // outline on, off
orb.light(15);                               // fixed light, -1 gives it back
orb.restyle(orb.model().glow(0x59A4FF).viewRange(2f)); // anything else
```

`restyle` refuses a model of another kind (an item display cannot become a
block). Per-viewer text (`DisplayModel.text(Function<Player, Component>)`) is
asked once per viewer at spawn, on every restyle and when a tracked viewer walks
up, on whatever thread sends the packets: it reads memory only.

### Changing where it goes

`pose()` is where the display is on screen now: the last pose sent, part of the
way from the one before it, exactly as the client interpolates it (offsets and
sizes in a line, the rotation by the shorter arc). `then(motion)` throws away
what is left of the motion and plays another from that pose: its first pose is
replaced by `pose()`, its clock, loop and life start now. `moveTo(pose, millis,
easing)` glides to one pose and keeps the life that was left.

```java
// A reel spinning freely, looped, while the reward is rolled: one turn's poses,
// kept up for ten seconds at most...
DisplayMotion turn = DisplayMotion.builder().life(500).spin(Rotation.Axis.X, 1).build();
DisplayHandle reel = displays.show(strip, DisplayMotion.of(turn.poses(), 10_000)
        .looping(500, 1.0, 1.0), at, 24);
// ...and decelerating onto the face the server chose.
DisplayKeyframe here = reel.pose();
reel.then(DisplayMotion.builder().life(4000)
        .from(here.x(), here.y(), here.z()).to(here.x(), here.y(), here.z())
        .rotation(here.rotation()).spin(Rotation.Axis.X, turnsToStop)
        .ease(DisplayMotion.Easing.QUART_OUT)
        .build());
```

A loop still ends at its motion's life: `looping` repeats the poses, it does
not keep the display up. Give a loop the whole stay as its life, as above; a
loop built with `life(cycle)` is gone after one cycle.

`turnsToStop` is the caller's: it knows the angle each face sits at and the
angle the reel has reached (a loop of one turn per cycle is at
`(now - started) / cycle` turns). `moveTo` takes the shorter arc, so use `then`
with a spin whenever the display must turn more than half a turn to land.

`speedUp(factor)` (1.290.0) plays the rest of the current motion `factor` times
quicker from where it is, life included: an opening the player clicked to hurry.
A motion handed over later with `then`/`moveTo` plays at its own speed.

### Who sees it, while it plays

`PluginDisplays.show(model, motion, at, radius[, who])` re-reads who is within
`radius` of the display every half second, on the thread that owns the place. A
player who walks up mid-animation is spawned it in the pose everyone else sees
and sent the pose it is heading for over the time left; a player who walks away
is sent the destroy. Nobody being near at the start is not a reason to draw
nothing. `who` narrows it (a "show effects: off" setting) and is asked per nearby
player per re-read. Seated displays (`rideOn`) keep the viewers they were given.
`Vfx.track(radius[, who])` does the same for a whole timeline; see
[vfx.md](vfx.md).

### Without outlines

`displays.withoutOutlines()` (1.575.0) is a view of the same plugin displays
that draws everything without its glow outline: each display starts without one
and keeps it held off, so a later `glow(rgb)` changes nothing on screen. Hand it
to a `Stage` (and whatever else draws the same board) where a server owner
switched a board's glow off; `root()` is the plugin's own instance.

### Curves

`DisplayMotion.Easing` names every curve the library has: the original seven,
`ANTICIPATE`, `SNAP` (jumps in the first tick), `HOLD` (jumps in the last),
`SMOOTH`, and the easings.net families `SINE_`, `QUAD_`, `CUBIC_`, `QUART_`,
`QUINT_`, `EXPO_`, `CIRC_`, `BACK_`, `ELASTIC_`, `BOUNCE_` × `IN`, `OUT`,
`IN_OUT`. `Easing.of` reads any spelling (`quart_out`, `easeOutQuart`).
`ease(...)` sets the curve of the offsets, the turn and the size together;
`easePosition`, `easeRotation` and `easeScale` set one each, so a card can fly
in with `BACK_OUT` while it flips at a steady rate. `turnTo(rotation)` turns
from `rotation(...)` to another by the shorter arc, with any spin on top.
`DisplayMotion.between(from, to, millis, easing)` is that glide as a motion.

`motion.magnified(factor)` (1.377.0) is the same motion with every offset and size `factor` times
larger, timing and loops kept: a whole group of pieces drawn larger about their anchor.

`DisplayMotion.spline(keys, life)` runs a Catmull-Rom curve through every
keyframe instead of stopping at each one (offsets and sizes; the rotation turns
between neighbouring keyframes), cut into a pose about every 100 ms.

### How many poses

`DisplayMotion.maxPoses(life)` is the ceiling: 48 up to about two and a half
seconds, as it always was, then one a tick up to 256. A motion that fits is
sampled evenly as before; a long eased spin that does not (a wheel decelerating
over ten turns) gets its poses where the turn needs them, a sixth of a turn
apart while it is fast and few once it crawls. Past even that, the poses are
thinned evenly and the fastest stretch may turn the wrong way: keep spins under
about `maxPoses / 6` turns.

### Looks

`DisplayModel` also takes `viewRange(multiplier)`, `shadow(radius, strength)`
and `culling(width, height)`: a wheel or a carousel wider than a block needs a
culling box as wide as itself, or the client drops it the moment its anchor
leaves the screen. Text displays take `background(argb)` (`0` for no panel),
`opacity(alpha)`, `seeThrough(boolean)`, `textShadow(boolean)`, `align(Align)`
and `lineWidth(pixels)`. Left unset, every field is what it was before 1.272.0,
except the panel: none since 1.311.0, where the client's grey one was drawn before.

## Hazards (since 1.790.0)

A display that hurts: a saw, a pendulum, a crusher. The hit box is the box the display fills at its pose, so the
display and its danger can never drift apart. `DisplayHazards` / `DisplayHazard`.

```java
DisplayHazard saw = DisplayHazards.of(plugin).show(
        DisplayModel.block(Material.IRON_BLOCK.createBlockData()), spinning, pivot, 48,
        hit -> game.eliminate(hit.player()));      // on the hazard's region thread
saw.size(1, 1, 1).rewind(250).targets(game::isRunner);
saw.armed(false);   // keeps moving, hurts nobody: the telegraph
saw.armed(true);
saw.stop();         // removes the display too (show); watch(handle, at, onHit) leaves it
```

| Contract | |
| --- | --- |
| Volume | the display's own box: centred where it is drawn, turned with it, half its scale each side, times `size(x, y, z)`. A block display at scale 1 fills a block; size a thin blade or an item down |
| Every tick | on the thread that owns the hazard's place (`runAtLocationTimer`), against each nearby player's bounding box (a smaller or sneaking player is a smaller target) |
| Swept | tested at enough points between the last tick and this one that nothing moves further than its thinnest side between two of them, so a fast blade cannot pass through a player between ticks |
| Latency | each player is judged against the pose of `min(ping, rewind)` ago (250 ms by default, `0` for now): what their client was drawing |
| Once a pass | the callback runs when a player starts touching it, again only after they were clear of it for a tick |
| Damage | none: the callback decides (an elimination, a shield, `damage(...)`), so other plugins' damage rules never make a trap harmless |
| Ends | `stop()`, the display ending, or the plugin disabling |

Measured in the ExyliaDeathrunCore M0 spike (Paper and Folia 1.21.4): a 7-block bar spinning once a second and four
times a second hit every bot in its reach exactly once a pass, none outside it, every tick on the region thread; on a
real client the server's hit lands on the frame the blade is drawn under the player.

## Contracts

- **Compiled once.** The item, the quaternions and the poses are all worked out
  when the file is read. Playing spawns entities and sends packets, and parses
  nothing.
- **Nothing the server carries.** These are not entities: not ticked, not saved,
  not in any chunk. Two players standing together can be shown different ones.
- **Nothing can be left behind.** Because the server has no record of them,
  nothing else will clean them up. A display goes when its motion ends, when its
  plugin is disabled, or when the server stops, and there is no fourth case.
- **One timer, not one per display.** Every display on the server is moved from a
  single asynchronous driver. Forty displays in an effect cost forty entries in
  one queue, not forty scheduler entries.
- **A spin is cut up for you.** The client turns a display by the shortest arc,
  so a pose more than half a turn from the last one spins backwards. Spins are
  split into sixths of a turn; `spin:3` is correct without anybody knowing that.
- **PacketEvents or nothing.** Displays are packets and there is no fallback
  worth pretending about. Without it the module says so once and draws nothing.

## Performance

- A two-second animation is about six packets per viewer, whatever it looks like.
- Poses are shared: one ring of twelve blades builds one animation and turns it
  twelve times, which is a quaternion multiply per blade.
- The driver walks the live queue once a tick. For a display with nothing due
  that is a comparison of two longs.
- A file asking for two hundred turns is capped at forty-eight poses rather than
  sending two hundred packets; a longer life raises the cap to one pose a tick,
  up to 256 (`DisplayMotion.maxPoses`).
- A restyle is one metadata packet per viewer; a tracked display re-reads its
  audience every half second, one walk over the world's players per display.
- **There is a ceiling, and it counts viewers.** `plugins/ExyliaLib/displays.yml`
  holds two numbers. `max-viewer-displays` is the budget for the whole server,
  counted as displays multiplied by the players each is sent to — one display
  seen by thirty people costs thirty. Effects that would go over it are dropped
  before their packets are built, so a crowded arena loses the tail of an effect
  instead of its tick rate, and the console says so at most once a minute.
  `max-per-effect` caps how many points one shape may draw, which catches a
  `points:900` written by hand at load rather than on the wire.
  `max-model-parts` (since 1.317.0) is the same idea for [models](models.md):
  cubes multiplied by the players drawing them, past which viewers are drawn
  as if from further away rather than refused.

## Source and tests

- Public: `display/` — `Displays`, `PluginDisplays`, `DisplayModel`,
  `DisplayMotion`, `DisplayKeyframe`, `DisplayHandle`, `Rotation`, `DisplayHazards`, `DisplayHazard`; and the
  timeline pieces documented in [vfx.md](vfx.md): `Vfx`, `VfxRun`,
  `Telegraphs`, `Indicators`.
- Internal: `display/internal/` — the driver and the one class that names
  PacketEvents.
- In sequences: `util/sequence/internal/DisplayPaint`, `DisplayReader`, and the
  `Paint` seam that lets one shape be drawn either way.
- Tests: `RotationTest` asserts the quaternion composition as numbers;
  `DisplayMotionTest` asserts the poses a described movement produces, including
  that a spin is cut finely enough never to run backwards; `LiveDisplayTest`
  asserts when each pose is sent and that a display is always destroyed, once;
  `DisplayMotionChainTest` asserts chained segments and the overshooting
  curves; `MotionCurvesTest` asserts every curve by name, separate channel
  curves, the adaptive cut of a long eased spin and the spline through its
  keyframes; `RetargetAndTrackTest` asserts the pose mid-flight, a new motion
  starting from it, restyles, and viewers joining and leaving a tracked
  display within the budget; `HazardMathTest` asserts box overlap, a blade
  swept between ticks, hit box sizes and the pose history a rewind reads.
