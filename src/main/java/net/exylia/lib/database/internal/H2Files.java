package net.exylia.lib.database.internal;

import com.zaxxer.hikari.HikariDataSource;
import net.exylia.lib.database.DatabaseException;
import org.h2.engine.SessionLocal;
import org.h2.jdbc.JdbcConnection;
import org.h2.mvstore.DataUtils;
import org.h2.mvstore.MVStore;
import org.h2.mvstore.MVStoreException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Opens and closes an embedded H2 file without the two H2 2.2.224 defects that
 * bring back an old state.
 *
 * <p>H2's normal close (its exit hook, {@code SHUTDOWN}, the last connection
 * closing) may cut dead chunks off the file, mark it {@code clean:1} and leave
 * the list of chunks on disk naming the ones it cut. The next open trusts the
 * mark, misses a chunk and settles for an old version, silently. Without the
 * mark H2 looks for the newest complete version, which is always right.
 *
 * <p>So the library never lets H2 write the mark ({@link Lease#close}) and
 * removes one left by an older library before the first open ({@link #prepare}).
 */
final class H2Files {

    private static final Logger LOGGER = Logger.getLogger("ExyliaLib");
    private static final int BLOCK = 4096;
    private static final long LOCK_WAIT_MILLIS = 3_000L;
    private static final long BUSY_WAIT_MILLIS = 5_000L;
    private static final long CLOSE_WAIT_MILLIS = 20_000L;
    private static final int DATABASE_IS_CLOSED = 90098;
    private static final int DATABASE_CALLED_AT_SHUTDOWN = 90121;

    /** The header exactly as 2.2.224 writes it after a clean close. */
    private static final Pattern CLEAN_HEADER = Pattern.compile("(H:2,block:[0-9a-f]+,blockSize:1000,"
            + "chunk:[0-9a-f]+)(,clean:1)(,created:[0-9a-f]+,format:3,version:[0-9a-f]+)"
            + ",fletcher:([0-9a-f]+)\n\0+");

    private static final Pattern VERSION = Pattern.compile("^H:2,[^\n]*,version:([0-9a-f]+),");

    /** One entry per file this run opened. Never removed: a server has a handful. */
    private static final Map<Path, Users> FILES = new ConcurrentHashMap<>();

    private H2Files() {
        throw new AssertionError("No instances.");
    }

    /** How many pools of this JVM have one file open. */
    private static final class Users {
        private int open;
        /** Whether the header was looked at: this run never writes the mark, so once is enough. */
        private boolean prepared;
    }

    // ----------------------------------------------------------------- open

    /**
     * Removes the clean mark before the first open of a file in this run.
     *
     * <p>Done once per file, but only counted as done once the header was read
     * under the lock: a file another process still holds (the old server, after
     * a restart) is tried again on the next open. Never while a pool of this
     * JVM has the file: closing any handle on it drops every lock the process
     * holds on it, H2's own included.
     *
     * <p>No copy of the file is kept: the only bytes that change are the header's,
     * the mark carries no data, and the caller's health check follows.
     *
     * @param settings an embedded H2 file
     * @return whether a mark was removed
     * @throws DatabaseException when the header cannot be checked, another process
     *                           holding the file included: opening it anyway could
     *                           trust a mark and bring back an old state
     */
    static boolean prepare(@NotNull SqlSettings settings) {
        Path file = real(settings.file());
        Users users = FILES.computeIfAbsent(file, key -> new Users());
        synchronized (users) {
            if (users.prepared || users.open > 0 || !Files.isRegularFile(file) || !Files.isWritable(file)) {
                return false;
            }
            boolean shared = H2Dialect.sharedBetweenProcesses(settings);
            long deadline = System.nanoTime() + LOCK_WAIT_MILLIS * 1_000_000L;
            try {
                Mark mark = removeCleanMark(file);
                while (mark == Mark.LOCKED && !shared && System.nanoTime() < deadline) {
                    Thread.sleep(50L);
                    mark = removeCleanMark(file);
                }
                if (mark == Mark.LOCKED && !shared) {
                    throw new DatabaseException("The database file " + file
                            + " is in use by another process. Nothing was changed; it is tried again.");
                }
                users.prepared = mark == Mark.REMOVED || mark == Mark.NONE;
                return mark == Mark.REMOVED;
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                throw new DatabaseException("Opening " + file + " was interrupted.", stop);
            } catch (IOException unread) {
                throw new DatabaseException("The header of the database file " + file
                        + " could not be read: " + unread, unread);
            }
        }
    }

    /**
     * What {@link #removeCleanMark} found. {@code LOCKED} is another process,
     * {@code OPEN_HERE} something else in this JVM, whose open H2 judges itself.
     */
    enum Mark { REMOVED, NONE, LOCKED, OPEN_HERE }

    /** Removes the mark when it is there; the file is left alone in every other case. */
    static Mark removeCleanMark(@NotNull Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            FileLock lock;
            try {
                lock = channel.tryLock();
            } catch (OverlappingFileLockException openInThisJvm) {
                return Mark.OPEN_HERE;
            }
            if (lock == null) {
                return Mark.LOCKED;
            }
            ByteBuffer first = block(channel, 0);
            ByteBuffer second = block(channel, 1);
            byte[] unmarked = unmarked(first.array());
            if (unmarked == null || !first.equals(second)) {
                return Mark.NONE;
            }
            // One copy at a time: a crash in between leaves a whole one.
            for (int copy = 0; copy < 2; copy++) {
                ByteBuffer out = ByteBuffer.wrap(unmarked);
                while (out.hasRemaining()) {
                    channel.write(out, (long) copy * BLOCK + out.position());
                }
                channel.force(true);
            }
            return Mark.REMOVED;
        }
    }

    /**
     * The failure when a file without the mark opens with an older version than
     * its header names, or {@code null}. H2 falls back without a word when the
     * newest version is damaged; with the mark it used to fail on it.
     */
    static @Nullable Throwable fallenBack(@NotNull Path file) {
        long named;
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            Matcher version = VERSION.matcher(new String(block(channel, 0).array(), StandardCharsets.ISO_8859_1));
            if (!version.find()) {
                return null;
            }
            named = Long.parseLong(version.group(1), 16);
        } catch (IOException | NumberFormatException unreadable) {
            return null;
        }
        try (MVStore store = new MVStore.Builder().fileName(file.toString()).readOnly().open()) {
            return store.getCurrentVersion() >= named ? null : new MVStoreException(DataUtils.ERROR_FILE_CORRUPT,
                    "version " + named + " is damaged, version " + store.getCurrentVersion() + " opens instead");
        } catch (RuntimeException | OutOfMemoryError failure) {
            // Garbage read as a length asks for gigabytes.
            return failure;
        }
    }

    private static ByteBuffer block(FileChannel channel, int index) throws IOException {
        ByteBuffer block = ByteBuffer.allocate(BLOCK);
        while (block.hasRemaining()) {
            if (channel.read(block, (long) index * BLOCK + block.position()) < 0) {
                break;
            }
        }
        return block.rewind();
    }

    /** The same header block without the mark, or {@code null} when it is not one this class knows. */
    private static byte @Nullable [] unmarked(byte[] block) {
        Matcher header = CLEAN_HEADER.matcher(new String(block, StandardCharsets.ISO_8859_1));
        if (!header.matches()
                || !header.group(4).equals(checksum(header.group(1) + header.group(2) + header.group(3)))) {
            return null;
        }
        String kept = header.group(1) + header.group(3);
        byte[] text = (kept + ",fletcher:" + checksum(kept) + "\n").getBytes(StandardCharsets.ISO_8859_1);
        return java.util.Arrays.copyOf(text, BLOCK);
    }

    private static String checksum(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.ISO_8859_1);
        return Integer.toHexString(DataUtils.getFletcher32(bytes, 0, bytes.length));
    }

    /** Two spellings of one file are one file. */
    private static Path real(Path base) {
        Path file = base.resolveSibling(base.getFileName() + ".mv.db").toAbsolutePath().normalize();
        try {
            return file.toFile().getCanonicalFile().toPath();
        } catch (IOException unresolved) {
            return file;
        }
    }

    /** Counts a pool in. Taken before the pool opens, so a closing one either waits for it or is waited for. */
    static @NotNull Lease lease(@NotNull Path base) {
        Path file = real(base);
        Users users = FILES.computeIfAbsent(file, key -> new Users());
        synchronized (users) {
            users.open++;
        }
        return new Lease(file, users);
    }

    // ---------------------------------------------------------------- close

    /** One pool's hold on a file. */
    static final class Lease {
        private final Path file;
        private final Users users;
        private final AtomicBoolean released = new AtomicBoolean();
        /** Outlives the pool, so the database can be closed once nothing else writes to it. */
        private @Nullable Connection last;

        private Lease(Path file, Users users) {
            this.file = file;
            this.users = users;
        }

        /** Takes the connection the close will need, while the database is known to be open. */
        void opened(@NotNull String url, @NotNull SqlSettings settings) {
            Properties credentials = new Properties();
            credentials.setProperty("user", settings.user() == null ? "" : settings.user());
            credentials.setProperty("password", settings.password() == null ? "" : settings.password());
            try {
                last = new org.h2.Driver().connect(url, credentials);
            } catch (SQLException unavailable) {
                // Then H2's exit hook saves the file, and DB_CLOSE_ON_EXIT=FALSE keeps the mark off it.
                LOGGER.log(Level.WARNING, "The database " + file + " will be saved when the server exits"
                        + " instead of when it stops: " + unavailable.getMessage());
            }
        }

        /**
         * Gives the count back after a pool that did not open. H2 closes a file
         * whose open fails halfway its own way, mark included, so the next open
         * looks at the header again.
         */
        void release() {
            if (released.compareAndSet(false, true)) {
                closeQuietly(last);
                synchronized (users) {
                    users.open--;
                    users.prepared = false;
                }
            }
        }

        /**
         * Closes the pool and, when no other pool of this JVM uses the file, the database.
         *
         * <p>The work runs on a thread of its own: an interrupt of the caller
         * would close H2's file under it, and a disk that hangs must not keep
         * the server from stopping. The caller waits, for
         * {@value #CLOSE_WAIT_MILLIS} ms at most.
         */
        void close(@NotNull HikariDataSource pool) {
            if (!released.compareAndSet(false, true)) {
                return;
            }
            AtomicBoolean abandoned = new AtomicBoolean();
            synchronized (users) {
                users.open--;
                boolean lastUser = users.open == 0;
                Thread worker = new Thread(() -> {
                    awaitIdle(pool);
                    pool.close();
                    if (lastUser) {
                        shutdown(abandoned);
                    }
                    closeQuietly(last);
                }, "ExyliaLib-h2-close");
                worker.setDaemon(true);
                worker.start();
                if (!join(worker, CLOSE_WAIT_MILLIS)) {
                    abandoned.set(true);
                    LOGGER.warning("The database " + file + " did not close within "
                            + CLOSE_WAIT_MILLIS / 1000 + " seconds. The server goes on stopping; H2 saves the"
                            + " file when the process exits.");
                }
            }
        }

        /**
         * Saves everything, then drops the database without H2's own close.
         *
         * <p>When the save fails the database is left open: dropping it would
         * throw away what is still only in memory. H2 may still write it, but
         * after a full disk it was measured not to.
         */
        private void shutdown(AtomicBoolean abandoned) {
            if (last == null) {
                return;
            }
            try (Statement statement = last.createStatement()) {
                // Another process may be the one that has the file (AUTO_SERVER): it is not ours to close.
                if (!(last.unwrap(JdbcConnection.class).getSession() instanceof SessionLocal)) {
                    return;
                }
                // Nobody commits between the save and the end, another process included.
                statement.execute("SET EXCLUSIVE 2");
                statement.execute("CHECKPOINT SYNC");
                if (!abandoned.get()) {
                    statement.execute("SHUTDOWN IMMEDIATELY");
                }
            } catch (SQLException failure) {
                if (failure.getErrorCode() != DATABASE_CALLED_AT_SHUTDOWN
                        && failure.getErrorCode() != DATABASE_IS_CLOSED) {
                    LOGGER.log(Level.WARNING, "The last changes could not be saved to " + file
                            + " and may be missing on the next start. Check that the disk is not full: "
                            + failure.getMessage());
                }
            }
        }
    }

    /** Lets the statements already running finish: closing the pool aborts them. */
    private static void awaitIdle(HikariDataSource pool) {
        long deadline = System.nanoTime() + BUSY_WAIT_MILLIS * 1_000_000L;
        while (pool.isRunning() && pool.getHikariPoolMXBean().getActiveConnections() > 0
                && System.nanoTime() < deadline) {
            try {
                Thread.sleep(10L);
            } catch (InterruptedException stop) {
                return;
            }
        }
    }

    /** Whether the thread ended in time. An interrupt is put back afterwards rather than cutting the wait. */
    static boolean join(Thread worker, long waitMillis) {
        long deadline = System.nanoTime() + waitMillis * 1_000_000L;
        boolean interrupted = false;
        try {
            long left;
            while (worker.isAlive() && (left = (deadline - System.nanoTime()) / 1_000_000L) > 0) {
                try {
                    worker.join(left);
                } catch (InterruptedException later) {
                    interrupted = true;
                }
            }
            return !worker.isAlive();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void closeQuietly(@Nullable Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException alreadyClosed) {
            // Dropped with its database.
        }
    }
}
