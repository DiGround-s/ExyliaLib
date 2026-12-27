package net.exylia.lib.database.internal;

import net.exylia.lib.database.DatabaseException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Properties;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An embedded file never goes back to an old state over a restart.
 *
 * <p>The fixture is a test database H2 2.2.224 closed with a plain
 * {@code SHUTDOWN}: row 1 holds 1011, and H2 opens it with the 0 it held at
 * the start.
 */
class H2FilesTest {

    private static final int BLOCK = 4096;

    @TempDir
    Path dir;
    Path base;
    Path file;

    @BeforeEach
    void paths() {
        base = dir.resolve("h2");
        file = dir.resolve("h2.mv.db");
    }

    @Test
    @DisplayName("control: H2 on its own opens the fixture with the old value")
    void theFixtureLosesItsDataInPlainH2() throws Exception {
        fixture();
        try (Connection connection = plain()) {
            assertEquals(0, value(connection));
            shutdown(connection);
        }
    }

    @Test
    @DisplayName("a file the old close left behind opens with its newest data")
    void theFirstOpenRecoversTheNewestData() throws Exception {
        fixture();
        SqlSettings settings = SqlSettings.file("h2", base);
        H2Guard.prepare(settings, (level, message) -> { });
        try (SqlBackend backend = SqlBackend.open(settings, "test"); Connection connection = backend.connection()) {
            assertEquals(1011, value(connection));
        }
    }

    @Test
    @DisplayName("a pool opened without the health check recovers it too")
    void theBackendAloneRecoversIt() throws Exception {
        fixture();
        try (SqlBackend backend = SqlBackend.open(SqlSettings.file("h2", base), "test");
             Connection connection = backend.connection()) {
            assertEquals(1011, value(connection));
        }
    }

    @Test
    @DisplayName("a crash while the header is rewritten leaves a readable file")
    void aCrashInTheHeaderWriteIsHarmless() throws Exception {
        fixture();
        byte[] marked = Files.readAllBytes(file);
        assertEquals(H2Files.Mark.REMOVED, H2Files.removeCleanMark(file));
        byte[] unmarked = Files.readAllBytes(file);
        assertArrayEquals(Arrays.copyOfRange(marked, 2 * BLOCK, marked.length),
                Arrays.copyOfRange(unmarked, 2 * BLOCK, unmarked.length), "only the header changes");

        for (int written = 0; written <= 2 * BLOCK; written += 64) {
            // Everything up to the crash is new, the rest is still old.
            byte[] torn = marked.clone();
            System.arraycopy(unmarked, 0, torn, 0, written);
            Path crashed = dir.resolve("torn" + written);
            Files.write(dir.resolve("torn" + written + ".mv.db"), torn);
            H2Files.prepare(SqlSettings.file("h2", crashed));
            try (Connection connection = plain(crashed)) {
                assertEquals(1011, value(connection), "crash after " + written + " bytes");
                shutdown(connection);
            }
        }
    }

    @Test
    @DisplayName("a header it does not know, or a locked file, is left alone")
    void whatItDoesNotKnowIsLeftAlone() throws Exception {
        fixture();
        byte[] original = Files.readAllBytes(file);
        try (FileChannel other = FileChannel.open(file, StandardOpenOption.WRITE); var lock = other.lock()) {
            assertTrue(lock.isValid());
            assertEquals(H2Files.Mark.OPEN_HERE, H2Files.removeCleanMark(file));
        }
        assertArrayEquals(original, Files.readAllBytes(file));

        String[][] changes = {{"format:3", "format:4"}, {"H:2", "H:3"}, {"fletcher:", "fletcher:1"}};
        for (String[] change : changes) {
            byte[] strange = original.clone();
            for (int copy = 0; copy < 2; copy++) {
                String header = new String(original, copy * BLOCK, BLOCK, StandardCharsets.ISO_8859_1)
                        .replace(change[0], change[1]);
                System.arraycopy(header.getBytes(StandardCharsets.ISO_8859_1), 0, strange, copy * BLOCK, BLOCK);
            }
            Files.write(file, strange);
            assertEquals(H2Files.Mark.NONE, H2Files.removeCleanMark(file), change[1]);
            assertArrayEquals(strange, Files.readAllBytes(file), change[1]);
        }
    }

    @Test
    @DisplayName("a file the old process still holds is refused, then opens with its newest data")
    void aFileHeldElsewhereIsTriedAgain() throws Exception {
        fixture();
        SqlSettings settings = SqlSettings.file("h2", base);
        Process old = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), Holder.class.getName(), file.toString()).start();
        try {
            assertEquals('L', old.getInputStream().read(), "the other process has the lock");
            assertThrows(DatabaseException.class, () -> SqlBackend.open(settings, "test").close());
            assertThrows(DatabaseException.class, () -> H2Guard.prepare(settings, (level, message) -> { }));
        } finally {
            old.destroyForcibly().waitFor();
        }
        H2Guard.prepare(settings, (level, message) -> { });
        try (SqlBackend backend = SqlBackend.open(settings, "test"); Connection connection = backend.connection()) {
            assertEquals(1011, value(connection));
        }
    }

    @Test
    @DisplayName("the retry after a failed open checks the header again: H2 closed the file its own way")
    void aFailedOpenIsCheckedAgain() throws Exception {
        SqlSettings settings = SqlSettings.file("h2", base);
        try (SqlBackend backend = SqlBackend.open(settings, "test")) {
            write(backend, 1);
        }
        assertThrows(IllegalStateException.class,
                () -> SqlBackend.open(settings.property("NO_SUCH_SETTING", "1"), "broken").close());
        // Stands for what H2 leaves when an open fails halfway.
        fixture();
        try (SqlBackend backend = SqlBackend.open(settings, "test"); Connection connection = backend.connection()) {
            assertEquals(1011, value(connection));
        }
    }

    /** The old server, still closing. */
    public static final class Holder {
        public static void main(String[] args) throws Exception {
            try (FileChannel channel = FileChannel.open(Path.of(args[0]), StandardOpenOption.WRITE);
                 var lock = channel.lock()) {
                System.out.print(lock.isValid() ? "L" : "?");
                System.out.flush();
                Thread.sleep(60_000L);
            }
        }
    }

    @Test
    @DisplayName("closing saves the last write, writes no clean mark, and keeps the caller's interrupt")
    void closingSavesWithoutTheMark() throws Exception {
        SqlSettings settings = SqlSettings.file("h2", base);
        for (int run = 1; run <= 3; run++) {
            SqlBackend backend = SqlBackend.open(settings, "test");
            write(backend, run);
            Thread.currentThread().interrupt();
            backend.close();
            assertTrue(Thread.interrupted(), "the interrupt is still there");
            assertFalse(marked(), "H2 must never close this file itself");
            assertEquals(run, valueInCopy());
        }
        assertFalse(Files.exists(dir.resolve("h2.trace.db")), "nothing for H2 to complain about");
    }

    @Test
    @DisplayName("the database stays open while another pool of the same file is")
    void theLastPoolClosesTheFile() throws Exception {
        Files.createDirectories(dir.resolve("sub"));
        SqlBackend one = SqlBackend.open(SqlSettings.file("h2", base), "one");
        SqlBackend two = SqlBackend.open(SqlSettings.file("h2", dir.resolve("sub/../h2")).poolSize(2), "two");
        write(one, 1);
        one.close();
        one.close();
        write(two, 2);
        try (Connection connection = two.connection()) {
            assertEquals(2, value(connection));
        }
        two.close();
        assertEquals(2, valueInCopy());
        // Forgotten by H2: the file can be locked, moved or deleted.
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE); var lock = channel.tryLock()) {
            assertTrue(lock.isValid());
        }
    }

    @Test
    @DisplayName("a file shared between processes closes the same way")
    void autoServerClosesWithoutTheMark() throws Exception {
        SqlBackend backend = SqlBackend.open(SqlSettings.file("h2", base).property("AUTO_SERVER", "TRUE"), "test");
        write(backend, 5);
        backend.close();
        assertFalse(marked());
        assertEquals(5, valueInCopy());
    }

    @Test
    @DisplayName("a pool that fails to open does not count as a user of the file")
    void aFailedOpenIsNotCounted() throws Exception {
        SqlSettings settings = SqlSettings.file("h2", base);
        SqlBackend backend = SqlBackend.open(settings, "test");
        write(backend, 1);
        try {
            SqlBackend.open(settings.property("NO_SUCH_SETTING", "1"), "broken").close();
            throw new AssertionError("H2 accepts unknown settings now");
        } catch (IllegalStateException refused) {
            // As expected.
        }
        backend.close();
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE); var lock = channel.tryLock()) {
            assertTrue(lock.isValid(), "the last real user closed the database");
        }
    }

    @Test
    @DisplayName("memory databases still outlive their pool")
    void memoryIsUnchanged() throws Exception {
        SqlSettings settings = SqlSettings.memory("h2", "h2files" + System.nanoTime());
        SqlBackend first = SqlBackend.open(settings, "one");
        write(first, 9);
        first.close();
        try (SqlBackend second = SqlBackend.open(settings, "two"); Connection connection = second.connection()) {
            assertEquals(9, value(connection));
        }
    }

    private void fixture() throws Exception {
        try (InputStream packed = getClass().getResourceAsStream("/h2/rolled-back-by-a-clean-close.mv.db.gz");
             InputStream bytes = new GZIPInputStream(packed)) {
            Files.copy(bytes, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void write(SqlBackend backend, int value) throws SQLException {
        try (Connection connection = backend.connection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS t (id INT PRIMARY KEY, v BIGINT)");
            statement.execute("MERGE INTO t KEY (id) VALUES (1, " + value + ")");
        }
    }

    private static long value(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("SELECT v FROM t WHERE id = 1")) {
            row.next();
            return row.getLong(1);
        }
    }

    /** What a new process would read, without opening the file itself. */
    private long valueInCopy() throws Exception {
        Path copy = dir.resolve("copy" + System.nanoTime());
        Files.copy(file, dir.resolve(copy.getFileName() + ".mv.db"));
        try (Connection connection = plain(copy)) {
            long value = value(connection);
            shutdown(connection);
            return value;
        }
    }

    private boolean marked() throws Exception {
        return new String(Arrays.copyOf(Files.readAllBytes(file), 2 * BLOCK), StandardCharsets.ISO_8859_1)
                .contains(",clean:1");
    }

    private static void shutdown(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SHUTDOWN IMMEDIATELY");
        }
    }

    private Connection plain() throws SQLException {
        return plain(base);
    }

    private static Connection plain(Path base) throws SQLException {
        Properties credentials = new Properties();
        credentials.setProperty("user", "sa");
        credentials.setProperty("password", "");
        return new org.h2.Driver().connect("jdbc:h2:file:" + base, credentials);
    }
}
