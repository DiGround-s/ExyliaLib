package net.exylia.lib.database.internal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.logging.Level;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A torn last write is rolled back at startup and the rows before it come back. */
class H2GuardTest {

    @Test
    void repairsATornNewestChunk(@TempDir Path dir) throws Exception {
        Path base = dir.resolve("h2");
        SqlSettings settings = SqlSettings.file("h2", base);
        try (Connection connection = connect(base); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE players (id INT PRIMARY KEY, name VARCHAR(64))");
            for (int batch = 0; batch < 3; batch++) {
                for (int row = 0; row < 200; row++) {
                    int id = batch * 200 + row;
                    statement.execute("INSERT INTO players VALUES (" + id + ", 'player-" + id + "')");
                }
                // One chunk per batch.
                statement.execute("CHECKPOINT");
            }
        }

        // The body of the newest chunk lost, header and footer left intact: what a crash mid-flush leaves.
        // Not random bytes: some read as a text of gigabytes, and out of memory is not damage (next test).
        Path file = dir.resolve("h2.mv.db");
        long[] newest = H2Guard.chunks(file).get(0);
        try (RandomAccessFile raw = new RandomAccessFile(file.toFile(), "rw")) {
            byte[] garbage = new byte[(int) (newest[2] * 4096 - 512 - 256)];
            Arrays.fill(garbage, (byte) 0xFF);
            raw.seek(newest[1] * 4096 + 512);
            raw.write(garbage);
        }
        assertTrue(H2Guard.isCorruption(H2Guard.check(base, settings)), "the damage must be detected");

        List<String> log = new ArrayList<>();
        H2Guard.prepare(settings, (Level level, String message) -> log.add(message));

        assertNull(H2Guard.check(base, settings), "the repaired file reads in full");
        try (Connection connection = connect(base); Statement statement = connection.createStatement();
             ResultSet count = statement.executeQuery("SELECT COUNT(*) FROM players WHERE id < 400")) {
            count.next();
            assertEquals(400, count.getInt(1), "the rows written before the torn chunk are back");
        }
        assertTrue(log.get(log.size() - 1).contains("rolling back"), String.join("\n", log));
        try (var kept = Files.list(dir.resolve("corrupted"))) {
            assertNotNull(kept.findFirst().orElse(null), "the damaged file is kept");
        }
    }

    /** H2 runs out of memory on this file: a full heap does the same to a healthy one, so it must stay as it is. */
    @Test
    void runningOutOfMemoryIsNotDamage(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("h2.mv.db");
        try (var packed = getClass().getResourceAsStream("/h2/torn-chunk-out-of-memory.mv.db.gz");
             var bytes = new java.util.zip.GZIPInputStream(packed)) {
            Files.copy(bytes, file);
        }
        byte[] before = Files.readAllBytes(file);
        // A heap of 256 MB for certain, whatever this JVM has.
        Process check = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx256m", "-cp", System.getProperty("java.class.path"), Check.class.getName(),
                dir.resolve("h2").toString()).redirectErrorStream(true).start();
        String said = new String(check.getInputStream().readAllBytes());
        assertEquals(0, check.waitFor(), said);

        assertTrue(said.contains("could not be checked: the server ran out of memory"), said);
        byte[] after = Files.readAllBytes(file);
        // The first two blocks are the header, whose clean mark goes either way.
        assertArrayEquals(Arrays.copyOfRange(before, 8192, before.length),
                Arrays.copyOfRange(after, 8192, after.length), "no data was touched");
    }

    /** Runs the start-up check the way a server does, and prints what it logs. */
    public static final class Check {
        public static void main(String[] args) {
            H2Guard.prepare(SqlSettings.file("h2", Path.of(args[0])),
                    (Level level, String message) -> System.out.println(level + " " + message));
        }
    }

    @Test
    void aFileLeftOpenByACrashStaysWritable(@TempDir Path dir) throws Exception {
        // A server killed mid-run leaves a file H2 has to recover, which it cannot do read-only.
        Path base = dir.resolve("h2");
        Process killed = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), Crash.class.getName(), base.toString())
                .inheritIO().start();
        assertEquals(0, killed.waitFor(), "the crashing writer ran");

        H2Guard.prepare(SqlSettings.file("h2", base), (Level level, String message) -> { });

        try (Connection connection = connect(base); Statement statement = connection.createStatement()) {
            // Whatever the crash kept, the pool must be able to write.
            statement.execute("CREATE TABLE IF NOT EXISTS players (id INT PRIMARY KEY)");
            statement.execute("INSERT INTO players VALUES (-1)");
        }
        try (var left = Files.list(dir)) {
            assertTrue(left.noneMatch(path -> path.getFileName().toString().startsWith("check-")),
                    "the copy the check read is gone");
        }
    }

    @Test
    void theChecksLeaveNoDatabaseOpen(@TempDir Path dir) throws Exception {
        // The pool opens every file with DB_CLOSE_DELAY=-1, which H2 stores in the file: its copies carry it too.
        Path base = dir.resolve("h2");
        try (Connection connection = new org.h2.Driver().connect(
                "jdbc:h2:file:" + base + ";DB_CLOSE_DELAY=-1", credentials());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE players (id INT PRIMARY KEY)");
            statement.execute("INSERT INTO players VALUES (1)");
            statement.execute("SHUTDOWN");
        }
        SqlSettings settings = SqlSettings.file("h2", base);

        H2Guard.prepare(settings, (Level level, String message) -> { });
        assertNull(H2Guard.check(base, settings), "the file reads in full");

        // One left open keeps compacting its file, deleted or not, for the rest of the run.
        assertEquals(List.of(), writersUnder(dir), "every database a check opened is closed again");
    }

    /** MVStore background writers still running on a file in this folder; the thread is named after the file. */
    private static List<String> writersUnder(Path dir) throws InterruptedException {
        List<String> open = List.of();
        for (int attempt = 0; attempt < 50; attempt++) {
            open = Thread.getAllStackTraces().keySet().stream()
                    .map(Thread::getName)
                    .filter(name -> name.startsWith("MVStore background writer") && name.contains(dir.toString()))
                    .toList();
            if (open.isEmpty()) {
                break;
            }
            Thread.sleep(100);
        }
        return open;
    }

    /** Writes, then dies without closing anything, the way a killed server does. */
    public static final class Crash {
        public static void main(String[] args) throws Exception {
            Connection connection = connect(Path.of(args[0]));
            Statement statement = connection.createStatement();
            statement.execute("CREATE TABLE players (id INT PRIMARY KEY)");
            for (int id = 0; id < 5000; id++) {
                statement.execute("INSERT INTO players VALUES (" + id + ")");
            }
            Runtime.getRuntime().halt(0);
        }
    }

    private static Connection connect(Path base) throws Exception {
        return new org.h2.Driver().connect("jdbc:h2:file:" + base, credentials());
    }

    private static Properties credentials() {
        Properties credentials = new Properties();
        credentials.setProperty("user", "sa");
        credentials.setProperty("password", "");
        return credentials;
    }
}
