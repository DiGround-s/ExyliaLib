package net.exylia.lib.model;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Function;

/**
 * Checks for models built from boxes (block displays, footprints of placed things), meant to be called from a
 * plugin's tests so a bad model fails the build instead of shipping: a block stretched far out of shape, a part that
 * floats, two things that overlap.
 *
 * <pre>{@code
 * List<ShapeCheck.Box> parts = ...;                        // every part at rest (then again at each animation end)
 * for (ShapeCheck.Box b : parts) assertFalse(ShapeCheck.stretched(b, 2.4));
 * assertTrue(ShapeCheck.floating(parts, 0).isEmpty());
 * for (int[] pair : ShapeCheck.overlaps(footprints, Footprint::box, (a, b) -> a.slot().equals(b.slot()))) fail(...);
 * }</pre>
 *
 * <p>Pure arithmetic: no server, no Bukkit types.
 *
 * @since 1.688.0
 */
public final class ShapeCheck {

    /** How close two faces may be and still touch, in blocks. */
    public static final double TOUCH = 0.011;
    /** How deep two boxes must reach into each other to overlap, in blocks. */
    public static final double OVERLAP = 0.01;

    private ShapeCheck() {
    }

    /** An axis-aligned box, lowest corner first. */
    public record Box(double x1, double y1, double z1, double x2, double y2, double z2) {

        /** The box between two corners given in any order. */
        public static @NotNull Box between(double ax, double ay, double az, double bx, double by, double bz) {
            return new Box(Math.min(ax, bx), Math.min(ay, by), Math.min(az, bz), Math.max(ax, bx), Math.max(ay, by), Math.max(az, bz));
        }

        /** The same box moved by an offset (an animation's end pose). */
        public @NotNull Box shifted(double dx, double dy, double dz) {
            return new Box(x1 + dx, y1 + dy, z1 + dz, x2 + dx, y2 + dy, z2 + dz);
        }

        /** Width, height and depth. */
        public double @NotNull [] size() {
            return new double[]{x2 - x1, y2 - y1, z2 - z1};
        }

        /** Whether this box touches or reaches into {@code o}, faces within {@link #TOUCH} counting. */
        public boolean touches(@NotNull Box o) {
            return x1 <= o.x2 + TOUCH && o.x1 <= x2 + TOUCH && y1 <= o.y2 + TOUCH && o.y1 <= y2 + TOUCH
                    && z1 <= o.z2 + TOUCH && o.z1 <= z2 + TOUCH;
        }

        /** Whether this box reaches more than {@link #OVERLAP} into {@code o} on every axis. */
        public boolean overlaps(@NotNull Box o) {
            return Math.min(x2, o.x2) - Math.max(x1, o.x1) > OVERLAP && Math.min(y2, o.y2) - Math.max(y1, o.y1) > OVERLAP
                    && Math.min(z2, o.z2) - Math.max(z1, o.z1) > OVERLAP;
        }

        /** Whether this box reaches past {@code bounds} on X or Z by more than {@link #OVERLAP} (height is free). */
        public boolean outsideFlat(@NotNull Box bounds) {
            return x1 < bounds.x1 - OVERLAP || z1 < bounds.z1 - OVERLAP || x2 > bounds.x2 + OVERLAP || z2 > bounds.z2 + OVERLAP;
        }
    }

    /**
     * Whether a block drawn this size looks stretched: its longest side is more than {@code ratio} times its middle
     * one. Thin plates (one short side) pass; long beams, strips and rails do not and are built from near-cubic pieces.
     */
    public static boolean stretched(@NotNull Box box, double ratio) {
        double[] d = box.size();
        Arrays.sort(d);
        return d[2] > ratio * d[1] + 1e-6;
    }

    /**
     * The parts that float: those that do not reach the floor at {@code floorY} through a chain of parts touching each
     * other. Check every pose a part can be in (at rest and at both ends of each animation).
     *
     * @return the indices of the floating parts, in order; empty when everything holds on
     */
    public static @NotNull List<Integer> floating(@NotNull List<Box> parts, double floorY) {
        int n = parts.size();
        boolean[] on = new boolean[n];
        for (int i = 0; i < n; i++) on[i] = Math.abs(parts.get(i).y1() - floorY) < TOUCH;
        for (boolean grew = true; grew; ) {
            grew = false;
            for (int i = 0; i < n; i++) {
                if (on[i]) continue;
                for (int j = 0; j < n && !on[i]; j++) {
                    if (on[j] && parts.get(i).touches(parts.get(j))) on[i] = grew = true;
                }
            }
        }
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < n; i++) if (!on[i]) out.add(i);
        return out;
    }

    /**
     * Every pair of {@code things} whose boxes overlap, except pairs {@code allowed} lets through (two looks of one
     * slot, the belt under an arch...).
     *
     * @return index pairs {i, j} with i &lt; j, in order
     */
    public static <T> @NotNull List<int[]> overlaps(@NotNull List<T> things, @NotNull Function<T, Box> box,
                                                    @NotNull BiPredicate<T, T> allowed) {
        List<int[]> out = new ArrayList<>();
        for (int i = 0; i < things.size(); i++) {
            for (int j = i + 1; j < things.size(); j++) {
                T a = things.get(i), b = things.get(j);
                if (box.apply(a).overlaps(box.apply(b)) && !allowed.test(a, b)) out.add(new int[]{i, j});
            }
        }
        return out;
    }

    /** Where two overlapping boxes meet, seen from above: the middle of their shared X and Z. */
    public static double @NotNull [] meet(@NotNull Box a, @NotNull Box b) {
        return new double[]{(Math.max(a.x1(), b.x1()) + Math.min(a.x2(), b.x2())) / 2, (Math.max(a.z1(), b.z1()) + Math.min(a.z2(), b.z2())) / 2};
    }
}
