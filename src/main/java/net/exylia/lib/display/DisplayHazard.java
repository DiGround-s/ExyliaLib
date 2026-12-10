package net.exylia.lib.display;

import net.exylia.lib.display.internal.HazardMath;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.Tasks;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.BoundingBox;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * One display that hurts. Made by {@link DisplayHazards}; see there for how a hit is decided.
 *
 * <p>The setters may be called from any thread at any time and apply from the next tick.
 *
 * @since 1.790.0
 */
public final class DisplayHazard {

    private static final long DEFAULT_REWIND_MS = 250L;

    private final Plugin plugin;
    private final DisplayHandle handle;
    private final Location at;
    private final Consumer<DisplayHazards.Hit> onHit;
    private final HazardMath.History history = new HazardMath.History(1000L);
    private final Map<UUID, Long> lastChecked = new HashMap<>();
    private final Set<UUID> touching = new HashSet<>();
    private volatile double sizeX = 1, sizeY = 1, sizeZ = 1;
    private volatile long rewindMillis = DEFAULT_REWIND_MS;
    private volatile boolean armed = true;
    private volatile boolean removesDisplay;
    private volatile Predicate<Player> who = player -> true;
    private volatile TaskHandle task;
    private volatile boolean stopped;

    DisplayHazard(Plugin plugin, DisplayHandle handle, Location at, Consumer<DisplayHazards.Hit> onHit) {
        this.plugin = plugin;
        this.handle = handle;
        this.at = at;
        this.onHit = onHit;
    }

    /** The display this hazard follows. */
    public @NotNull DisplayHandle display() {
        return handle;
    }

    /**
     * The hit box as a share of the box the display fills, along its own axes: {@code 1, 1, 1} is the whole box,
     * {@code 0.5, 1, 1} the middle half of its length.
     */
    public @NotNull DisplayHazard size(double x, double y, double z) {
        this.sizeX = Math.max(0, x);
        this.sizeY = Math.max(0, y);
        this.sizeZ = Math.max(0, z);
        return this;
    }

    /**
     * The most a player is judged in the past, in milliseconds: each player is tested against the pose of
     * {@code min(ping, millis)} ago. {@code 0} judges everyone against the pose now. 250 by default.
     */
    public @NotNull DisplayHazard rewind(long millis) {
        this.rewindMillis = Math.clamp(millis, 0L, 1000L);
        return this;
    }

    /** Who it can hit (a game's runners); everyone by default. Asked on the region thread: read memory only. */
    public @NotNull DisplayHazard targets(@NotNull Predicate<Player> who) {
        this.who = who;
        return this;
    }

    /**
     * Whether it hurts now. A disarmed hazard keeps moving and keeps its display; a telegraph is the time between
     * showing it disarmed and arming it.
     */
    public @NotNull DisplayHazard armed(boolean armed) {
        this.armed = armed;
        return this;
    }

    /** Whether it hurts now. */
    public boolean armed() {
        return armed;
    }

    /** Whether {@link #stop()} also removes the display. True for hazards made with {@link DisplayHazards#show}. */
    public @NotNull DisplayHazard removesDisplay(boolean removes) {
        this.removesDisplay = removes;
        return this;
    }

    /** Whether it is still checking. */
    public boolean active() {
        return !stopped && handle.isShowing();
    }

    /** Stops checking (and removes the display when {@link #removesDisplay} says so). Safe from any thread. */
    public void stop() {
        stopped = true;
        TaskHandle t = task;
        if (t != null) t.cancel();
        if (removesDisplay) handle.remove();
    }

    void start() {
        task = Tasks.of(plugin).runAtLocationTimer(at, 1L, 1L, (TaskHandle self) -> {
            if (stopped || !handle.isShowing()) {
                self.cancel();
                return;
            }
            tick(System.currentTimeMillis());
        });
    }

    private void tick(long now) {
        DisplayKeyframe pose = handle.pose();
        if (pose == null) return;
        history.add(now, pose);
        if (!armed) {
            touching.clear();
            lastChecked.clear();
            return;
        }
        double reach = Math.sqrt(sq(pose.x()) + sq(pose.y()) + sq(pose.z()))
                + Math.sqrt(sq(pose.scaleX() * sizeX) + sq(pose.scaleY() * sizeY) + sq(pose.scaleZ() * sizeZ)) / 2 + 2;
        Location centre = at.clone().add(pose.x(), pose.y(), pose.z());
        Set<UUID> seen = new HashSet<>();
        for (Player player : centre.getNearbyPlayers(reach)) {
            if (!who.test(player)) continue;
            UUID id = player.getUniqueId();
            seen.add(id);
            long lag = Math.min(rewindMillis, Math.max(0, player.getPing()));
            Long since = lastChecked.put(id, now);
            DisplayKeyframe to = history.at(now - lag);
            DisplayKeyframe from = since == null ? to : history.at(since - lag);
            if (to == null || from == null) continue;
            BoundingBox b = player.getBoundingBox();
            HazardMath.Box body = HazardMath.Box.aligned(b.getMinX(), b.getMinY(), b.getMinZ(), b.getMaxX(), b.getMaxY(), b.getMaxZ());
            boolean touched = HazardMath.sweeps(from, to, at.getX(), at.getY(), at.getZ(), sizeX, sizeY, sizeZ, body);
            if (touched && touching.add(id)) {
                fire(player);
            } else if (!touched) {
                touching.remove(id);
            }
        }
        lastChecked.keySet().retainAll(seen);
        touching.retainAll(seen);
    }

    private void fire(Player player) {
        try {
            onHit.accept(new DisplayHazards.Hit(player, this));
        } catch (RuntimeException e) {
            plugin.getLogger().warning("A display hazard's hit handler failed: " + e);
        }
    }

    private static double sq(double v) {
        return v * v;
    }

    /** For tests and debug views: the pose it judged at {@code time}, from its recent history. */
    @Nullable DisplayKeyframe poseAt(long time) {
        return history.at(time);
    }
}
