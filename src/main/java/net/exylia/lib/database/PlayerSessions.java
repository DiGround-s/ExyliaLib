package net.exylia.lib.database;

import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * One server at a time holds a player's rows: a cross-server lease per player ({@link RowLocks#holdRenewing}),
 * taken before their join reads and given back once their quit write landed. A player switching servers is then
 * read by the next server only after the previous one's last write, and a quick rejoin here waits for this
 * server's own quit write the same way. A crashed server's lease runs out on its own.
 *
 * <pre>{@code
 * sessions = PlayerSessions.of(database, "prison-players")
 *         .onLost(id -> Tasks.of(plugin).runForEntity(...kick...));   // another server took over
 *
 * // AsyncPlayerPreLoginEvent (blocks that thread, never a game thread)
 * if (!sessions.begin(id, () -> players.load(id)).join()) event.disallow(...);
 *
 * // PlayerQuitEvent
 * sessions.end(id, players.save(id));          // released once the save completes
 *
 * // before every write of a player's rows
 * if (!sessions.holds(id)) return;
 *
 * // onDisable, after the last saves
 * sessions.endAll();
 * }</pre>
 *
 * <p>Lifted from ExyliaGensCore {@code PlayerSessions} and ExyliaJobs {@code Handover} (guide:
 * {@code docs/database.md}, "Player sessions across servers").
 *
 * @since 1.785.0
 */
public final class PlayerSessions {

    private static final Duration RETRY = Duration.ofMillis(250);

    private static final class Session {
        final CompletableFuture<Void> ended = new CompletableFuture<>();
        volatile boolean lost;
    }

    private final RowLocks locks;
    private volatile Consumer<UUID> onLost = id -> { };
    /** The last session begun per player, until its quit. */
    private final Map<UUID, Session> latest = new ConcurrentHashMap<>();
    /** The session holding the lease per player, while it does. */
    private final Map<UUID, Session> held = new ConcurrentHashMap<>();

    private PlayerSessions(RowLocks locks) {
        this.locks = locks;
        lease(Duration.ofSeconds(20));
        waitAtMost(Duration.ofSeconds(30));
    }

    /**
     * The sessions of one plugin's players, with a 20 second lease and joins waiting up to 30 seconds.
     *
     * @param database  the database the players' rows live in (shared by the servers that share those rows)
     * @param namespace unique per kind of player data, such as {@code gens-sessions}
     * @return the sessions
     */
    public static @NotNull PlayerSessions of(@NotNull PluginDatabase database, @NotNull String namespace) {
        return new PlayerSessions(RowLocks.of(database, namespace));
    }

    /**
     * How long a crashed server keeps a player's lease. The lease is renewed every third of it while the
     * player is here, so this is only how long a crash blocks the player's next join.
     */
    public @NotNull PlayerSessions lease(@NotNull Duration lease) {
        locks.lease(lease);
        return this;
    }

    /**
     * How long a join waits for the previous server. Keep it above the {@link #lease}, so a join always outlasts
     * a crashed holder.
     */
    public @NotNull PlayerSessions waitAtMost(@NotNull Duration wait) {
        locks.attempts((int) Math.max(1, wait.toMillis() / RETRY.toMillis()), RETRY);
        return this;
    }

    /**
     * Called with a player whose lease this server lost while they were here (another server took it over after
     * it ran out, or the database stopped answering). From then on {@link #holds} is false: write nothing more
     * for them, and usually kick them. Any thread.
     */
    public @NotNull PlayerSessions onLost(@NotNull Consumer<UUID> onLost) {
        this.onLost = Objects.requireNonNull(onLost, "onLost");
        return this;
    }

    /**
     * Takes the player's lease, then runs the load. A second begin for a player whose quit never came ends the
     * first one.
     *
     * @param load reads the player's rows; runs on the database callback thread once the lease is held
     * @return {@code true} once loaded; {@code false} (nothing loaded) when another server kept the lease for the
     *         whole wait, the database was unreachable, the player left first or the load failed
     */
    public @NotNull CompletableFuture<Boolean> begin(@NotNull UUID player,
                                                     @NotNull Supplier<? extends CompletableFuture<?>> load) {
        Session session = new Session();
        Session before = latest.put(player, session);
        if (before != null) before.ended.complete(null);
        CompletableFuture<Boolean> ready = new CompletableFuture<>();
        locks.holdRenewing(player.toString(), lease -> {
            if (session.ended.isDone()) return CompletableFuture.completedFuture(null);
            held.put(player, session);
            lease.lost().thenRun(() -> {
                session.lost = true;
                if (!session.ended.isDone()) onLost.accept(player);
            });
            return load.get().handle((done, failed) -> ready.complete(failed == null)).thenCompose(x -> session.ended);
        }).whenComplete((done, failed) -> {
            held.remove(player, session);
            ready.complete(false);
        });
        return ready;
    }

    /** Whether this server may write the player's rows: it holds their lease and has not lost it. */
    public boolean holds(@NotNull UUID player) {
        Session session = held.get(player);
        return session != null && !session.lost;
    }

    /**
     * The player left: their lease is given back once {@code written} (their quit write) completes, failed or not.
     * Pass a completed future when nothing is written.
     */
    public void end(@NotNull UUID player, @NotNull CompletableFuture<?> written) {
        Session session = latest.remove(player);
        if (session != null) written.whenComplete((done, failed) -> session.ended.complete(null));
    }

    /** Shutdown, after the last writes: gives every lease back so the next server does not wait for it to run out. */
    public void endAll() {
        latest.values().forEach(session -> session.ended.complete(null));
        latest.clear();
    }

    /** Test seam: the retry wait in real time. */
    void delayForTests(@NotNull RowLocks.Delay delay) {
        locks.delayForTests(delay);
    }
}
