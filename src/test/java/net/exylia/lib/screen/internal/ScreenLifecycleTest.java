package net.exylia.lib.screen.internal;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.action.ActionResult;
import net.exylia.lib.action.Actions;
import net.exylia.lib.effect.Effects;
import net.exylia.lib.screen.Node;
import net.exylia.lib.screen.Screen;
import net.exylia.lib.screen.ScreenEvent;
import net.exylia.lib.screen.ScreenMarkup;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A screen ends with its viewer, its plugin and its first broken frame, and leaves nothing behind. */
class ScreenLifecycleTest {

    private PacketEventsAPI<?> previous;
    private Plugin plugin;
    private Plugin library;
    private World world;
    private FakePlayer viewer;
    private final List<Object> sent = new ArrayList<>();
    private final AtomicInteger warnings = new AtomicInteger();
    private final Handler counter = new Handler() {
        @Override public void publish(LogRecord record) {
            warnings.incrementAndGet();
        }
        @Override public void flush() { }
        @Override public void close() { }
    };

    @BeforeEach
    void setUp() throws Exception {
        previous = PacketEvents.getAPI();
        if (previous == null) PacketEvents.setAPI(new ScreenWireTest.MappingsOnly());
        FakeServer.install();
        FakeServer.reset();
        open().clear();
        plugin = FakeServer.newPlugin("ScreenLife", null);
        library = FakeServer.newPlugin("ExyliaLib", null);
        field(ScreenRuntime.class, "library").set(null, library);
        net.exylia.lib.effect.internal.SoundBuilder.onPlayed(ScreenRuntime::heard);
        world = FakeServer.newWorld("screens");
        viewer = player("Viewer");
        FakeServer.online(viewer.player());
        Logger.getLogger("ScreenLife").addHandler(counter);
    }

    @AfterEach
    void tearDown() throws Exception {
        Logger.getLogger("ScreenLife").removeHandler(counter);
        open().clear();
        Actions.releaseAll();
        field(ScreenRuntime.class, "library").set(null, null);
        sink(null);
        FakeServer.reset();
        PacketEvents.setAPI(previous);
    }

    private FakePlayer player(String name) {
        FakePlayer player = new FakePlayer(name).at(new Location(world, 0, 64, 0));
        player.inventory(Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{PlayerInventory.class},
                (self, method, args) -> FakeServer.defaultValue(method.getReturnType())));
        return player;
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, LiveScreen> open() throws Exception {
        return (Map<UUID, LiveScreen>) field(ScreenRuntime.class, "OPEN").get(null);
    }

    /** Makes the packet module say PacketEvents is there, or not. */
    private static void sink(Class<?> present) throws Exception {
        Class<?> type = Class.forName("net.exylia.lib.packet.internal.PacketSink");
        Method install = Class.forName("net.exylia.lib.packet.internal.PacketRuntime").getDeclaredMethod("install", type);
        install.setAccessible(true);
        install.invoke(null, present == null ? null : Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (self, method, args) -> FakeServer.defaultValue(method.getReturnType())));
    }

    private LiveScreen live(FakePlayer who, Screen screen) {
        AtomicInteger ids = new AtomicInteger(1000);
        return new LiveScreen(plugin, who.player(), screen, new ScreenPackets.Wire(sent::add), ids::incrementAndGet);
    }

    private void quit(FakePlayer who) {
        new ScreenRuntime.Closer().onQuit(new PlayerQuitEvent(who.player(), net.kyori.adventure.text.Component.empty(),
                PlayerQuitEvent.QuitReason.DISCONNECTED));
    }

    private static Screen plain() {
        return Screen.of(session -> Node.column(Node.text("hello")));
    }

    // ── A viewer who cannot see it ────────────────────────────────────────

    @Test
    void nothingOpensForAClientThatCannotDrawIt() throws Exception {
        sink(Object.class);
        Player bedrock = bedrock(viewer.player());
        assertFalse(net.exylia.lib.ui.MenuStyles.canShowScreens(bedrock));
        assertNull(ScreenRuntime.open(plugin, bedrock, plain()), "a session nobody sees");
        assertFalse(ScreenRuntime.isOpen(bedrock.getUniqueId()));
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }

    @Test
    void noBoardFollowsAClientThatCannotDrawIt() throws Exception {
        sink(Object.class);
        assertNull(ScreenRuntime.open(plugin, bedrock(viewer.player()), plain(), true, true));
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }

    @Test
    void nothingOpensForSomeoneWhoLeft() throws Exception {
        sink(Object.class);
        viewer.disconnect();
        assertNull(ScreenRuntime.open(plugin, viewer.player(), plain()));
        assertFalse(ScreenRuntime.isOpen(viewer.player().getUniqueId()));
    }

    /** The same player as Floodgate signs them in: an id with nothing in its high bits. */
    private static Player bedrock(Player java) {
        UUID id = new UUID(0, 42);
        return (Player) Proxy.newProxyInstance(ScreenLifecycleTest.class.getClassLoader(), new Class<?>[]{Player.class},
                (self, method, args) -> method.getName().equals("getUniqueId") ? id
                        : method.getName().equals("equals") ? self == args[0] : method.invoke(java, args));
    }

    // ── Leaving ───────────────────────────────────────────────────────────

    @Test
    void aQuitLeavesNoTaskNoPacketAndNoReference() throws Exception {
        LiveScreen live = live(viewer, plain());
        open().put(viewer.player().getUniqueId(), live);
        live.start();
        FakeServer.tick(5);
        viewer.disconnect();
        sent.clear();
        quit(viewer);
        assertFalse(live.open());
        FakeServer.tick(60);
        assertEquals(0, sent.size(), "nothing is written to a connection that is gone");
        assertEquals(0, FakeServer.liveRepeatingTasks());

        WeakReference<Object> gone = new WeakReference<>(viewer.player());
        viewer = null;
        live = null;
        FakeServer.reset();
        for (int i = 0; i < 40 && gone.get() != null; i++) {
            System.gc();
            Thread.sleep(25);
        }
        assertNull(gone.get(), "the player is still referenced");
    }

    @Test
    void aScreenOpenedByALaterQuitListenerIsClosed() throws Exception {
        quit(viewer);
        LiveScreen late = live(viewer, plain());
        open().put(viewer.player().getUniqueId(), late);
        late.start();
        viewer.disconnect();
        FakeServer.online();
        FakeServer.tick(3);
        assertFalse(late.open());
        assertFalse(ScreenRuntime.isOpen(viewer.player().getUniqueId()));
        assertFalse(ScreenRuntime.shielded(viewer.player().getUniqueId()), "nobody left to shield from the anticheat");
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }

    // ── A frame that fails ────────────────────────────────────────────────

    @Test
    void aFrameThatCannotBeLaidOutClosesTheScreenOnce() {
        AtomicInteger renders = new AtomicInteger();
        LiveScreen live = live(viewer, Screen.of(session -> {
            renders.incrementAndGet();
            Node box = Node.column(Node.text("a"));
            box.add(box);
            return box;
        }));
        live.start();
        try {
            FakeServer.tick(80);
        } catch (StackOverflowError unhandled) {
            // What the server's log got, every second.
        }
        assertFalse(live.open());
        assertEquals(1, renders.get());
        assertEquals(1, warnings.get());
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }

    @Test
    void aBoardThatFailsToRenderSaysSoOnceAndTheOthersGoOn() {
        AtomicInteger good = new AtomicInteger();
        FakePlayer other = player("Other");
        Screen screen = Screen.of(session -> {
            if (session.viewer().getName().equals("Viewer")) throw new IllegalStateException("broken placeholder");
            good.incrementAndGet();
            return Node.text("fine");
        });
        WorldBoard board = new WorldBoard(plugin, new Location(world, 0, 65, 3), screen, 4);
        AtomicInteger ids = new AtomicInteger(5000);
        WorldBoard.View broken = board.new View(viewer.player(), new ScreenPackets.Wire(sent::add), ids::incrementAndGet);
        WorldBoard.View fine = board.new View(other.player(), new ScreenPackets.Wire(sent::add), ids::incrementAndGet);
        for (int i = 0; i < 5; i++) {
            broken.redraw();
            fine.redraw();
            try {
                FakeServer.tick(1);
            } catch (IllegalStateException unhandled) {
                // Logged by the server on every redraw.
            }
        }
        assertEquals(5, good.get());
        assertEquals(1, warnings.get(), "once until it works again");
    }

    // ── A refused click ───────────────────────────────────────────────────

    private List<String> press(ActionResult result, Runnable says) {
        Actions.of(plugin, "life").registerSync("try", (context, args) -> {
            says.run();
            return result;
        });
        Screen screen = ScreenMarkup.parse("refused", "<screen><button id=\"go\" action=\"life:try\">Go</button></screen>", "")
                .screen();
        LiveScreen live = live(viewer, screen);
        live.start();
        FakeServer.tick(2);
        viewer.clear();
        Node button = Layout.lay(screen.render().apply(live), screen.width(), screen.height()).stream()
                .map(Layout.Placed::node).filter(node -> node.onClick() != null).findFirst().orElseThrow();
        button.onClick().accept(new ScreenEvent(live, ScreenEvent.Kind.LEFT, 0, "go", null));
        FakeServer.tick(4);
        live.close();
        return viewer.sounds();
    }

    @Test
    void aRefusedActionIsHeard() {
        assertEquals(List.of("entity.villager.no"), press(ActionResult.denied("no permission"), () -> { }));
    }

    @Test
    void aFailedActionIsHeard() {
        assertEquals(List.of("entity.villager.no"), press(ActionResult.failed("broken"), () -> { }));
    }

    @Test
    void aRefusalThatAlreadySoundedIsNotDoubled() {
        Runnable message = () -> Effects.sound("block.note_block.bass").show(viewer.player());
        assertEquals(List.of("block.note_block.bass"), press(ActionResult.denied("no permission"), message));
    }

    @Test
    void anActionThatWorkedAddsNoSound() {
        assertEquals(List.of(), press(ActionResult.success(), () -> { }));
    }

    // ── Whom a screen hid ─────────────────────────────────────────────────

    private static void join(Player joined) {
        new ScreenRuntime.Closer().onJoin(new org.bukkit.event.player.PlayerJoinEvent(joined,
                net.kyori.adventure.text.Component.empty()));
    }

    private static Map<?, ?> reveal() throws Exception {
        return (Map<?, ?>) field(ScreenRuntime.class, "REVEAL").get(null);
    }

    /** The viewer, writing down who they are shown again and by which plugin. */
    private static Player watching(Player viewer, List<Object> shown) {
        return (Player) Proxy.newProxyInstance(ScreenLifecycleTest.class.getClassLoader(), new Class<?>[]{Player.class},
                (self, method, args) -> {
                    if (method.getName().equals("showPlayer")) return shown.add(List.of(args)) ? null : null;
                    return method.getName().equals("equals") ? self == args[0] : method.invoke(viewer, args);
                });
    }

    @Test
    void whoAScreenHidIsShownAgainEvenByADisabledPlugin() throws Exception {
        List<Object> shown = new ArrayList<>();
        Player watching = watching(viewer.player(), shown);
        FakePlayer back = player("Back");
        ScreenRuntime.revealOnJoin(watching, back.player().getUniqueId(), plugin);
        FakeServer.disable(plugin);
        FakeServer.online(watching, back.player());

        join(back.player());
        FakeServer.tick(1);

        assertEquals(List.of(List.of(plugin, back.player())), shown, "the player who came back is seen");
        assertTrue(reveal().isEmpty());
    }

    @Test
    void whomAScreenHidDoesNotKeepAnUnloadedPlugin() throws Exception {
        UUID away = UUID.randomUUID();
        WeakReference<Plugin> unloaded = hiddenByAPluginThatGoes(away);
        for (int i = 0; i < 50 && unloaded.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }
        try {
            assertNull(unloaded.get(), "only the pending reveal knows this plugin");
        } finally {
            reveal().clear();
        }
    }

    private WeakReference<Plugin> hiddenByAPluginThatGoes(UUID away) {
        Plugin goes = (Plugin) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Plugin.class},
                (self, method, args) -> method.getName().equals("hashCode") ? 1 : FakeServer.defaultValue(method.getReturnType()));
        ScreenRuntime.revealOnJoin(viewer.player(), away, goes);
        return new WeakReference<>(goes);
    }
}
