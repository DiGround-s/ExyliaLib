package net.exylia.lib.util.preview.internal;

import net.exylia.lib.debug.Debug;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.util.preview.Preview;
import net.exylia.lib.util.preview.PreviewSettings;
import net.exylia.lib.util.sequence.Sequence;
import net.exylia.lib.util.sequence.SequenceRun;
import net.exylia.lib.util.sequence.SequenceTarget;
import net.exylia.lib.util.teleport.TeleportCause;
import net.exylia.lib.util.teleport.TeleportResult;
import net.exylia.lib.util.teleport.internal.Teleporter;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One player's preview, from the lift to the way back.
 *
 * <h2>The only thing that really matters</h2>
 * That the player is put back. Everything else &mdash; the effect, the timing,
 * the isolation &mdash; is cosmetic next to leaving somebody flying,
 * invulnerable, a thousand blocks up. So the restore is idempotent, reachable
 * from every direction, and has a timer behind it that fires whatever else
 * fails.
 */
final class PreviewSession implements Preview {

    /** How long an endless sequence is shown for: a few cycles of it. */
    private static final long ENDLESS_PREVIEW_MILLIS = 6000L;

    private final Plugin plugin;
    private final Player viewer;
    private final UUID viewerId;
    private final TaskScheduler tasks;
    private final Debug debug;
    private final PreviewSettings settings;
    private final Runnable onComplete;
    private final Runnable onRelease;

    private final AtomicBoolean finished = new AtomicBoolean();
    private final List<Entity> hidden = new ArrayList<>();
    private final List<TaskHandle> scheduled = new ArrayList<>(3);

    /** Looking north, so the front of every display faces the player. */
    private static final float VIEW_YAW = 180.0f;

    /** Looking south, back at the player. */
    private static final float ANCHOR_YAW = 0.0f;

    private final Location stage;

    private StagedPlayer captured;
    private SequenceRun run;

    PreviewSession(Plugin plugin, Player viewer, TaskScheduler tasks, Debug debug,
                   PreviewSettings settings, Location stage, Runnable onComplete,
                   Runnable onRelease) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.viewerId = viewer.getUniqueId();
        this.tasks = tasks;
        this.debug = debug;
        this.settings = settings;
        this.stage = stage.clone();
        this.onComplete = onComplete;
        this.onRelease = onRelease;
    }

    /** Who this is for. */
    UUID viewerId() {
        return viewerId;
    }

    @Override
    public @NotNull Player viewer() {
        return viewer;
    }

    @Override
    public boolean isFinished() {
        return finished.get();
    }

    /**
     * Lifts the player and plays the effect.
     *
     * <p>Runs on the thread that owns the player, which the caller arranges.
     */
    void start(@NotNull Sequence sequence) {
        captured = StagedPlayer.capture(viewer);

        // The safety net is armed before anything is changed, not after: a
        // failure between here and the end would otherwise strand the player
        // with no timer to rescue them.
        arm();

        viewer.closeInventory();
        captured.freeze(viewer);
        isolate();

        // Through the teleport module, so this move queues behind any other
        // move of the same player instead of racing it (two in flight kill the
        // region on Folia). A move refused by a listener ends the preview where
        // the player still stands.
        moveViewer(seat()).thenAccept(result -> {
            if (result != TeleportResult.SUCCESS && !finished.get()) {
                tasks.runAtEntity(viewer, this::endWhereTheyAre);
            }
        });

        // A tick or two before the first particle: the client has to have the
        // new position, or the effect is drawn around where the player was.
        scheduleAtViewer(settings.settleTicks(), () -> {
            if (finished.get() || !viewer.isOnline()) {
                return;
            }
            play(sequence);
        });
    }

    /**
     * Where the player is put, always facing north.
     *
     * <p>The stage's saved yaw is deliberately ignored. Everything an effect
     * draws is world-aligned &mdash; an item display's front faces south, a
     * body takes the anchor's yaw, and every {@code from:} and {@code to:}
     * offset is written in world axes &mdash; so what the viewer sees depends
     * on which way round the world they stand, not on where the stage points.
     * Keeping the admin's yaw made every effect arrive from a different side
     * and showed most bodies from behind. One fixed viewpoint is the only way
     * a preview shows what the author drew.
     */
    private Location seat() {
        Location seat = stage.clone();
        seat.setYaw(VIEW_YAW);
        seat.setPitch(0.0f);
        return seat;
    }

    private void play(Sequence sequence) {
        // North of the seat, turned back towards it: an anchored body faces the
        // player instead of showing them its back.
        Location where = seat().add(0, 0, -settings.distance());
        where.setYaw(ANCHOR_YAW);
        where.setPitch(0.0f);

        run = net.exylia.lib.util.sequence.Sequences.of(plugin)
                .play(sequence, SequenceTarget.at(where).by(viewer).onlyTo(viewer));

        // An endless sequence has no length to wait out: it is shown for long
        // enough to read the loop and then ended, because a preview nobody can
        // close is a player stuck on a stage watching themselves.
        long showing = sequence.isEndless() ? ENDLESS_PREVIEW_MILLIS : sequence.durationMillis();
        long after = Math.max(1L, showing / 50L) + settings.lingerTicks();
        scheduleAtViewer(after, this::end);
    }

    /**
     * Hides everything else from the player, and the player from everyone else.
     *
     * <p>Both directions matter. The first is what makes the stage empty; the
     * second is what stops a bystander wandering past the stage from seeing a
     * body standing in it, and is what lets two players preview on the same
     * configured stage at once without meeting.
     */
    private void isolate() {
        for (Player other : org.bukkit.Bukkit.getOnlinePlayers()) {
            if (other.equals(viewer)) {
                continue;
            }
            hide(other);
            // The other way round, so nobody watches this player float. That
            // changes the other player, so it runs on their thread.
            onThreadOf(other, () -> other.hidePlayer(plugin, viewer));
        }
    }

    /**
     * Runs {@code work} on the thread that owns {@code player}: in place when
     * this is it (always on Paper), hopped there on Folia.
     */
    private void onThreadOf(Player player, Runnable work) {
        Runnable guarded = () -> {
            try {
                work.run();
            } catch (IllegalArgumentException | IllegalStateException ignored) {
                // Left in between. Nothing to hide or show.
            }
        };
        if (org.bukkit.Bukkit.isOwnedByCurrentRegion(player)) {
            guarded.run();
            return;
        }
        try {
            tasks.runAtEntity(player, guarded);
        } catch (RuntimeException rejected) {
            debug.warn("A preview could not reach " + player.getName() + "'s thread: " + rejected);
        }
    }

    /**
     * Moves the viewer through the teleport module's per-player queue, without
     * adding the stage or the way back to their {@code /back} history.
     */
    private CompletableFuture<TeleportResult> moveViewer(Location to) {
        return Teleporter.teleport(plugin, viewer, to, TeleportCause.PLUGIN, tasks, debug, 0);
    }

    private void hide(Entity entity) {
        try {
            viewer.hideEntity(plugin, entity);
            hidden.add(entity);
        } catch (IllegalArgumentException | IllegalStateException ignored) {
            // An entity that went away between listing and hiding. Nothing to
            // hide, and nothing to put back.
        }
    }

    /**
     * The safety net.
     *
     * <p>Whatever else happens &mdash; a step that throws, a task that never
     * fires, a sequence that outlives its estimate &mdash; the player comes
     * back after this.
     */
    private void arm() {
        scheduleAtViewer(settings.maxTicks(), () -> {
            if (!finished.get()) {
                debug.warn("A preview for " + viewer.getName()
                        + " ran past its limit and was ended by the safety timer.");
                end();
            }
        });
    }

    private void scheduleAtViewer(long delayTicks, Runnable work) {
        TaskHandle handle = tasks.runAtEntityLater(viewer, delayTicks, work);
        synchronized (scheduled) {
            scheduled.add(handle);
        }
    }

    @Override
    public void end() {
        // Whoever gets here first wins. Every other path — quit, death, plugin
        // disable, the timer, the caller — then does nothing.
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        try {
            stopWork();
            restore(true);
        } finally {
            onRelease.run();
            runCallback();
        }
    }

    /**
     * Ends without putting the player anywhere.
     *
     * <p>For a player who is already gone: quitting, being kicked, or the
     * server stopping. Their position is whatever the server saved, and
     * teleporting a player who is leaving throws.
     *
     * <p>The hiding is still undone, because the same player may come back in
     * a second.
     */
    void endWithoutMoving() {
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        try {
            stopWork();
            restore(false);
        } finally {
            onRelease.run();
            runCallback();
        }
    }

    /**
     * Ends because the player moved themselves somewhere else.
     *
     * <p>A teleport by another plugin, or a world change. Their new position is
     * intentional and must not be overwritten by the origin this preview
     * remembered.
     */
    void endWhereTheyAre() {
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        try {
            stopWork();
            restore(false);
        } finally {
            onRelease.run();
            runCallback();
        }
    }

    private void stopWork() {
        if (run != null) {
            run.cancel();
        }
        List<TaskHandle> copy;
        synchronized (scheduled) {
            copy = List.copyOf(scheduled);
            scheduled.clear();
        }
        for (TaskHandle handle : copy) {
            handle.cancel();
        }
    }

    /**
     * Puts the player back together.
     *
     * <p>Each part is guarded on its own: an entity that despawned must not
     * stop the teleport, and a failed teleport must not stop the flight flags
     * from being restored. Half a restore is what leaves somebody stuck.
     */
    private void restore(boolean move) {
        if (viewer.isOnline()) {
            reveal();
            if (move && captured != null) {
                Location origin = captured.origin();
                try {
                    moveViewer(origin).whenComplete((result, failed) -> {
                        if (failed == null && (result == TeleportResult.SUCCESS
                                || result == TeleportResult.PLAYER_LEFT)) {
                            return;
                        }
                        // Refused by a listener or failed outright. The way back
                        // is the one move a preview must never lose, so it is
                        // retried directly: nothing of ours is in flight anymore.
                        debug.warn("A preview's return of " + viewer.getName() + " was refused ("
                                + (failed != null ? failed : result) + "); moving them directly.");
                        if (viewer.isOnline()) {
                            try {
                                tasks.runAtEntity(viewer, () -> viewer.teleportAsync(origin));
                            } catch (RuntimeException rejected) {
                                debug.error("A preview could not return " + viewer.getName()
                                        + " to where they were.", rejected);
                            }
                        }
                    });
                } catch (RuntimeException failed) {
                    debug.error("A preview could not return " + viewer.getName()
                            + " to where they were.", failed);
                }
            }
            if (captured != null) {
                try {
                    captured.restore(viewer);
                } catch (RuntimeException failed) {
                    debug.error("A preview could not restore " + viewer.getName()
                            + "'s state.", failed);
                }
            }
        }
        captured = null;
    }

    private void reveal() {
        for (Entity entity : hidden) {
            try {
                viewer.showEntity(plugin, entity);
            } catch (IllegalArgumentException | IllegalStateException ignored) {
                // Gone while hidden. Nothing to show.
            }
        }
        hidden.clear();
        for (Player other : org.bukkit.Bukkit.getOnlinePlayers()) {
            if (!other.equals(viewer)) {
                onThreadOf(other, () -> other.showPlayer(plugin, viewer));
            }
        }
    }

    private void runCallback() {
        if (onComplete == null || !viewer.isOnline()) {
            return;
        }
        // A tick later, on the player's own thread: a menu reopened inside the
        // same tick as a teleport opens against the position the client has not
        // acknowledged yet.
        try {
            tasks.runAtEntityLater(viewer, 1L, () -> {
                try {
                    onComplete.run();
                } catch (RuntimeException broken) {
                    debug.error("What was meant to happen after a preview failed.", broken);
                }
            });
        } catch (RuntimeException rejected) {
            // The plugin is being disabled and its scheduler is closed. The
            // player is already restored, which is what mattered.
            debug.warn("A preview finished while its plugin was shutting down;"
                    + " what was to follow was skipped.");
        }
    }

    /** The origin, for a caller that needs to know where they were. */
    @Nullable Location origin() {
        return captured == null ? null : captured.origin();
    }

    /** Where the preview put them, for telling our own teleport from anyone else's. */
    @NotNull Location stage() {
        return stage.clone();
    }
}
