package net.exylia.lib.database;

import net.exylia.lib.FakeServer;
import net.exylia.lib.database.internal.LockRow;
import net.exylia.lib.database.internal.SqlSettings;
import net.exylia.lib.task.Tasks;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Two {@link PlayerSessions} on one database stand for two servers sharing a player's rows. */
class PlayerSessionsTest {

    private static final AtomicInteger DATABASE = new AtomicInteger();
    private static final UUID PLAYER = UUID.randomUUID();

    private Plugin plugin;

    @BeforeAll
    static void install() {
        FakeServer.install();
    }

    @BeforeEach
    void open() {
        FakeServer.reset();
        FakeServer.runAsyncForReal();
        plugin = FakeServer.newPlugin("Gens");
        Databases.installForTests(plugin, SqlSettings.memory("h2", "sessions" + DATABASE.incrementAndGet()));
    }

    @AfterEach
    void close() {
        Databases.releaseAll();
        Tasks.releaseAll();
        FakeServer.reset();
    }

    private static <T> T await(CompletableFuture<T> future) {
        try {
            return future.get(30, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private PlayerSessions server(Duration wait) {
        PlayerSessions sessions = PlayerSessions.of(Databases.of(plugin), "players").waitAtMost(wait);
        sessions.delayForTests((millis, task) ->
                CompletableFuture.delayedExecutor(millis, TimeUnit.MILLISECONDS).execute(task));
        return sessions;
    }

    @Test
    @DisplayName("the next server reads only after the previous server's quit write landed")
    void switchWaitsForQuitWrite() {
        PlayerSessions first = server(Duration.ofSeconds(10));
        PlayerSessions second = server(Duration.ofSeconds(10));
        assertTrue(await(first.begin(PLAYER, () -> CompletableFuture.completedFuture(null))));
        assertTrue(first.holds(PLAYER));

        CompletableFuture<Void> quitWrite = new CompletableFuture<>();
        first.end(PLAYER, quitWrite);
        AtomicBoolean written = new AtomicBoolean();
        AtomicBoolean readBeforeWrite = new AtomicBoolean();
        CompletableFuture<Boolean> join = second.begin(PLAYER, () -> {
            readBeforeWrite.set(!written.get());
            return CompletableFuture.completedFuture(null);
        });

        await(CompletableFuture.runAsync(() -> { }, CompletableFuture.delayedExecutor(600, TimeUnit.MILLISECONDS)));
        assertFalse(join.isDone(), "still waiting for the quit write");
        written.set(true);
        quitWrite.complete(null);

        assertTrue(await(join));
        assertFalse(readBeforeWrite.get(), "read after the write");
        assertTrue(second.holds(PLAYER));
        assertFalse(first.holds(PLAYER));
        second.endAll();
    }

    @Test
    @DisplayName("a lease another server keeps for the whole wait loads nothing")
    void busyLeaseLoadsNothing() {
        Repository<LockRow> rows = Databases.of(plugin).repository(LockRow.class);
        await(rows.save(new LockRow("players:" + PLAYER, "live-server", System.currentTimeMillis() + 60_000, 3)));
        AtomicBoolean loaded = new AtomicBoolean();

        boolean ready = await(server(Duration.ofMillis(500)).begin(PLAYER, () -> {
            loaded.set(true);
            return CompletableFuture.completedFuture(null);
        }));

        assertFalse(ready);
        assertFalse(loaded.get());
    }

    @Test
    @DisplayName("a failed load answers false and the quit still gives the lease back")
    void failedLoadReleases() {
        PlayerSessions first = server(Duration.ofSeconds(10));
        PlayerSessions second = server(Duration.ofMillis(500));
        assertFalse(await(first.begin(PLAYER, () -> CompletableFuture.failedFuture(new IllegalStateException("down")))));
        first.end(PLAYER, CompletableFuture.completedFuture(null));

        assertTrue(await(second.begin(PLAYER, () -> CompletableFuture.completedFuture(null))));
        second.endAll();
    }
}
