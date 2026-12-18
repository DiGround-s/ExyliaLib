package net.exylia.lib.model.internal;

import org.jetbrains.annotations.ApiStatus;

/** Where a look ray meets an upright box standing on a point: what a placed model's hover tests. */
@ApiStatus.Internal
public final class Aim {

    /** The ray misses the box. */
    public static final double MISS = -1.0;

    private Aim() {
    }

    /**
     * How far along the ray it enters the box (slab test), {@code 0} when the eye is inside it.
     *
     * @param x      the box's feet, centred
     * @param width  across, on both X and Z
     * @param height up from the feet
     * @return the distance in blocks along a unit {@code dir}, or {@link #MISS}
     */
    public static double distance(double eyeX, double eyeY, double eyeZ, double dirX, double dirY, double dirZ,
                                  double x, double y, double z, double width, double height) {
        double half = width / 2.0;
        double[] eye = {eyeX, eyeY, eyeZ};
        double[] dir = {dirX, dirY, dirZ};
        double[] min = {x - half, y, z - half};
        double[] max = {x + half, y + height, z + half};
        double near = 0.0;
        double far = Double.POSITIVE_INFINITY;
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(dir[axis]) < 1.0E-9) {
                if (eye[axis] < min[axis] || eye[axis] > max[axis]) {
                    return MISS;
                }
                continue;
            }
            double a = (min[axis] - eye[axis]) / dir[axis];
            double b = (max[axis] - eye[axis]) / dir[axis];
            near = Math.max(near, Math.min(a, b));
            far = Math.min(far, Math.max(a, b));
            if (near > far) {
                return MISS;
            }
        }
        return near;
    }
}
