package net.exylia.lib.model.internal;

import org.jetbrains.annotations.ApiStatus;

/**
 * How a body with no entity moves: straight-line steering, the ground under
 * it, one-block steps with a short jump, gravity, water. Pure arithmetic over a
 * {@link Ground}, so it is tested with a fake one.
 *
 * <p>Numbers are vanilla's per tick: gravity 0.08, drag 0.98, a jump of 0.42
 * (about 1.25 blocks high), a free step of 0.6.
 */
@ApiStatus.Internal
final class BodyPhysics {

    /** What the world under a body is, read where the body's thread may read. */
    interface Ground {

        /**
         * The top of the first solid block at or below {@code fromY}, looking at most {@code depth} blocks down.
         *
         * @return the top, {@link Double#NEGATIVE_INFINITY} when nothing solid is that close, or
         *         {@link Double#NaN} when it cannot be read here (unloaded, or another region's)
         */
        double top(double x, double z, double fromY, int depth);

        /** Whether the block at this point is water. */
        boolean liquid(double x, double y, double z);
    }

    static final double GRAVITY = 0.08;
    static final double DRAG = 0.98;
    static final double JUMP = 0.42;
    static final double STEP = 0.6;
    /** How high a flyer hovers over the ground. */
    static final double HOVER = 1.2;
    /** How fast a body in water rises to its surface, per tick. */
    static final double BUOYANCY = 0.08;

    double x;
    double y;
    double z;
    double vy;
    boolean onGround = true;
    boolean inWater;
    boolean flying;

    BodyPhysics(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    void place(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
        vy = 0;
    }

    /**
     * One tick towards a point, at most {@code perTick} blocks along the ground.
     *
     * @return how far it went across, in blocks
     */
    double step(double tx, double tz, double perTick, Ground ground) {
        double moved = 0;
        double dx = tx - x;
        double dz = tz - z;
        double distance = Math.hypot(dx, dz);
        if (perTick > 0 && distance > 1e-4) {
            double length = Math.min(perTick, distance);
            double nx = x + dx / distance * length;
            double nz = z + dz / distance * length;
            // Whatever stands in front of it, from a block and a half above its feet down.
            double top = ground.top(nx, nz, y + 1.5, 3);
            if (Double.isNaN(top) || top <= y + 1e-3 || flying && top <= y + 0.5) {
                moved = length;
            } else if (top <= y + STEP && (onGround || inWater)) {
                // A slab or a stair: stepped onto, as an entity does.
                y = top;
                moved = length;
            } else if (top <= y + 1.01 && !flying) {
                // A full block: a jump, and on once it is high enough.
                if (onGround || inWater) {
                    vy = inWater ? 0.3 : JUMP;
                    onGround = false;
                }
            }
            // Taller than a block, or a flyer below a ledge: it waits (a flyer rises with the ground below).
            if (moved > 0) {
                x = nx;
                z = nz;
            }
        }
        fall(ground);
        return moved;
    }

    /** Gravity, water and hovering, for the column it stands in now. */
    private void fall(Ground ground) {
        if (flying) {
            inWater = false;
            onGround = false;
            vy = 0;
            double floor = ground.top(x, z, y + 0.5, 8);
            if (Double.isNaN(floor)) {
                return;
            }
            double wanted = (Double.isInfinite(floor) ? y - HOVER : floor) + HOVER;
            y += Math.clamp((wanted - y) * 0.15, -0.3, 0.3);
            return;
        }
        inWater = ground.liquid(x, y + 0.1, z);
        if (inWater && vy <= 0) {
            // Floats with a little of itself under the surface.
            onGround = false;
            vy = 0;
            if (ground.liquid(x, y + 0.5, z)) {
                y += BUOYANCY;
            }
            return;
        }
        double floor = ground.top(x, z, y + 0.25, 6);
        if (Double.isNaN(floor)) {
            // Nothing known under it: it stays where it is rather than fall through a chunk not loaded.
            onGround = true;
            vy = 0;
            return;
        }
        if (vy > 0 || y > floor + 1e-3) {
            // Vanilla's order: move, then gravity and drag.
            y += vy;
            vy = (vy - GRAVITY) * DRAG;
            if (y <= floor) {
                y = floor;
                vy = 0;
                onGround = true;
            } else {
                onGround = false;
            }
        } else {
            y = floor;
            vy = 0;
            onGround = true;
        }
    }

    // ------------------------------------------------------------------ following

    /** Past this far a following body walks after its leader. */
    static final double START = 4;
    /** Past this far, or in another world, it is teleported to its leader. */
    static final double TELEPORT = 12;
    /** Ticks without getting closer before a walk ends with a teleport. */
    static final int STALL_TICKS = 60;

    enum Order { TELEPORT, WALK, STOP, STAY }

    /** What a following body does now, from how far its leader is and whether it is already walking after them. */
    static Order follow(double distance, boolean sameWorld, boolean walking, double stop) {
        if (!sameWorld || distance > TELEPORT) {
            return Order.TELEPORT;
        }
        if (walking) {
            return distance <= stop ? Order.STOP : Order.WALK;
        }
        return distance > start(stop) ? Order.WALK : Order.STAY;
    }

    /** How far a body that stops {@code stop} short lets its leader go before it walks: never nearer than it stops. */
    static double start(double stop) {
        return Math.max(START, stop + 1);
    }

    /** The direction to the right of someone facing {@code yaw}, along x. */
    static double rightX(float yaw) {
        return -Math.cos(Math.toRadians(yaw));
    }

    /** The direction to the right of someone facing {@code yaw}, along z. */
    static double rightZ(float yaw) {
        return -Math.sin(Math.toRadians(yaw));
    }

    /** How far short of its leader a body stops, 2-3 blocks, different per body so a pack spreads. */
    static double stopDistance(long seed) {
        long mixed = seed * 0x9E3779B97F4A7C15L;
        return 2 + ((mixed >>> 11) & 0xFFFF) / 65535.0;
    }

    /** How fast it walks after its leader: faster the further behind it is. */
    static double followSpeed(double distance, double stop) {
        return Math.clamp(3 + (distance - stop) * 1.2, 3, 10);
    }
}
