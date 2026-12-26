package net.exylia.lib.util.sequence.internal;

import net.exylia.lib.util.sequence.Shape;
import net.exylia.lib.camera.CameraShot;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import net.exylia.lib.util.sequence.SequenceStep;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns configuration lines into steps, once.
 *
 * <p>Everything expensive happens here: names become enums, numbers become
 * doubles, and a shape's trigonometry is run and kept as an array of points.
 * What is left for runtime is arithmetic and packets.
 *
 * <h2>A bad line is reported and skipped</h2>
 * The rest of the sequence still plays. A misspelled particle should cost the
 * server one line of its effect and one line of console, not the whole
 * choreography &mdash; and never the event that triggered it.
 */
public final class SequenceCompiler {

    /**
     * The tokens {@link #compileLine} answers besides shapes. Kept next to its switch:
     * a token added there and not here is read as somebody else's by the interactions.
     */
    private static final java.util.Set<String> BUILT_IN = java.util.Set.of(
            "DELAY", "PARTICLE", "SOUND", "LIGHTNING", "EXPLOSION", "FIREWORK", "COMMAND",
            "POTION", "BLOCK_BREAK", "TITLE", "ACTION_BAR", "TOAST", "MESSAGE", "LID", "NPC",
            "RAGDOLL", "SCENE", "CAMERA", "SHAKE");

    /**
     * Whether a token, upper case and without brackets, is one of the built-in effects
     * (shapes aside, which are per plugin).
     */
    public static boolean isBuiltIn(@NotNull String token) {
        return BUILT_IN.contains(token);
    }

    /** How many milliseconds a tick is, for the file's seconds. */
    private static final long TICK_MS = 50L;

    /**
     * How long a looping body lives when the file does not say.
     *
     * <p>Not how long it dances: whoever played it ends it. This is the net
     * under a caller that forgets to, so a server is never left with a body
     * dancing in an empty lobby until it restarts.
     */
    static final double LOOP_LIFE_SECONDS = 300.0;

    /** How far two poses may differ and still count as the same one. */
    private static final double SAME_POSE = 0.001;

    /** A turn, since an angle a whole turn on is the angle it started at. */
    private static final double FULL_TURN = 360.0;

    private final Map<String, Shape> shapes;
    private final Problems problems;

    /**
     * Whose displays these are.
     *
     * <p>Only display lines need it, and they need it at compile rather than at
     * play: a display outlives the tick that drew it, so something has to be
     * able to take it off a client when that plugin is disabled.
     */
    private final String owner;

    public SequenceCompiler(@NotNull Map<String, Shape> shapes, @NotNull Problems problems) {
        this(shapes, problems, "ExyliaLib");
    }

    public SequenceCompiler(@NotNull Map<String, Shape> shapes, @NotNull Problems problems,
                            @NotNull String owner) {
        this.shapes = shapes;
        this.problems = problems;
        this.owner = owner;
    }

    /** Compiles every line, skipping the ones that cannot be understood. */
    public @NotNull List<SequenceStep> compile(@NotNull List<String> lines) {
        List<SequenceStep> steps = new ArrayList<>(lines.size());
        for (String line : lines) {
            SequenceStep step = compileLine(line);
            if (step != null) {
                steps.add(step);
            }
        }
        return steps;
    }

    private @Nullable SequenceStep compileLine(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String line = raw.trim();
        int close = line.indexOf(']');
        if (line.charAt(0) != '[' || close < 2) {
            problems.found(line, "does not start with a [TOKEN]");
            return null;
        }
        String token = line.substring(1, close).trim().toUpperCase(Locale.ROOT);
        String rest = close + 1 < line.length() ? line.substring(close + 1).trim() : "";

        Args.Problems onArg = (where, problem) ->
                problems.found(line, where + " " + problem);
        Args args = Args.parse(rest, onArg);

        Shape shape = shapes.get(token.toLowerCase(Locale.ROOT));
        if (shape != null) {
            return repeated(shapeStep(token, shape, args, line, onArg), args, onArg);
        }

        return repeated(switch (token) {
            case "DELAY" -> delay(rest, line);
            case "PARTICLE" -> particles(args, line, onArg);
            case "SOUND" -> sound(args, line, onArg);
            // The three that name nothing positionally: their first segment is
            // a parameter, not a head, and reading it as one is what made every
            // firework in every existing file come out red.
            case "LIGHTNING" -> lightning(args.asHeadless(), onArg);
            case "EXPLOSION" -> explosion(args.asHeadless(), line, onArg);
            case "FIREWORK" -> firework(args.asHeadless(), onArg);
            case "COMMAND" -> rest.isEmpty() ? null : new Steps.Command(rest);
            case "POTION" -> potion(args, line, onArg);
            case "BLOCK_BREAK" -> blockBreak(args, line, onArg);
            case "TITLE" -> title(args, rest, onArg);
            case "ACTION_BAR" -> text(rest, onArg, Steps.ActionBarStep::new);
            case "TOAST" -> toast(rest, line, onArg);
            case "MESSAGE" -> text(rest, onArg, (text, who) -> new Steps.Message(text, who, owner));
            case "LID" -> lid(args, line, onArg);
            case "NPC" -> npc(args, line, onArg);
            case "RAGDOLL" -> ragdoll(args, line, onArg);
            case "SCENE" -> scene(args, line, onArg);
            // Headless, like the other tokens whose first segment is a
            // parameter rather than a name: [CAMERA] keys:... would
            // otherwise read the whole shot as a head and throw it away.
            case "CAMERA" -> camera(args.asHeadless(), line, onArg);
            case "SHAKE" -> shake(args.asHeadless(), onArg);
            default -> {
                problems.found(line, "there is no effect called \"" + token + "\"");
                yield null;
            }
        }, args, onArg);
    }

    /**
     * Wraps a step that asked to be played more than once.
     *
     * <p>Here rather than inside each token, because a beat is a property of
     * the line and not of what the line draws: a sound, a shape and a ring of
     * blades all repeat the same way.
     */
    private @Nullable SequenceStep repeated(@Nullable SequenceStep step, Args args,
                                            Args.Problems onArg) {
        if (step == null || !args.has("repeat")) {
            return step;
        }
        return RepeatStep.of(step,
                args.count("repeat", 1, onArg),
                (long) (args.seconds("every", 0.15, onArg) * 1000),
                Math.toRadians(args.number("turn_each", 0.0, onArg)),
                args.number("accel", 1.0, onArg),
                args.number("max_speed", 1.0, onArg));
    }

    // ------------------------------------------------------------------ shapes

    private @Nullable SequenceStep shapeStep(String token, Shape shape, Args args, String line,
                                             Args.Problems onArg) {
        // What the head names depends on one parameter: with as: it is an item,
        // a block, a head or a line of text, and without it a particle. The
        // geometry, the animation, the rotation and who sees it are the same
        // either way, which is the whole reason a ring of swords needed no new
        // shape and no new token.
        boolean displays = DisplayReader.wanted(args, token);
        if (args.headless()) {
            problems.found(line, displays
                    ? "needs something to draw, as in [" + token + "] NETHERITE_SWORD;as:item"
                    : "needs a particle, as in [" + token + "] FLAME");
            return null;
        }
        Particle particle = null;
        if (!displays) {
            particle = ParticlePaint.particle(args.head());
            if (particle == null) {
                problems.found(line, "there is no particle called \"" + args.head() + "\"");
                return null;
            }
        }

        ShapeReader reader = new ShapeReader(args, onArg);
        List<Vector> points;
        try {
            points = shape.points(reader);
        } catch (RuntimeException broken) {
            // A shape is often written by a plugin author. One that throws
            // takes out its own line, not the sequence and not the event.
            problems.found(line, "the shape failed to build: " + broken);
            return null;
        }
        if (points.isEmpty()) {
            problems.found(line, "the shape produced no points");
            return null;
        }
        // Every point is a packet per player who can see it, so a shape is
        // capped where its size is decided — once, at compile — rather than on
        // every play. A ring written with points:900 is a slip in a file, and
        // the server owner reads about it at load instead of feeling it later.
        int ceiling = net.exylia.lib.display.internal.DisplayRuntime.maxPerEffect();
        if (points.size() > ceiling) {
            problems.found(line, "draws " + points.size() + " points; the server allows "
                    + ceiling + " per effect, so the rest are left out."
                    + " Raise max-per-effect in plugins/ExyliaLib/displays.yml, or use fewer points");
            points = points.subList(0, ceiling);
        }

        double yShift = args.number("y", defaultHeight(token), onArg);
        double scale = args.number("scale", 1.0, onArg);
        if (yShift != 0.0 || scale != 1.0) {
            List<Vector> moved = new ArrayList<>(points.size());
            for (Vector point : points) {
                moved.add(new Vector(point.getX() * scale,
                        point.getY() * scale + yShift,
                        point.getZ() * scale));
            }
            points = moved;
        }

        int ticks = (int) args.ticks("ticks", 1, onArg);
        double interval = args.seconds("interval", 0.05, onArg);
        boolean faceSource = args.flag("face", false);
        double yaw = args.number("rotate", 0.0, onArg);

        if (displays) {
            Paint paint = DisplayReader.read(owner, args, token, onArg);
            if (paint == null) {
                return null;
            }
            args.reportUnknown(onArg, merge(merge(Shapes.parametersOf(token), SHARED),
                    DisplayReader.PARAMETERS));
            return ShapeStep.of(paint, points, ticks, (long) (interval * 1000), yaw, faceSource);
        }

        args.reportUnknown(onArg, merge(merge(Shapes.parametersOf(token), SHARED), "fade"));

        // Read only once the line is known to draw particles: on a display line
        // size: is a scale of three numbers, and reading it as one here warned
        // about every well-formed "size:3,0.2,3" in the ecosystem.
        float size = (float) args.number("size", 1.0, onArg);
        int count = args.count("count", 1, onArg);

        return ShapeStep.of(ParticlePaint.of(particle, count, 0, 0, 0, 0, tint(args, size, null, onArg)),
                points, ticks, (long) (interval * 1000), yaw, faceSource);
    }

    /**
     * Where a shape sits when the file does not say.
     *
     * <p>Only the sphere and the torus have one. Both used to be nailed a block
     * above the anchor with no way to move them; keeping that as the default
     * means an existing file draws them exactly where it always did, while
     * {@code y:} now works on them like on every other shape.
     */
    private static double defaultHeight(String token) {
        return switch (token) {
            case "SPHERE", "TORUS" -> 1.0;
            default -> 0.0;
        };
    }

    /** What every shape line understands, whatever it is drawn with. */
    private static final String[] SHARED = {
            "y", "scale", "color", "size", "count", "ticks", "interval", "face", "rotate"
    };

    private static String[] merge(String[] first, String... second) {
        String[] all = new String[first.length + second.length];
        System.arraycopy(first, 0, all, 0, first.length);
        System.arraycopy(second, 0, all, first.length, second.length);
        return all;
    }

    // ------------------------------------------------------------------ tokens

    private @Nullable SequenceStep delay(String rest, String line) {
        double seconds = net.exylia.lib.effect.Ticks.parseSeconds(rest.trim(), Double.NaN);
        if (Double.isNaN(seconds)) {
            problems.found(line, "\"" + rest + "\" is not a length of time");
            return null;
        }
        if (seconds <= 0) {
            return null;
        }
        return new Steps.Delay((long) (seconds * 1000));
    }

    private @Nullable SequenceStep particles(Args args, String line, Args.Problems onArg) {
        if (args.headless()) {
            problems.found(line, "needs a particle, as in [PARTICLE] FLAME");
            return null;
        }
        Particle particle = ParticlePaint.particle(args.head());
        if (particle == null) {
            problems.found(line, "there is no particle called \"" + args.head() + "\"");
            return null;
        }
        int count = args.count("count", 1, onArg);
        double speed = args.number("speed", 0, onArg);
        double yShift = args.number("y", 0, onArg);
        float size = (float) args.number("size", 1.0, onArg);

        double x = 0;
        double y = 0;
        double z = 0;
        if (args.has("offset")) {
            String[] parts = args.text("offset", "").split(",");
            if (parts.length >= 3) {
                x = number(parts[0], 0, "offset", onArg);
                y = number(parts[1], 0, "offset", onArg);
                z = number(parts[2], 0, "offset", onArg);
            } else if (parts.length == 1) {
                // One number is the same spread on all three axes, which is what
                // "offset:0" plainly means. Refusing it dropped the whole
                // particle line over a shorthand nobody could misread.
                x = y = z = number(parts[0], 0, "offset", onArg);
            } else {
                onArg.found("offset", "needs three numbers, as in offset:0.1,0.1,0.1,"
                        + " or one for all three");
            }
        }
        Material material = material(args, onArg);
        args.reportUnknown(onArg, "count", "speed", "y", "color", "fade", "size", "offset", "block");

        return new Steps.Particles(ParticlePaint.of(particle, count, x, y, z, speed,
                tint(args, size, material, onArg)), yShift);
    }

    /**
     * A particle line's colours: {@code color:}, and {@code fade:} for the
     * colour a transition fades to. Either may name a value of the play.
     */
    private static ParticlePaint.Tint tint(Args args, float size, @Nullable Material material,
                                           Args.Problems onArg) {
        return new ParticlePaint.Tint(args.colour("color", null, onArg), args.colour("fade", null, onArg),
                size, material, args.deferred("color"), args.deferred("fade"));
    }

    private @Nullable SequenceStep sound(Args args, String line, Args.Problems onArg) {
        if (args.headless()) {
            problems.found(line, "needs a sound, as in [SOUND] ENTITY_BLAZE_DEATH");
            return null;
        }
        String key = soundKey(args.head(), line);
        // Both spellings: the positional form every existing file uses, and the
        // named form that says what the numbers mean.
        float volume = (float) namedOrPositional(args, "volume", 1, 1.0, onArg);
        float pitch = (float) namedOrPositional(args, "pitch", 2, 1.0, onArg);
        args.reportUnknown(onArg, "volume", "pitch");
        return new Steps.Noise(key, volume, pitch);
    }

    /**
     * {@code [SHAKE] radius:10;times:2;every:0.08}.
     *
     * <p>{@code times:} rather than {@code repeat:} because two tilts a beat
     * apart are one shake, not a line played twice; it compiles to the same
     * beat all the same.
     */
    private SequenceStep shake(Args args, Args.Problems onArg) {
        double radius = args.number("radius", 10.0, onArg);
        int times = args.atLeastOne("times", 1, onArg);
        long every = (long) (args.seconds("every", 0.1, onArg) * 1000);
        args.reportUnknown(onArg, "radius", "times", "every");
        return RepeatStep.of(new Steps.Shake(radius), times, every, 0.0);
    }

    private SequenceStep lightning(Args args, Args.Problems onArg) {
        float volume = (float) args.number("volume", 2.0, onArg);
        float pitch = (float) args.number("pitch", 1.0, onArg);
        args.reportUnknown(onArg, "volume", "pitch");
        return new Steps.Lightning(volume, pitch);
    }

    private @Nullable SequenceStep explosion(Args args, String line, Args.Problems onArg) {
        if (ParticlePaint.EXPLOSION == null) {
            problems.found(line, "this server has no explosion particle");
            return null;
        }
        int count = args.count("count", 1, onArg);
        double yShift = args.number("y", 0, onArg);
        args.reportUnknown(onArg, "count", "y");
        return new Steps.Particles(
                ParticlePaint.point(ParticlePaint.EXPLOSION, null, count), yShift);
    }

    private SequenceStep firework(Args args, Args.Problems onArg) {
        Color colour = args.colour("color", Color.RED, onArg);
        Color fade = args.colour("fade", Color.ORANGE, onArg);
        FireworkEffect.Type type = FireworkEffect.Type.BALL_LARGE;
        if (args.has("type")) {
            try {
                type = FireworkEffect.Type.valueOf(
                        args.text("type", "").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                onArg.found("type", "\"" + args.text("type", "") + "\" is not a firework shape");
            }
        }
        boolean trail = args.flag("trail", true);
        boolean flicker = args.flag("flicker", false);
        int power = args.count("power", 0, onArg);
        args.reportUnknown(onArg, "color", "fade", "type", "trail", "flicker", "power");
        return new Steps.Fireworks(colour, fade, args.deferred("color"), args.deferred("fade"),
                type, trail, flicker, power);
    }

    private @Nullable SequenceStep potion(Args args, String line, Args.Problems onArg) {
        if (args.headless()) {
            problems.found(line, "needs an effect, as in [POTION] speed;100;1");
            return null;
        }
        var type = Steps.potion(args.head());
        if (type == null) {
            problems.found(line, "there is no potion effect called \"" + args.head() + "\"");
            return null;
        }
        int duration = (int) durationTicks(args, onArg);
        int amplifier = (int) namedOrPositional(args, "amplifier", 2, 0, onArg);
        boolean particles = args.flag("particles", true);
        boolean icon = args.flag("icon", true);
        boolean ambient = args.flag("ambient", false);
        args.reportUnknown(onArg, "duration", "amplifier", "particles", "icon", "ambient");
        return new Steps.Potion(type, duration, amplifier, ambient, particles, icon);
    }

    private @Nullable SequenceStep blockBreak(Args args, String line, Args.Problems onArg) {
        if (args.headless()) {
            problems.found(line, "needs a block, as in [BLOCK_BREAK] STONE");
            return null;
        }
        Material material;
        try {
            material = Material.valueOf(args.head().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            problems.found(line, "there is no block called \"" + args.head() + "\"");
            return null;
        }
        if (ParticlePaint.BLOCK == null) {
            problems.found(line, "this server has no block particle");
            return null;
        }
        int count = args.count("count", 20, onArg);
        double yShift = args.number("y", 0, onArg);
        double x = 0.3;
        double y = 0.3;
        double z = 0.3;
        if (args.has("offset")) {
            String[] parts = args.text("offset", "").split(",");
            if (parts.length >= 3) {
                x = number(parts[0], 0.3, "offset", onArg);
                y = number(parts[1], 0.3, "offset", onArg);
                z = number(parts[2], 0.3, "offset", onArg);
            }
        }
        args.reportUnknown(onArg, "count", "y", "offset");
        Object data = material.createBlockData();
        return new Steps.Particles(
                new ParticlePaint(ParticlePaint.BLOCK, data, count, x, y, z, 0.1), yShift);
    }

    /**
     * A body left where the sequence happened.
     *
     * <p>Whose body is decided when it plays, not here: {@code {victim}} and
     * {@code {killer}} are the only two answers worth having, and both are
     * players who are on the server, so neither costs a lookup.
     */
    private @Nullable SequenceStep npc(Args args, String line, Args.Problems onArg) {
        if (args.headless()) {
            problems.found(line, "needs whose body it is, as in [NPC] {victim}");
            return null;
        }
        String who = args.head().trim();
        Steps.Corpse.Face face = switch (who.toLowerCase(Locale.ROOT)) {
            case "{killer}", "killer" -> Steps.Corpse.Face.KILLER;
            case "{victim}", "victim" -> Steps.Corpse.Face.VICTIM;
            default -> Steps.Corpse.Face.FIXED;
        };
        if (face == Steps.Corpse.Face.FIXED && who.length() < 32) {
            problems.found(line, "\"" + who + "\" is neither {victim}, {killer}, nor a"
                    + " base64 texture; a player name would need a lookup and an effect"
                    + " cannot wait for one");
            return null;
        }
        Color glow = args.colour("glow", null, onArg);
        double life = args.seconds("life", 5.0, onArg);
        args.reportUnknown(onArg, "pose", "life", "equip", "glow", "y", "face",
                "from", "to", "over", "ease", "gravity", "turn", "pose_to", "after", "hurt",
                "move_after", "scale", "hold", "offhand", "spin", "bob", "bob_every", "swing",
                "pitch");
        return new Steps.Corpse(owner, face,
                face == Steps.Corpse.Face.FIXED ? who : null,
                corpseMotion(args, onArg),
                (long) (life * 1000),
                args.flag("equip", true),
                glow == null ? -1 : glow.asRGB(),
                args.number("y", 0.0, onArg),
                args.flag("face", true),
                args.number("scale", 1.0, onArg),
                held(args, "hold", onArg),
                held(args, "offhand", onArg),
                (float) args.number("pitch", 0.0, onArg));
    }

    /**
     * The props a body carries, resolved from their names when the file is read.
     *
     * <p>Named rather than written out here, because a prop is eighty blocks and
     * a step is one line. They live in ExyliaLib's own {@code rigs.yml}, which
     * makes a hat the server designed reachable from every plugin on it.
     */
    private java.util.List<net.exylia.lib.ragdoll.RagdollProp> rigs(
            Args args, String line, Args.Problems onArg) {
        if (!args.has("rig")) {
            return java.util.List.of();
        }
        java.util.List<net.exylia.lib.ragdoll.RagdollProp> found = new java.util.ArrayList<>(2);
        for (String name : args.text("rig", "").split(",")) {
            String id = name.trim();
            if (id.isEmpty()) {
                continue;
            }
            net.exylia.lib.ragdoll.RagdollProp prop = net.exylia.lib.ragdoll.Rigs.get(id);
            if (prop == null) {
                onArg.found("rig", "there is no prop called \"" + id
                        + "\" in rigs.yml; the body carries nothing");
                continue;
            }
            found.add(prop);
        }
        return found;
    }

    /**
     * A shot of it, for whoever it is about.
     *
     * <p>The plugin itself rather than its name, because a shot has to give a
     * view back through the packet module and that is asked for by plugin. It is
     * looked up here, once, while the plugin is loading its own files, rather
     * than on every play.
     */
    private @Nullable SequenceStep camera(Args args, String line, Args.Problems onArg) {
        args.reportUnknown(onArg, "keys", "who", "loop");
        if (!args.has("keys")) {
            problems.found(line, "needs where the camera goes, as in"
                    + " [CAMERA] keys:0 close | 2 yaw=~360");
            return null;
        }
        CameraShot shot = CameraShot.parse(args.text("keys", ""),
                problem -> onArg.found("keys", problem));
        if (args.flag("loop", false)) {
            shot = shot.looping();
        }
        if (shot.isEmpty()) {
            problems.found(line, "has no shot to play: a camera needs at least one frame"
                    + " that takes time to reach");
            return null;
        }
        String said = args.text("who", "source").trim();
        Steps.Camera.Who who = switch (said.toLowerCase(Locale.ROOT)) {
            case "target", "{target}", "victim", "{victim}" -> Steps.Camera.Who.TARGET;
            case "both", "{both}" -> Steps.Camera.Who.BOTH;
            default -> Steps.Camera.Who.SOURCE;
        };
        Plugin plugin = Bukkit.getPluginManager().getPlugin(owner);
        if (plugin == null) {
            problems.found(line, "belongs to \"" + owner + "\", which is not a plugin this"
                    + " server has loaded, so there is nothing to give a view back through");
            return null;
        }
        return new Steps.Camera(plugin, shot, who);
    }

    /**
     * A body that comes apart where the sequence happened.
     *
     * <p>Read here, once, so a death costs nothing but the flight itself: the
     * numbers a burst is made of are a handful of doubles worked out when the
     * file was read.
     */
    /**
     * Reports a dance whose last frame is not its first.
     *
     * <p>A loop plays its frames again from the top, so a cycle that ends
     * somewhere else jumps back to the beginning once a cycle, forever. It is
     * reported rather than refused: the jump is a mistake in a dance, not a
     * reason to leave the player without one.
     *
     * <p>A channel a whole turn on is where it started, which is what
     * {@code turn=~360} is for and why it is not a complaint.
     */
    private static void unclosed(net.exylia.lib.ragdoll.RagdollAnimation animation,
                                 long loopFrom, Args.Problems onArg) {
        double[] first = animation.at(loopFrom);
        double[] last = animation.at(animation.durationMillis());
        for (int channel = 0; channel < first.length && channel < last.length; channel++) {
            double drift = Math.abs(last[channel] - first[channel]);
            if (drift <= SAME_POSE || Math.abs(drift % FULL_TURN) <= 0.5
                    || Math.abs(drift % FULL_TURN - FULL_TURN) <= 0.5) {
                continue;
            }
            onArg.found("loop", "the last frame is not the pose the cycle goes back to, so the"
                    + " body will snap every cycle: end the dance in the pose it loops from");
            return;
        }
    }

    private @Nullable SequenceStep ragdoll(Args args, String line, Args.Problems onArg) {
        if (args.headless()) {
            problems.found(line, "needs whose body it is, as in [RAGDOLL] {victim}");
            return null;
        }
        String who = args.head().trim();
        Steps.Corpse.Face face = switch (who.toLowerCase(Locale.ROOT)) {
            case "{killer}", "killer" -> Steps.Corpse.Face.KILLER;
            default -> Steps.Corpse.Face.VICTIM;
        };
        Color glow = args.colour("glow", null, onArg);
        args.reportUnknown(onArg, "pose", "life", "intact", "speed", "up", "spread", "gravity",
                "bounce", "spin", "fade", "settle", "detail", "size", "glow", "light",
                "y", "face", "rise", "open", "lift", "hang", "turns", "hits", "every", "force",
                "swell", "squash", "sign", "letters", "dir", "keys", "then", "follow",
                "hold", "offhand", "hat", "hold_size", "hat_size", "hat_y", "strings", "chains", "snip", "seat",
                "rig", "loop", "loop_from", "accel", "max_speed", "tempo", "anim", "breathe");
        // A spectator: whoever is watching fills the seat, so a crowd is the
        // real crowd.
        boolean crowd = args.head().trim().equalsIgnoreCase("{crowd}");
        // A line with frames is a choreography whether or not it says so:
        // writing the dance and then having to name the pose it is danced in
        // is one more thing to get wrong for nothing.
        net.exylia.lib.ragdoll.RagdollAnimation animation = args.has("keys")
                ? net.exylia.lib.ragdoll.RagdollAnimation.parse(args.text("keys", ""),
                        problem -> onArg.found("keys", problem))
                : net.exylia.lib.ragdoll.RagdollAnimation.none();
        // An animation made in Blockbench or Emotecraft, from the plugin's own
        // animations folder, in place of frames written on the line.
        boolean imported = false;
        if (args.has("anim")) {
            if (args.has("keys")) {
                onArg.found("anim", "a body plays either its keys or an animation, not both; the keys win");
            } else {
                String name = args.text("anim", "").trim();
                net.exylia.lib.ragdoll.RagdollAnimation found =
                        net.exylia.lib.ragdoll.RagdollAnimations.find(owner, name);
                if (found == null) {
                    onArg.found("anim", "there is no animation called \"" + name + "\" in plugins/"
                            + owner + "/animations");
                } else {
                    animation = found;
                    imported = true;
                }
            }
        }
        boolean choreographed = args.has("keys") || imported;
        net.exylia.lib.ragdoll.RagdollFinish finish =
                net.exylia.lib.ragdoll.RagdollFinish.of(args.text("then", "hold"));
        double intact = args.seconds("intact", 0.3, onArg);
        // Left unwritten, a choreography lives exactly as long as it takes and
        // then as long as its finish needs, so nobody has to add up their own
        // frames to stop the body vanishing halfway through them.
        double finishing = switch (finish) {
            case HOLD -> 0.3;
            case IMPLODE -> 1.1;
            case BURST, COLLAPSE, DISSOLVE -> 1.8;
            case SPELL -> 2.6;
        };
        // An animation that loops where it was made loops here, from where its
        // file says, unless the line says otherwise.
        boolean loopsItself = imported && animation.loopFromMillis() >= 0;
        boolean loop = args.flag("loop", loopsItself);
        if (loop && !choreographed) {
            onArg.found("loop", "only a body with keys can loop: there is nothing to play again");
            loop = false;
        }
        double loopFrom = loop ? args.seconds("loop_from",
                loopsItself ? animation.loopFromMillis() / 1000.0 : 0.0, onArg) : 0.0;
        if (loop) {
            unclosed(animation, (long) (loopFrom * 1000), onArg);
        }
        // A loop has no end of its own, so its life is a safety net rather than
        // its length: whoever played it cancels the run when the dance is over,
        // and this is only what happens if nobody ever does.
        double life = args.has("life") ? args.seconds("life", 2.2, onArg)
                : loop ? LOOP_LIFE_SECONDS
                : choreographed ? intact + animation.durationMillis() / 1000.0 + finishing
                : 2.2;
        // tempo:1.4 plays it half again as fast; tempo:1-1.6 rolls that once
        // per play, so the same dance is never quite the dance it was last
        // time. Written as a range rather than as two parameters because it is
        // one decision: how much this may vary.
        double tempoFrom = 1.0;
        double tempoTo = 1.0;
        if (args.has("tempo")) {
            String written = args.text("tempo", "1").trim();
            int dash = written.indexOf('-', 1);
            try {
                tempoFrom = Double.parseDouble(dash < 0 ? written : written.substring(0, dash));
                tempoTo = dash < 0 ? tempoFrom : Double.parseDouble(written.substring(dash + 1));
            } catch (NumberFormatException broken) {
                onArg.found("tempo", "\"" + written + "\" is not a speed or a range of them,"
                        + " as in 1.4 or 1-1.6");
                tempoFrom = 1.0;
                tempoTo = 1.0;
            }
        }
        net.exylia.lib.ragdoll.RagdollMotion.Builder body =
                net.exylia.lib.ragdoll.RagdollMotion.builder()
                .pose(net.exylia.lib.ragdoll.RagdollPose.of(
                        args.text("pose", choreographed ? "animate" : "burst")))
                .animation(animation)
                .finish(finish)
                .loop(loop)
                .loopFrom(loopFrom)
                .winding(args.number("accel", 1.0, onArg), args.number("max_speed", 1.0, onArg))
                .tempo(tempoFrom, tempoTo)
                .follow(args.number("follow", 0.0, onArg))
                .breathe(args.number("breathe", 0.0, onArg))
                .holdSize(args.number("hold_size", 0.7, onArg))
                .hatSize(args.number("hat_size", 0.6, onArg))
                .hatRaise(args.number("hat_y", 0.0, onArg))
                .strings(args.number("strings", 0.0, onArg))
                .chains(args.number("chains", 0.0, onArg))
                .rise(args.number("rise", 1.1, onArg))
                .open(args.number("open", 0.55, onArg))
                .lift(args.seconds("lift", 0.45, onArg))
                .hang(args.seconds("hang", 0.9, onArg))
                .turns(args.number("turns", 0.35, onArg))
                .hits(args.count("hits", 3, onArg))
                .every(args.seconds("every", 0.32, onArg))
                .force(args.number("force", 0.85, onArg))
                .swell(args.number("swell", 3.0, onArg))
                .squash(args.number("squash", 0.14, onArg))
                .sign(args.text("sign", "EZ"))
                .letters(args.number("letters", 2.4, onArg))
                .life(life)
                .intactFor(intact)
                .speed(args.number("speed", 3.2, onArg))
                .up(args.number("up", 6.5, onArg))
                .spread(args.number("spread", 0.45, onArg))
                .gravity(args.number("gravity", 26.0, onArg))
                .bounce(args.number("bounce", 0.32, onArg))
                .spin(args.number("spin", 1.8, onArg))
                .fade(args.flag("fade", true))
                .settle(args.flag("settle", true));
        // Only when the file says so: left unset, a body leaves away from
        // whoever killed it, and that is the right answer for an effect that
        // draws no scenery of its own to disagree with.
        if (args.has("dir")) {
            body.heading(args.number("dir", 0.0, onArg));
        }
        if (args.has("snip")) {
            body.snip(args.seconds("snip", 0.0, onArg));
        }
        // The plugin that owns this line keeps the textures its bodies are drawn
        // with. Registered while the file is read, so players who join before
        // anybody dies already have their skins prepared.
        net.exylia.lib.ragdoll.internal.RagdollTextures.register(owner);
        return new Steps.Ragdoll(owner, face, body.build(), rigs(args, line, onArg),
                args.count("detail", 1, onArg),
                args.number("size", 1.0, onArg),
                glow == null ? -1 : glow.asRGB(),
                (int) args.number("light", -1, onArg),
                args.number("y", 0.0, onArg),
                args.flag("face", true),
                held(args, "hold", onArg),
                held(args, "offhand", onArg),
                held(args, "hat", onArg),
                crowd ? Math.max(0, args.count("seat", 0, onArg)) : -1);
    }

    /** {@code [SCENE] guillotina;size:1;y:0;face:true;follow:false}, a figure of the plugin's {@code scenes/}. */
    private @Nullable SequenceStep scene(Args args, String line, Args.Problems onArg) {
        if (args.headless()) {
            problems.found(line, "needs a figure, the name of a file in scenes/ without its .yml");
            return null;
        }
        SceneFolder.Ready scene;
        try {
            scene = SceneFolder.find(owner, args.head());
        } catch (IllegalArgumentException missing) {
            problems.found(line, missing.getMessage());
            return null;
        }
        int ceiling = net.exylia.lib.display.internal.DisplayRuntime.maxPerEffect();
        if (scene.parts().size() > ceiling) {
            problems.found(line, "draws " + scene.parts().size() + " pieces; the server allows " + ceiling
                    + " per effect. Raise max-per-effect in plugins/ExyliaLib/displays.yml, or use fewer cubes");
            return null;
        }
        double size = args.number("size", 1.0, onArg);
        if (!(size > 0) || Double.isInfinite(size)) {
            onArg.found("size", "must be above zero, using 1");
            size = 1.0;
        }
        args.reportUnknown(onArg, "size", "y", "face", "follow");
        return new SceneStep(owner, scene, size, args.number("y", 0.0, onArg),
                args.flag("face", true), args.flag("follow", false));
    }

    /**
     * An item put in one of the body's hands, or {@code null}.
     *
     * <p>Read when the file is, so a material nobody has heard of is named at
     * load rather than leaving an empty hand nobody can explain.
     */
    private @Nullable org.bukkit.inventory.ItemStack held(Args args, String key,
                                                          Args.Problems onArg) {
        if (!args.has(key)) {
            return null;
        }
        String name = args.text(key, "").trim().toUpperCase(Locale.ROOT);
        try {
            return new org.bukkit.inventory.ItemStack(Material.valueOf(name));
        } catch (IllegalArgumentException unknown) {
            onArg.found(key, "there is no material called \"" + name + "\"");
            return null;
        }
    }

    /**
     * What the body does once it is there.
     *
     * <p>Read here rather than left to the runtime, so a body that is thrown or
     * that slumps costs the same at play time as one that does nothing: a few
     * doubles that were worked out when the file was read.
     */
    private static net.exylia.lib.npc.NpcMotion corpseMotion(Args args, Args.Problems onArg) {
        double[] from = offset(args, "from", onArg);
        double[] to = offset(args, "to", onArg);
        net.exylia.lib.npc.NpcMotion.Builder motion = net.exylia.lib.npc.NpcMotion.builder()
                .pose(net.exylia.lib.npc.NpcPose.of(args.text("pose", "lying")))
                .from(from[0], from[1], from[2])
                .to(to[0], to[1], to[2])
                .gravity(args.number("gravity", 0.0, onArg))
                .over((long) (args.seconds("over", 0.7, onArg) * 1000))
                .startAfter((long) (args.seconds("move_after", 0.0, onArg) * 1000))
                .ease(net.exylia.lib.npc.NpcMotion.Easing.of(args.text("ease", "out")))
                .turn(args.number("turn", 0.0, onArg))
                .spin(args.number("spin", 0.0, onArg))
                .bob(args.number("bob", 0.0, onArg),
                        (long) (args.seconds("bob_every", 1.6, onArg) * 1000))
                .swingEvery((long) (args.seconds("swing", 0.0, onArg) * 1000))
                .hurt(args.flag("hurt", false));
        if (args.has("pose_to")) {
            motion.collapsing(net.exylia.lib.npc.NpcPose.of(args.text("pose_to", "lying")),
                    (long) (args.seconds("after", 0.4, onArg) * 1000));
        }
        return motion.build();
    }

    /** An {@code x,y,z} parameter, or zeroes. */
    private static double[] offset(Args args, String key, Args.Problems onArg) {
        double[] out = new double[3];
        if (!args.has(key)) {
            return out;
        }
        String[] parts = args.text(key, "").split(",");
        if (parts.length < 3) {
            onArg.found(key, "needs three numbers, as in " + key + ":0,1,-2");
            return out;
        }
        for (int index = 0; index < 3; index++) {
            out[index] = number(parts[index], 0.0, key, onArg);
        }
        return out;
    }

    /**
     * Takes a trailing {@code ;who:} off a line of text.
     *
     * <p>Looked for as the last segment only, so a {@code ;} inside the text
     * itself is still text. A {@code who:} nobody understands is reported and
     * left to mean the source, which is what the line meant before it had one.
     *
     * @return the text, and who reads it
     */
    private static Addressed readers(String rest, Args.Problems onArg) {
        int cut = rest.lastIndexOf(';');
        String last = cut < 0 ? "" : rest.substring(cut + 1).trim();
        if (!last.toLowerCase(Locale.ROOT).startsWith("who:")) {
            return new Addressed(rest, Steps.Readers.SOURCE);
        }
        String name = last.substring(4);
        Steps.Readers who = Steps.Readers.of(name);
        if (who == null) {
            onArg.found("who", "\"" + name.trim() + "\" is not source, target, both, nearby or all");
            who = Steps.Readers.SOURCE;
        }
        return new Addressed(rest.substring(0, cut).trim(), who);
    }

    /** A line of text and who reads it. */
    private record Addressed(String text, Steps.Readers who) {
    }

    private static @Nullable SequenceStep text(String rest, Args.Problems onArg,
                                               java.util.function.BiFunction<String, Steps.Readers,
                                                       SequenceStep> step) {
        Addressed read = readers(rest, onArg);
        return read.text().isEmpty() ? null : step.apply(read.text(), read.who());
    }

    /** {@code [LID] open} or {@code [LID] close}, at the anchor's block. */
    private @Nullable SequenceStep lid(Args args, String line, Args.Problems onArg) {
        String state = args.headless() ? "open" : args.head().trim().toLowerCase(Locale.ROOT);
        boolean open;
        switch (state) {
            case "open", "true" -> open = true;
            case "close", "closed", "shut", "false" -> open = false;
            default -> {
                problems.found(line, "\"" + state + "\" is not open or close");
                return null;
            }
        }
        double yShift = args.number("y", 0.0, onArg);
        args.reportUnknown(onArg, "y");
        return new Steps.Lid(open, yShift);
    }

    private @Nullable SequenceStep title(Args args, String rest, Args.Problems onArg) {
        Addressed read = readers(rest, onArg);
        rest = read.text();
        if (rest.isEmpty()) {
            return null;
        }
        String[] parts = rest.split(";");
        String title = parts.length > 0 ? parts[0].trim() : "";
        String subtitle = parts.length > 1 ? parts[1].trim() : "";
        // Seconds, like everywhere else in the library. Commons took ticks here
        // and seconds elsewhere; a file that says 0.5 means half a second.
        long fadeIn = millis(parts, 2, 0.5);
        long stay = millis(parts, 3, 3.5);
        long fadeOut = millis(parts, 4, 1.0);
        return new Steps.TitleStep(title, subtitle, fadeIn, stay, fadeOut, read.who());
    }

    /** {@code [TOAST] icon;frame;text}; the text keeps any further semicolons. */
    private @Nullable SequenceStep toast(String rest, String line, Args.Problems onArg) {
        Addressed read = readers(rest, onArg);
        String[] parts = read.text().split(";", 3);
        if (parts.length < 3 || parts[2].isBlank()) {
            problems.found(line, "needs an icon, a frame and a text, as in [TOAST] EMERALD;GOAL;{success}Sold!");
            return null;
        }
        org.bukkit.Material icon = org.bukkit.Material.matchMaterial(parts[0].trim());
        if (icon == null) {
            problems.found(line, "there is no item called \"" + parts[0].trim() + "\"");
            return null;
        }
        String frame = parts[1].trim().toUpperCase(Locale.ROOT);
        if (!frame.isEmpty() && !frame.equals("TASK") && !frame.equals("GOAL") && !frame.equals("CHALLENGE")) {
            onArg.found("frame", "\"" + parts[1].trim() + "\" is not task, goal or challenge");
        }
        return new Steps.Toast(icon, net.exylia.lib.toast.Toasts.Frame.of(frame), parts[2].trim(), read.who());
    }

    // ------------------------------------------------------------------ helpers

    private static long millis(String[] parts, int index, double fallbackSeconds) {
        if (parts.length <= index) {
            return (long) (fallbackSeconds * 1000);
        }
        double seconds = net.exylia.lib.effect.Ticks.parseSeconds(parts[index].trim(), fallbackSeconds);
        return (long) (seconds * 1000);
    }

    /**
     * How long a {@code [POTION]} lasts, in ticks.
     *
     * <p>The one timing in a sequence line whose bare number is ticks rather
     * than seconds: {@code [POTION] speed;100;1} has meant a hundred ticks
     * since ExyliaCommons, and it still does. {@code duration:5s} says the same
     * thing for anybody who would rather not multiply.
     */
    private long durationTicks(Args args, Args.Problems onArg) {
        if (args.has("duration")) {
            return args.ticks("duration", 100, onArg);
        }
        String positional = args.positional(1);
        if (positional == null) {
            return 100;
        }
        long ticks = net.exylia.lib.effect.Ticks.parseTicks(positional.trim(), Long.MIN_VALUE);
        if (ticks == Long.MIN_VALUE) {
            onArg.found("duration", "\"" + positional + "\" is not a length of time, using 100");
            return 100;
        }
        return ticks;
    }

    private double namedOrPositional(Args args, String name, int index, double fallback,
                                     Args.Problems onArg) {
        if (args.has(name)) {
            return args.number(name, fallback, onArg);
        }
        String positional = args.positional(index);
        if (positional == null) {
            return fallback;
        }
        return number(positional, fallback, name, onArg);
    }

    private static double number(String raw, double fallback, String where, Args.Problems onArg) {
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException malformed) {
            onArg.found(where, "\"" + raw.trim() + "\" is not a number, using " + fallback);
            return fallback;
        }
    }

    private static @Nullable Material material(Args args, Args.Problems onArg) {
        if (!args.has("block")) {
            return null;
        }
        try {
            return Material.valueOf(args.text("block", "").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            onArg.found("block", "there is no block called \"" + args.text("block", "") + "\"");
            return null;
        }
    }

    /**
     * Resolves a sound by its Bukkit name or its namespaced key.
     *
     * <p>Both, because the enum constant is what every existing file writes and
     * the key is what a resource pack adds. The enum cannot be derived from the
     * key by string rules &mdash; {@code BLOCK_NOTE_BLOCK_PLING} keeps an
     * underscore inside {@code block.note_block.pling} &mdash; so it is asked
     * of the registry rather than guessed.
     */
    private @NotNull String soundKey(@NotNull String name, @NotNull String line) {
        String trimmed = name.trim();
        try {
            Sound sound = net.exylia.lib.platform.Constants.named(Sound.class, trimmed);
            org.bukkit.NamespacedKey key = sound == null ? null : org.bukkit.Registry.SOUNDS.getKey(sound);
            if (key != null) {
                return key.toString();
            }
        } catch (Throwable notAnEnumName) {
            // Already a key, or a server with no registry behind the enum.
        }
        // A name written the way the enum spells it, that this server has never
        // heard of, is a mistake worth a console line. It used to be handed on
        // as a lowercase key, which is not a key at all, so the sound simply
        // stopped playing and nothing said why — and that is exactly what a
        // Minecraft update does when it renames a sound out from under a file.
        if (looksLikeAnEnumName(trimmed)) {
            problems.found(line, "this server has no sound called \"" + trimmed
                    + "\"; if it was renamed by a Minecraft update, write the new name"
                    + " or its key, as in block.chain.place");
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    /**
     * Whether a sound name was written as a constant rather than as a key.
     *
     * <p>A resource pack's own sound is a key and is legitimately absent from
     * the registry, so only the constant spelling is worth reporting: nothing
     * else can be mistyped in a way that leaves the file looking right.
     */
    private static boolean looksLikeAnEnumName(@NotNull String name) {
        if (name.isEmpty() || name.indexOf(':') >= 0 || name.indexOf('.') >= 0) {
            return false;
        }
        for (int index = 0; index < name.length(); index++) {
            char letter = name.charAt(index);
            if (letter != '_' && !Character.isUpperCase(letter) && !Character.isDigit(letter)) {
                return false;
            }
        }
        return true;
    }

    /** Reads shape parameters, reporting rather than silently defaulting. */
    private record ShapeReader(Args args, Args.Problems problems) implements Shape.ShapeArgs {
        @Override
        public double number(@NotNull String key, double fallback) {
            return args.number(key, fallback, problems);
        }

        @Override
        public int count(@NotNull String key, int fallback) {
            return args.count(key, fallback, problems);
        }

        @Override
        public int atLeastOne(@NotNull String key, int fallback) {
            return args.atLeastOne(key, fallback, problems);
        }

        @Override
        public double radians(@NotNull String key, double fallback) {
            return Math.toRadians(args.number(key, fallback, problems));
        }

        @Override
        public boolean flag(@NotNull String key, boolean fallback) {
            return args.flag(key, fallback);
        }

        @Override
        public boolean has(@NotNull String key) {
            return args.has(key);
        }

        @Override
        public @NotNull String text(@NotNull String key, @NotNull String fallback) {
            return args.text(key, fallback);
        }
    }

    /** Where a line that cannot be compiled is reported. */
    @FunctionalInterface
    public interface Problems {
        /**
         * One line that could not be understood.
         *
         * @param line    the line as written
         * @param problem what is wrong with it
         */
        void found(@NotNull String line, @NotNull String problem);
    }
}
