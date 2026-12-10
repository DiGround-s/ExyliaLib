package net.exylia.lib.model.internal;

import net.exylia.lib.util.internal.Molang;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/**
 * Decides what a model plays, and blends it.
 *
 * <h2>Two layers</h2>
 * The base is what the carrier is doing with its legs: idle, walk or run,
 * picked from how fast it moves, looping, sped up and slowed down with it so
 * the feet do not slide. On top of it an action plays &mdash; an attack, a hit,
 * a cast &mdash; and only the bones the action keys are taken from it: a swing
 * that moves the arms leaves the legs walking.
 *
 * <h2>Nothing jumps</h2>
 * A new base fades in over the old one; an action fades in, and a one-shot
 * fades out as it ends, so the arms are handed back to the walk rather than
 * snapped there. A held animation stays on its last frame until something
 * replaces it.
 *
 * <h2>On the beat of a skill</h2>
 * An action can be fitted to a wind-up: played faster or slower so that the
 * moment it strikes &mdash; its {@code release} event, else its {@code impact}
 * event, else its end &mdash; lands exactly when the skill does. What comes after
 * that moment plays at its own pace, so the follow-through never drags.
 *
 * <p>Pure and single-threaded: the clock is handed in, so every transition can
 * be asserted without a server. One per live model, on the carrier's thread.
 */
@ApiStatus.Internal
public final class Controller {

    /** How long one base takes to hand over to the next. */
    static final long BASE_FADE_MS = 250;
    /** How long an action takes to take over the bones it moves. */
    static final long ACTION_IN_MS = 120;
    /** How long before its end a one-shot starts handing the bones back. */
    static final long ACTION_OUT_MS = 180;

    /** Blocks a second at which a still model starts to walk, and below which a walking one stops. */
    static final double WALK_FROM = 0.6;
    static final double WALK_UNTIL = 0.35;
    /** Blocks a second at which a walk becomes a run, and below which it walks again. */
    static final double RUN_FROM = 4.8;
    static final double RUN_UNTIL = 4.0;
    /** The speeds a walk and a run were animated at: calibration knobs, the feet's. */
    static final double WALK_PACE = 2.2;
    static final double RUN_PACE = 5.6;
    /** How far a fitted action may be sped up or slowed down. */
    static final double FIT_MIN = 0.25;
    static final double FIT_MAX = 4;
    /** Degrees a second a standing carrier turns at before it plays its turn. */
    static final double TURN_FROM = 120;
    /** How long a carrier must have been off the ground before it lands, rather than stepping down. */
    static final long LAND_AFTER = 300;

    /**
     * How the carrier moves, beyond how fast: each picks the base of its name
     * when the model has one, and the ground's idle, walk or run when it does not.
     */
    public enum Motion {
        /** On its feet. */
        GROUND,
        /** Going up, off the ground: {@code jump}. */
        JUMP,
        /** Coming down, off the ground: {@code fall}; {@code land} plays as it touches down. */
        FALL,
        /** In water: {@code swim}. */
        SWIM,
        /** In the air with no gravity, flying or hovering: {@code fly}. */
        FLY,
        /** Up a wall or a ladder: {@code climb}. */
        CLIMB
    }

    /** The events a fitted action strikes on, in the order they are looked for. */
    static final List<String> STRIKES = List.of("release", "impact");

    private final int bones;
    private final Function<String, Clip> clips;
    private final java.util.function.ToDoubleFunction<String> speeds;

    private String baseState = "idle";
    private @Nullable Clip base;
    private double baseHead;
    private @Nullable Clip previous;
    private double previousHead;
    private long fadeStarted = Long.MIN_VALUE;

    private @Nullable Clip action;
    private @Nullable String actionState;
    private double actionHead;
    private long actionStarted;
    private double actionTempo = 1;
    private double actionAfter = 1;
    private double strikeAt = -1;
    private boolean dying;

    private long last = Long.MIN_VALUE;
    private long born = Long.MIN_VALUE;
    private final Molang.Context molang = new Molang.Context();
    private long airborneSince = Long.MIN_VALUE;
    private double tempo = 1;
    private final List<String> fired = new ArrayList<>();

    private final double[] scratch = new double[Clip.CHANNELS];
    private final boolean[] keyed = new boolean[Clip.CHANNELS];
    private final double[] under = new double[Clip.CHANNELS];

    /**
     * @param bones how many bones the model has
     * @param clips the clip a state or animation name resolves to, or {@code null}
     */
    public Controller(int bones, Function<String, Clip> clips) {
        this(bones, clips, state -> 1);
    }

    /**
     * @param speeds how fast each state plays, as a multiple of its own pace; {@code 1} for as made
     */
    public Controller(int bones, Function<String, Clip> clips, java.util.function.ToDoubleFunction<String> speeds) {
        this.bones = bones;
        this.clips = clips;
        this.speeds = speeds;
        this.base = clips.apply("idle");
    }

    private double speed(@Nullable String state) {
        double speed = state == null ? 1 : speeds.applyAsDouble(state);
        return Double.isFinite(speed) && speed > 0 ? Math.clamp(speed, 0.1, 10) : 1;
    }

    /**
     * Looks the clips up again: what a state plays has changed, a fight phase
     * having its own walk. The base fades over to its new clip; an action under
     * way plays on.
     */
    public void refresh(long now) {
        if (dying) {
            return;
        }
        Clip next = clips.apply(baseState);
        if (next == null && baseState.equals("run")) {
            next = clips.apply("walk");
        }
        if (next == base) {
            return;
        }
        previous = base;
        previousHead = baseHead;
        base = next;
        baseHead = 0;
        fadeStarted = now;
    }

    /** The base state it is in: idle, walk or run. */
    public String baseState() {
        return baseState;
    }

    /** The action under way, or {@code null}. */
    public @Nullable String action() {
        return action == null ? null : actionState;
    }

    /** Whether a death animation has been started. */
    public boolean dying() {
        return dying;
    }

    /**
     * Moves the clock on and picks the base from how fast the carrier goes.
     *
     * @param now   the clock, in milliseconds
     * @param speed horizontal speed, in blocks a second
     */
    public void advance(long now, double speed) {
        advance(now, speed, Motion.GROUND, 0);
    }

    /**
     * Moves the clock on and picks the base from how the carrier moves.
     *
     * @param now      the clock, in milliseconds
     * @param speed    how fast it moves, in blocks a second
     * @param motion   how it moves
     * @param turnRate how fast it turns, degrees a second, either way
     */
    public void advance(long now, double speed, Motion motion, double turnRate) {
        if (last == Long.MIN_VALUE) {
            last = now;
        }
        if (born == Long.MIN_VALUE) {
            born = now;
        }
        molang.groundSpeed = speed;
        long elapsed = Math.max(0, now - last);
        last = now;
        if (!dying) {
            String ground = switch (baseState) {
                case "run" -> speed < RUN_UNTIL ? (speed < WALK_UNTIL ? "idle" : "walk") : "run";
                case "walk" -> speed >= RUN_FROM ? "run" : speed < WALK_UNTIL ? "idle" : "walk";
                default -> speed >= RUN_FROM ? "run" : speed >= WALK_FROM ? "walk" : "idle";
            };
            String next = base(motion, ground, turnRate);
            boolean airborne = motion == Motion.JUMP || motion == Motion.FALL;
            if (airborne && airborneSince == Long.MIN_VALUE) {
                airborneSince = now;
            } else if (!airborne && airborneSince != Long.MIN_VALUE) {
                boolean landed = motion == Motion.GROUND && now - airborneSince >= LAND_AFTER;
                airborneSince = Long.MIN_VALUE;
                if (landed && action == null && clips.apply("land") != null) {
                    play("land", now);
                }
            }
            switchBase(next, now);
            boolean travels = switch (baseState) {
                case "walk", "run", "swim", "fly", "climb" -> true;
                default -> false;
            };
            double pace = baseState.equals("run") ? RUN_PACE : WALK_PACE;
            tempo = (travels ? Math.clamp(speed / pace, 0.6, 1.8) : 1) * speed(baseState);
        } else {
            tempo = 1;
        }
        baseHead = step(base, baseHead, elapsed * tempo);
        previousHead = step(previous, previousHead, elapsed * tempo);
        if (action != null) {
            double before = actionHead;
            if (strikeAt > before) {
                // Fitted up to the strike, its own pace after it.
                double toStrike = (strikeAt - before) / actionTempo;
                actionHead = elapsed <= toStrike ? before + elapsed * actionTempo
                        : strikeAt + (elapsed - toStrike) * actionAfter;
            } else {
                actionHead += elapsed * actionAfter;
            }
            events(action, before, actionHead);
            if (action.loop() == Clip.Loop.ONCE && actionHead >= action.length() && !dying) {
                action = null;
                actionState = null;
            }
        }
    }

    /** The base for a way of moving: its own when the model has it, else what the ground speed gives. */
    private String base(Motion motion, String ground, double turnRate) {
        String own = switch (motion) {
            case JUMP -> "jump";
            case FALL -> "fall";
            case SWIM -> "swim";
            case FLY -> "fly";
            case CLIMB -> "climb";
            case GROUND -> ground.equals("idle") && Math.abs(turnRate) >= TURN_FROM ? "turn" : null;
        };
        if (own == null) {
            return ground;
        }
        if (own.equals(baseState) || clips.apply(own) != null) {
            return own;
        }
        // A jump with no animation of its own keeps what it was doing in the air.
        return motion == Motion.JUMP || motion == Motion.FALL ? baseState : ground;
    }

    /** The current state's clip was chosen again (its animation changed): blends into it from the start. */
    public void rebase(long now) {
        Clip next = clips.apply(baseState);
        if (next == base) {
            return;
        }
        previous = base;
        previousHead = baseHead;
        base = next;
        baseHead = 0;
        fadeStarted = now;
    }

    private void switchBase(String state, long now) {
        if (state.equals(baseState)) {
            return;
        }
        Clip next = clips.apply(state);
        if (next == null && state.equals("run")) {
            next = clips.apply("walk");
        }
        baseState = state;
        if (next == base) {
            return;
        }
        previous = base;
        previousHead = baseHead;
        base = next;
        baseHead = 0;
        fadeStarted = now;
    }

    private double step(@Nullable Clip clip, double head, double by) {
        if (clip == null) {
            return head;
        }
        double after = head + by;
        events(clip, head, after);
        if (clip.loop() == Clip.Loop.LOOP && clip.length() > 0) {
            return after % clip.length();
        }
        return Math.min(after, clip.length());
    }

    /** Every event a clip passes between two moments of its playhead, a loop's wrap included. */
    private void events(Clip clip, double from, double to) {
        if (clip.events().isEmpty() || to <= from) {
            return;
        }
        long length = clip.length();
        for (Clip.Event event : clip.events()) {
            long at = event.millis();
            boolean passed = clip.loop() == Clip.Loop.LOOP && length > 0
                    ? crossed(from % length, from % length + (to - from), at, length)
                    : at > from && at <= to || from == 0 && at == 0;
            if (passed) {
                fired.add(event.name());
            }
        }
    }

    private static boolean crossed(double from, double to, long at, long length) {
        for (double cycle = 0; cycle <= to; cycle += length) {
            double moment = cycle + at;
            if (moment > from && moment <= to || from == 0 && moment == 0) {
                return true;
            }
        }
        return false;
    }

    /** The events fired since the last time this was asked, oldest first. */
    public List<String> drainEvents() {
        if (fired.isEmpty()) {
            return List.of();
        }
        List<String> copy = List.copyOf(fired);
        fired.clear();
        return copy;
    }

    /**
     * Starts an action.
     *
     * @param state a state or an animation's name
     * @param now   the clock
     * @return whether there was an animation to play
     */
    public boolean play(String state, long now) {
        return play(state, now, 0);
    }

    /**
     * Starts an action fitted to a length of time: it strikes when that time is up.
     *
     * @param state a state or an animation's name
     * @param now   the clock
     * @param fit   when it should strike, in milliseconds from now; {@code 0} or less plays it at its own pace
     * @return whether there was an animation to play
     */
    public boolean play(String state, long now, long fit) {
        if (dying) {
            return false;
        }
        Clip clip = clips.apply(state);
        if (clip == null) {
            return false;
        }
        action = clip;
        actionState = state;
        actionHead = 0;
        actionStarted = now;
        actionAfter = speed(state);
        long strike = strike(clip);
        if (fit > 0 && strike > 0) {
            strikeAt = strike;
            actionTempo = Math.clamp(strike / (double) fit, FIT_MIN, FIT_MAX);
        } else {
            strikeAt = -1;
            actionTempo = actionAfter;
        }
        events(clip, -1, 0);
        return true;
    }

    /** When a clip strikes: its first {@link #STRIKES} event, else its end. */
    static long strike(Clip clip) {
        for (String name : STRIKES) {
            for (Clip.Event event : clip.events()) {
                if (event.name().equalsIgnoreCase(name)) {
                    return event.millis();
                }
            }
        }
        return clip.length();
    }

    /** Lets go of whatever action is playing; the base takes the bones back. */
    public void stop() {
        if (!dying) {
            action = null;
            actionState = null;
        }
    }

    /**
     * Plays the death animation, which nothing replaces.
     *
     * @return how long it lasts, or {@code 0} when there is none
     */
    public long die(long now) {
        Clip clip = clips.apply("death");
        dying = true;
        if (clip == null) {
            return 0;
        }
        action = new Clip(clip.name(), clip.length(), clip.loop() == Clip.Loop.LOOP ? Clip.Loop.LOOP : Clip.Loop.HOLD,
                clip.bones(), clip.events());
        actionState = "death";
        actionHead = 0;
        actionStarted = now;
        strikeAt = -1;
        actionTempo = 1;
        actionAfter = speed("death");
        return (long) (clip.length() / actionAfter);
    }

    /**
     * Every bone's nine channels right now, blended.
     *
     * @param now the clock
     * @param out per bone, nine numbers; every one written
     */
    public void sample(long now, double[][] out) {
        molang.lifeTime = born == Long.MIN_VALUE ? 0 : Math.max(0, now - born) / 1000.0;
        double baseWeight = previous == null || fadeStarted == Long.MIN_VALUE ? 1
                : Math.clamp((now - fadeStarted) / (double) BASE_FADE_MS, 0, 1);
        if (baseWeight >= 1) {
            previous = null;
        }
        double actionWeight = 0;
        if (action != null) {
            actionWeight = Math.clamp((now - actionStarted) / (double) ACTION_IN_MS, 0, 1);
            if (action.loop() == Clip.Loop.ONCE) {
                actionWeight = Math.min(actionWeight,
                        Math.clamp((action.length() - actionHead) / ACTION_OUT_MS, 0, 1));
            }
        }
        for (int bone = 0; bone < bones; bone++) {
            double[] row = out[bone];
            rest(row);
            if (base != null) {
                blend(base, bone, (long) baseHead, row, 1);
            }
            if (previous != null && baseWeight < 1) {
                // The old base, fading out under the new one.
                rest(under);
                blend(previous, bone, (long) previousHead, under, 1);
                for (int channel = 0; channel < Clip.CHANNELS; channel++) {
                    row[channel] = under[channel] + (row[channel] - under[channel]) * baseWeight;
                }
            }
            if (action != null && actionWeight > 0) {
                blend(action, bone, (long) action.at((long) actionHead), row, actionWeight);
            }
        }
    }

    /** Sets a variable that animations' Molang reads as {@code variable.<name>}. Safe from any thread. */
    public void variable(String name, double value) {
        molang.variable(name, value);
    }

    /** Pulls a bone's keyed channels towards a clip's, by a weight; channels the clip leaves alone stay. */
    private void blend(Clip clip, int bone, long millis, double[] row, double weight) {
        Arrays.fill(keyed, false);
        if (!clip.sample(bone, clip.loop() == Clip.Loop.LOOP ? millis : Math.min(millis, clip.length()), scratch, keyed, molang)) {
            return;
        }
        for (int channel = 0; channel < Clip.CHANNELS; channel++) {
            if (keyed[channel]) {
                row[channel] = row[channel] + (scratch[channel] - row[channel]) * weight;
            }
        }
    }

    private static void rest(double[] row) {
        for (int channel = 0; channel < Clip.CHANNELS; channel++) {
            row[channel] = Clip.rest(channel);
        }
    }
}
