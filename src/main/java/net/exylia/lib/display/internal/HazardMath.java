package net.exylia.lib.display.internal;

import net.exylia.lib.display.DisplayKeyframe;
import net.exylia.lib.display.Rotation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Iterator;

/**
 * The geometry behind display hazards, kept free of Bukkit so it can be tested without a server.
 *
 * <p>A display's volume is an oriented box: centred on the pose's offset from the spawn point (the runtime draws
 * every display from its centre), turned by the pose's rotation, its half extents half the pose's scale times the
 * hazard's size factors.
 */
public final class HazardMath {

    private HazardMath() {
    }

    /** An oriented box: centre, three unit axes (rows) and half extents along them. */
    public record Box(double[] centre, double[][] axes, double[] half) {

        /** An axis-aligned box from its corners. */
        public static @NotNull Box aligned(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
            return new Box(new double[]{(minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2},
                    new double[][]{{1, 0, 0}, {0, 1, 0}, {0, 0, 1}},
                    new double[]{(maxX - minX) / 2, (maxY - minY) / 2, (maxZ - minZ) / 2});
        }

        /** The box a display fills at this pose, with its origin at {@code (ox, oy, oz)}. */
        public static @NotNull Box of(@NotNull DisplayKeyframe pose, double ox, double oy, double oz,
                                      double sizeX, double sizeY, double sizeZ) {
            Rotation r = pose.rotation();
            double[][] axes = new double[3][];
            float[][] units = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
            for (int i = 0; i < 3; i++) {
                float[] u = r.apply(units[i]);
                axes[i] = new double[]{u[0], u[1], u[2]};
            }
            return new Box(new double[]{ox + pose.x(), oy + pose.y(), oz + pose.z()}, axes,
                    new double[]{Math.abs(pose.scaleX()) * sizeX / 2, Math.abs(pose.scaleY()) * sizeY / 2,
                            Math.abs(pose.scaleZ()) * sizeZ / 2});
        }

        double thinnest() {
            return Math.min(half[0], Math.min(half[1], half[2]));
        }

        double reach() {
            return Math.sqrt(half[0] * half[0] + half[1] * half[1] + half[2] * half[2]);
        }
    }

    /** Whether two oriented boxes overlap: the separating axis test over the 15 candidate axes. */
    public static boolean intersects(@NotNull Box a, @NotNull Box b) {
        double eps = 1e-9;
        double[][] r = new double[3][3];
        double[][] abs = new double[3][3];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                r[i][j] = dot(a.axes[i], b.axes[j]);
                abs[i][j] = Math.abs(r[i][j]) + eps;
            }
        }
        double[] d = {b.centre[0] - a.centre[0], b.centre[1] - a.centre[1], b.centre[2] - a.centre[2]};
        double[] t = {dot(d, a.axes[0]), dot(d, a.axes[1]), dot(d, a.axes[2])};
        double[] ea = a.half, eb = b.half;
        for (int i = 0; i < 3; i++) {
            double ra = ea[i];
            double rb = eb[0] * abs[i][0] + eb[1] * abs[i][1] + eb[2] * abs[i][2];
            if (Math.abs(t[i]) > ra + rb) return false;
        }
        for (int j = 0; j < 3; j++) {
            double ra = ea[0] * abs[0][j] + ea[1] * abs[1][j] + ea[2] * abs[2][j];
            double rb = eb[j];
            if (Math.abs(t[0] * r[0][j] + t[1] * r[1][j] + t[2] * r[2][j]) > ra + rb) return false;
        }
        for (int i = 0; i < 3; i++) {
            int i1 = (i + 1) % 3, i2 = (i + 2) % 3;
            for (int j = 0; j < 3; j++) {
                int j1 = (j + 1) % 3, j2 = (j + 2) % 3;
                double ra = ea[i1] * abs[i2][j] + ea[i2] * abs[i1][j];
                double rb = eb[j1] * abs[i][j2] + eb[j2] * abs[i][j1];
                double dist = Math.abs(t[i2] * r[i1][j] - t[i1] * r[i2][j]);
                if (dist > ra + rb) return false;
            }
        }
        return true;
    }

    /**
     * Whether the display, moving from {@code from} to {@code to}, touched {@code body} on the way.
     *
     * <p>Checked at enough points between the two poses that no point of the box moves further than its thinnest
     * half extent plus the body's between two of them, so a fast blade cannot pass through a player between ticks.
     */
    public static boolean sweeps(@NotNull DisplayKeyframe from, @NotNull DisplayKeyframe to, double ox, double oy,
                                 double oz, double sizeX, double sizeY, double sizeZ, @NotNull Box body) {
        Box end = Box.of(to, ox, oy, oz, sizeX, sizeY, sizeZ);
        Box start = Box.of(from, ox, oy, oz, sizeX, sizeY, sizeZ);
        double moved = distance(start.centre, end.centre) + angle(from.rotation(), to.rotation()) * end.reach();
        double step = Math.max(0.05, end.thinnest() + body.thinnest());
        int steps = (int) Math.min(32, Math.max(1, Math.ceil(moved / step)));
        for (int i = 1; i <= steps; i++) {
            Box box = i == steps ? end : Box.of(from.towards(to, (double) i / steps), ox, oy, oz, sizeX, sizeY, sizeZ);
            if (intersects(box, body)) return true;
        }
        return false;
    }

    /** The angle between two rotations, in radians (0 to pi). */
    static double angle(Rotation a, Rotation b) {
        double d = Math.abs(a.x() * b.x() + a.y() * b.y() + a.z() * b.z() + a.w() * b.w());
        return 2 * Math.acos(Math.min(1.0, d));
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double distance(double[] a, double[] b) {
        double x = a[0] - b[0], y = a[1] - b[1], z = a[2] - b[2];
        return Math.sqrt(x * x + y * y + z * z);
    }

    /** The poses a hazard saw on its last ticks, to look back by a player's latency. */
    public static final class History {

        private record Sample(long at, DisplayKeyframe pose) {
        }

        private final ArrayDeque<Sample> samples = new ArrayDeque<>();
        private final long keepMillis;

        public History(long keepMillis) {
            this.keepMillis = Math.max(100L, keepMillis);
        }

        public void add(long now, @NotNull DisplayKeyframe pose) {
            samples.addLast(new Sample(now, pose));
            while (samples.size() > 2 && samples.peekFirst().at < now - keepMillis) samples.pollFirst();
        }

        /** The pose at {@code time}, between the two samples around it; the oldest or newest outside them. */
        public @Nullable DisplayKeyframe at(long time) {
            if (samples.isEmpty()) return null;
            Sample before = null;
            Iterator<Sample> it = samples.iterator();
            while (it.hasNext()) {
                Sample s = it.next();
                if (s.at >= time) {
                    if (before == null || s.at == before.at) return s.pose;
                    return before.pose.towards(s.pose, (double) (time - before.at) / (s.at - before.at));
                }
                before = s;
            }
            return samples.peekLast().pose;
        }
    }
}
