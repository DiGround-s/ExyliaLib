package net.exylia.lib.model.internal;

import org.junit.jupiter.api.Test;

import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A body walks the ground, steps and jumps one block, falls, floats and hovers; following keeps its distances. */
class BodyPhysicsTest {

    /** Solid from below up to {@code height(x, z)} per column, water up to {@code water} where the ground is lower. */
    private static BodyPhysics.Ground ground(BiFunction<Integer, Integer, Double> height, double water) {
        return new BodyPhysics.Ground() {
            @Override
            public double top(double x, double z, double fromY, int depth) {
                double h = height.apply((int) Math.floor(x), (int) Math.floor(z));
                int highest = (int) Math.ceil(h) - 1;
                int from = (int) Math.floor(fromY);
                if (from < highest) {
                    return from + 1;
                }
                return from - highest <= depth ? h : Double.NEGATIVE_INFINITY;
            }

            @Override
            public boolean liquid(double x, double y, double z) {
                return y < water && y >= height.apply((int) Math.floor(x), (int) Math.floor(z));
            }
        };
    }

    private static final BodyPhysics.Ground FLAT = ground((x, z) -> 64.0, Double.NEGATIVE_INFINITY);

    @Test
    void walksFlatGroundAtItsSpeed() {
        BodyPhysics body = new BodyPhysics(0.5, 64, 0.5);
        for (int tick = 0; tick < 20; tick++) {
            body.step(100, 0.5, 0.2, FLAT);
        }
        assertEquals(4.5, body.x, 1e-9);
        assertEquals(64, body.y, 1e-9);
        assertTrue(body.onGround);
    }

    @Test
    void stopsOnItsTarget() {
        BodyPhysics body = new BodyPhysics(0.5, 64, 0.5);
        for (int tick = 0; tick < 40; tick++) {
            body.step(2.5, 0.5, 0.2, FLAT);
        }
        assertEquals(2.5, body.x, 1e-9);
    }

    @Test
    void stepsOntoASlabWithoutJumping() {
        BodyPhysics.Ground slab = ground((x, z) -> x >= 2 ? 64.5 : 64.0, Double.NEGATIVE_INFINITY);
        BodyPhysics body = new BodyPhysics(0.5, 64, 0.5);
        for (int tick = 0; tick < 20; tick++) {
            body.step(4.5, 0.5, 0.2, slab);
            assertTrue(body.y <= 64.5 + 1e-9, "never above the slab");
        }
        assertEquals(4.5, body.x, 1e-9);
        assertEquals(64.5, body.y, 1e-9);
    }

    @Test
    void jumpsUpOneBlockWithAnArc() {
        BodyPhysics.Ground step = ground((x, z) -> x >= 2 ? 65.0 : 64.0, Double.NEGATIVE_INFINITY);
        BodyPhysics body = new BodyPhysics(0.5, 64, 0.5);
        boolean airborne = false;
        double highest = 0;
        for (int tick = 0; tick < 60; tick++) {
            body.step(5.5, 0.5, 0.2, step);
            airborne |= !body.onGround;
            highest = Math.max(highest, body.y);
        }
        assertTrue(airborne, "a block is jumped, not walked up");
        assertTrue(highest > 65, "the arc clears the block");
        assertEquals(5.5, body.x, 1e-9);
        assertEquals(65, body.y, 1e-9);
        assertTrue(body.onGround);
    }

    @Test
    void aTwoBlockWallStallsIt() {
        BodyPhysics.Ground wall = ground((x, z) -> x >= 2 ? 66.0 : 64.0, Double.NEGATIVE_INFINITY);
        BodyPhysics body = new BodyPhysics(0.5, 64, 0.5);
        for (int tick = 0; tick < 100; tick++) {
            body.step(5.5, 0.5, 0.2, wall);
        }
        assertTrue(body.x < 2, "it never goes into the wall");
        assertEquals(64, body.y, 1e-9);
    }

    @Test
    void fallsOffALedgeWithGravity() {
        BodyPhysics.Ground ledge = ground((x, z) -> x >= 2 ? 60.0 : 64.0, Double.NEGATIVE_INFINITY);
        BodyPhysics body = new BodyPhysics(0.5, 64, 0.5);
        double lastVy = 0;
        boolean accelerating = true;
        for (int tick = 0; tick < 60; tick++) {
            body.step(3.5, 0.5, 0.2, ledge);
            if (!body.onGround) {
                accelerating &= body.vy <= lastVy;
                lastVy = body.vy;
            }
        }
        assertTrue(accelerating, "it falls faster and faster");
        assertEquals(60, body.y, 1e-9);
        assertTrue(body.onGround);
    }

    @Test
    void neverFallsWhereTheGroundCannotBeRead() {
        BodyPhysics.Ground unknown = new BodyPhysics.Ground() {
            @Override
            public double top(double x, double z, double fromY, int depth) {
                return Double.NaN;
            }

            @Override
            public boolean liquid(double x, double y, double z) {
                return false;
            }
        };
        BodyPhysics body = new BodyPhysics(0.5, 70, 0.5);
        for (int tick = 0; tick < 20; tick++) {
            body.step(0.5, 0.5, 0, unknown);
        }
        assertEquals(70, body.y, 1e-9);
    }

    @Test
    void floatsUpToTheWaterSurface() {
        BodyPhysics.Ground lake = ground((x, z) -> 58.0, 63.0);
        BodyPhysics body = new BodyPhysics(0.5, 59, 0.5);
        for (int tick = 0; tick < 200; tick++) {
            body.step(0.5, 0.5, 0, lake);
        }
        assertTrue(body.inWater);
        assertFalse(body.onGround);
        assertTrue(body.y > 62 && body.y < 63, "floats just under the surface: " + body.y);
    }

    @Test
    void aFlyerHoversOverTheGround() {
        BodyPhysics body = new BodyPhysics(0.5, 64, 0.5);
        body.flying = true;
        for (int tick = 0; tick < 200; tick++) {
            body.step(0.5, 0.5, 0, FLAT);
        }
        assertEquals(64 + BodyPhysics.HOVER, body.y, 1e-3);
        assertFalse(body.onGround);
    }

    @Test
    void followingKeepsItsDistances() {
        assertEquals(BodyPhysics.Order.STAY, BodyPhysics.follow(3.5, true, false, 2.5));
        assertEquals(BodyPhysics.Order.WALK, BodyPhysics.follow(4.5, true, false, 2.5));
        // Once walking it keeps going until it is as close as it stops.
        assertEquals(BodyPhysics.Order.WALK, BodyPhysics.follow(3, true, true, 2.5));
        assertEquals(BodyPhysics.Order.STOP, BodyPhysics.follow(2.4, true, true, 2.5));
        assertEquals(BodyPhysics.Order.TELEPORT, BodyPhysics.follow(12.5, true, true, 2.5));
        assertEquals(BodyPhysics.Order.TELEPORT, BodyPhysics.follow(1, false, false, 2.5));
    }

    @Test
    void eachBodyStopsTwoToThreeBlocksShort() {
        double low = 3;
        double high = 2;
        for (long seed = 0; seed < 1_000; seed++) {
            double stop = BodyPhysics.stopDistance(seed);
            assertTrue(stop >= 2 && stop <= 3);
            low = Math.min(low, stop);
            high = Math.max(high, stop);
        }
        assertTrue(high - low > 0.8, "bodies spread out");
        assertTrue(BodyPhysics.followSpeed(11, 2.5) > BodyPhysics.followSpeed(5, 2.5), "further behind, faster");
    }

    @Test
    void aPackKeepsToItsLeadersRightAndNeverWalksInsideItsStop() {
        // Facing south (yaw 0) the right hand points west (-x); facing west (90), north (-z).
        assertEquals(-1, BodyPhysics.rightX(0), 1e-6);
        assertEquals(0, BodyPhysics.rightZ(0), 1e-6);
        assertEquals(0, BodyPhysics.rightX(90), 1e-6);
        assertEquals(-1, BodyPhysics.rightZ(90), 1e-6);
        // A body further back starts walking past its own stop, one without a place exactly as before.
        assertEquals(BodyPhysics.START, BodyPhysics.start(3));
        assertEquals(BodyPhysics.Order.STAY, BodyPhysics.follow(6, true, false, 5.5));
        assertEquals(BodyPhysics.Order.WALK, BodyPhysics.follow(6.6, true, false, 5.5));
    }
}
