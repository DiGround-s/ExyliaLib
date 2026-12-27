package net.exylia.lib.database;

import net.exylia.lib.FakeServer;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.util.crate.internal.CrateRow;
import net.exylia.lib.util.reward.PendingRewardRow;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Several tables written together: all land, or none does. */
class AtomicTest {

    @BeforeAll
    static void install() {
        FakeServer.install();
    }

    @AfterEach
    void close() {
        Databases.releaseAll();
        Tasks.releaseAll();
        FakeServer.reset();
    }

    @Test
    void aFailedConditionOrATakenKeyWritesNothing() {
        FakeServer.reset();
        FakeServer.runAsyncForReal();
        Plugin plugin = FakeServer.newPlugin("Atomic");
        TestDatabases.memory(plugin, "atomic");
        PluginDatabase database = Databases.of(plugin);
        Repository<CrateRow> rows = database.repository(CrateRow.class);
        Repository<PendingRewardRow> pending = database.repository(PendingRewardRow.class);
        UUID uuid = UUID.randomUUID();
        CrateRow row = CrateRow.fresh("p", uuid, 5);
        rows.insertIfAbsent(row).join();
        PendingRewardRow first = new PendingRewardRow("one", "Atomic", uuid.toString(), "", 1L);

        CrateRow paid = row.withKeys(4).stampedAfter(row);
        assertTrue(database.atomic().updateIf(rows, paid, "updatedAt", row.updatedAt())
                .insert(pending, first).commit().join());
        assertEquals(4, rows.findFresh(row.id()).join().orElseThrow().keys());

        // A stale version: the insert beside it is rolled back.
        PendingRewardRow second = new PendingRewardRow("two", "Atomic", uuid.toString(), "", 1L);
        assertFalse(database.atomic().insert(pending, second)
                .updateIf(rows, row.withKeys(0).stampedAfter(row), "updatedAt", row.updatedAt()).commit().join());
        assertFalse(pending.exists("two").join(), "a write landed beside a failed condition");

        // A key already taken: the row change beside it is rolled back.
        CrateRow again = paid.withKeys(1).stampedAfter(paid);
        assertFalse(database.atomic().updateIf(rows, again, "updatedAt", paid.updatedAt())
                .insert(pending, first).commit().join());
        assertEquals(4, rows.findFresh(row.id()).join().orElseThrow().keys(), "a change landed beside a taken key");
        assertEquals(List.of("one"), pending.findAll().join().stream().map(PendingRewardRow::id).toList());
    }

    @Table("atomic_queue")
    record Queued(@Id(generated = true) long id, @Column String what) {
    }

    @Table("atomic_marks")
    record Mark(@Id String id, @Column long at) {
    }

    /** Under a storage layer a plugin's plain tables are scoped ones: they are its own all the same. */
    @Test
    void aScopedTableIsWrittenTogetherToo() {
        FakeServer.reset();
        FakeServer.runAsyncForReal();
        Plugin plugin = FakeServer.newPlugin("AtomicScoped");
        TestDatabases.memory(plugin, "atomic-scoped");
        PluginDatabase database = Databases.of(plugin);
        Repository<Mark> marks = database.repository(Mark.class, "kitmap");
        Mark mark = new Mark("one", 1L);
        assertTrue(database.atomic().insert(marks, mark).commit().join());
        assertTrue(database.atomic().updateIf(marks, mark, "at", 1L).delete(marks, mark).commit().join());
        assertFalse(marks.exists("one").join());

        Plugin other = FakeServer.newPlugin("AtomicOther");
        TestDatabases.memory(other, "atomic-other");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> Databases.of(other).atomic().insert(marks, mark));
    }

    @Test
    void aDeleteTakesARowOnceAndAGeneratedKeyIsHandedOut() {
        FakeServer.reset();
        FakeServer.runAsyncForReal();
        Plugin plugin = FakeServer.newPlugin("AtomicDelete");
        TestDatabases.memory(plugin, "atomic-delete");
        PluginDatabase database = Databases.of(plugin);
        Repository<Queued> queue = database.repository(Queued.class);
        Repository<Mark> marks = database.repository(Mark.class);

        // Two generated rows in one unit: each gets its own key.
        assertTrue(database.atomic().insert(queue, new Queued(0L, "a")).insert(queue, new Queued(0L, "b"))
                .commit().join());
        List<Queued> rows = queue.findAll().join().stream().sorted(java.util.Comparator.comparingLong(Queued::id)).toList();
        assertEquals(2, rows.size());
        Queued first = rows.get(0);

        // Taken once: the second delete finds nothing, and the mark beside it is rolled back.
        assertTrue(database.atomic().delete(queue, first).insert(marks, new Mark("one", 1L)).commit().join());
        assertFalse(database.atomic().delete(queue, first).insert(marks, new Mark("two", 1L)).commit().join());
        assertFalse(queue.exists(first.id()).join());
        assertTrue(marks.exists("one").join());
        assertFalse(marks.exists("two").join(), "a write landed beside a delete that found nothing");

        // A taken key rolls the delete back.
        Queued second = rows.get(1);
        assertFalse(database.atomic().delete(queue, second).insert(marks, new Mark("one", 2L)).commit().join());
        assertTrue(queue.exists(second.id()).join(), "a delete landed beside a taken key");
    }
}
