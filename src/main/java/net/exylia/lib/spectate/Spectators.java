package net.exylia.lib.spectate;

import net.exylia.lib.internal.PerPlugin;
import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.util.teleport.Teleports;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Spectators watching a game: a player knocked out of a hunt, or an outside viewer.
 *
 * <p>The game decides who can be watched (a supplier read every second, usually the living players of a match); the
 * viewer is kept in spectator mode and follows one of them in first person, from a camera behind them, or not at
 * all. With the auto-director on, the viewer is cut to whoever has the best moment the game reported.
 *
 * <pre>{@code
 * Spectators.Watchers watchers = Spectators.of(plugin).hold(Duration.ofSeconds(6));
 * watchers.watch(viewer, () -> hunt.alivePlayers());
 * watchers.auto(viewer, true);
 * watchers.moment(runner, 50, Duration.ofSeconds(8));   // a fight
 * watchers.unwatch(viewer);                             // the game restores mode and place
 * }</pre>
 *
 * <p>Folia: the director decides on the global thread once a second, then every camera change runs on the viewer's
 * own thread; subjects are only read, never written. Moves go through {@link Teleports}.
 *
 * @since 1.763.0
 */
public final class Spectators {

    private static final PerPlugin<Watchers> WATCHERS = new PerPlugin<>(Watchers::new, Watchers::close);

    private Spectators() {
    }

    /** How a viewer watches their subject. */
    public enum Mode {
        /** Through the subject's eyes (the vanilla spectator camera). */
        FIRST_PERSON,
        /** A free camera a few blocks behind and above the subject, put back only when it drifts too far. */
        THIRD_PERSON,
        /** No following: the viewer flies on their own. */
        FREE
    }

    /** The watchers of {@code plugin}, made on first call. */
    public static @NotNull Watchers of(@NotNull Plugin plugin) {
        return WATCHERS.get(plugin);
    }

    /** Lets go of the plugin's watchers. The library does it when the plugin is disabled. */
    public static void release(@NotNull Plugin plugin) {
        WATCHERS.release(plugin);
    }

    /** A plugin's spectators. */
    public static final class Watchers implements Listener {

        private static final double BEHIND = 4, ABOVE = 2, DRIFT = 6, FAR = 48;
        private static final long STUCK_MOVE = 5_000;

        private static final class Viewer {
            volatile Supplier<List<UUID>> subjects;
            volatile Mode mode = Mode.FIRST_PERSON;
            volatile boolean auto;
            volatile @Nullable UUID subject;
            volatile long heldSince;
            /** When a move started, 0 when none is running. */
            volatile long moving;

            Viewer(Supplier<List<UUID>> subjects) {
                this.subjects = subjects;
            }
        }

        private final Plugin plugin;
        private final TaskScheduler tasks;
        private final Director director = new Director();
        private final Map<UUID, Viewer> viewers = new ConcurrentHashMap<>();
        private final TaskHandle timer;
        private volatile long hold = 6_000;

        private Watchers(Plugin plugin) {
            this.plugin = plugin;
            this.tasks = Tasks.of(plugin);
            Bukkit.getPluginManager().registerEvents(this, plugin);
            this.timer = tasks.runTimer(20, 20, this::second);
        }

        /** How long the auto-director keeps a subject before cutting to an equal-or-better one. Default 6 s. */
        public @NotNull Watchers hold(@NotNull Duration hold) {
            this.hold = Math.max(0, hold.toMillis());
            return this;
        }

        /**
         * Puts {@code viewer} in spectator mode watching {@code subjects} (read again every second), first person,
         * auto-director off. Calling it again only replaces the subjects.
         */
        public void watch(@NotNull Player viewer, @NotNull Supplier<List<UUID>> subjects) {
            Viewer state = viewers.get(viewer.getUniqueId());
            if (state != null) {
                state.subjects = subjects;
                return;
            }
            state = new Viewer(subjects);
            viewers.put(viewer.getUniqueId(), state);
            Viewer created = state;
            tasks.runAtEntity(viewer, () -> {
                if (viewers.get(viewer.getUniqueId()) != created) return;
                if (viewer.getGameMode() != GameMode.SPECTATOR) viewer.setGameMode(GameMode.SPECTATOR);
                select(created, step(created, 0));
                apply(viewer, created);
            });
        }

        /** Stops following; leaves the game mode and the place to the game. */
        public void unwatch(@NotNull Player viewer) {
            if (viewers.remove(viewer.getUniqueId()) == null) return;
            tasks.runAtEntity(viewer, () -> {
                if (!viewers.containsKey(viewer.getUniqueId()) && viewer.getSpectatorTarget() != null) {
                    viewer.setSpectatorTarget(null);
                }
            });
        }

        /** The next subject in the game's order. */
        public void next(@NotNull Player viewer) {
            stepTo(viewer, 1);
        }

        /** The previous subject in the game's order. */
        public void previous(@NotNull Player viewer) {
            stepTo(viewer, -1);
        }

        /** Watches a given subject; it must be one of the viewer's subjects, or the next second moves on. */
        public void follow(@NotNull Player viewer, @NotNull UUID subject) {
            Viewer state = viewers.get(viewer.getUniqueId());
            if (state == null) return;
            select(state, subject);
            tasks.runAtEntity(viewer, () -> apply(viewer, state));
        }

        public void mode(@NotNull Player viewer, @NotNull Mode mode) {
            Viewer state = viewers.get(viewer.getUniqueId());
            if (state == null) return;
            state.mode = mode;
            tasks.runAtEntity(viewer, () -> apply(viewer, state));
        }

        /** Turns the auto-director on or off for a viewer. */
        public void auto(@NotNull Player viewer, boolean on) {
            Viewer state = viewers.get(viewer.getUniqueId());
            if (state != null) state.auto = on;
        }

        /** Reports a moment worth watching: {@code score} (a fight 50, a dragon fight 80) for {@code ttl}. */
        public void moment(@NotNull UUID subject, int score, @NotNull Duration ttl) {
            long now = System.currentTimeMillis();
            director.report(subject, score, now + ttl.toMillis(), now);
        }

        public @NotNull Set<UUID> viewers() {
            return Set.copyOf(viewers.keySet());
        }

        public @NotNull Optional<UUID> watching(@NotNull UUID viewer) {
            Viewer state = viewers.get(viewer);
            return state == null ? Optional.empty() : Optional.ofNullable(state.subject);
        }

        public boolean isWatching(@NotNull UUID viewer) {
            return viewers.containsKey(viewer);
        }

        public @NotNull Optional<Mode> mode(@NotNull UUID viewer) {
            Viewer state = viewers.get(viewer);
            return state == null ? Optional.empty() : Optional.of(state.mode);
        }

        public boolean isAuto(@NotNull UUID viewer) {
            Viewer state = viewers.get(viewer);
            return state != null && state.auto;
        }

        // ---------------------------------------------------------------------------------------------- choosing

        private void stepTo(Player viewer, int direction) {
            Viewer state = viewers.get(viewer.getUniqueId());
            if (state == null) return;
            select(state, step(state, direction));
            tasks.runAtEntity(viewer, () -> apply(viewer, state));
        }

        private static void select(Viewer state, @Nullable UUID subject) {
            if (subject != null && subject.equals(state.subject)) return;
            state.subject = subject;
            state.heldSince = System.currentTimeMillis();
        }

        /** Subjects online and alive, in the game's order. */
        private static List<UUID> watchable(Viewer state) {
            List<UUID> out = new ArrayList<>();
            for (UUID uuid : state.subjects.get()) {
                Player player = Bukkit.getPlayer(uuid);
                if (player != null && !player.isDead()) out.add(uuid);
            }
            return out;
        }

        /**
         * {@code direction} 0 keeps the current subject while it can be watched; otherwise the one after (or before)
         * it in the game's order. A subject that went away is replaced by the one after its old place.
         */
        private static @Nullable UUID step(Viewer state, int direction) {
            List<UUID> all = state.subjects.get();
            List<UUID> ok = watchable(state);
            if (ok.isEmpty()) return null;
            UUID current = state.subject;
            int at = current == null ? -1 : ok.indexOf(current);
            if (at >= 0) return ok.get(Math.floorMod(at + direction, ok.size()));
            int raw = current == null ? -1 : all.indexOf(current);
            for (int i = 1; raw >= 0 && i <= all.size(); i++) {
                UUID candidate = all.get((raw + i) % all.size());
                if (ok.contains(candidate)) return candidate;
            }
            return ok.get(0);
        }

        private void second() {
            long now = System.currentTimeMillis();
            director.purge(now);
            for (Map.Entry<UUID, Viewer> entry : viewers.entrySet()) {
                Player viewer = Bukkit.getPlayer(entry.getKey());
                if (viewer == null) continue;
                Viewer state = entry.getValue();
                UUID chosen = state.auto
                        ? director.choose(state.subject, now - state.heldSince, watchable(state), hold, now)
                        : step(state, 0);
                select(state, chosen);
                tasks.runAtEntity(viewer, () -> apply(viewer, state));
            }
        }

        // ---------------------------------------------------------------------------------------------- the camera

        /** On the viewer's thread: puts their camera where their state says. */
        private void apply(Player viewer, Viewer state) {
            if (viewers.get(viewer.getUniqueId()) != state || !viewer.isOnline()) return;
            if (viewer.getGameMode() != GameMode.SPECTATOR) viewer.setGameMode(GameMode.SPECTATOR);
            UUID subject = state.subject;
            Player target = subject == null ? null : Bukkit.getPlayer(subject);
            if (state.mode == Mode.FREE || target == null || target.isDead()) {
                if (viewer.getSpectatorTarget() != null) viewer.setSpectatorTarget(null);
                return;
            }
            if (state.moving != 0 && System.currentTimeMillis() - state.moving < STUCK_MOVE) return;
            // A snapshot read of another entity's position: tolerated off its thread, never written.
            Location at = target.getLocation();
            boolean sameWorld = at.getWorld().equals(viewer.getWorld());
            if (state.mode == Mode.FIRST_PERSON) {
                if (sameWorld && viewer.getLocation().distanceSquared(at) <= FAR * FAR) {
                    if (viewer.getSpectatorTarget() != target) viewer.setSpectatorTarget(target);
                } else {
                    move(viewer, state, at);
                }
                return;
            }
            if (viewer.getSpectatorTarget() != null) viewer.setSpectatorTarget(null);
            Location spot = behind(target);
            if (!sameWorld || viewer.getLocation().distanceSquared(spot) > DRIFT * DRIFT) move(viewer, state, spot);
        }

        /** Moves the viewer through the teleport module, then applies the camera again on their thread. */
        private void move(Player viewer, Viewer state, Location to) {
            if (viewer.getSpectatorTarget() != null) viewer.setSpectatorTarget(null);
            state.moving = System.currentTimeMillis();
            Teleports.of(plugin).to(viewer, to).warmup(0).start().future().whenComplete((result, failure) -> {
                state.moving = 0;
                // Two ticks so the client has the subject loaded before the camera rides it.
                tasks.runAtEntityLater(viewer, 2, () -> apply(viewer, state));
            });
        }

        private static Location behind(Player target) {
            Location eye = target.getEyeLocation();
            Vector back = eye.getDirection().setY(0);
            if (back.lengthSquared() < 1.0E-4) back = new Vector(0, 0, 1);
            Location spot = eye.clone().add(back.normalize().multiply(-BEHIND)).add(0, ABOVE, 0);
            spot.setDirection(eye.toVector().subtract(spot.toVector()));
            return spot;
        }

        // ---------------------------------------------------------------------------------------------- events

        /**
         * Shift is how vanilla leaves the spectator camera. A first-person viewer keeps riding their subject: the
         * exit is refused while they sneak and the subject is alive. Death, logout and our own changes still go
         * through (they do not come with a sneak), and the second's check puts the camera back if anything slipped.
         */
        @EventHandler(ignoreCancelled = true)
        public void onStopSpectating(PlayerStopSpectatingEntityEvent event) {
            Player viewer = event.getPlayer();
            Viewer state = viewers.get(viewer.getUniqueId());
            if (state == null || state.mode != Mode.FIRST_PERSON || !viewer.isSneaking()) return;
            Entity target = event.getSpectatorTarget();
            if (target.isValid() && target.getUniqueId().equals(state.subject)) event.setCancelled(true);
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            viewers.remove(event.getPlayer().getUniqueId());
            director.forget(event.getPlayer().getUniqueId());
        }

        private void close() {
            timer.cancel();
            HandlerList.unregisterAll(this);
            viewers.clear();
        }
    }
}
