package net.exylia.lib.spatial;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Pointers end with whoever and whatever they belong to, and one that fails takes no other with it. */
class SpatialLifecycleTest {

    private Plugin plugin;
    private FakePlayer viewer;
    private final List<String> ended = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        FakeServer.install();
        FakeServer.reset();
        ended.clear();
        plugin = FakeServer.newPlugin("SpatialLife", null);
        library(FakeServer.newPlugin("ExyliaLib", null));
        World world = FakeServer.newWorld("spatial");
        viewer = new FakePlayer("Viewer").at(new Location(world, 0, 64, 0));
        FakeServer.online(viewer.player());
    }

    @AfterEach
    void tearDown() throws Exception {
        SpatialInput.releaseAll();
        net.exylia.lib.action.Actions.releaseAll();
        library(null);
        FakeServer.reset();
    }

    private static void library(Plugin value) throws Exception {
        Field library = SpatialMenus.class.getDeclaredField("library");
        library.setAccessible(true);
        library.set(null, value);
    }

    private static int observers() {
        try {
            Field f = SpatialInput.class.getDeclaredField("OBSERVERS");
            f.setAccessible(true);
            return ((Map<?, ?>) f.get(null)).size();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void quit() {
        new SpatialInput.Listen().onQuit(new PlayerQuitEvent(viewer.player(), net.kyori.adventure.text.Component.empty(),
                PlayerQuitEvent.QuitReason.DISCONNECTED));
    }

    @Test
    void anOnEndThatThrowsDoesNotKeepTheOthers() {
        SpatialInput input = SpatialInput.of(plugin);
        input.observe(viewer.player()).onEnd(end -> {
            throw new IllegalStateException("broken game");
        });
        input.observe(viewer.player()).onEnd(end -> ended.add(end.name()));
        quit();
        assertEquals(List.of("QUIT"), ended);
        assertEquals(0, observers());
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }

    @Test
    void aDisableGoesOnPastABrokenPointer() {
        SpatialInput input = SpatialInput.of(plugin);
        input.observe(viewer.player()).onEnd(end -> {
            throw new IllegalStateException("broken game");
        });
        input.observe(viewer.player()).onEnd(end -> ended.add(end.name()));
        SpatialInput.release(plugin);
        assertEquals(List.of("DISABLED"), ended);
        assertEquals(0, observers());
    }

    @Test
    void aPointerMadeForSomeoneWhoLeftIsNotKept() {
        viewer.disconnect();
        SpatialPointer late = SpatialInput.of(plugin).observe(viewer.player()).onEnd(end -> ended.add(end.name()));
        FakeServer.tick(3);
        assertFalse(late.isAttached());
        assertEquals(List.of("QUIT"), ended);
        assertEquals(0, observers());
    }

    @Test
    void aPointerMadeByALaterQuitListenerIsNotKept() {
        quit();
        SpatialInput.of(plugin).observe(viewer.player());
        viewer.disconnect();
        FakeServer.tick(3);
        assertEquals(0, observers());
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }
}
