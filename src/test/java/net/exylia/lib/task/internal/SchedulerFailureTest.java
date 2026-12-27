package net.exylia.lib.task.internal;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import net.exylia.lib.FakeServer;
import net.exylia.lib.task.TaskHandle;
import org.bukkit.entity.Entity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchedulerFailureTest {

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
    }

    @Test
    @DisplayName("a timer that throws keeps running")
    void timerSurvivesException() {
        BukkitTaskScheduler tasks = new BukkitTaskScheduler(FakeServer.newPlugin("Thrower"));
        AtomicInteger runs = new AtomicInteger();
        TaskHandle handle = tasks.runTimer(1L, 1L, () -> {
            runs.incrementAndGet();
            throw new IllegalStateException("boom");
        });

        FakeServer.tick(5);

        assertTrue(runs.get() >= 4, "ran " + runs.get() + " times");
        assertFalse(handle.isCancelled());
        handle.cancel();
    }

    @Test
    @DisplayName("Folia: an entity already retired runs the retired callback and completes the handle")
    void foliaRetiredEntityRunsRetired() {
        FoliaTaskScheduler tasks = new FoliaTaskScheduler(FakeServer.newPlugin("Retired"));
        AtomicInteger ran = new AtomicInteger();
        AtomicInteger retired = new AtomicInteger();

        TaskHandle handle = tasks.runAtEntity(retiredEntity(), ran::incrementAndGet, retired::incrementAndGet);

        assertEquals(0, ran.get());
        assertEquals(1, retired.get());
        assertTrue(handle.isDone());
        assertEquals(0, tasks.activeTasks());
    }

    @Test
    @DisplayName("Folia: a retired callback that throws is reported, not thrown at whoever scheduled the task")
    void foliaRetiredFailureStaysInside() {
        FoliaTaskScheduler tasks = new FoliaTaskScheduler(FakeServer.newPlugin("Retired"));
        TaskHandle handle = tasks.runAtEntityLater(retiredEntity(), 5L, () -> { }, () -> {
            throw new IllegalStateException("boom");
        });
        assertTrue(handle.isDone());
        assertEquals(0, tasks.activeTasks());
    }

    @Test
    @DisplayName("a task that cannot be cancelled does not leave the others running")
    void cancelAllReachesEveryTask() {
        BukkitTaskScheduler tasks = new BukkitTaskScheduler(FakeServer.newPlugin("Stubborn"));
        AtomicInteger cancelled = new AtomicInteger();
        java.util.List<TrackedHandle> kept = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            TrackedHandle handle = tasks.newHandle(true);
            tasks.bind(handle, () -> {
                cancelled.incrementAndGet();
                throw new IllegalStateException("boom");
            });
            kept.add(handle);
        }
        tasks.cancelAll();
        assertEquals(kept.size(), cancelled.get());
        assertEquals(0, tasks.activeTasks());
    }

    @Test
    @DisplayName("a reloaded plugin gets its own scheduler, not the one left from its last load")
    void reloadGetsAFreshScheduler() {
        org.bukkit.plugin.Plugin first = FakeServer.newPlugin("Reloaded");
        net.exylia.lib.task.TaskScheduler old = net.exylia.lib.task.Tasks.of(first);
        // Disabled, then asked for its scheduler again during its own teardown.
        FakeServer.disable(first);
        assertTrue(net.exylia.lib.task.Tasks.of(first) == old);
        org.bukkit.plugin.Plugin second = FakeServer.newPlugin("Reloaded");

        net.exylia.lib.task.TaskScheduler fresh = net.exylia.lib.task.Tasks.of(second);
        assertTrue(fresh != old);
        assertTrue(((AbstractTaskScheduler) fresh).owner() == second);

        net.exylia.lib.task.Tasks.release(first);
        assertTrue(net.exylia.lib.task.Tasks.of(second) == fresh, "releasing the old load keeps the new one");
        net.exylia.lib.task.Tasks.releaseAll();
    }

    /** An entity whose Folia scheduler refuses every task, as it does once the entity is retired. */
    private static Entity retiredEntity() {
        EntityScheduler scheduler = (EntityScheduler) Proxy.newProxyInstance(
                SchedulerFailureTest.class.getClassLoader(), new Class<?>[]{EntityScheduler.class},
                (proxy, method, args) -> null);
        return (Entity) Proxy.newProxyInstance(
                SchedulerFailureTest.class.getClassLoader(), new Class<?>[]{Entity.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getScheduler" -> scheduler;
                    case "isValid" -> false;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }
}
