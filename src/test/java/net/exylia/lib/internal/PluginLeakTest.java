package net.exylia.lib.internal;

import net.exylia.lib.ExyliaLib;
import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.block.fill.BlockFills;
import net.exylia.lib.camera.Cameras;
import net.exylia.lib.dialogue.Dialogue;
import net.exylia.lib.dialogue.internal.DialogueRuntime;
import net.exylia.lib.display.Indicators;
import net.exylia.lib.guide.GuidePlaces;
import net.exylia.lib.hud.HudTiming;
import net.exylia.lib.hud.Huds;
import net.exylia.lib.queue.Queues;
import net.exylia.lib.screen.Screens;
import net.exylia.lib.session.Loggers;
import net.exylia.lib.session.Stays;
import net.exylia.lib.spatial.crate.CrateScene;
import net.exylia.lib.spectate.Spectators;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.tracker.Trackers;
import net.exylia.lib.ui.MenuStyles;
import net.exylia.lib.util.teleport.TeleportDirection;
import net.exylia.lib.util.teleport.TeleportRequestTicket;
import net.exylia.lib.util.teleport.internal.TpaBook;
import org.bukkit.entity.Player;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.LogRecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A plugin of its own class loader goes through the library's real disable, and nothing keeps it afterwards. */
class PluginLeakTest {

    private final List<LogRecord> failures = new ArrayList<>();
    private ExyliaLib library;
    private CompletableFuture<HudTiming.Result> timing;

    @BeforeEach
    void setUp() throws Exception {
        FakeServer.install();
        FakeServer.reset();
        library = library();
    }

    @AfterEach
    void tearDown() {
        FakeServer.reset();
        Tasks.releaseAll();
    }

    @Test
    @DisplayName("nothing static keeps a disabled plugin or its class loader")
    void disabledPluginIsCollected() throws Exception {
        FakePlayer player = new FakePlayer("Watcher");
        FakeServer.online(player.player());
        WeakReference<?>[] gone = useAndDisable(player);

        FakeServer.reset();
        for (int i = 0; i < 50 && (gone[0].get() != null || gone[1].get() != null); i++) {
            System.gc();
            Thread.sleep(20);
        }
        assertNull(gone[0].get(), "the plugin is still held");
        assertNull(gone[1].get(), "its class loader is still held");
        assertEquals(HudTiming.Outcome.CANCELLED, timing.getNow(null).outcome(), "whoever waited got an answer");
        // Without a registry an ItemStack cannot be made, so this one module fails here: every step after it still ran.
        failures.removeIf(failure -> failure.getMessage().contains(" Models "));
        for (LogRecord failure : failures) throw new AssertionError(failure.getMessage(), failure.getThrown());
    }

    @Test
    @DisplayName("a plugin reloaded in the same tick gets objects of its own, and the late release leaves them alone")
    void reloadInOneTick() throws Exception {
        Plugin first = FakeServer.newPlugin("Reloaded");
        Screens screens = Screens.of(first);
        Huds huds = Huds.of(first);
        BlockFills fills = BlockFills.of(first);
        CrateScene scene = CrateScene.of(first);
        Queues.Queue queue = queue(first);

        phase("onPluginDisable", new PluginDisableEvent(first));
        FakeServer.disable(first);
        Plugin second = FakeServer.newPlugin("Reloaded");
        Screens fresh = Screens.of(second);
        assertNotSame(screens, fresh);
        assertNotSame(huds, Huds.of(second));
        assertNotSame(fills, BlockFills.of(second));
        assertNotSame(scene, CrateScene.of(second));
        Queues.Queue renewed = queue(second);
        assertNotSame(queue, renewed);

        phase("releaseAfterDisable", first);
        assertTrue(Screens.of(second) == fresh);
        assertTrue(Queues.all(second).contains(renewed));
        phase("releaseAfterDisable", second);
        assertTrue(Queues.all(second).isEmpty());
    }

    @Test
    @DisplayName("what a cancelled run or dialogue schedules is done, whether the plugin ends it or the library does")
    void workOfACancelledCallbackIsNotLost() throws Exception {
        Plugin plugin = FakeServer.newPlugin("Talker");
        FakePlayer kept = new FakePlayer("Kept");
        FakePlayer ended = new FakePlayer("Ended");
        FakeServer.online(kept.player(), ended.player());
        List<String> done = new ArrayList<>();
        HudTiming.of("left").start(plugin, kept.player()).future()
                .thenRun(() -> Tasks.of(plugin).run(() -> done.add("run left to the library")));
        HudTiming.Run own = HudTiming.of("own").start(plugin, ended.player());
        own.future().thenRun(() -> Tasks.of(plugin).run(() -> done.add("run ended in onDisable")));
        talk(plugin, kept.player()).thenRun(() -> Tasks.of(plugin).run(() -> done.add("dialogue left to the library")));

        phase("onPluginDisable", new PluginDisableEvent(plugin));
        FakeServer.disable(plugin);
        own.cancel();
        assertEquals(List.of("run ended in onDisable"), done);
        phase("releaseAfterDisable", plugin);
        assertEquals(List.of("run ended in onDisable", "dialogue left to the library", "run left to the library"), done);
    }

    /** A dialogue on the HUD, which a fake server cannot draw: opened as the runtime keeps it. */
    @SuppressWarnings("unchecked")
    private static CompletableFuture<Dialogue.Result> talk(Plugin plugin, Player player) throws Exception {
        Class<?> type = Class.forName("net.exylia.lib.dialogue.internal.DialogueRuntime$Talk");
        Constructor<?> made = type.getDeclaredConstructor(Plugin.class, Player.class, Dialogue.class);
        made.setAccessible(true);
        Object talk = made.newInstance(plugin, player, null);
        Field open = DialogueRuntime.class.getDeclaredField("TALKS");
        open.setAccessible(true);
        ((Map<UUID, Object>) open.get(null)).put(player.getUniqueId(), talk);
        Field future = type.getDeclaredField("future");
        future.setAccessible(true);
        return (CompletableFuture<Dialogue.Result>) future.get(talk);
    }

    /** In a method of its own so no local of the test keeps what is looked for. */
    private WeakReference<?>[] useAndDisable(FakePlayer player) throws Exception {
        ClassLoader loader = new URLClassLoader(new URL[0], PluginLeakTest.class.getClassLoader());
        Plugin plugin = pluginOf(loader, "Leaky");
        Screens.of(plugin);
        Huds.of(plugin);
        BlockFills.of(plugin);
        CrateScene.of(plugin);
        Indicators.of(plugin);
        MenuStyles.of(plugin).boards(true);
        Stays.of(plugin);
        Loggers.of(plugin);
        Spectators.of(plugin);
        Trackers.of(plugin);
        queue(plugin);
        GuidePlaces.register(plugin, "leaky", (viewer, key) -> plugin.isEnabled() ? viewer.getLocation() : null);
        Cameras.of(plugin).hidePlayers(player.player());
        TpaBook.put(new TeleportRequestTicket(UUID.randomUUID(), player.player().getUniqueId(),
                TeleportDirection.values()[0], Instant.now().plusSeconds(600), plugin));
        timing = HudTiming.of("leaky").start(plugin, player.player()).future();

        phase("onPluginDisable", new PluginDisableEvent(plugin));
        FakeServer.disable(plugin);
        phase("releaseAfterDisable", plugin);
        return new WeakReference<?>[]{new WeakReference<>(plugin), new WeakReference<>(loader)};
    }

    private static Queues.Queue queue(Plugin plugin) {
        return Queues.of(plugin, "duels", () -> {
            throw new IllegalStateException(plugin.getName());
        }, formed -> plugin.getLogger().info("formed"));
    }

    private static Plugin pluginOf(ClassLoader loader, String name) {
        Plugin real = FakeServer.newPlugin(name);
        return (Plugin) Proxy.newProxyInstance(loader, new Class<?>[]{Plugin.class},
                (proxy, method, args) -> method.invoke(real, args));
    }

    private void phase(String method, Object argument) throws Exception {
        Class<?> type = argument instanceof PluginDisableEvent ? PluginDisableEvent.class : Plugin.class;
        Method phase = ExyliaLib.class.getDeclaredMethod(method, type);
        phase.setAccessible(true);
        phase.invoke(library, argument);
    }

    /** The library's plugin object without its constructor, which only a server's class loader may call. */
    private ExyliaLib library() throws Exception {
        Field unsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        ExyliaLib made = (ExyliaLib) ((sun.misc.Unsafe) unsafe.get(null)).allocateInstance(ExyliaLib.class);
        PluginDescriptionFile description = new PluginDescriptionFile("ExyliaLib", "1.0-test", "test.Main");
        set(made, "description", description);
        set(made, "pluginMeta", description);
        set(made, "server", org.bukkit.Bukkit.getServer());
        set(made, "isEnabled", true);
        set(made, "logger", TeardownTest.recording(failures));
        assertFalse(made.getName().isEmpty());
        return made;
    }

    private static void set(JavaPlugin plugin, String name, Object value) throws Exception {
        Field field = JavaPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(plugin, value);
    }
}
