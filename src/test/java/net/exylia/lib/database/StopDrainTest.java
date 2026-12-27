package net.exylia.lib.database;

import net.exylia.lib.FakeServer;
import net.exylia.lib.database.internal.DatabaseRuntime;
import net.exylia.lib.database.internal.SqlSettings;
import net.exylia.lib.database.internal.Storage;
import net.exylia.lib.task.Tasks;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A stop neither hangs nor loses a write already handed over, whoever else is still writing. */
class StopDrainTest {

    private static final AtomicInteger DATABASE = new AtomicInteger();

    @Table("stop_rows")
    record Row(@Id String id, @Column int value) {
    }

    private Plugin library;
    private Map<String, SqlSettings> settings;
    private Repository<Row> first;
    private Repository<Row> second;
    private boolean stuck;

    @BeforeEach
    void open() throws Exception {
        FakeServer.install();
        FakeServer.reset();
        FakeServer.runAsyncForReal();
        library = FakeServer.newPlugin("ExyliaLib");
        int number = DATABASE.incrementAndGet();
        settings = Map.of("First", SqlSettings.memory("h2", "stop_a" + number),
                "Second", SqlSettings.memory("h2", "stop_b" + number));
        Databases.installForTests(library, settings);
        first = Databases.of(FakeServer.newPlugin("First")).repository(Row.class);
        second = Databases.of(FakeServer.newPlugin("Second")).repository(Row.class);
        first.save(new Row("a", 0)).get(10, TimeUnit.SECONDS);
        second.save(new Row("a", 0)).get(10, TimeUnit.SECONDS);
    }

    @AfterEach
    void close() {
        if (stuck) return; // A deadlocked target cannot be closed either.
        Databases.releaseAll();
        Tasks.releaseAll();
        FakeServer.reset();
    }

    /** What a new run of the server finds. */
    private int stored(String plugin, String id) throws Exception {
        FakeServer.reset();
        FakeServer.runAsyncForReal();
        Databases.installForTests(library, settings);
        return Databases.of(FakeServer.newPlugin(plugin)).repository(Row.class).find(id)
                .get(10, TimeUnit.SECONDS).map(Row::value).orElse(-1);
    }

    @Test
    @DisplayName("two plugins writing during the stop never wait for each other's database")
    void twoTargetsDoNotDeadlock() throws Exception {
        ticksOnly();
        CountDownLatch oneRuns = new CountDownLatch(1);
        // Queued before the stop, so whoever writes next may be the one to run them.
        second.save(new Row("s", 1)).thenRun(() -> {
            oneRuns.countDown();
            java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(700));
            second.save(new Row("t", 1));
        });
        first.save(new Row("s", 1));
        FakeServer.setStopping(true);

        Thread one = daemon(() -> first.save(new Row("a", 1)));
        assertTrue(oneRuns.await(5, TimeUnit.SECONDS));
        Thread two = daemon(() -> second.save(new Row("a", 1)));
        one.join(8_000);
        two.join(8_000);
        stuck = one.isAlive() || two.isAlive();
        if (stuck) {
            System.out.println("deadlocked: " + java.util.Arrays.toString(
                    java.lang.management.ManagementFactory.getThreadMXBean().findDeadlockedThreads()));
        }
        assertEquals(false, stuck, "the stop hangs");
    }

    @Table("stop_other")
    record Other(@Id String id, @Column int value) {
    }

    @Test
    @DisplayName("a table prepared during the stop runs nobody's callbacks while others wait to use it")
    void preparingATableLocksNobodyOut() throws Exception {
        Databases.releaseAll();
        Databases.installForTests(library, settings);
        PluginDatabase database = Databases.of(FakeServer.newPlugin("First"));
        Repository<Row> rows = database.repository(Row.class);
        Repository<Other> others = database.repository(Other.class);
        FakeServer.setStopping(true);

        // Opens the database on its own thread, and with it whatever waits for that.
        Thread opening = daemon(() -> rows.find("a"));
        while (opening.isAlive() && java.util.Arrays.stream(opening.getStackTrace())
                .noneMatch(frame -> frame.getClassName().endsWith("SqlBackend"))) {
            Thread.onSpinWait();
        }
        AtomicBoolean answered = new AtomicBoolean();
        CompletableFuture<Void> callback = others.find("a").thenRun(() -> {
            Thread elsewhere = daemon(() -> rows.find("a"));
            try {
                elsewhere.join(4_000);
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
            }
            answered.set(!elsewhere.isAlive());
        });
        callback.get(10, TimeUnit.SECONDS);
        assertTrue(answered.get(), "the table is locked while a callback runs");
    }

    @Test
    @DisplayName("a write stuck on its row, with a filtered delete behind it, costs no other row its save")
    void aStuckWriteCostsNobodyElse() throws Exception {
        Properties sa = new Properties();
        sa.setProperty("user", "sa");
        sa.setProperty("password", "");
        String name = "stop_stuck" + DATABASE.incrementAndGet();
        settings = Map.of("First", SqlSettings.memory("h2", name).property("LOCK_TIMEOUT", "60000"));
        Databases.releaseAll();
        Databases.installForTests(library, settings);
        first = Databases.of(FakeServer.newPlugin("First")).repository(Row.class);
        first.save(new Row("a", 0)).get(10, TimeUnit.SECONDS);
        try (Connection holder = new org.h2.Driver().connect("jdbc:h2:mem:" + name, sa);
             Statement sql = holder.createStatement()) {
            holder.setAutoCommit(false);
            sql.execute("UPDATE \"stop_rows\" SET \"value\" = 99 WHERE \"id\" = 'a'");
            first.save(new Row("a", 1));
            Thread.sleep(200);
            first.where("value", -5).delete();
            first.save(new Row("live", 7)).get(5, TimeUnit.SECONDS);
            Thread.sleep(200);
            FakeServer.setStopping(true);
            Thread leaving = daemon(() -> {
                for (int i = 0; i < 50; i++) first.save(new Row("p" + i, 7));
            });
            leaving.join(5_000);
            Databases.releaseAll();
            try (ResultSet found = sql.executeQuery("SELECT COUNT(*) FROM \"stop_rows\" WHERE \"value\" = 7")) {
                found.next();
                assertEquals(51, found.getInt(1));
            }
            holder.rollback();
        }
    }

    @Test
    @DisplayName("the callback of a row's newest save may wait for the one before it during a stop")
    void aCallbackMayWaitForTheSaveBefore() throws Exception {
        ticksOnly();
        CompletableFuture<Void> older = first.save(new Row("a", 1));
        CompletableFuture<Void> newer = first.save(new Row("a", 2)).thenRun(older::join);
        FakeServer.setStopping(true);
        DatabaseRuntime.runStranded();
        newer.get(5, TimeUnit.SECONDS);
        assertEquals(2, stored("First", "a"));
    }

    @Test
    @DisplayName("work queued before the stop never runs on the thread that asks for something else")
    void strandedWorkLeavesTheCallerAlone() throws Exception {
        ticksOnly();
        AtomicReference<Thread> ran = new AtomicReference<>();
        CompletableFuture<Void> queued = second.save(new Row("a", 1)).thenRun(() -> ran.set(Thread.currentThread()));
        FakeServer.setStopping(true);
        first.save(new Row("a", 1));
        queued.get(5, TimeUnit.SECONDS);
        assertNotSame(Thread.currentThread(), ran.get());
    }

    @Test
    @DisplayName("a write queued on the last tick is stored although nobody writes during the stop")
    void lastTickWriteAtStop() throws Exception {
        ticksOnly();
        first.save(new Row("a", 7));
        FakeServer.setStopping(true);
        FakeServer.disable(library);
        Databases.releaseAll();
        assertEquals(7, stored("First", "a"));
    }

    @Test
    @DisplayName("a save from onDisable survives /reload, where the library stops before the next tick")
    void saveBeforeReload() throws Exception {
        ticksOnly();
        first.save(new Row("a", 8));
        FakeServer.disable(library);
        Databases.releaseAll();
        Tasks.releaseAll();
        assertEquals(8, stored("First", "a"));
    }

    @Test
    @DisplayName("a last-tick write can be waited for from onDisable")
    void lastTickWriteCanBeJoined() throws Exception {
        ticksOnly();
        CompletableFuture<Void> write = first.save(new Row("a", 9));
        FakeServer.setStopping(true);
        DatabaseRuntime.runStranded(); // ExyliaLib, on PluginDisableEvent
        write.get(5, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("the last save of a row lands although the one before it is still running when the plugin goes")
    void saveBehindRunningOne() throws Exception {
        // Holds the row's order: the next save waits for this one to finish.
        CompletableFuture<Void> before = first.save(new Row("a", 1));
        before.get(10, TimeUnit.SECONDS);
        ticksOnly();
        first.save(new Row("a", 2));
        CompletableFuture<Void> last = first.save(new Row("a", 3));
        Databases.release("First");
        FakeServer.tick(5);
        last.get(5, TimeUnit.SECONDS);
        assertEquals(3, stored("First", "a"));
    }

    @Test
    @DisplayName("a chain of saves started by a plugin's disable is finished after its release, the server still up")
    void chainAfterRelease() throws Exception {
        for (int round = 1; round <= 20; round++) {
            Repository<Row> rows = Databases.of(FakeServer.newPlugin("First")).repository(Row.class);
            int value = round;
            CompletableFuture<Void> chain = rows.find("a")
                    .thenCompose(found -> rows.save(new Row("a", value)))
                    .thenComposeAsync(done -> rows.save(new Row("b", value)),
                            CompletableFuture.delayedExecutor(20, TimeUnit.MILLISECONDS))
                    .thenCompose(done -> rows.save(new Row("c", value)));
            Databases.release("First");
            chain.get(10, TimeUnit.SECONDS);
        }
        for (String id : List.of("a", "b", "c")) assertEquals(20, stored("First", id));
    }

    @Test
    @DisplayName("a released database closes once idle, and one asked for again first stays open")
    void closesOnceSettled(@TempDir Path folder) throws Exception {
        Path file = fileDatabase(folder);
        ticksOnly();
        Databases.release("First");
        FakeServer.tick(10);
        Repository<Row> again = Databases.of(FakeServer.newPlugin("First")).repository(Row.class);
        CompletableFuture<Void> write = again.save(new Row("a", 5));
        FakeServer.tick(60);
        write.get(5, TimeUnit.SECONDS);
        assertTrue(open(file), "closed under a plugin that uses it");

        Databases.release("First");
        assertTrue(open(file));
        for (int turn = 0; turn < 100 && open(file); turn++) {
            FakeServer.tick(1);
            Thread.sleep(20);
        }
        assertEquals(false, open(file), "never closed");
    }

    @Test
    @DisplayName("nothing is left open when the library's disable returns, an interrupted thread included")
    void closedWhenDisableReturns(@TempDir Path folder) throws Exception {
        Path file = fileDatabase(folder);
        ticksOnly();
        CompletableFuture<Void> last = first.save(new Row("a", 1)).thenCompose(done -> first.save(new Row("a", 2)));
        FakeServer.setStopping(true);
        Thread.currentThread().interrupt();
        Databases.releaseAll();
        assertTrue(Thread.interrupted(), "the interrupt was swallowed");
        assertEquals(false, open(file));
        assertTrue(last.isDone() && !last.isCompletedExceptionally());
        assertEquals(2, stored("First", "a"));
    }

    /** {@link #first} on a file of its own; {@link #second} is gone. */
    private Path fileDatabase(Path folder) throws Exception {
        settings = Map.of("First", SqlSettings.file("h2", folder.resolve("rows")));
        Databases.releaseAll();
        Databases.installForTests(library, settings);
        first = Databases.of(FakeServer.newPlugin("First")).repository(Row.class);
        first.save(new Row("a", 0)).get(10, TimeUnit.SECONDS);
        return folder.resolve("rows.mv.db");
    }

    /** Whether H2 still holds the file: this JVM cannot lock what it has already locked. */
    private static boolean open(Path file) throws Exception {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE);
             FileLock lock = channel.tryLock()) {
            return lock == null;
        } catch (OverlappingFileLockException held) {
            return true;
        }
    }

    @Test
    @DisplayName("an operation that never ends holds the stop for ten seconds, not for good")
    void waitIsBounded() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        CountDownLatch entered = new CountDownLatch(1);
        ticksOnly();
        first.save(new Row("a", 1)).thenRun(() -> {
            entered.countDown();
            try {
                never.await();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        FakeServer.setStopping(true);
        DatabaseRuntime.runStranded();
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        long from = System.nanoTime();
        Databases.releaseAll();
        long took = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - from);
        never.countDown();
        assertTrue(took >= 9 && took <= 15, "took " + took + "s");
    }

    @Test
    @DisplayName("under load, every write answered as stored is stored, and each row keeps its newest")
    void nothingAcceptedIsLost() throws Exception {
        int rows = 8;
        AtomicBoolean stop = new AtomicBoolean();
        List<List<CompletableFuture<Void>>> written = new ArrayList<>();
        List<Thread> writers = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            List<CompletableFuture<Void>> mine = new ArrayList<>();
            written.add(mine);
            Repository<Row> target = row % 2 == 0 ? first : second;
            String id = "w" + row;
            writers.add(daemon(() -> {
                for (int value = 1; !stop.get(); value++) {
                    mine.add(target.save(new Row(id, value)));
                    if (value % 20 == 0) java.util.concurrent.locks.LockSupport.parkNanos(200_000L);
                }
            }));
        }
        Thread.sleep(400);
        ticksOnly();
        Thread.sleep(50);
        FakeServer.setStopping(true);
        Thread.sleep(150);
        stop.set(true);
        for (Thread writer : writers) {
            writer.join(10_000);
            stuck |= writer.isAlive();
        }
        assertEquals(false, stuck, "a writer hangs");
        FakeServer.disable(library);
        Databases.releaseAll();
        List<Integer> newest = new ArrayList<>();
        for (List<CompletableFuture<Void>> mine : written) {
            for (CompletableFuture<Void> write : mine) assertTrue(write.isDone() && !write.isCompletedExceptionally());
            newest.add(mine.size());
        }
        List<Integer> found = new ArrayList<>();
        for (int row = 0; row < rows; row++) found.add(stored(row % 2 == 0 ? "First" : "Second", "w" + row));
        assertEquals(newest, found);
    }

    @Test
    @DisplayName("a server database whose close never returns holds the stop for ten seconds, not for good")
    void stuckCloseIsBounded() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        // MariaDB's driver does this on a dead network; no file behind the settings counts as a server.
        Storage stuckOnClose = (Storage) Proxy.newProxyInstance(Storage.class.getClassLoader(),
                new Class<?>[]{Storage.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("close")) never.await();
                    return null;
                });
        Field targets = DatabaseRuntime.class.getDeclaredField("targets");
        targets.setAccessible(true);
        List<Storage> real = new ArrayList<>();
        for (Object target : ((Map<?, ?>) targets.get(null)).values()) {
            Field storage = target.getClass().getDeclaredField("storage");
            storage.setAccessible(true);
            real.add((Storage) ((CompletableFuture<?>) storage.get(target)).join());
            storage.set(target, CompletableFuture.completedFuture(stuckOnClose));
            break;
        }
        FakeServer.setStopping(true);
        AtomicBoolean kept = new AtomicBoolean();
        long start = System.nanoTime();
        Thread stop = daemon(() -> {
            Databases.releaseAll();
            kept.set(Thread.currentThread().isInterrupted());
        });
        Thread.sleep(3_000);
        stop.interrupt();
        stop.join(20_000);
        long waited = (System.nanoTime() - start) / 1_000_000L;
        boolean hung = stop.isAlive();
        never.countDown();
        stop.join(10_000);
        real.forEach(Storage::close);
        assertEquals(false, hung, "the stop hangs");
        assertTrue(waited >= 9_000, "an interrupt cut the wait: " + waited + " ms");
        assertTrue(kept.get(), "the interrupt was lost");
        assertTrue(FakeServer.consoleMessages().stream().anyMatch(line -> line.contains("did not close")),
                "nothing was logged");
    }

    /** Paper's scheduler from here on. Waits out the drain of the last save, which would still pick new work up. */
    private static void ticksOnly() throws InterruptedException {
        Thread.sleep(100);
        FakeServer.runAsyncOnTicks();
    }

    private static Thread daemon(Runnable work) {
        Thread thread = new Thread(work, "stop-writer");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }
}
