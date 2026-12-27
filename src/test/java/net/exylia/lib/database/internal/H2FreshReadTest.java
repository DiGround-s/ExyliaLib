package net.exylia.lib.database.internal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A connection never keeps an old row once another one committed a newer value.
 *
 * <p>With H2's result cache on, a read that lands inside the commit stays
 * cached; 300 rounds hit that many times over.
 */
class H2FreshReadTest {

    @Test
    @DisplayName("a read during a commit does not stick")
    void aReadDuringACommitDoesNotStick(@TempDir Path dir) throws Exception {
        try (SqlBackend backend = SqlBackend.open(SqlSettings.file("h2", dir.resolve("h2")), "test");
             Connection writer = backend.connection();
             Connection reader = backend.connection();
             Statement writes = writer.createStatement()) {
            writes.execute("CREATE TABLE t (id INT PRIMARY KEY, v BIGINT)");
            writes.execute("INSERT INTO t VALUES (1, 0)");
            int stale = 0;
            for (int round = 1; round <= 300; round++) {
                AtomicBoolean committed = new AtomicBoolean();
                AtomicBoolean reading = new AtomicBoolean();
                Thread busy = Thread.ofPlatform().daemon().start(() -> {
                    while (!committed.get()) {
                        read(reader);
                        reading.set(true);
                    }
                });
                while (!reading.get() && busy.isAlive()) {
                    Thread.onSpinWait();
                }
                writes.execute("UPDATE t SET v = " + round + " WHERE id = 1");
                committed.set(true);
                busy.join();
                if (read(reader) != round) {
                    stale++;
                }
            }
            assertEquals(0, stale, "rounds whose old value was still returned after the commit");
        }
    }

    private static long read(Connection connection) {
        try (PreparedStatement select = connection.prepareStatement("SELECT v FROM t WHERE id = ?")) {
            select.setInt(1, 1);
            try (ResultSet row = select.executeQuery()) {
                row.next();
                return row.getLong(1);
            }
        } catch (SQLException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
