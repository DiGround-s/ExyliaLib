package net.exylia.lib.util.sequence;

import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * A sequence that is currently playing.
 *
 * <pre>{@code
 * SequenceRun run = effects.play(kill.sequence(), SequenceTarget.at(where));
 *
 * // The player closed the preview before it finished.
 * run.cancel();
 * }</pre>
 *
 * <h2>Why this exists</h2>
 * ExyliaCommons had no handle at all: once a sequence started it always ran to
 * the end. A menu preview that the player closed kept drawing, a trail kept
 * playing after its arrow was gone, and disabling a plugin left its effects
 * finishing on a scheduler that no longer belonged to anybody.
 *
 * <p>Cancelling stops the steps that have not run and the frames already
 * scheduled by the ones that have.
 *
 * @since 1.30.0
 */
public final class SequenceRun {

    private static final long TRAIL_CHECK_TICKS = 10L;

    private final List<TaskHandle> scheduled = new ArrayList<>(2);
    private final TaskScheduler scheduler;
    private final Runnable onFinish;
    private volatile java.util.function.BiConsumer<SequenceStep, RuntimeException> problems =
            (step, failure) -> { };
    private volatile boolean cancelled;
    private volatile boolean finished;
    private volatile double tempo = 1.0;

    SequenceRun(@NotNull TaskScheduler scheduler, @NotNull Runnable onFinish) {
        this.scheduler = scheduler;
        this.onFinish = onFinish;
    }

    /**
     * The scheduler this run's work belongs to.
     *
     * <p>The owning plugin's, so that disabling it cancels everything still to
     * be drawn. A step that needs to schedule anything uses this rather than
     * reaching for a scheduler of its own.
     *
     * @return the scheduler
     */
    public @NotNull TaskScheduler scheduler() {
        return scheduler;
    }

    /**
     * Stops this sequence where it is.
     *
     * <p>Safe from any thread and safe to call twice. Particles already drawn
     * stay drawn &mdash; they belong to the client now &mdash; but nothing
     * further is sent.
     */
    public void cancel() {
        stop(-1L);
    }

    /**
     * Stops this sequence where it is, letting whatever can ease back do so.
     *
     * <p>The same as {@link #cancel()}, except that a body in the middle of a
     * choreography stands back up over {@code millis} before it is gone rather
     * than vanishing mid-gesture. Anything else the run owns is cancelled at
     * once. Safe from any thread and safe to call twice.
     *
     * @param millis how long a body takes to stand back up
     * @since 1.262.0
     */
    public void settle(long millis) {
        stop(millis);
    }

    /**
     * Something a run owns that can ease back to where it started instead of
     * being cut off.
     *
     * @since 1.262.0
     */
    public interface Settling {

        /**
         * Eases back over {@code millis} and is then gone.
         *
         * @param millis how long it takes
         */
        void settle(long millis);
    }

    private void stop(long settle) {
        List<TaskHandle> copy;
        synchronized (scheduled) {
            if (cancelled) {
                return;
            }
            cancelled = true;
            copy = List.copyOf(scheduled);
            scheduled.clear();
        }
        for (TaskHandle handle : copy) {
            if (settle >= 0L && handle instanceof Settling settling) {
                settling.settle(settle);
            } else {
                handle.cancel();
            }
        }
        markFinished();
    }

    /**
     * How fast this play is, where {@code 1} is the speed the lines were
     * written at.
     *
     * <p>Rolled once when the run starts, from the range its steps declare, and
     * read by everything in the sequence that has to agree about the beat: the
     * body plays its frames at it and a repeating sound shortens its gap by it,
     * so a dance that came out a shade quicker is still a dance whose sounds
     * land on its own beats.
     *
     * @return the tempo of this play
     * @since 1.177.0
     */
    public double tempo() {
        return tempo;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public void tempo(double rolled) {
        this.tempo = Math.max(0.1, rolled);
    }

    /** Whether this run was cancelled. */
    public boolean isCancelled() {
        return cancelled;
    }

    /** Whether this run has stopped, whether it was cancelled or reached the end. */
    public boolean isFinished() {
        return finished;
    }

    /**
     * Registers work this run owns.
     *
     * <p>Called by steps that schedule anything. A handle registered after the
     * run was cancelled is cancelled immediately rather than stored, which
     * closes the race between a cancel and a frame being scheduled.
     *
     * @param handle the scheduled work
     */
    public void owns(@NotNull TaskHandle handle) {
        // Asked under the lock: a cancel from another region between the two would miss it for good.
        synchronized (scheduled) {
            if (!cancelled) {
                scheduled.add(handle);
                return;
            }
        }
        handle.cancel();
    }

    /**
     * Drops handles that already ran or were cancelled.
     *
     * @return whether nothing this run owns is still to run
     */
    private boolean prune() {
        synchronized (scheduled) {
            scheduled.removeIf(TaskHandle::isDone);
            return scheduled.isEmpty();
        }
    }

    /**
     * Where a step that threw is reported.
     *
     * <p>Set by the runtime so a broken step is named against the plugin that
     * owns the sequence, rather than disappearing into a scheduler log.
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    public @NotNull java.util.function.BiConsumer<SequenceStep, RuntimeException> problems() {
        return problems;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public void problems(@NotNull java.util.function.BiConsumer<SequenceStep, RuntimeException> reporter) {
        this.problems = reporter;
    }

    /**
     * Ends the run once the work already scheduled has finished.
     *
     * <p>The last step being played is not the end: an animated shape keeps
     * drawing after the sequence has moved past it. Waiting for the scheduled
     * frames is what lets a menu preview hand the player back at the right
     * moment instead of mid-animation.
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    public void finishWhenTrailsEnd() {
        if (prune()) {
            markFinished();
            return;
        }
        // Nothing calls back when a frame has run, so look again until every
        // handle is done. A run that never finished stayed in its plugin's
        // playing set forever, and with it every player it targeted.
        scheduler.runTimer(TRAIL_CHECK_TICKS, TRAIL_CHECK_TICKS, check -> {
            if (finished || prune()) {
                check.cancel();
                markFinished();
            }
        });
    }

    /** Marks this run as over, exactly once. */
    @org.jetbrains.annotations.ApiStatus.Internal
    public void markFinished() {
        if (finished) {
            return;
        }
        finished = true;
        onFinish.run();
    }

    @Override
    public String toString() {
        return "SequenceRun[" + (cancelled ? "cancelled" : finished ? "finished" : "playing") + ']';
    }
}
