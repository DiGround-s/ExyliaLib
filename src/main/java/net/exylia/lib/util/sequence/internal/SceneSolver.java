package net.exylia.lib.util.sequence.internal;

import net.exylia.lib.display.DisplayKeyframe;
import net.exylia.lib.display.DisplayMotion;
import net.exylia.lib.display.Rotation;
import net.exylia.lib.util.sequence.internal.Scene.Bone;
import net.exylia.lib.util.sequence.internal.Scene.Cube;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/** Turns the bones of a scene into the path of every cube, once, when the file is read. The client draws what is in between. */
final class SceneSolver {

    static final long TICK = 50;
    private static final double GONE = 0.004;
    private static final double SLACK = 0.015;
    private static final double SLACK_TURN = Math.toRadians(2.5);
    /** What repeats for minutes costs packets all that time, and nobody watches it that closely. */
    private static final double LOOP_SLACK = 2;

    /** @param from milliseconds after the scene starts: a cube that is not visible yet is not sent */
    record Piece(Cube cube, long from, DisplayMotion motion) {
    }

    private record Place(Vector3d at, Quaterniond turned, Vector3d size) {
    }

    private SceneSolver() {
    }

    static List<Piece> solve(Scene scene) {
        List<Piece> pieces = new ArrayList<>();
        for (Bone bone : scene.bones()) {
            if (bone.cubes().isEmpty()) {
                continue;
            }
            for (int[] copy : copies(bone)) {
                for (Cube cube : bone.cubes()) {
                    Piece piece = piece(scene, bone, copy, cube);
                    if (piece != null) {
                        pieces.add(piece);
                    }
                }
            }
        }
        return List.copyOf(pieces);
    }

    /** How long a scene takes, in whole ticks. */
    static long millis(Scene scene) {
        return Math.max(1, Math.round(scene.length() * 1000 / TICK)) * TICK;
    }

    /** Which copy of each bone on the way up, the bone itself first. */
    static List<int[]> copies(@Nullable Bone bone) {
        if (bone == null) {
            return List.of(new int[0]);
        }
        List<int[]> all = new ArrayList<>();
        for (int[] above : copies(bone.parent())) {
            for (int own = 0; own < bone.copies(); own++) {
                int[] path = new int[above.length + 1];
                path[0] = own;
                System.arraycopy(above, 0, path, 1, above.length);
                all.add(path);
            }
        }
        return all;
    }

    private static @Nullable Piece piece(Scene scene, Bone bone, int[] copy, Cube cube) {
        long length = millis(scene);
        List<DisplayKeyframe> poses = new ArrayList<>();
        for (long at = 0; at <= length; at += TICK) {
            poses.add(pose(scene, bone, copy, cube, at));
        }
        int first = 0;
        while (first < poses.size() && hidden(poses.get(first))) {
            first++;
        }
        if (first == poses.size()) {
            return null;
        }
        if (scene.loop()) {
            return new Piece(cube, 0, DisplayMotion.of(thinned(poses, LOOP_SLACK, !cube.item()),
                    (long) (SequenceCompiler.LOOP_LIFE_SECONDS * 1000)).looping(length, 1, 1));
        }
        int last = poses.size() - 1;
        while (last > first && hidden(poses.get(last))) {
            last--;
        }
        // One hidden pose on each side, so that it grows and shrinks instead of popping.
        first = Math.max(0, first - 1);
        last = Math.min(poses.size() - 1, last + 1);
        long start = first * TICK;
        List<DisplayKeyframe> seen = poses.subList(first, last + 1).stream().map(pose -> pose.at(pose.atMillis() - start)).toList();
        return new Piece(cube, start, DisplayMotion.of(thinned(seen, 1, !cube.item()), Math.max(TICK, (last - first) * TICK)));
    }

    private static boolean hidden(DisplayKeyframe pose) {
        return Math.abs(pose.scaleX()) < GONE || Math.abs(pose.scaleY()) < GONE || Math.abs(pose.scaleZ()) < GONE;
    }

    /** Where a cube really is at a moment, before anything is thinned out. */
    static DisplayKeyframe pose(Scene scene, Bone bone, int[] copy, Cube cube, long at) {
        Place place = place(scene, bone, copy, 0, at / 1000.0);
        Vector3d where = place.turned().transform(new Vector3d(cube.at()).mul(place.size())).add(place.at());
        Quaterniond turned = new Quaterniond(place.turned()).mul(euler(cube.turned())).normalize();
        return new DisplayKeyframe(at, (float) where.x, (float) where.y, (float) where.z,
                new Rotation((float) turned.x, (float) turned.y, (float) turned.z, (float) turned.w),
                (float) (cube.size()[0] * place.size().x), (float) (cube.size()[1] * place.size().y),
                (float) (cube.size()[2] * place.size().z));
    }

    private static Place place(Scene scene, Bone bone, int[] copy, int depth, double second) {
        Place above = bone.parent() == null ? new Place(new Vector3d(), new Quaterniond(), new Vector3d(1))
                : place(scene, bone.parent(), copy, depth + 1, second);
        double own = second - copy[depth] * bone.stagger();
        // In a loop the last copies are still finishing the turn before.
        if (scene.loop() && own < 0) {
            own += scene.length();
        }
        double[] move = at(bone.move(), own, 0);
        double[] turn = at(bone.turn(), own, 0);
        double[] size = at(bone.size(), own, 1);
        // A whole ring has no copy on top of the first; an arc reaches both ends.
        double step = bone.copies() == 1 ? 0
                : bone.sweep() / (Math.abs(bone.sweep()) >= 360 ? bone.copies() : bone.copies() - 1);
        Quaterniond round = new Quaterniond().rotateY(Math.toRadians(bone.angle() + step * copy[depth]));
        Vector3d offset = round.transform(new Vector3d(bone.pivot()[0] + move[0], bone.pivot()[1] + move[1],
                bone.pivot()[2] + move[2] + bone.radius()));
        Vector3d where = above.turned().transform(offset.mul(above.size())).add(above.at());
        Quaterniond turned = new Quaterniond(above.turned()).mul(round).mul(euler(bone.rest())).mul(euler(turn));
        return new Place(where, turned, new Vector3d(size).mul(above.size()));
    }

    private static double[] at(@Nullable SceneTrack track, double second, double still) {
        return track == null ? new double[]{still, still, still} : track.at(second);
    }

    private static Quaterniond euler(double[] degrees) {
        return new Quaterniond().rotationZYX(Math.toRadians(degrees[2]), Math.toRadians(degrees[1]), Math.toRadians(degrees[0]));
    }

    /** Leaves out every pose the client would have drawn anyway on its way to the next. */
    private static List<DisplayKeyframe> thinned(List<DisplayKeyframe> poses, double loose, boolean block) {
        List<DisplayKeyframe> kept = new ArrayList<>();
        int from = 0;
        kept.add(poses.getFirst());
        while (from < poses.size() - 1) {
            int to = from + 1;
            while (to + 1 < poses.size() && straight(poses, from, to + 1, loose, block)) {
                to++;
            }
            kept.add(poses.get(to));
            from = to;
        }
        return kept;
    }

    private static boolean straight(List<DisplayKeyframe> poses, int from, int to, double loose, boolean block) {
        double slack = SLACK * loose;
        DisplayKeyframe a = poses.get(from);
        DisplayKeyframe b = poses.get(to);
        // The client takes the short way round: past a third of a turn it might pick the wrong one.
        if (angle(a.rotation(), b.rotation()) > Math.toRadians(120)) {
            return false;
        }
        for (int between = from + 1; between < to; between++) {
            DisplayKeyframe real = poses.get(between);
            DisplayKeyframe drawn = drawn(a, b, (between - from) / (double) (to - from), block);
            if (Math.abs(real.x() - drawn.x()) > slack || Math.abs(real.y() - drawn.y()) > slack
                    || Math.abs(real.z() - drawn.z()) > slack || Math.abs(real.scaleX() - drawn.scaleX()) > slack
                    || Math.abs(real.scaleY() - drawn.scaleY()) > slack || Math.abs(real.scaleZ() - drawn.scaleZ()) > slack
                    || angle(real.rotation(), drawn.rotation()) > SLACK_TURN * loose) {
                return false;
            }
        }
        return true;
    }

    /**
     * What the client draws between two poses. It moves the corner of a block in a straight line, not its middle,
     * so a block that turns a lot at once swings away from where it should be.
     */
    static DisplayKeyframe drawn(DisplayKeyframe from, DisplayKeyframe to, double share, boolean block) {
        DisplayKeyframe pose = from.towards(to, share);
        if (!block) {
            return pose;
        }
        float[] start = corner(from);
        float[] end = corner(to);
        float[] here = corner(pose);
        return pose.movedBy(start[0] + (end[0] - start[0]) * share - here[0],
                start[1] + (end[1] - start[1]) * share - here[1],
                start[2] + (end[2] - start[2]) * share - here[2]);
    }

    private static float[] corner(DisplayKeyframe pose) {
        float[] out = pose.rotation().apply(new float[]{pose.scaleX() / -2, pose.scaleY() / -2, pose.scaleZ() / -2});
        return new float[]{out[0] + pose.x(), out[1] + pose.y(), out[2] + pose.z()};
    }

    static double angle(Rotation a, Rotation b) {
        double dot = Math.abs(a.x() * b.x() + a.y() * b.y() + a.z() * b.z() + a.w() * b.w());
        return 2 * Math.acos(Math.min(1, dot));
    }
}
