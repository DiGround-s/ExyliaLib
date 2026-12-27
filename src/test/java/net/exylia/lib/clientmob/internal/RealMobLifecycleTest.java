package net.exylia.lib.clientmob.internal;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.clientmob.ClientMob;
import net.exylia.lib.clientmob.ClientMobs;
import net.exylia.lib.task.Tasks;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Zombie;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What is left behind when a real mob, its viewer or its plugin goes: nothing. */
class RealMobLifecycleTest {

    private Plugin plugin;
    private FakePlayer viewer;
    private World world;
    private RuntimeException spawnFailure;
    /** Whether the next entity comes out of the world already gone, as a cancelled spawn does. */
    private boolean cancelled;
    private boolean gone;

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
        plugin = FakeServer.newPlugin("RealTest", null);
        MobRuntime.testHooks(Tasks.of(plugin), new AtomicInteger(9000)::getAndIncrement, null);
        World plain = FakeServer.newWorld("real");
        world = (World) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{World.class},
                (self, method, args) -> {
                    if (method.getName().equals("equals")) return self == args[0];
                    if (method.getName().equals("spawn")) {
                        if (spawnFailure != null) throw spawnFailure;
                        return mob((Location) args[0]);
                    }
                    return method.invoke(plain, args);
                });
        viewer = new FakePlayer("Viewer").at(new Location(world, 0, 64, 0));
        FakeServer.online(viewer.player());
    }

    @AfterEach
    void tearDown() {
        MobRuntime.removeEverything();
        FakeServer.reset();
    }

    private Zombie mob(Location at) {
        UUID id = UUID.randomUUID();
        gone = cancelled;
        return (Zombie) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Zombie.class},
                (self, method, args) -> switch (method.getName()) {
                    case "getEntityId" -> 77;
                    case "getUniqueId" -> id;
                    case "isValid" -> !gone;
                    case "getLocation" -> at.clone();
                    case "getWorld" -> world;
                    case "remove" -> {
                        gone = true;
                        yield null;
                    }
                    case "hashCode" -> System.identityHashCode(self);
                    case "equals" -> self == args[0];
                    case "toString" -> "FakeZombie";
                    default -> FakeServer.defaultValue(method.getReturnType());
                });
    }

    private static int kept(String field) {
        try {
            Field f = MobRuntime.class.getDeclaredField(field);
            f.setAccessible(true);
            Object value = f.get(null);
            return value instanceof Map<?, ?> map ? map.size() : ((Collection<?>) value).size();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void nothingKept() {
        assertEquals(List.of(0, 0, 0), List.of(kept("REAL"), kept("REAL_BY_ID"), kept("REAL_UUIDS")));
    }

    private ClientMob spawn() {
        return ClientMobs.of(plugin).spawnReal(viewer.player(), EntityType.ZOMBIE, new Location(world, 3, 64, 0));
    }

    @Test
    void aSpawnThatFailsKeepsNothing() {
        spawnFailure = new IllegalStateException("no room");
        ClientMob mob = spawn();
        CompletableFuture<Void> walk = mob.moveTo(new Location(world, 9, 64, 0), 3);
        try {
            FakeServer.tick(2);
        } catch (IllegalStateException expected) {
            // The fake scheduler hands the failure on; a server logs it.
        }
        nothingKept();
        assertTrue(mob.isRemoved());
        assertTrue(walk.isDone(), "whoever waits for the walk is told");
    }

    @Test
    void aSpawnAnotherPluginCancelledKeepsNothing() {
        cancelled = true;
        spawn();
        FakeServer.tick(3);
        nothingKept();
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }

    @Test
    void aViewerWhoLeavesTakesTheMobItsTaskAndItsWalkWithThem() {
        ClientMob mob = spawn();
        FakeServer.tick(2);
        CompletableFuture<Void> walk = mob.moveTo(new Location(world, 40, 64, 0), 3);
        MobRuntime.forget(viewer.player());
        viewer.disconnect();
        FakeServer.tick(2);
        assertTrue(gone, "the entity is out of the world");
        nothingKept();
        assertEquals(0, FakeServer.liveRepeatingTasks());
        assertTrue(walk.isDone(), "the walk ends with the mob");
    }

    @Test
    void aDisabledPluginLeavesNothing() {
        spawn();
        FakeServer.tick(2);
        MobRuntime.release(plugin.getName());
        FakeServer.tick(2);
        nothingKept();
        assertTrue(gone);
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }

    @Test
    void oneMobThatCannotBeDrawnIsSaidOnceAndTheOthersAre() {
        java.util.Set<Integer> shown = new java.util.HashSet<>();
        AtomicInteger ids = new AtomicInteger(100);
        MobSink sink = (MobSink) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{MobSink.class},
                (self, method, args) -> {
                    if (method.getName().equals("spawn")) {
                        MobImpl mob = (MobImpl) args[0];
                        if (mob.type == EntityType.PIG) throw new IllegalStateException("no such entity");
                        shown.add(mob.id);
                    }
                    return null;
                });
        MobRuntime.testHooks(Tasks.of(plugin), ids::getAndIncrement, sink);
        AtomicInteger warnings = new AtomicInteger();
        Handler count = new Handler() {
            @Override public void publish(LogRecord record) {
                if (record.getMessage().contains("client mob")) warnings.incrementAndGet();
            }
            @Override public void flush() { }
            @Override public void close() { }
        };
        Logger logger = Logger.getLogger("ExyliaLib");
        logger.addHandler(count);
        try {
            for (int i = 0; i < 4; i++) {
                EntityType type = i % 2 == 0 ? EntityType.PIG : EntityType.COW;
                ClientMobs.of(plugin).spawn(viewer.player(), type, new Location(world, i, 64, 0));
            }
            FakeServer.tick(40);
        } finally {
            logger.removeHandler(count);
        }
        assertEquals(2, shown.size(), "both cows are drawn beside the pigs that cannot be");
        assertEquals(2, warnings.get(), "one line for each broken mob, not one every pass");
        assertFalse(shown.isEmpty());
    }
}
