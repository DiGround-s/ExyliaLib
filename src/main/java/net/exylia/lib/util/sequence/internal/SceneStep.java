package net.exylia.lib.util.sequence.internal;

import net.exylia.lib.display.DisplayHandle;
import net.exylia.lib.display.DisplayKeyframe;
import net.exylia.lib.display.DisplayMotion;
import net.exylia.lib.display.Rotation;
import net.exylia.lib.display.internal.DisplayRuntime;
import net.exylia.lib.util.sequence.SequenceRun;
import net.exylia.lib.util.sequence.SequenceStep;
import net.exylia.lib.util.sequence.SequenceTarget;
import net.exylia.lib.util.sequence.internal.SceneFolder.Part;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** A figure of {@code scenes/}: {@code [SCENE] guillotina;size:1;y:0;face:true;follow:false}. */
final class SceneStep implements SequenceStep {

    private final String owner;
    /** The pieces by the tick they are first seen at. */
    private final TreeMap<Long, List<Part>> byTick = new TreeMap<>();
    private final long millis;
    private final boolean loop;
    private final boolean faces;
    private final boolean follows;

    SceneStep(String owner, SceneFolder.Ready scene, double size, double raised, boolean faces, boolean follows) {
        this.owner = owner;
        this.millis = scene.millis();
        this.loop = scene.loop();
        this.faces = faces;
        this.follows = follows;
        for (Part part : scene.parts()) {
            byTick.computeIfAbsent(part.from() / SceneSolver.TICK, tick -> new ArrayList<>())
                    .add(new Part(part.model(), part.from(), part.motion().magnified(size).movedBy(0, raised, 0)));
        }
    }

    @Override
    public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
        Location at = target.location().clone();
        if (faces && !target.keepsFacing()) {
            Steps.faceSource(at, target.source());
        }
        Rotation heading = Rotation.around(Rotation.Axis.Y, Math.toRadians(-at.getYaw()));
        at.setYaw(0);
        at.setPitch(0);
        Player source = target.source();
        Entity carrier = follows && source != null && source.getWorld().equals(at.getWorld()) ? source : null;
        for (Map.Entry<Long, List<Part>> beat : byTick.entrySet()) {
            if (beat.getKey() == 0) {
                show(beat.getValue(), at, heading, target, carrier, run);
                continue;
            }
            run.owns(run.scheduler().runAtLocationLater(at, Math.max(1, Math.round(beat.getKey() / run.tempo())), () -> {
                if (!run.isCancelled()) {
                    show(beat.getValue(), at, heading, target, carrier, run);
                }
            }));
        }
    }

    private void show(List<Part> parts, Location at, Rotation heading, SequenceTarget target,
                      @Nullable Entity carrier, SequenceRun run) {
        List<Player> observers = target.observers();
        if (observers.isEmpty() || carrier != null && !carrier.isValid()) {
            return;
        }
        for (Part part : parts) {
            DisplayMotion motion = turned(part.motion(), heading, target.scale());
            // A passenger sits on top of its mount, and the figure's floor is the one its carrier stands on.
            DisplayHandle shown = carrier == null
                    ? DisplayRuntime.show(owner, part.model(), motion, at, observers)
                    : DisplayRuntime.show(owner, part.model(), motion.movedBy(0, -carrier.getHeight(), 0),
                            carrier.getLocation(), observers, carrier.getEntityId());
            if (shown != null && run.tempo() != 1.0) {
                shown.speedUp(run.tempo());
            }
            DisplayPaint.owned(run, shown);
        }
    }

    /**
     * The figure turned as a whole: {@link DisplayMotion#turnedBy} turns each piece where it is, and what is off the
     * middle would stay behind.
     *
     * @param scale how large the play is; any but 1 has no ground under it, so what is still buried is not drawn
     */
    static DisplayMotion turned(DisplayMotion motion, Rotation heading, double scale) {
        List<DisplayKeyframe> poses = new ArrayList<>(motion.poses().size());
        for (DisplayKeyframe pose : motion.poses()) {
            float[] at = heading.apply(new float[]{pose.x(), pose.y(), pose.z()});
            boolean buried = scale != 1.0 && pose.y() + halfHeight(pose) <= 0;
            float size = buried ? 0 : 1;
            poses.add(new DisplayKeyframe(pose.atMillis(), at[0], at[1], at[2], pose.rotation().then(heading),
                    pose.scaleX() * size, pose.scaleY() * size, pose.scaleZ() * size));
        }
        DisplayMotion whole = DisplayMotion.of(poses, motion.lifeMillis())
                .looping(motion.loopFromMillis(), motion.cycleMillis(), motion.accel(), motion.maxSpeed());
        return scale == 1.0 ? whole : whole.magnified(scale).resting(0);
    }

    /** How far a turned box reaches above its middle. */
    private static double halfHeight(DisplayKeyframe pose) {
        Rotation turn = pose.rotation();
        return (Math.abs(turn.apply(new float[]{pose.scaleX(), 0, 0})[1])
                + Math.abs(turn.apply(new float[]{0, pose.scaleY(), 0})[1])
                + Math.abs(turn.apply(new float[]{0, 0, pose.scaleZ()})[1])) / 2;
    }

    @Override
    public long trailMillis() {
        return millis;
    }

    @Override
    public boolean isEndless() {
        return loop;
    }
}
