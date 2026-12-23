package net.exylia.lib.model.internal;

import net.exylia.lib.clientmob.ClientMob;
import net.exylia.lib.clientmob.ClientMobs;
import net.exylia.lib.model.ModelBody;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.logging.Level;

/**
 * A model's body when it has no entity: where it stands, how it walks and
 * follows, who clicks it, and the mob Bedrock players see instead.
 *
 * <p>Ticked by its {@link LiveModel} on the anchor's thread, or the region of
 * where it stands; what other threads ask is queued for that tick.
 */
@ApiStatus.Internal
final class Body implements ModelBody {

    /** Degrees it turns a tick while walking, and while turning in place. */
    private static final float WALK_TURN = 20;
    private static final float STAND_TURN = 10;

    private final TaskScheduler tasks;
    private final @Nullable Entity anchor;
    final BodyPhysics physics;
    private volatile World world;
    volatile float yaw;
    private float wantYaw = Float.NaN;
    private final ConcurrentLinkedQueue<Runnable> asked = new ConcurrentLinkedQueue<>();
    private volatile Location shown;

    private boolean walking;
    /** Held where it was put: no ground read, no gravity (a preview on a display floor). */
    private boolean pinned;
    private double tx;
    private double ty;
    private double tz;
    private double perTick;
    private @Nullable CompletableFuture<Void> walk;
    private double best;
    private int stalled;

    private @Nullable Entity leader;
    private boolean chasing;
    private final double ownStop;
    private double stop;
    /** Blocks to its leader's right that it keeps to. */
    private double side;
    private long strollAt;
    private @Nullable Location leaderEye;

    private volatile @Nullable Location look;
    private volatile @Nullable BiConsumer<Player, Boolean> click;
    volatile @Nullable Component name;
    private volatile @Nullable EntityType fallbackType;
    private volatile @Nullable String fallbackVariant;
    private final Map<UUID, ClientMob> mobs = new ConcurrentHashMap<>();
    private float mobYaw = Float.NaN;
    private volatile boolean removed;

    private final BodyPhysics.Ground ground = new BodyPhysics.Ground() {
        @Override
        public double top(double x, double z, double fromY, int depth) {
            World at = world;
            int bx = (int) Math.floor(x);
            int bz = (int) Math.floor(z);
            if (at == null || !at.isChunkLoaded(bx >> 4, bz >> 4) || !tasks.isOwnedBy(new Location(at, x, fromY, z))) {
                return Double.NaN;
            }
            int from = (int) Math.floor(fromY);
            for (int by = from; by >= from - depth && by >= at.getMinHeight(); by--) {
                if (by >= at.getMaxHeight()) {
                    continue;
                }
                Block block = at.getBlockAt(bx, by, bz);
                if (block.isPassable()) {
                    continue;
                }
                org.bukkit.util.BoundingBox box = block.getBoundingBox();
                if (box.getVolume() > 0) {
                    return box.getMaxY();
                }
            }
            return Double.NEGATIVE_INFINITY;
        }

        @Override
        public boolean liquid(double x, double y, double z) {
            World at = world;
            int bx = (int) Math.floor(x);
            int bz = (int) Math.floor(z);
            if (at == null || !at.isChunkLoaded(bx >> 4, bz >> 4) || !tasks.isOwnedBy(new Location(at, x, y, z))
                    || y < at.getMinHeight() || y >= at.getMaxHeight()) {
                return false;
            }
            Block block = at.getBlockAt(bx, (int) Math.floor(y), bz);
            return block.getType() == Material.WATER
                    || block.getBlockData() instanceof Waterlogged wet && wet.isWaterlogged();
        }
    };

    Body(TaskScheduler tasks, @Nullable Entity anchor, Location at) {
        this.tasks = tasks;
        this.anchor = anchor;
        this.world = at.getWorld();
        this.physics = new BodyPhysics(at.getX(), at.getY(), at.getZ());
        physics.onGround = false;
        this.yaw = at.getYaw();
        this.ownStop = BodyPhysics.stopDistance(ThreadLocalRandom.current().nextLong());
        this.stop = ownStop;
        this.shown = at.clone();
    }

    World world() {
        return world;
    }

    boolean anchored() {
        return anchor != null;
    }

    /** Ticks the model on the anchor's thread, or at the place it stands. */
    TaskHandle schedule(Runnable tick) {
        Entity on = anchor;
        return on != null ? tasks.runAtEntityTimer(on, 1L, 1L, tick)
                : tasks.runAtLocationTimer(shown.clone(), 1L, 1L, tick);
    }

    /** Where its head looks: what it was told to, else its leader while it stands. */
    @Nullable Location lookTarget() {
        Location told = look;
        return told != null ? told : walking ? null : leaderEye;
    }

    // ------------------------------------------------------------------ the public side

    @Override
    public @NotNull Location location() {
        return shown.clone();
    }

    @Override
    public void teleport(@NotNull Location to) {
        Location copy = to.clone();
        asked.add(() -> place(copy));
    }

    @Override
    public @NotNull CompletableFuture<Void> moveTo(@NotNull Location target, double blocksPerSecond) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        if (removed) {
            future.complete(null);
            return future;
        }
        Location copy = target.clone();
        double speed = Double.isFinite(blocksPerSecond) ? Math.clamp(blocksPerSecond, 0.1, 40) : 4;
        asked.add(() -> {
            if (copy.getWorld() != world) {
                place(copy);
                future.complete(null);
                return;
            }
            endWalk();
            walk = future;
            startWalk(copy.getX(), copy.getY(), copy.getZ(), speed);
        });
        return future;
    }

    @Override
    public void follow(@Nullable Entity leader) {
        asked.add(() -> {
            this.leader = leader;
            chasing = false;
            leaderEye = null;
            if (walk == null) {
                walking = false;
            }
        });
    }

    @Override
    public void station(double side, double back) {
        double across = Double.isFinite(side) ? Math.clamp(side, -8, 8) : 0;
        double behind = Double.isFinite(back) ? Math.clamp(back, 0, 6) : 0;
        asked.add(() -> {
            this.side = across;
            this.stop = ownStop + behind;
        });
    }

    @Override
    public void lookAt(@Nullable Location point) {
        look = point == null ? null : point.clone();
    }

    @Override
    public void face(float yaw) {
        asked.add(() -> wantYaw = yaw);
    }

    @Override
    public void flying(boolean flying) {
        asked.add(() -> physics.flying = flying);
    }

    @Override
    public void pinned(boolean pinned) {
        asked.add(() -> this.pinned = pinned);
    }

    @Override
    public void onClick(@Nullable BiConsumer<Player, Boolean> handler) {
        click = handler;
    }

    @Override
    public void fallback(@Nullable EntityType type, @Nullable String variant) {
        fallbackType = type;
        fallbackVariant = variant;
        asked.add(this::clearMobs);
    }

    @Override
    public void name(@Nullable Component name) {
        this.name = name;
        asked.add(() -> {
            for (ClientMob mob : mobs.values()) {
                mob.name(mobName());
            }
        });
    }

    /** A click on its box or its Bedrock mob, on the player's thread, already checked for reach. */
    void clicked(Player player, boolean left) {
        BiConsumer<Player, Boolean> handler = click;
        if (handler == null || removed) {
            return;
        }
        try {
            handler.accept(player, left);
        } catch (RuntimeException failure) {
            ModelRuntime.logger().log(Level.WARNING, "A model body's click handler failed.", failure);
        }
    }

    // ------------------------------------------------------------------ the tick

    /**
     * One tick: what was asked, following, walking, the ground.
     *
     * @return {@code false} once its anchor is gone and the model must go with it
     */
    boolean tick(long ticks) {
        Entity on = anchor;
        if (on != null && !(on instanceof Player player ? player.isOnline() : on.isValid())) {
            return false;
        }
        Runnable request;
        while ((request = asked.poll()) != null) {
            request.run();
        }
        if (walk == null && leader != null) {
            follow(ticks);
        }
        double fromX = physics.x;
        double fromZ = physics.z;
        boolean resting = !walking && physics.onGround && physics.vy == 0 && !physics.inWater && !physics.flying;
        if (pinned) {
            physics.onGround = true;
            physics.vy = 0;
            physics.inWater = false;
        } else if (!resting || ticks % 10 == 0) {
            // A body at rest reads the ground under it only now and then, in case it went.
            physics.step(walking ? tx : physics.x, walking ? tz : physics.z, walking ? perTick : 0, ground);
        }
        double dx = physics.x - fromX;
        double dz = physics.z - fromZ;
        if (dx * dx + dz * dz > 1e-6) {
            turn((float) Math.toDegrees(Math.atan2(-dx, dz)), WALK_TURN);
        } else if (!Float.isNaN(wantYaw)) {
            turn(wantYaw, STAND_TURN);
            if (wantYaw == yaw) {
                wantYaw = Float.NaN;
            }
        }
        if (walking) {
            arriveOrStall();
        }
        shown = new Location(world, physics.x, physics.y, physics.z, yaw, 0);
        if (!mobs.isEmpty() && ticks % 2 == 0) {
            moveMobs();
        }
        return true;
    }

    private void turn(float towards, float most) {
        float delta = (float) wrap(towards - yaw);
        yaw = Math.abs(delta) <= most ? towards : yaw + Math.copySign(most, delta);
        yaw = (float) wrap(yaw);
    }

    private static double wrap(double degrees) {
        double wrapped = degrees % 360;
        if (wrapped > 180) wrapped -= 360;
        if (wrapped < -180) wrapped += 360;
        return wrapped;
    }

    private void follow(long ticks) {
        Entity after = leader;
        if (after == null || !(after instanceof Player player ? player.isOnline() : after.isValid())) {
            leader = null;
            leaderEye = null;
            if (chasing) {
                walking = false;
                chasing = false;
            }
            return;
        }
        Location at;
        try {
            at = after.getLocation();
        } catch (RuntimeException otherRegion) {
            return;
        }
        boolean same = at.getWorld() == world;
        leaderEye = same ? at.clone().add(0, after.getHeight() * 0.85, 0) : null;
        // From here on the leader stands where this body's own place in the pack is.
        at.add(BodyPhysics.rightX(at.getYaw()) * side, 0, BodyPhysics.rightZ(at.getYaw()) * side);
        double dx = at.getX() - physics.x;
        double dy = at.getY() - physics.y;
        double dz = at.getZ() - physics.z;
        double distance = same ? Math.sqrt(dx * dx + dy * dy + dz * dz) : Double.POSITIVE_INFINITY;
        switch (BodyPhysics.follow(distance, same, chasing, stop)) {
            case TELEPORT -> {
                // Behind the leader, as far as it would have stopped.
                double back = Math.toRadians(at.getYaw());
                place(new Location(at.getWorld(), at.getX() + Math.sin(back) * stop, at.getY(),
                        at.getZ() - Math.cos(back) * stop, at.getYaw(), 0));
            }
            case WALK -> {
                double across = Math.hypot(dx, dz);
                double scale = across > 1e-3 ? Math.max(0, across - stop) / across : 0;
                double speed = BodyPhysics.followSpeed(distance, stop);
                if (!chasing) {
                    startWalk(physics.x + dx * scale, at.getY(), physics.z + dz * scale, speed);
                    chasing = true;
                } else {
                    // Steered towards where the leader is now, without resetting the stall clock.
                    tx = physics.x + dx * scale;
                    ty = at.getY();
                    tz = physics.z + dz * scale;
                    perTick = speed / 20;
                }
            }
            case STOP -> {
                chasing = false;
                walking = false;
            }
            case STAY -> {
                if (!walking && ticks >= strollAt) {
                    ThreadLocalRandom random = ThreadLocalRandom.current();
                    if (strollAt > 0) {
                        // A short stroll around the leader, staying close.
                        double angle = random.nextDouble(Math.PI * 2);
                        double radius = random.nextDouble(stop, BodyPhysics.start(stop) - 0.4);
                        startWalk(at.getX() + Math.cos(angle) * radius, at.getY(),
                                at.getZ() + Math.sin(angle) * radius, 1.2);
                    }
                    strollAt = ticks + random.nextInt(80, 160);
                }
            }
        }
    }

    private void startWalk(double x, double y, double z, double blocksPerSecond) {
        walking = true;
        tx = x;
        ty = y;
        tz = z;
        perTick = blocksPerSecond / 20;
        best = Double.POSITIVE_INFINITY;
        stalled = 0;
    }

    private void arriveOrStall() {
        double distance = Math.hypot(tx - physics.x, tz - physics.z);
        if (distance <= 0.05) {
            walking = false;
            chasing = false;
            endWalk();
            return;
        }
        if (distance < best - 0.25) {
            best = distance;
            stalled = 0;
        } else if (++stalled >= BodyPhysics.STALL_TICKS) {
            // Walled off: it goes where it was going.
            Entity after = leader;
            if (chasing && after != null) {
                Location at = after.getLocation();
                place(new Location(at.getWorld(), tx, at.getY(), tz, yaw, 0));
            } else {
                place(new Location(world, tx, ty, tz, yaw, 0));
            }
        }
    }

    /** Puts it somewhere at once, ending a walk. */
    private void place(Location to) {
        if (to.getWorld() != null) {
            world = to.getWorld();
        }
        physics.place(to.getX(), to.getY(), to.getZ());
        // Not at rest: its next tick reads the ground, and it falls if it was put in the air.
        physics.onGround = false;
        yaw = to.getYaw();
        walking = false;
        chasing = false;
        endWalk();
        shown = new Location(world, physics.x, physics.y, physics.z, yaw, 0);
    }

    private void endWalk() {
        CompletableFuture<Void> ending = walk;
        walk = null;
        if (ending != null) {
            ending.complete(null);
        }
    }

    /** The model let go of it or was removed: every walk ends and every Bedrock mob goes. */
    void removed() {
        removed = true;
        asked.clear();
        endWalk();
        clearMobs();
    }

    // ------------------------------------------------------------------ Bedrock

    /** Whether this player is shown its Bedrock mob. */
    boolean shows(Player viewer) {
        return mobs.containsKey(viewer.getUniqueId());
    }

    /** The Bedrock players who should see its mob now; on the body's thread. */
    void bedrock(List<Player> viewers) {
        EntityType type = fallbackType;
        Plugin library = ModelRuntime.library();
        if (type == null || removed || library == null || !ClientMobs.isAvailable()) {
            clearMobs();
            return;
        }
        Set<UUID> wanted = new HashSet<>();
        for (Player viewer : viewers) {
            wanted.add(viewer.getUniqueId());
            if (mobs.containsKey(viewer.getUniqueId())) {
                continue;
            }
            try {
                ClientMob mob = ClientMobs.of(library).spawn(viewer, type, shown.clone());
                dress(mob);
                mobs.put(viewer.getUniqueId(), mob);
                ModelRuntime.fallback(mob, this);
            } catch (IllegalArgumentException unspawnable) {
                fallbackType = null;
                return;
            }
        }
        for (Map.Entry<UUID, ClientMob> entry : new ArrayList<>(mobs.entrySet())) {
            if (!wanted.contains(entry.getKey())) {
                mobs.remove(entry.getKey());
                drop(entry.getValue());
            }
        }
    }

    private void dress(ClientMob mob) {
        String variant = fallbackVariant;
        if (variant != null) {
            StringBuilder rest = new StringBuilder();
            for (String part : variant.split("/")) {
                if (part.trim().equalsIgnoreCase("baby")) {
                    mob.baby(true);
                } else if (!part.isBlank()) {
                    rest.append(rest.isEmpty() ? "" : "/").append(part.trim());
                }
            }
            if (!rest.isEmpty()) {
                mob.variant(rest.toString());
            }
        }
        String named = mobName();
        if (named != null) {
            mob.name(named);
        }
    }

    private @Nullable String mobName() {
        Component named = name;
        return named == null ? null : MiniMessage.miniMessage().serialize(named);
    }

    /** Moves every Bedrock mob after the body: a short walk the client glides, a teleport when far. */
    private void moveMobs() {
        Location now = shown;
        boolean turned = Float.isNaN(mobYaw) || Math.abs(wrap(yaw - mobYaw)) > 5;
        boolean faced = false;
        for (ClientMob mob : mobs.values()) {
            Location at = mob.location();
            if (at.getWorld() != now.getWorld() || at.distanceSquared(now) > 36) {
                mob.teleport(now.clone());
                continue;
            }
            double distance = at.distance(now);
            if (distance > 0.05) {
                // A walking mob turns the way it goes; once it stops it is turned to the body's facing.
                mob.moveTo(now.clone(), Math.max(1, distance * 10));
                mobYaw = Float.NaN;
            } else if (turned) {
                double turn = Math.toRadians(yaw);
                mob.lookAt(now.clone().add(-Math.sin(turn) * 4, 1, Math.cos(turn) * 4));
                faced = true;
            }
        }
        if (faced) {
            mobYaw = yaw;
        }
    }

    private void clearMobs() {
        for (ClientMob mob : new ArrayList<>(mobs.values())) {
            drop(mob);
        }
        mobs.clear();
    }

    private static void drop(ClientMob mob) {
        ModelRuntime.fallback(mob, null);
        mob.remove();
    }
}
