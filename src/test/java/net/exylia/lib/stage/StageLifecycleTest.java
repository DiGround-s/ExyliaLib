package net.exylia.lib.stage;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.display.Displays;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the stages keep of a player goes when they leave, and what their next login draws stays. */
class StageLifecycleTest {

    private static final String[] KEPT = {"OPEN", "WATCHED", "SHOWING", "LIVE", "DARK"};

    private Plugin plugin;
    private World world;
    private FakePlayer viewer;
    private FakePlayer bystander;

    @BeforeEach
    void setUp() throws Exception {
        FakeServer.install();
        FakeServer.reset();
        Stage.releaseAll();
        plugin = FakeServer.newPlugin("StageLife", null);
        screens(FakeServer.newPlugin("ExyliaLib", null));
        world = FakeServer.newWorld("stage");
        viewer = new FakePlayer("Viewer").at(new Location(world, 0, 64, 0));
        bystander = new FakePlayer("Bystander").at(new Location(world, 2, 64, 0));
        FakeServer.online(viewer.player(), bystander.player());
    }

    @AfterEach
    void tearDown() throws Exception {
        Stage.releaseAll();
        screens(null);
        FakeServer.reset();
    }

    private static void screens(Plugin library) throws Exception {
        Field field = Class.forName("net.exylia.lib.screen.internal.ScreenRuntime").getDeclaredField("library");
        field.setAccessible(true);
        field.set(null, library);
    }

    /** A stage with a table on it; {@link Stage#table} itself needs the server's block registry. */
    @SuppressWarnings("unchecked")
    private Stage stage(Player who) throws Exception {
        Stage stage = new Stage(who, StagePlane.inFrontOf(new Location(world, 0, 64, 0), 1.62, 2.5, 0, 3, 3, 0.5, 0.45),
                Displays.of(plugin), 60_000L);
        ((Map<UUID, Set<Stage>>) kept("OPEN")).computeIfAbsent(who.getUniqueId(), id -> ConcurrentHashMap.newKeySet()).add(stage);
        return stage;
    }

    private static Object kept(String name) throws Exception {
        Field field = Stage.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }

    private static boolean keeps(String name, UUID id) throws Exception {
        Object kept = kept(name);
        return kept instanceof Map<?, ?> map ? map.containsKey(id) : ((Collection<?>) kept).contains(id);
    }

    /** The quit event as the library's listener gets it, and the moment after. */
    private void quit(FakePlayer who) throws Exception {
        who.disconnect();
        Constructor<?> closer = Class.forName("net.exylia.lib.screen.internal.ScreenRuntime$Closer").getDeclaredConstructor();
        closer.setAccessible(true);
        Listener listener = (Listener) closer.newInstance();
        Method onQuit = listener.getClass().getMethod("onQuit", PlayerQuitEvent.class);
        onQuit.setAccessible(true);
        onQuit.invoke(listener, new PlayerQuitEvent(who.player(), net.kyori.adventure.text.Component.empty(),
                PlayerQuitEvent.QuitReason.DISCONNECTED));
    }

    /** The same account logged in again: another Player with the same id. */
    private Player again(Player before) {
        Player fresh = new FakePlayer("Again").at(new Location(world, 0, 64, 0)).player();
        return (Player) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Player.class},
                (self, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> before.getUniqueId();
                    case "equals" -> self == args[0];
                    default -> method.invoke(fresh, args);
                });
    }

    @Test
    void aStageNobodyClosedIsNotKeptForAPlayerWhoLeft() throws Exception {
        Stage open = stage(viewer.player());
        Stage.watchers(viewer.player(), List.of(bystander.player()));
        Stage.outlines(viewer.player(), false);
        UUID id = viewer.player().getUniqueId();

        quit(viewer);
        FakeServer.online(bystander.player());
        FakeServer.tick(2);

        for (String name : KEPT) assertTrue(!keeps(name, id), name + " still knows who left");
        open.close();
    }

    @Test
    void aBystanderWhoLeftIsNoLongerInTheAudience() throws Exception {
        Stage open = stage(viewer.player());
        Stage.watchers(viewer.player(), List.of(bystander.player()));

        quit(bystander);
        FakeServer.online(viewer.player());
        FakeServer.tick(2);

        assertEquals(List.of(viewer.player()), open.audience());
        assertTrue(!keeps("WATCHED", viewer.player().getUniqueId()));
        assertTrue(keeps("OPEN", viewer.player().getUniqueId()), "the viewer's own screen stays");
    }

    @Test
    void aStageOfTheOldLoginClosedLateLeavesTheNewLoginsWatchers() throws Exception {
        Stage old = stage(viewer.player());
        Player again = again(viewer.player());
        quit(viewer);
        FakeServer.online(again, bystander.player());
        Stage.watchers(again, List.of(bystander.player()));
        Stage now = stage(again);

        old.close();
        FakeServer.tick(2);

        assertEquals(List.of(again, bystander.player()), now.audience());
        assertTrue(keeps("WATCHED", again.getUniqueId()), "watched in the new login");
        assertTrue(keeps("OPEN", again.getUniqueId()), "drawn in the new login");
    }

    @Test
    void aDisabledPluginLeavesNoStage() throws Exception {
        stage(viewer.player());
        Stage.outlines(viewer.player(), false);

        Stage.release(plugin);

        for (String name : KEPT) assertTrue(!keeps(name, viewer.player().getUniqueId()), name + " still knows the stage");
    }
}
