package net.exylia.lib.hud;

import net.exylia.lib.internal.PerPlugin;
import net.exylia.lib.screen.Node;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A quick-time event on the HUD: a marker sweeping along a bar, a zone on it, and one click to land it. The player keeps
 * their controls the whole time; a click (or {@link Run#press()}, for a plugin that owns the input, such as a fishing
 * reel) is judged where the marker stood when the player saw it, their ping taken off.
 *
 * <pre>{@code
 * HudTiming.of("bite").zone(0.62, 0.18).perfect(0.05).sweep(26).limit(60).label(Text.of("{info}Reel!").build())
 *         .start(plugin, player)
 *         .future().thenAccept(result -> { if (result.landed()) land(result.perfect()); });
 * }</pre>
 *
 * <p>Drawn as a designed {@link HudWidget} redrawn every two ticks with a two-tick glide, so the marker moves smoothly on
 * the client at no more than one metadata packet each two ticks. A player who cannot see the HUD ({@link Huds#visible})
 * still plays: the run works the same and the plugin may show something else instead. One run per player across
 * plugins; starting another cancels the first.
 *
 * @since 1.725.0
 */
public final class HudTiming {

    /** The clicks that answer a run by themselves. */
    public enum Press { LEFT, RIGHT }

    public enum Outcome {
        /** Inside the perfect band. */
        PERFECT,
        /** Inside the zone. */
        HIT,
        /** Outside the zone. */
        MISS,
        /** No click before the limit. */
        TIMEOUT,
        /** Cancelled, replaced, quit or the plugin went away. */
        CANCELLED
    }

    /**
     * @param outcome  what happened
     * @param at       where the marker was judged, 0 to 1 along the bar ({@code -1} without a press)
     * @param accuracy 1 on the zone's middle, 0 at its edge and outside it
     */
    public record Result(@NotNull Outcome outcome, double at, double accuracy) {
        /** Inside the zone, perfect or not. */
        public boolean landed() {
            return outcome == Outcome.PERFECT || outcome == Outcome.HIT;
        }

        public boolean perfect() {
            return outcome == Outcome.PERFECT;
        }
    }

    /** Longest ping taken off a press: past it the player is judged as if they had this much. */
    public static final long MAX_PING_MS = 300;
    private static final Map<UUID, Run> RUNS = new ConcurrentHashMap<>();
    private static final PerPlugin<Clicks> LISTENING = new PerPlugin<>(plugin -> {
        Clicks clicks = new Clicks();
        Bukkit.getPluginManager().registerEvents(clicks, plugin);
        return clicks;
    }, HandlerList::unregisterAll);

    private final String id;
    private final HudAnchor anchor;
    private final double zone;
    private final double width;
    private final double perfect;
    private final int sweep;
    private final int limit;
    private final @Nullable Object label;
    private final double length;
    private final String track;
    private final String zoneColour;
    private final String perfectColour;
    private final String marker;
    private final Set<Press> answers;

    private HudTiming(String id, HudAnchor anchor, double zone, double width, double perfect, int sweep, int limit,
                      @Nullable Object label, double length, String track, String zoneColour, String perfectColour,
                      String marker, Set<Press> answers) {
        this.id = id;
        this.anchor = anchor;
        this.zone = Math.clamp(zone, 0, 1);
        this.width = Math.clamp(width, 0.02, 1);
        this.perfect = Math.clamp(perfect, 0, this.width);
        this.sweep = Math.max(4, sweep);
        this.limit = Math.max(this.sweep, limit);
        this.label = label;
        this.length = Math.clamp(length, 40, 240);
        this.track = track;
        this.zoneColour = zoneColour;
        this.perfectColour = perfectColour;
        this.marker = marker;
        this.answers = answers;
    }

    /**
     * A bar with its zone in the middle, a fifth of it wide, swept once a second and a half, answered by either click
     * within three seconds, just above the crosshair.
     */
    public static @NotNull HudTiming of(@NotNull String id) {
        return new HudTiming(id, HudAnchor.CENTER, 0.5, 0.2, 0.05, 30, 60, null, 120, "#120e1ad0",
                "{success}", "{highlight}", "{letters}", EnumSet.allOf(Press.class));
    }

    private HudTiming copy(double zone, double width, double perfect, int sweep, int limit, Object label, double length,
                           HudAnchor anchor, String track, String zoneColour, String perfectColour, String marker,
                           Set<Press> answers) {
        return new HudTiming(id, anchor, zone, width, perfect, sweep, limit, label, length, track, zoneColour,
                perfectColour, marker, answers);
    }

    /** Where the zone's middle sits along the bar (0 to 1) and how wide it is (a share of the bar). */
    public @NotNull HudTiming zone(double centre, double share) {
        return copy(centre, share, perfect, sweep, limit, label, length, anchor, track, zoneColour, perfectColour, marker, answers);
    }

    /** The perfect band in the zone's middle, as a share of the bar; {@code 0} for none. */
    public @NotNull HudTiming perfect(double share) {
        return copy(zone, width, share, sweep, limit, label, length, anchor, track, zoneColour, perfectColour, marker, answers);
    }

    /** Ticks the marker takes from one end to the other: lower is harder. */
    public @NotNull HudTiming sweep(int ticks) {
        return copy(zone, width, perfect, ticks, limit, label, length, anchor, track, zoneColour, perfectColour, marker, answers);
    }

    /** Ticks before an unanswered run times out. */
    public @NotNull HudTiming limit(int ticks) {
        return copy(zone, width, perfect, sweep, ticks, label, length, anchor, track, zoneColour, perfectColour, marker, answers);
    }

    /** A line over the bar: a {@link net.kyori.adventure.text.Component} or text through {@code Text}. */
    public @NotNull HudTiming label(@Nullable Object text) {
        return copy(zone, width, perfect, sweep, limit, text, length, anchor, track, zoneColour, perfectColour, marker, answers);
    }

    /** The bar's length in HUD pixels (40 to 240). */
    public @NotNull HudTiming length(double pixels) {
        return copy(zone, width, perfect, sweep, limit, label, pixels, anchor, track, zoneColour, perfectColour, marker, answers);
    }

    public @NotNull HudTiming anchor(@NotNull HudAnchor where) {
        return copy(zone, width, perfect, sweep, limit, label, length, where, track, zoneColour, perfectColour, marker, answers);
    }

    /** Colours of the track, the zone, the perfect band and the marker: palette tokens or {@code #rrggbb[aa]}. */
    public @NotNull HudTiming colours(@NotNull String track, @NotNull String zone, @NotNull String perfect, @NotNull String marker) {
        return copy(this.zone, width, this.perfect, sweep, limit, label, length, anchor, track, zone, perfect, marker, answers);
    }

    /** The clicks that answer it by themselves; none when the plugin calls {@link Run#press()} itself. */
    public @NotNull HudTiming answers(@NotNull Press... presses) {
        Set<Press> set = EnumSet.noneOf(Press.class);
        set.addAll(java.util.List.of(presses));
        return copy(zone, width, perfect, sweep, limit, label, length, anchor, track, zoneColour, perfectColour, marker, set);
    }

    public @NotNull String id() {
        return id;
    }

    /** Where the marker is after {@code ticks}: from 0 to 1 and back, one way per {@link #sweep(int)}. */
    public double position(double ticks) {
        double phase = Math.max(0, ticks) / sweep;
        double within = phase % 1;
        return ((long) phase & 1) == 0 ? within : 1 - within;
    }

    /** How a marker at {@code at} is judged. */
    public @NotNull Result judge(double at) {
        double off = Math.abs(at - zone);
        double half = width / 2;
        if (off > half) return new Result(Outcome.MISS, at, 0);
        double accuracy = half == 0 ? 1 : 1 - off / half;
        return new Result(off <= perfect / 2 ? Outcome.PERFECT : Outcome.HIT, at, accuracy);
    }

    /** Starts it for the player, cancelling any run they had; on any thread. */
    public @NotNull Run start(@NotNull Plugin plugin, @NotNull Player player) {
        if (!answers.isEmpty()) LISTENING.get(plugin);
        Run run = new Run(plugin, player, this);
        Run old = RUNS.put(player.getUniqueId(), run);
        if (old != null) old.finish(new Result(Outcome.CANCELLED, -1, 0));
        run.begin();
        return run;
    }

    /** The run this player has now, if any. */
    public static @Nullable Run running(@NotNull Player player) {
        return RUNS.get(player.getUniqueId());
    }

    /** Cancels every run a plugin started. The library does it when the plugin is disabled. */
    public static void release(@NotNull Plugin plugin) {
        for (Run run : RUNS.values()) if (run.plugin == plugin) run.cancel();
        LISTENING.release(plugin);
    }

    /** One player's run. */
    public static final class Run {
        private final Plugin plugin;
        private final Player player;
        private final HudTiming spec;
        private final CompletableFuture<Result> future = new CompletableFuture<>();
        private final AtomicBoolean done = new AtomicBoolean();
        private volatile long started;
        private volatile Result shown;
        private volatile HudHandle handle;
        private TaskHandle timeout;

        private Run(Plugin plugin, Player player, HudTiming spec) {
            this.plugin = plugin;
            this.player = player;
            this.spec = spec;
        }

        private void begin() {
            started = System.nanoTime();
            handle = Huds.of(plugin).show(player, HudWidget.layout(spec.id, spec.anchor, this::draw).every(2).glide(2));
            timeout = Tasks.of(plugin).runAtEntityLater(player, spec.limit, () -> finish(new Result(Outcome.TIMEOUT, -1, 0)), this::cancel);
        }

        /** Ticks since it started, from the wall clock: a slow server does not slow the marker. */
        public double ticks() {
            return (System.nanoTime() - started) / 50_000_000.0;
        }

        /** Answers it now, judged where the marker was a ping ago; nothing once it ended. */
        public @NotNull Result press() {
            long ping = Math.clamp(player.getPing(), 0, MAX_PING_MS);
            Result result = spec.judge(spec.position(ticks() - ping / 50.0));
            return finish(result) ? result : future.getNow(result);
        }

        public void cancel() {
            finish(new Result(Outcome.CANCELLED, -1, 0));
        }

        public boolean running() {
            return !done.get();
        }

        public @NotNull CompletableFuture<Result> future() {
            return future;
        }

        public @NotNull HudTiming spec() {
            return spec;
        }

        private boolean finish(Result result) {
            if (!done.compareAndSet(false, true)) return false;
            RUNS.remove(player.getUniqueId(), this);
            if (timeout != null) timeout.cancel();
            shown = result;
            HudHandle widget = handle;
            if (widget != null) {
                if (result.outcome() == Outcome.CANCELLED) widget.remove();
                else {
                    widget.refresh();
                    Tasks.of(plugin).runAtEntityLater(player, 10, widget::remove);
                }
            }
            future.complete(result);
            return true;
        }

        private Node draw(Player viewer) {
            double length = spec.length;
            Result result = shown;
            double at = result != null && result.at() >= 0 ? result.at() : spec.position(ticks());
            String zone = result == null ? spec.zoneColour : result.landed() ? "{success}" : "{error}";
            Node bar = Node.box().size(length, 6).background(spec.track);
            double zoneWidth = spec.width * length;
            bar.add(Node.box().size(zoneWidth, 6).background(zone)
                    .absolute(0, Double.NaN, Double.NaN, spec.zone * length - zoneWidth / 2));
            if (spec.perfect > 0) {
                double perfectWidth = Math.max(1, spec.perfect * length);
                bar.add(Node.box().size(perfectWidth, 6).background(result == null ? spec.perfectColour : zone)
                        .absolute(0, Double.NaN, Double.NaN, spec.zone * length - perfectWidth / 2));
            }
            bar.add(Node.box().size(2, 10).background(spec.marker)
                    .absolute(-2, Double.NaN, Double.NaN, Math.clamp(at * length - 1, 0, length - 2)));
            Node column = Node.column().gap(3).align(Node.Align.CENTER).padding(3, 4);
            if (spec.label != null) {
                column.add(spec.label instanceof net.kyori.adventure.text.Component component
                        ? Node.text(component) : Node.text(String.valueOf(spec.label)));
            }
            column.add(bar);
            return column;
        }
    }

    private static final class Clicks implements Listener {
        @EventHandler(priority = EventPriority.MONITOR)
        public void onInteract(PlayerInteractEvent event) {
            if (event.getHand() != EquipmentSlot.HAND || event.getAction() == Action.PHYSICAL) return;
            Run run = RUNS.get(event.getPlayer().getUniqueId());
            if (run == null) return;
            Press press = event.getAction().isLeftClick() ? Press.LEFT : Press.RIGHT;
            if (run.spec.answers.contains(press)) run.press();
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            Run run = RUNS.get(event.getPlayer().getUniqueId());
            if (run != null) run.cancel();
        }
    }
}
