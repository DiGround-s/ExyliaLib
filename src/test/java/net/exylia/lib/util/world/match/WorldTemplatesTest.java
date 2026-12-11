package net.exylia.lib.util.world.match;

import org.bukkit.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The template folders: publish, per-server use counts, retirement, and templates ExyliaUhcCore wrote before. */
class WorldTemplatesTest {

    @TempDir
    Path root;

    @Test
    void publishCountRetireAndDelete() throws Exception {
        Path local = root.resolve("local");
        Path shared = root.resolve("shared");
        WorldTemplates a = new WorldTemplates(Logger.getAnonymousLogger(), local, shared, () -> "a");
        WorldTemplates b = new WorldTemplates(Logger.getAnonymousLogger(), root.resolve("b"), shared, () -> "b");

        Path staging = a.staging("classic-1");
        Files.createDirectories(staging.resolve("world"));
        Files.createDirectories(staging.resolve("the_end"));
        WorldTemplate made = WorldTemplate.create(staging, "classic-1", "classic", 42, 1, 0,
                Set.of(World.Environment.NORMAL, World.Environment.THE_END), Map.of("score", 7));
        made.save(staging);
        a.publish(staging, made, true);
        b.refresh();

        WorldTemplate seenByA = a.find("classic-1");
        WorldTemplate seenByB = b.find("CLASSIC-1");
        assertNotNull(seenByA);
        assertNotNull(seenByB);
        assertEquals("classic", seenByB.kind());
        assertEquals(7, seenByB.data().getInt("score"));
        assertTrue(seenByB.has(World.Environment.THE_END));
        assertFalse(seenByB.has(World.Environment.NETHER));
        assertFalse(Files.exists(staging), "staging moved away");

        // Two servers count into their own files; the second use reaches max-uses 2 and retires it.
        assertFalse(a.recordUse(seenByA, 2));
        assertTrue(b.recordUse(seenByB, 2));
        assertEquals(2, seenByB.uses());

        try (AutoCloseable lock = b.lock(seenByB)) {
            b.deleteRetired();
            assertNotNull(b.find("classic-1"), "a template being copied is kept");
        }
        b.deleteRetired();
        assertNull(b.find("classic-1"));
        assertFalse(Files.exists(shared.resolve("classic-1")));
    }

    @Test
    void serversRacingForTheLastUsesNeverOveruseATemplate() throws Exception {
        Path shared = root.resolve("shared");
        Path folder = shared.resolve("classic-2");
        Files.createDirectories(folder.resolve("world"));
        Files.writeString(folder.resolve(WorldTemplate.FILE), "format: 1\nid: classic-2\nkind: classic\nseed: 1\nuses: 1\n");
        Files.writeString(folder.resolve("uses-old.count"), "2");   // counted by a server on an older library
        int maxUses = 8;
        int servers = 12;

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(servers);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.List<java.util.concurrent.Future<Integer>> granted = new java.util.ArrayList<>();
        for (int i = 0; i < servers; i++) {
            String id = "s" + i;
            // One store per server: nothing in memory is shared, only the folder.
            WorldTemplates store = new WorldTemplates(Logger.getAnonymousLogger(), root.resolve(id), shared, () -> id);
            store.refresh();
            WorldTemplate template = store.find("classic-2");
            assertNotNull(template);
            granted.add(pool.submit(() -> {
                start.await();
                int won = 0;
                while (store.reserveUse(template, maxUses)) won++;
                return won;
            }));
        }
        start.countDown();
        int total = 0;
        for (var future : granted) total += future.get();
        pool.shutdown();

        assertEquals(maxUses - 3, total, "every server together takes exactly the uses left");
        WorldTemplates after = new WorldTemplates(Logger.getAnonymousLogger(), root.resolve("x"), shared, () -> "x");
        after.refresh();
        assertEquals(maxUses, after.find("classic-2").uses());
        assertTrue(after.find("classic-2").retired(), "the last use retired it");
    }

    @Test
    void oneServerReservesUntilMaxUses() throws Exception {
        Path local = root.resolve("local");
        Path folder = local.resolve("solo");
        Files.createDirectories(folder.resolve("world"));
        Files.writeString(folder.resolve(WorldTemplate.FILE), "format: 1\nid: solo\nkind: classic\nseed: 1\n");
        WorldTemplates store = new WorldTemplates(Logger.getAnonymousLogger(), local, null, () -> "a");
        store.refresh();
        WorldTemplate template = store.find("solo");

        assertTrue(store.reserveUse(template, 2));
        assertEquals(1, template.uses());
        assertFalse(template.retired());
        assertTrue(store.reserveUse(template, 2));
        assertTrue(template.retired());
        assertFalse(store.reserveUse(template, 2));
        assertEquals(2, template.uses());
    }

    @Test
    void readsUhcTemplatesAndRetiresOldFormats() throws Exception {
        Path local = root.resolve("local");
        Path old = local.resolve("500-abc");
        Files.createDirectories(old.resolve("world"));
        Files.createDirectories(old.resolve("nether"));
        Files.writeString(old.resolve(WorldTemplate.FILE), "format: 2\nid: 500-abc\nsize: '500'\nseed: 9\nuses: 3\nretired: false\n");
        Files.writeString(old.resolve("uses-lobby.count"), "2");

        WorldTemplates store = new WorldTemplates(Logger.getAnonymousLogger(), local, null, () -> "x");
        store.refresh();
        WorldTemplate template = store.find("500-abc");
        assertNotNull(template);
        assertEquals("500", template.kind());
        assertEquals(5, template.uses());
        assertTrue(template.has(World.Environment.NETHER));

        assertEquals(1, store.retire(t -> t.format() < 3));
        assertTrue(template.retired());
        store.refresh();
        assertTrue(store.find("500-abc").retired(), "retirement is saved");
    }
}
