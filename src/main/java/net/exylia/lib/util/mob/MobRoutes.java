package net.exylia.lib.util.mob;

import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.Tasks;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Where a mob walks when it has nobody to fight: a patrol route, a post it
 * guards, or somebody it follows (a hostage behind its captor, an escort, a
 * pet). Works on any {@link Mob}, vanilla or made by {@link PluginMobs}, on
 * Paper's pathfinder.
 *
 * <pre>{@code
 * MobRoutes.Route route = MobRoutes.patrol(plugin, guard, nodes).speed(0.9).start();
 * MobRoutes.guard(plugin, guard, post, 6).start();
 * MobRoutes.follow(plugin, hostage, () -> captor, 2.5).start();
 * route.stop();
 * }</pre>
 *
 * <p>Each route runs on the mob's own scheduler (its region thread on Folia),
 * every {@code period} ticks, so it never reads another region. While the mob
 * has a target its own AI fights and the route waits; it resumes from the
 * nearest node. A mob that has not moved for {@code stuckAfter} periods while it
 * should is put on its next node, so a door closed in its way never parks it for
 * good. A route ends by itself when the mob dies or is removed.
 *
 * @since 1.742.0
 */
public final class MobRoutes {

    private MobRoutes() {
    }

    /** Walks {@code nodes} in order and back to the first, forever. */
    public static @NotNull Route patrol(@NotNull Plugin plugin, @NotNull Mob mob, @NotNull List<Location> nodes) {
        if (nodes.isEmpty()) throw new IllegalArgumentException("A patrol needs at least one node.");
        return new Route(plugin, mob, Kind.PATROL, List.copyOf(nodes), null, 0);
    }

    /** Stays within {@code radius} blocks of {@code post}, facing the way the post faces when there. */
    public static @NotNull Route guard(@NotNull Plugin plugin, @NotNull Mob mob, @NotNull Location post, double radius) {
        return new Route(plugin, mob, Kind.GUARD, List.of(post.clone()), null, Math.max(0.5, radius));
    }

    /**
     * Keeps within {@code distance} blocks of whoever {@code leader} answers; stands still while it
     * answers {@code null}. The supplier runs on the mob's thread: read memory, not the world of
     * another region.
     */
    public static @NotNull Route follow(@NotNull Plugin plugin, @NotNull Mob mob,
                                        @NotNull Supplier<@Nullable Entity> leader, double distance) {
        return new Route(plugin, mob, Kind.FOLLOW, List.of(), leader, Math.max(1, distance));
    }

    enum Kind { PATROL, GUARD, FOLLOW }

    /**
     * The next node of a patrol: pure, so it is tested without a server.
     *
     * @param index  the node it is walking to
     * @param size   how many nodes the route has
     * @param arrived whether it reached that node
     */
    static int nextIndex(int index, int size, boolean arrived) {
        if (size <= 0) return 0;
        return arrived ? (index + 1) % size : index % size;
    }

    /** A route being walked; built by the factory methods, started with {@link #start()}. */
    public static final class Route {
        private final Plugin plugin;
        private final Mob mob;
        private final Kind kind;
        private final List<Location> nodes;
        private final Supplier<Entity> leader;
        private final double radius;
        private double speed = 1.0;
        private long period = 10;
        private int stuckAfter = 12;
        private double arriveWithin = 1.6;
        private volatile TaskHandle task;
        private int index;
        private Location last;
        private int still;

        private Route(Plugin plugin, Mob mob, Kind kind, List<Location> nodes, Supplier<Entity> leader, double radius) {
            this.plugin = Objects.requireNonNull(plugin);
            this.mob = Objects.requireNonNull(mob);
            this.kind = kind;
            this.nodes = nodes;
            this.leader = leader;
            this.radius = radius;
        }

        /** Walking speed multiplier for the pathfinder; 1 by default. */
        public @NotNull Route speed(double speed) {
            this.speed = speed;
            return this;
        }

        /** Ticks between two decisions; 10 by default. */
        public @NotNull Route period(long ticks) {
            this.period = Math.max(1, ticks);
            return this;
        }

        /** Periods without moving after which it is put on its next node; 12 by default, 0 never. */
        public @NotNull Route stuckAfter(int periods) {
            this.stuckAfter = Math.max(0, periods);
            return this;
        }

        /** Starts walking it. Calling it twice does nothing. */
        public synchronized @NotNull Route start() {
            if (task != null) return this;
            if (kind == Kind.PATROL) index = nearest(mob.getLocation());
            task = Tasks.of(plugin).runAtEntityTimer(mob, 1L, period, this::step);
            return this;
        }

        /** Stops it; the mob stops where it is. */
        public synchronized void stop() {
            if (task != null) task.cancel();
            task = null;
            if (mob.isValid()) mob.getPathfinder().stopPathfinding();
        }

        /** Whether it is still being walked. */
        public boolean running() {
            return task != null && mob.isValid();
        }

        private void step() {
            if (!mob.isValid()) {
                TaskHandle t = task;
                if (t != null) t.cancel();
                task = null;
                return;
            }
            if (mob.getTarget() != null) {
                still = 0;
                return;
            }
            Location at = mob.getLocation();
            switch (kind) {
                case PATROL -> walkPatrol(at);
                case GUARD -> walkGuard(at);
                case FOLLOW -> walkFollow(at);
            }
            last = at;
        }

        private void walkPatrol(Location at) {
            Location goal = nodes.get(index % nodes.size());
            boolean arrived = sameWorld(at, goal) && at.distanceSquared(goal) <= arriveWithin * arriveWithin;
            int next = nextIndex(index, nodes.size(), arrived);
            if (next != index || arrived) {
                index = next;
                goal = nodes.get(index);
                still = 0;
            }
            go(at, goal);
        }

        private void walkGuard(Location at) {
            Location post = nodes.get(0);
            if (sameWorld(at, post) && at.distanceSquared(post) <= radius * radius) {
                still = 0;
                if (at.distanceSquared(post) <= arriveWithin * arriveWithin) {
                    mob.getPathfinder().stopPathfinding();
                    mob.setRotation(post.getYaw(), 0);
                }
                return;
            }
            go(at, post);
        }

        private void walkFollow(Location at) {
            Entity who = leader.get();
            if (who == null || !who.isValid() || !sameWorld(at, who.getLocation())) {
                mob.getPathfinder().stopPathfinding();
                still = 0;
                return;
            }
            Location to = who.getLocation();
            double gap = at.distanceSquared(to);
            if (gap <= radius * radius) {
                mob.getPathfinder().stopPathfinding();
                mob.lookAt(to);
                still = 0;
                return;
            }
            // Far behind: brought up rather than left walking across the map.
            if (gap > 24 * 24) {
                mob.teleportAsync(to);
                return;
            }
            go(at, to);
        }

        private void go(Location at, Location goal) {
            if (!sameWorld(at, goal)) {
                mob.teleportAsync(goal);
                return;
            }
            boolean moved = last == null || !sameWorld(last, at) || last.distanceSquared(at) > 0.04;
            still = moved ? 0 : still + 1;
            if (stuckAfter > 0 && still >= stuckAfter) {
                still = 0;
                // Non-player entity: the teleport module is for players.
                mob.teleportAsync(goal);
                return;
            }
            if (!mob.getPathfinder().hasPath() || !moved) {
                mob.getPathfinder().moveTo(goal, speed);
            }
        }

        private int nearest(Location at) {
            int best = 0;
            double bestD = Double.MAX_VALUE;
            for (int i = 0; i < nodes.size(); i++) {
                Location n = nodes.get(i);
                if (!sameWorld(at, n)) continue;
                double d = n.distanceSquared(at);
                if (d < bestD) {
                    bestD = d;
                    best = i;
                }
            }
            return best;
        }

        private static boolean sameWorld(Location a, Location b) {
            return a.getWorld() != null && a.getWorld().equals(b.getWorld());
        }
    }
}
