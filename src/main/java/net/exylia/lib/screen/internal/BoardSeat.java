package net.exylia.lib.screen.internal;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * Where a screen shown in the world stands: the middle of its panel, the way it faces, and how much smaller it is drawn
 * for standing nearer than asked. Upright and square to the eyes it was placed for, whatever they look at.
 *
 * @param x     the panel's middle
 * @param yaw   the way the front faces (0 south, 90 west)
 * @param scale 1 at the distance asked for; less in front of a wall, by as much as it is nearer, so it looks as large
 *
 * <p>Internal: free to change without notice.
 */
record BoardSeat(double x, double y, double z, float yaw, double scale) {

    /** Blocks the eyes may wander from where the board sat down before it follows. */
    static final double WALK = 0.9;
    /** Degrees the view may turn from the board before it follows. */
    static final float TURN = 55;
    /** Blocks past which a move is a teleport: the board is drawn again there rather than glided across. */
    static final double JUMP = 8;
    /** Ticks a board takes to glide back in front of its player. */
    static final int GLIDE = 6;
    /** How near a wall may bring it, as a share of the distance asked for: nearer than this it sinks into the wall. */
    static final double NEAREST = 0.35;

    /**
     * The middle of a board {@code distance} blocks ahead of the eyes at their height, facing back at them: upright,
     * whatever the pitch, so looking down at the ground does not tip it over.
     */
    static Location ahead(Location eyes, double distance) {
        double rad = Math.toRadians(eyes.getYaw());
        return new Location(eyes.getWorld(), eyes.getX() - Math.sin(rad) * distance, eyes.getY(),
                eyes.getZ() + Math.cos(rad) * distance, Location.normalizeYaw(eyes.getYaw() + 180), 0);
    }

    /** Whether eyes this far from the seat and turned this far from it should bring the board back in front. */
    static boolean strayed(double movedSquared, float turned) {
        return movedSquared > WALK * WALK || Math.abs(Location.normalizeYaw(turned)) > TURN;
    }

    static BoardSeat of(Location eyes, double distance, double scale) {
        Location at = ahead(eyes, distance * scale);
        // A spawn carries a turn in 256 steps and a move does not: one both can say, or pieces of one board would cross.
        float yaw = Math.round(at.getYaw() * 256 / 360) * 360f / 256;
        return new BoardSeat(at.getX(), at.getY(), at.getZ(), yaw, scale);
    }

    /** The same seat {@code by} blocks higher. */
    BoardSeat higher(double by) {
        return new BoardSeat(x, y + by, z, yaw, scale);
    }

    /**
     * A seat in front of the eyes with nothing between them and a panel {@code width} by {@code height}: a wall nearer
     * than {@code distance} brings it closer and draws it smaller, so it looks the same size. On the thread that owns
     * the place.
     */
    static BoardSeat clear(Location eyes, double distance, double width, double height) {
        BoardSeat full = of(eyes, distance, 1);
        if (eyes.getWorld() == null) return full;
        double share = 1;
        for (double across : new double[]{0, -0.5, 0.5}) {
            for (double up : new double[]{0, -0.5, 0.5}) {
                if ((across == 0) != (up == 0)) continue;
                Vector way = full.point(across * width, up * height).subtract(eyes.toVector());
                double length = way.length();
                RayTraceResult wall = eyes.getWorld().rayTraceBlocks(eyes, way.multiply(1 / length), length + 0.15,
                        FluidCollisionMode.NEVER, true);
                if (wall == null) continue;
                share = Math.min(share, (wall.getHitPosition().distance(eyes.toVector()) - 0.15) / length);
            }
        }
        return share >= 1 ? full : of(eyes, distance, Math.max(NEAREST, share));
    }

    /** The place {@code across} blocks right and {@code up} blocks over the middle, as its viewer sees it. */
    Vector point(double across, double up) {
        double rad = Math.toRadians(yaw);
        return new Vector(x + Math.cos(rad) * across, y + up, z + Math.sin(rad) * across);
    }

    /**
     * Where eyes at {@code ex, ey, ez} looking along {@code eyeYaw} and {@code eyePitch} meet the panel, {across, up} in
     * blocks from its middle; {@code null} when they look away from it or from behind.
     *
     * @param near how far in front of the panel the plane they meet stands
     */
    double @Nullable [] aim(double ex, double ey, double ez, float eyeYaw, float eyePitch, double near) {
        double facing = Math.toRadians(yaw);
        double nx = -Math.sin(facing), nz = Math.cos(facing);
        double look = Math.toRadians(eyeYaw), down = Math.toRadians(eyePitch);
        double flat = Math.cos(down);
        double dx = -Math.sin(look) * flat, dy = -Math.sin(down), dz = Math.cos(look) * flat;
        double against = dx * nx + dz * nz;
        double away = (ex - x) * nx + (ez - z) * nz - near;
        if (against > -1e-3 || away <= 0) return null;
        double t = -away / against;
        return new double[]{(ex + dx * t - x) * Math.cos(facing) + (ez + dz * t - z) * Math.sin(facing), ey + dy * t - y};
    }
}
