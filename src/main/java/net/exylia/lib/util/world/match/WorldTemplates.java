package net.exylia.lib.util.world.match;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * World templates on disk: a local folder and an optional shared one (a network drive every server reaches). A
 * template appears only when complete (built under {@code .tmp-<id>} and renamed), and a reader drops a lock file in
 * it while copying so nobody deletes it underneath. Each server counts its uses in its own file, so servers sharing
 * the folder never overwrite each other's counts.
 *
 * <p>Every method but {@link #all()} and {@link #find(String)} touches the disk: call it off the server threads.
 *
 * @since 1.757.0
 */
public final class WorldTemplates {

    private static final String STAGING = ".tmp-";
    private static final String LOCK = ".read-";
    private static final long LOCK_STALE_MS = 15 * 60_000L;

    private final Logger log;
    private final Path local;
    private final @Nullable Path shared;
    /** This server's {@code server-id}, named in its use count file; read late, once the database settings are in. */
    private final java.util.function.Supplier<String> server;
    private volatile List<WorldTemplate> cached = List.of();

    /**
     * @param log    where problems are logged
     * @param local  this server's template folder
     * @param shared the network's shared folder, or {@code null}
     * @param server this server's id, naming its use count file; read when a use is counted
     */
    public WorldTemplates(@NotNull Logger log, @NotNull Path local, @Nullable Path shared,
                          java.util.function.@NotNull Supplier<String> server) {
        this.log = log;
        this.local = local;
        this.shared = shared;
        this.server = server;
    }

    public @NotNull Path local() {
        return local;
    }

    public @Nullable Path shared() {
        return shared;
    }

    /** The last scan; never blocks. */
    public @NotNull List<WorldTemplate> all() {
        return cached;
    }

    /** A template of the last scan by id, ignoring case. */
    public @Nullable WorldTemplate find(@NotNull String id) {
        for (WorldTemplate template : cached) if (template.id().equalsIgnoreCase(id)) return template;
        return null;
    }

    /** Re-reads both folders. */
    public synchronized @NotNull List<WorldTemplate> refresh() {
        List<WorldTemplate> found = new ArrayList<>();
        scan(local, found);
        if (shared != null) scan(shared, found);
        cached = List.copyOf(found);
        return cached;
    }

    private void scan(Path root, List<WorldTemplate> into) {
        if (!Files.isDirectory(root)) return;
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(root, Files::isDirectory)) {
            for (Path dir : dirs) {
                String name = dir.getFileName().toString();
                if (name.startsWith(".") || !Files.isRegularFile(dir.resolve(WorldTemplate.FILE))) continue;
                try {
                    into.add(WorldTemplate.load(dir));
                } catch (IOException | RuntimeException e) {
                    log.warning("[worlds] Unreadable template " + dir + ": " + e);
                }
            }
        } catch (IOException e) {
            log.warning("[worlds] Cannot list " + root + ": " + e);
        }
    }

    /** A fresh folder to build a template in; invisible until {@link #publish}. */
    public @NotNull Path staging(@NotNull String id) throws IOException {
        Path dir = local.resolve(STAGING + id);
        deleteTree(dir);
        Files.createDirectories(dir);
        return dir;
    }

    /** Makes a built template visible, in the local folder or the shared one. */
    public void publish(@NotNull Path staged, @NotNull WorldTemplate template, boolean toShared) throws IOException {
        Path root = toShared && shared != null ? shared : local;
        Files.createDirectories(root);
        Path finalDir = root.resolve(template.id());
        if (root == local) {
            Files.move(staged, finalDir, StandardCopyOption.ATOMIC_MOVE);
        } else {
            Path remoteStaging = root.resolve(STAGING + template.id());
            deleteTree(remoteStaging);
            copyTree(staged, remoteStaging);
            Files.move(remoteStaging, finalDir, StandardCopyOption.ATOMIC_MOVE);
            deleteTree(staged);
        }
        template.folder = finalDir;
        refresh();
    }

    void save(WorldTemplate template) {
        try {
            template.save(template.folder);
        } catch (IOException e) {
            log.warning("[worlds] Cannot save " + template.id() + ": " + e);
        }
    }

    /**
     * Counts one more match on a template in this server's own count file, then reads every server's count back
     * into {@link WorldTemplate#uses()}. Only this server writes its file, so two servers using one shared template at
     * once both count. Retires it once the total reaches {@code maxUses}. Off the main thread.
     *
     * @return whether this use retired it
     * @deprecated counted after the copy is handed out, so two servers can both take the last use; reserve it first
     * with {@link #reserveUse}
     */
    @Deprecated
    public synchronized boolean recordUse(@NotNull WorldTemplate template, int maxUses) {
        String name = server.get().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
        Path file = template.folder.resolve(WorldTemplate.USES + name + ".count");
        try {
            Path tmp = template.folder.resolve(WorldTemplate.USES + name + ".count.tmp");
            Files.writeString(tmp, Integer.toString(WorldTemplate.readCount(file) + 1));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.warning("[worlds] Cannot count a use of " + template.id() + ": " + e);
        }
        template.uses = total(template);
        if (template.retired || template.uses < maxUses) return false;
        template.retired = true;
        save(template);
        return true;
    }

    /**
     * Takes one of a template's {@code maxUses} before a copy of it is handed out, atomically across every server
     * sharing its folder: each use is a file {@code uses-<n>.claim} created exclusively, so when two servers race for
     * the last use only one creates it. Retires the template once the uses reach {@code maxUses}. When the folder
     * cannot be written the use is allowed (and logged), as {@link #recordUse} did. Off the main thread.
     *
     * @return whether a use was free and is now this caller's; {@code false} means the template is used up
     * @since 1.793.0
     */
    public synchronized boolean reserveUse(@NotNull WorldTemplate template, int maxUses) {
        if (template.retired) return false;
        for (int n = total(template); n < maxUses; n = Math.max(n + 1, total(template))) {
            try {
                Files.createFile(template.folder.resolve(WorldTemplate.USES + n + WorldTemplate.CLAIM));
            } catch (java.nio.file.FileAlreadyExistsException taken) {
                continue;
            } catch (IOException e) {
                log.warning("[worlds] Cannot reserve a use of " + template.id() + ": " + e);
                return true;
            }
            template.uses = total(template);
            if (template.uses >= maxUses) retireUsedUp(template);
            return true;
        }
        template.uses = total(template);
        retireUsedUp(template);
        return false;
    }

    private static int total(WorldTemplate template) {
        return template.storedUses() + WorldTemplate.countedUses(template.folder);
    }

    private void retireUsedUp(WorldTemplate template) {
        if (template.retired) return;
        template.retired = true;
        save(template);
    }

    /** Marks a template as being read, so it is not deleted meanwhile; close the result when done. */
    public @NotNull AutoCloseable lock(@NotNull WorldTemplate template) throws IOException {
        Path lock = template.folder.resolve(LOCK + UUID.randomUUID() + ".lock");
        Files.writeString(lock, Long.toString(System.currentTimeMillis()));
        return () -> Files.deleteIfExists(lock);
    }

    /**
     * Retires every template {@code outdated} picks (made with an older format of its kind), so the pool stops
     * handing it out, the next clean-up deletes it and the factory replaces it. Off the main thread.
     *
     * @return how many were retired now
     */
    public synchronized int retire(java.util.function.@NotNull Predicate<WorldTemplate> outdated) {
        int count = 0;
        for (WorldTemplate template : cached) {
            if (template.retired || !outdated.test(template)) continue;
            template.retired = true;
            save(template);
            count++;
        }
        return count;
    }

    /** Deletes retired templates nobody is copying. */
    public void deleteRetired() {
        boolean deleted = false;
        for (WorldTemplate template : cached) {
            if (!template.retired || locked(template.folder)) continue;
            try {
                Path gone = template.folder.resolveSibling(".del-" + template.id());
                Files.move(template.folder, gone, StandardCopyOption.ATOMIC_MOVE);
                deleteTree(gone);
                deleted = true;
                log.info("[worlds] Deleted retired template " + template.id());
            } catch (IOException e) {
                log.warning("[worlds] Cannot delete " + template.id() + ": " + e);
            }
        }
        if (deleted) refresh();
    }

    /** Leftovers of a crash: this server's staging folders, and shared ones abandoned for over an hour. */
    public void cleanStaging() {
        clean(local, 0);
        if (shared != null) clean(shared, 3_600_000L);
    }

    private void clean(Path root, long olderThanMs) {
        if (!Files.isDirectory(root)) return;
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(root, p -> {
            String n = p.getFileName().toString();
            return n.startsWith(STAGING) || n.startsWith(".del-");
        })) {
            for (Path dir : dirs) {
                if (System.currentTimeMillis() - Files.getLastModifiedTime(dir).toMillis() >= olderThanMs) deleteTree(dir);
            }
        } catch (IOException e) {
            log.warning("[worlds] Cannot clean " + root + ": " + e);
        }
    }

    private static boolean locked(Path folder) {
        try (DirectoryStream<Path> locks = Files.newDirectoryStream(folder, LOCK + "*")) {
            for (Path lock : locks) {
                if (System.currentTimeMillis() - Files.getLastModifiedTime(lock).toMillis() < LOCK_STALE_MS) return true;
            }
        } catch (IOException e) {
            return true;
        }
        return false;
    }

    /** Copies a folder, leaving out {@code session.lock}, {@code uid.dat} and read locks. */
    public static void copyTree(@NotNull Path from, @NotNull Path to) throws IOException {
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectories(to.resolve(from.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String name = file.getFileName().toString();
                if (!name.equals("session.lock") && !name.equals("uid.dat") && !name.startsWith(LOCK)) {
                    Files.copy(file, to.resolve(from.relativize(file).toString()), StandardCopyOption.REPLACE_EXISTING);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** Moves a folder, falling back to copy and delete across file systems. */
    public static void moveTree(@NotNull Path from, @NotNull Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            copyTree(from, to);
            deleteTree(from);
        }
    }

    /** Deletes a folder and everything in it; nothing when it does not exist. */
    public static void deleteTree(@NotNull Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        Files.walkFileTree(dir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** The bytes of every file under {@code dir}. */
    public static long size(@NotNull Path dir) throws IOException {
        try (var walk = Files.walk(dir)) {
            long total = 0;
            for (Path file : (Iterable<Path>) walk::iterator) if (Files.isRegularFile(file)) total += Files.size(file);
            return total;
        }
    }
}
