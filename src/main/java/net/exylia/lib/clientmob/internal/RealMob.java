package net.exylia.lib.clientmob.internal;

import net.exylia.lib.clientmob.ClientMob;
import net.exylia.lib.platform.Attributes;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractSkeleton;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Breedable;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Flying;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Phantom;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.entity.Sittable;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * A mob that is a real server entity, shown to one player only. Its vanilla goals are gone and its AI sleeps while
 * it stands; a walk wakes it and hands the target to its own vanilla navigation, so it walks, hops, swims and flies
 * the way its type does. Types that fly by their own rules (bat, vex, blaze, ghast, phantom...) and a target no
 * path reaches are steered in a straight line instead. A walk that gets stuck ends with a teleport to the target,
 * so the mob never stays behind. A follower ({@link #follow}) walks after its leader on the same navigation, strolls
 * near them and watches them while they stand, and is only teleported when it is too far behind or walled off.
 *
 * <p>Every call is queued and applied on the entity's own thread on its next tick, so any thread may call.
 */
final class RealMob implements ClientMob {

    /** Types that fly: no gravity, a straight line in three dimensions instead of a path. */
    private static final Set<EntityType> FLYERS = Set.of(EntityType.ALLAY, EntityType.BEE, EntityType.PARROT,
            EntityType.VEX, EntityType.BAT, EntityType.BLAZE, EntityType.GHAST, EntityType.PHANTOM);
    /** Status 4 is these types' own attack; the rest swing their arm. */
    private static final Set<EntityType> STATUS_ATTACK = Set.of(
            EntityType.IRON_GOLEM, EntityType.RAVAGER, EntityType.HOGLIN, EntityType.ZOGLIN, EntityType.WARDEN);
    private static final double JUMP = 0.42;
    /** Ticks without moving a tenth of a block before a walk gives up and teleports. */
    private static final int STUCK_TICKS = 30;
    /** Fliers whose movement ignores vanilla navigation, or a bat that flies at random while its AI is awake. */
    private static final Set<EntityType> STEERED = Set.of(EntityType.VEX, EntityType.BAT, EntityType.BLAZE,
            EntityType.GHAST, EntityType.PHANTOM, EntityType.ENDER_DRAGON, EntityType.SHULKER);
    /** A walker on the ground settles at about this times (speed attribute x modifier)^2 blocks a second. */
    private static final double SETTLED = 44;
    /** A follower further than this from its leader walks after them. */
    private static final double FOLLOW_START = 5;
    /** Further than this, or in another world, a follower joins its leader at once, as a tamed wolf does. */
    private static final double FOLLOW_TELEPORT = 12;
    /** Ticks a follower that should be walking stays in place (walled off, no path) before it joins its leader. */
    private static final int FOLLOW_STUCK = 60;
    private static final double STROLL_SPEED = 2.2;

    final MobRuntime.Owner owner;
    final Player viewer;
    final EntityType type;
    private final boolean flies;
    private final boolean navigates;
    private final TaskScheduler tasks;
    private final Queue<Consumer<Mob>> pending = new ConcurrentLinkedQueue<>();
    /** Walks asked for and not over yet, queued ones included: they complete with the mob. */
    private final Set<CompletableFuture<Void>> walks = ConcurrentHashMap.newKeySet();

    private volatile Mob entity;
    private volatile Location location;
    private volatile boolean removed;
    volatile boolean clickThrough;
    private volatile Integer glow;
    private TaskHandle ticker;

    // Walk state, entity thread only.
    private CompletableFuture<Void> walk;
    private Location target;
    /** This walk is the vanilla navigation's; otherwise it is steered in a straight line. */
    private boolean native_;
    private double perTick;
    private int still;
    private Location lastAt;
    private long deadline;
    /** This walk is the follower's own: it ends where it stops instead of teleporting to its target. */
    private boolean soft;

    // Follow state: the leader is set from any thread, the rest is the entity thread's.
    private volatile Location leader;
    private boolean chasing;
    private int repath;
    private int idle = 20 + ThreadLocalRandom.current().nextInt(60);
    private int stuck;
    private Location seen;
    /** Where it stops behind its leader, a little different for each so a pack does not stack up. */
    private final double stop = 2 + ThreadLocalRandom.current().nextDouble(1.2);

    RealMob(MobRuntime.Owner owner, TaskScheduler tasks, Player viewer, EntityType type, Location at) {
        this.owner = owner;
        this.tasks = tasks;
        this.viewer = viewer;
        this.type = type;
        this.flies = FLYERS.contains(type) || Flying.class.isAssignableFrom(type.getEntityClass());
        this.navigates = !STEERED.contains(type) && !Flying.class.isAssignableFrom(type.getEntityClass());
        this.location = at.clone();
    }

    /** Spawns it, once the runtime knows it: a stopped scheduler runs this at once. */
    void begin() {
        Location at = location.clone();
        tasks.runAtLocation(at, () -> {
            try {
                spawn(at);
            } finally {
                if (entity == null) end();
            }
        });
    }

    /** Nothing keeps this mob any more, and whoever waits for a walk of its is told. */
    private void end() {
        removed = true;
        MobRuntime.unregister(this);
        walks.forEach(walk -> walk.complete(null));
    }

    @SuppressWarnings("unchecked")
    private void spawn(Location at) {
        if (removed || !viewer.isOnline()) return;
        Mob mob = at.getWorld().spawn(at, (Class<? extends Mob>) type.getEntityClass(),
                CreatureSpawnEvent.SpawnReason.CUSTOM, spawned -> {
                    spawned.setVisibleByDefault(false);
                    spawned.setPersistent(false);
                    spawned.setRemoveWhenFarAway(false);
                    spawned.setInvulnerable(true);
                    spawned.setSilent(true);
                    spawned.setCollidable(false);
                    spawned.setCanPickupItems(false);
                    // No vanilla goals; the AI (and a brain type's brain) sleeps unless a walk wakes it.
                    Bukkit.getMobGoals().removeAllGoals(spawned);
                    spawned.setAware(false);
                    AttributeInstance range = Attributes.of(spawned, Attributes.FOLLOW_RANGE);
                    if (range != null) range.setBaseValue(Math.max(range.getBaseValue(), 48));
                    if (flies) spawned.setGravity(false);
                    if (spawned instanceof Breedable breedable) breedable.setAgeLock(true);
                    if (spawned instanceof Zombie zombie) zombie.setShouldBurnInDay(false);
                    if (spawned instanceof AbstractSkeleton skeleton) skeleton.setShouldBurnInDay(false);
                    if (spawned instanceof Phantom phantom) phantom.setShouldBurnInDay(false);
                });
        entity = mob;
        MobRuntime.registerReal(this, mob.getEntityId(), mob.getUniqueId());
        if (removed || !mob.isValid()) {
            // Taken down while it spawned, or another plugin cancelled the spawn.
            mob.remove();
            end();
            return;
        }
        tasks.runAtEntity(viewer, () -> {
            if (!removed && mob.isValid()) viewer.showEntity(owner.plugin, mob);
        });
        ticker = tasks.runAtEntityTimer(mob, 1, 1, this::tick);
    }

    private void tick() {
        Mob mob = entity;
        if (mob == null) return;
        if (removed || !mob.isValid()) {
            if (ticker != null) ticker.cancel();
            if (mob.isValid()) mob.remove();
            end();
            return;
        }
        Consumer<Mob> op;
        while ((op = pending.poll()) != null) op.accept(mob);
        Location lead = leader;
        if (walk != null && !soft) step(mob);
        else if (lead != null) follow(mob, lead);
        else if (walk != null) step(mob);
        location = mob.getLocation();
    }

    private void step(Mob mob) {
        Location at = mob.getLocation();
        if (at.getWorld() != target.getWorld() || System.currentTimeMillis() > deadline) {
            arrive(mob, !soft);
            return;
        }
        still = lastAt != null && lastAt.distanceSquared(at) < 0.01 ? still + 1 : 0;
        lastAt = at;
        if (still > STUCK_TICKS) {
            arrive(mob, !soft);
            return;
        }
        double dx = target.getX() - at.getX();
        double dy = target.getY() - at.getY();
        double dz = target.getZ() - at.getZ();
        double flat = Math.hypot(dx, dz);
        if (native_) {
            // The navigation stops within about a block of its last node: that is there. Ended far off is stuck.
            if (flat < 0.8 && Math.abs(dy) < 1.5) arrive(mob, false);
            else if (!mob.getPathfinder().hasPath()) arrive(mob, !soft && flat > 2.5);
            return;
        }
        if (flat < Math.max(0.15, perTick) && (flies ? Math.abs(dy) < 0.3 : Math.abs(dy) < 1.2)) {
            arrive(mob, false);
            return;
        }
        double length = flies ? Math.sqrt(flat * flat + dy * dy) : flat;
        double move = Math.min(perTick, length) / Math.max(length, 1e-6);
        double vy = flies ? dy * move : mob.getVelocity().getY();
        if (!flies && mob.isOnGround() && dy > 0.5) vy = JUMP;
        mob.setVelocity(new Vector(dx * move, vy, dz * move));
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        mob.setRotation(yaw, 0);
        mob.setBodyYaw(yaw);
    }

    private void arrive(Mob mob, boolean teleport) {
        CompletableFuture<Void> done = walk;
        Location to = target;
        walk = null;
        still = 0;
        lastAt = null;
        if (native_) sleep(mob);
        else mob.setVelocity(new Vector());
        if (teleport && to != null) {
            mob.teleportAsync(to).whenComplete((moved, failed) -> {
                if (done != null) done.complete(null);
            });
        } else if (done != null) {
            done.complete(null);
        }
    }

    /**
     * One tick of following, like a tamed wolf: it walks after its leader once they are {@link #FOLLOW_START} away and
     * stops a couple of blocks short, strolls around them now and then and watches them while they stand. It is
     * teleported only when it falls {@link #FOLLOW_TELEPORT} behind, changes world or stays walled off.
     */
    private void follow(Mob mob, Location lead) {
        Location at = mob.getLocation();
        boolean away = at.getWorld() != lead.getWorld();
        double gap = away ? Double.MAX_VALUE : at.distance(lead);
        stuck = gap > FOLLOW_START && seen != null && seen.getWorld() == at.getWorld()
                && seen.distanceSquared(at) < 0.0025 ? stuck + 1 : 0;
        seen = at;
        if (gap > FOLLOW_TELEPORT || stuck > FOLLOW_STUCK) {
            if (walk != null) arrive(mob, false);
            chasing = false;
            stuck = 0;
            seen = null;
            Location to = lead.clone();
            to.setYaw(at.getYaw());
            to.setPitch(0);
            mob.teleportAsync(to);
            idle = 20 + ThreadLocalRandom.current().nextInt(40);
            return;
        }
        if (walk != null) {
            if (chasing && gap < stop) {
                arrive(mob, false);
                chasing = false;
                idle = 40 + ThreadLocalRandom.current().nextInt(80);
                return;
            }
            // Re-aimed twice a second at where the leader is now, as vanilla's follow goal does; a stroll the leader
            // walked away from turns into a chase.
            if (chasing ? --repath <= 0 : gap > FOLLOW_START) chase(mob, lead, gap);
            step(mob);
            return;
        }
        if (gap > FOLLOW_START || (chasing && gap > stop)) {
            chase(mob, lead, gap);
            return;
        }
        chasing = false;
        if (--idle <= 0) {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            double angle = random.nextDouble(Math.PI * 2);
            double radius = 1.5 + random.nextDouble(2.5);
            Location spot = lead.clone().add(Math.cos(angle) * radius, flies ? random.nextDouble(1.5) : 0,
                    Math.sin(angle) * radius);
            start(mob, spot, STROLL_SPEED, new CompletableFuture<>(), true);
            idle = 60 + random.nextInt(140);
            return;
        }
        watch(mob, lead);
    }

    private void chase(Mob mob, Location lead, double gap) {
        chasing = true;
        repath = 10;
        // Further behind, a little faster: it catches up with a walking leader and keeps pace with a running one.
        start(mob, lead, Math.max(4.5, Math.min(10, gap * 1.1)), new CompletableFuture<>(), true);
    }

    /** Turns its head and body towards the leader's face, a few degrees a tick, when it is not looking that way. */
    private static void watch(Mob mob, Location lead) {
        Location eye = mob.getEyeLocation();
        double dx = lead.getX() - eye.getX();
        double dz = lead.getZ() - eye.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float turn = wrap(yaw - mob.getYaw());
        if (Math.abs(turn) < 15) return;
        float next = mob.getYaw() + Math.max(-12, Math.min(12, turn));
        double dy = lead.getY() + 1.5 - eye.getY();
        float pitch = (float) Math.max(-40, Math.min(40, -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)))));
        mob.setRotation(next, pitch);
        mob.setBodyYaw(next);
    }

    private static float wrap(float degrees) {
        float wrapped = degrees % 360;
        if (wrapped >= 180) wrapped -= 360;
        if (wrapped < -180) wrapped += 360;
        return wrapped;
    }

    private void stopWalk() {
        CompletableFuture<Void> done = walk;
        walk = null;
        if (done != null) done.complete(null);
    }

    /** Ends a vanilla walk: the navigation lets go and the AI sleeps, so a brain type does not wander off. */
    private void sleep(Mob mob) {
        native_ = false;
        mob.getPathfinder().stopPathfinding();
        mob.setAware(false);
    }

    /**
     * The navigation's speed modifier for about {@code blocksPerSecond}, from the type's own walking speed. Kept
     * between a stroll and a run so a far target does not make it skate. ponytail: the ground formula, fliers and
     * hoppers land near it, not on it; per-type tuning if one looks off.
     */
    private static double modifier(Mob mob, double blocksPerSecond) {
        AttributeInstance attribute = Attributes.of(mob, Attributes.MOVEMENT_SPEED);
        double base = attribute == null || attribute.getValue() <= 0 ? 0.25 : attribute.getValue();
        double speed = Math.min(0.5, Math.max(0.2, Math.sqrt(blocksPerSecond / SETTLED)));
        return speed / base;
    }

    private void queue(Consumer<Mob> op) {
        if (!removed) pending.add(op);
    }

    @Override
    public @NotNull Player viewer() {
        return viewer;
    }

    @Override
    public @NotNull Location location() {
        return location.clone();
    }

    @Override
    public @NotNull CompletableFuture<Void> moveTo(@NotNull Location to, double blocksPerSecond) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        Location goal = to.clone();
        walks.add(future);
        future.whenComplete((done, failed) -> walks.remove(future));
        if (removed) {
            future.complete(null);
            return future;
        }
        queue(mob -> {
            chasing = false;
            start(mob, goal, blocksPerSecond, future, false);
        });
        return future;
    }

    /** Starts a walk on the entity thread; a soft one is the follower's own and never ends in a teleport. */
    private void start(Mob mob, Location goal, double blocksPerSecond, CompletableFuture<Void> future, boolean soft) {
        stopWalk();
        walk = future;
        target = goal;
        this.soft = soft;
        perTick = Math.max(0.01, blocksPerSecond) / 20.0;
        // The stall count carries over: a follower re-aimed every few ticks still gets unstuck.
        Location from = mob.getLocation();
        double distance = from.getWorld() == goal.getWorld() ? from.distance(goal) : 0;
        deadline = System.currentTimeMillis() + (long) (distance / Math.max(0.01, blocksPerSecond) * 2500) + 2000;
        native_ = false;
        if (navigates && distance > 0.8) {
            mob.setAware(true);
            native_ = mob.getPathfinder().moveTo(goal, modifier(mob, blocksPerSecond));
        }
        if (!native_) sleep(mob);
    }

    @Override
    public void follow(@Nullable Location leader) {
        Location to = leader == null ? null : leader.clone();
        boolean stopping = to == null && this.leader != null;
        this.leader = to;
        if (stopping) queue(mob -> {
            if (walk != null && soft) arrive(mob, false);
            chasing = false;
        });
    }

    @Override
    public void teleport(@NotNull Location to) {
        Location goal = to.clone();
        queue(mob -> {
            stopWalk();
            if (native_) sleep(mob);
            mob.teleportAsync(goal);
        });
    }

    @Override
    public void lookAt(@NotNull Location point) {
        Location aim = point.clone();
        queue(mob -> {
            Location at = mob.getLocation();
            float yaw = (float) Math.toDegrees(Math.atan2(-(aim.getX() - at.getX()), aim.getZ() - at.getZ()));
            mob.setRotation(yaw, 0);
            mob.setBodyYaw(yaw);
        });
    }

    @Override
    public void swing() {
        queue(mob -> {
            if (STATUS_ATTACK.contains(type)) MobRuntime.sendStatus(viewer, mob.getEntityId(), (byte) 4);
            else mob.swingMainHand();
        });
    }

    @Override
    public void status(byte status) {
        queue(mob -> MobRuntime.sendStatus(viewer, mob.getEntityId(), status));
    }

    @Override
    public void name(@Nullable String miniMessage) {
        queue(mob -> {
            mob.customName(miniMessage == null ? null : net.exylia.lib.text.Text.component(miniMessage));
            mob.setCustomNameVisible(miniMessage != null);
        });
    }

    @Override
    public void glow(@Nullable Color color) {
        Integer rgb = color == null ? null : color.asRGB();
        queue(mob -> {
            mob.setGlowing(rgb != null);
            if (glow != null) MobRuntime.sendTeam(viewer, mob.getUniqueId(), null);
            glow = rgb;
            if (rgb != null) MobRuntime.sendTeam(viewer, mob.getUniqueId(), rgb);
        });
    }

    @Override
    public void sitting(boolean sitting) {
        queue(mob -> {
            if (sitting) {
                stopWalk();
                if (native_) sleep(mob);
            }
            if (mob instanceof Sittable sittable) sittable.setSitting(sitting);
            else if (sitting) mob.setPose(Pose.SNEAKING, true);
            else mob.setPose(Pose.STANDING, false);
        });
    }

    @Override
    public void baby(boolean baby) {
        queue(mob -> {
            if (!(mob instanceof Ageable ageable)) return;
            if (baby) ageable.setBaby();
            else ageable.setAdult();
        });
    }

    @Override
    public void scale(double scale) {
        double next = Math.max(0.0625, Math.min(16, scale));
        queue(mob -> {
            if (!(mob instanceof org.bukkit.entity.LivingEntity living)) return;
            AttributeInstance size = Attributes.of(living, Attributes.SCALE);
            if (size != null) size.setBaseValue(next);
        });
    }

    @Override
    public boolean variant(@Nullable String name) {
        Integer id = name == null ? null : MobVariants.id(type, name);
        if (name != null && id == null) return false;
        if (MobVariants.has(type)) queue(mob -> MobVariants.apply(mob, type, id == null ? MobVariants.plain(type) : id));
        return true;
    }

    @Override
    public void clickThrough(boolean through) {
        this.clickThrough = through;
    }

    @Override
    public void remove() {
        if (removed) return;
        removed = true;
        Mob mob = entity;
        if (mob == null) {
            end(); // spawn sees the flag
            return;
        }
        if (glow != null) MobRuntime.sendTeam(viewer, mob.getUniqueId(), null);
        despawn(mob);
        end();
    }

    private void despawn(Mob mob) {
        try {
            tasks.runAtEntity(mob, () -> {
                if (ticker != null) ticker.cancel();
                mob.remove();
            });
        } catch (RuntimeException shuttingDown) {
            // Not persistent: a server going down does not save it either.
        }
    }

    /** The viewer left: the entity goes, no packets. */
    void retire() {
        removed = true;
        Mob mob = entity;
        if (mob != null) despawn(mob);
        end();
    }

    @Override
    public boolean isRemoved() {
        Mob mob = entity;
        return removed || (mob != null && !mob.isValid());
    }

    /** Where it stands for the reach check of a click. */
    @Nullable LivingEntity body() {
        return entity;
    }
}
