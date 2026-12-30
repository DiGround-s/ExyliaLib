package net.exylia.lib.screen.internal;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.packet.internal.EntityClicks;
import net.exylia.lib.screen.Motion;
import net.exylia.lib.screen.Node;
import net.exylia.lib.screen.Screen;
import net.exylia.lib.screen.ScreenEvent;
import net.exylia.lib.screen.ScreenMarkup;
import net.exylia.lib.screen.ScreenSettings;
import net.exylia.lib.ui.MenuStyle;
import net.exylia.lib.ui.MenuStyles;
import org.bukkit.Location;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A screen shown in the world: what the crosshair reaches, what is sent, and which screens stay at the eyes. */
class BoardScreenTest {


    private PacketEventsAPI<?> previous;
    private Plugin plugin;
    private org.bukkit.World world;
    private FakePlayer viewer;
    private final List<List<?>> frames = new ArrayList<>();
    private final List<String> ran = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        previous = PacketEvents.getAPI();
        if (previous == null) PacketEvents.setAPI(new ScreenWireTest.MappingsOnly());
        FakeServer.install();
        FakeServer.reset();
        plugin = FakeServer.newPlugin("Boards", null);
        field(ScreenRuntime.class, "library").set(null, FakeServer.newPlugin("ExyliaLib", null));
        viewer = new FakePlayer("Viewer").at(new Location(world = FakeServer.newWorld("boards"), 0, 64, 0));
        viewer.inventory(Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{PlayerInventory.class},
                (self, method, args) -> FakeServer.defaultValue(method.getReturnType())));
        FakeServer.online(viewer.player());
    }

    @AfterEach
    void tearDown() throws Exception {
        MenuStyles.override(viewer.player(), null, null);
        ScreenRuntime.release(plugin);
        ScreenSettings.apply(null);
        field(ScreenRuntime.class, "library").set(null, null);
        FakeServer.reset();
        PacketEvents.setAPI(previous);
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private LiveScreen board(Screen screen) {
        AtomicInteger ids = new AtomicInteger(1000);
        LiveScreen live = new LiveScreen(plugin, viewer.player(), screen, new ScreenPackets.Wire(frames::add),
                ids::incrementAndGet, true);
        live.aim();
        live.start();
        FakeServer.tick(2);
        live.walked(0, 64, 0);
        return live;
    }

    /** Turns the viewer's crosshair to a layout pixel of a 400 by 225 screen. */
    private void look(LiveScreen live, double px, double py) {
        ScreenSettings.Board shape = new ScreenSettings.Board();
        double unit = shape.width() / Screen.WIDTH;
        var at = BoardSeat.of(viewer.player().getEyeLocation(), shape.distance(), 1)
                .point((px - Screen.WIDTH / 2) * unit, (Screen.HEIGHT / 2 - py) * unit);
        double dx = at.getX(), dy = at.getY() - viewer.player().getEyeLocation().getY(), dz = at.getZ();
        live.turned((float) Math.toDegrees(Math.atan2(-dx, dz)), (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))));
        FakeServer.tick(2);
    }

    private static void click(LiveScreen live, boolean right) {
        live.entityClick(new EntityClicks.Press(live.hitboxId(), !right,
                com.github.retrooper.packetevents.protocol.player.InteractionHand.MAIN_HAND, null, false));
        FakeServer.tick(2);
    }

    private void ran(ScreenEvent event) {
        ran.add(event.node() + " " + event.kind() + (event.shift() ? " shift" : ""));
    }

    private Screen buttons() {
        return Screen.of(session -> Node.column(
                Node.box().size(100, 30).background("#304050").id("a").onClick(this::ran),
                Node.box().size(100, 30).background("#304050").id("b").onClick(this::ran)).gap(20).padding(10));
    }

    @Test
    void theCrosshairClicksWhatItIsOnWithEitherButton() {
        LiveScreen live = board(buttons());
        look(live, 60, 25);
        click(live, false);
        click(live, true);
        look(live, 60, 75);
        click(live, false);
        assertEquals(List.of("a LEFT", "a RIGHT", "b LEFT"), ran);
        // Just off a button is still the button; well off any, nothing.
        look(live, 60, 43);
        click(live, false);
        look(live, 300, 180);
        click(live, false);
        assertEquals(4, ran.size());
        assertEquals("a LEFT", ran.get(3));
        assertTrue(live.open());
    }

    @Test
    void aSneakClickIsAShiftClickAndASneakAloneCloses() {
        LiveScreen live = board(buttons());
        look(live, 60, 25);
        // A fake player has no height: its eyes are given one, so a sneak drops them as it does in the game.
        try {
            field(LiveScreen.class, "eyeHeight").set(live, 1.62);
        } catch (Exception missing) {
            throw new AssertionError(missing);
        }
        live.shift(true);
        click(live, false);
        live.shift(false);
        FakeServer.tick(2);
        assertEquals(List.of("a LEFT shift"), ran, "the board sinks with the eyes: the same button is under the crosshair");
        assertTrue(live.open());
        live.shift(true);
        live.shift(false);
        FakeServer.tick(2);
        assertFalse(live.open());
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }

    @Test
    void theWheelScrollsTheListUnderTheCrosshair() {
        AtomicInteger steps = new AtomicInteger();
        LiveScreen live = board(Screen.of(session -> Node.column(
                Node.box().size(200, 100).background("#203040").onScroll(event -> steps.addAndGet(event.steps()))).padding(10)));
        look(live, 300, 200);
        live.wheel(1);
        FakeServer.tick(2);
        assertEquals(0, steps.get());
        look(live, 60, 60);
        live.wheel(3);
        FakeServer.tick(2);
        assertEquals(2, steps.get());
    }

    @Test
    void everythingSentStandsFixedOnTheBoardPicturesAndMotionIncluded() {
        Node picture = Node.image(2, 2, new int[]{0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFFFF});
        LiveScreen live = board(Screen.of(session -> Node.column(
                Node.text("words"), picture.size(20, 20),
                Node.box().size(40, 20).background("linear-gradient(to right, #ff0000, #0000ff)")
                        .animation(new Motion.Keyframes(List.of(new Motion.Frame(0, Motion.Transform.scale(1)),
                                new Motion.Frame(1, Motion.Transform.scale(1.1))), 20, Motion.Ease.LINEAR, true)))));
        int drawnAt = metadata().size();
        FakeServer.tick(20);
        assertTrue(metadata().size() > drawnAt, "the animation goes on");
        int texts = 0;
        for (WrapperPlayServerEntityMetadata data : metadata()) {
            for (var field : data.getEntityMetadata()) {
                if (field.getIndex() == 15) assertEquals((byte) 0, field.getValue(), "turned with the view");
                if (field.getIndex() == 23) texts++;
            }
        }
        assertTrue(texts > 8, "the picture's copies are drawn: " + texts);
        live.close();
    }

    @Test
    void everyPieceOfAButtonComesOutTogether() {
        LiveScreen live = board(Screen.of(session -> Node.column(Node.column(Node.text("Go")).size(100, 30).background("#304050")
                .hover("#506070").transition(new Motion.Transition(8, Motion.Ease.OUT, true)).id("a").onClick(this::ran)).padding(10)));
        // The opening's own zoom first.
        FakeServer.tick(10);
        frames.clear();
        look(live, 60, 25);
        // The fill and its words were there already: both glide, over the same ticks, with nothing the size of the fill new.
        Set<Object> paces = new HashSet<>();
        int gliding = 0;
        for (WrapperPlayServerEntityMetadata data : metadata()) {
            for (var field : data.getEntityMetadata()) {
                if (field.getIndex() == 9 && (int) field.getValue() > 0) {
                    paces.add(field.getValue());
                    gliding++;
                }
            }
        }
        assertEquals(Set.of(2), paces);
        assertTrue(gliding >= 2, "fill and words: " + gliding);
        live.close();
    }

    @Test
    void theBoardFollowsWithoutBeingDrawnAgain() {
        LiveScreen live = board(buttons());
        frames.clear();
        viewer.at(new Location(world, 0, 64, 3));
        live.walked(0, 64, 3);
        FakeServer.tick(4);
        Set<Integer> moved = new HashSet<>();
        for (List<?> frame : frames) {
            for (Object packet : frame) if (packet instanceof WrapperPlayServerEntityTeleport move) moved.add(move.getEntityId());
            assertTrue(frame.stream().noneMatch(p -> p instanceof com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity));
        }
        assertTrue(moved.size() > 4, "its pieces glide: " + moved.size());
        assertTrue(live.open());
    }

    @Test
    void readingThePointerTakesTheScreenToTheEyesAndItIsRemembered() {
        Screen game = Screen.of(session -> Node.box().size(100, 100).id("pond").background("#102030")).name("pond");
        LiveScreen live = board(game);
        assertFalse(ScreenRuntime.eyesOnly(plugin, game));
        assertNotNull(live.pointer("pond"));
        FakeServer.tick(4);
        assertFalse(live.board());
        assertTrue(live.open(), "the same session goes on");
        assertTrue(ScreenRuntime.eyesOnly(plugin, game));
        live.close();
    }

    @Test
    void anOpenScreenChangesBetweenTheEyesAndTheWorldKeepingItsState() {
        LiveScreen live = board(buttons());
        live.set("tab", "two");
        live.stand(false);
        FakeServer.tick(4);
        assertFalse(live.board());
        live.stand(true);
        FakeServer.tick(4);
        assertTrue(live.board());
        assertTrue(live.open());
        assertEquals("two", live.state("tab", ""));
        look(live, 60, 25);
        click(live, false);
        assertEquals(List.of("a LEFT"), ran);
        live.close();
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }

    @Test
    void besideAButtonOfADialogTheButtonIsStillClicked() {
        AtomicInteger yes = new AtomicInteger();
        LiveScreen live = board(buttons());
        live.confirm("Sure?", false, null, null, session -> yes.incrementAndGet());
        FakeServer.tick(2);
        Layout.Placed button = live.placedBox("~confirm.yes");
        assertNotNull(button);
        look(live, button.x() + button.w() / 2, button.y() + button.h() + 2);
        click(live, false);
        assertEquals(1, yes.get());
    }

    @Test
    void aGameAWindowOrAScreenThatSaysSoStaysAtTheEyes() {
        assertFalse(ScreenRuntime.eyesOnly(plugin, buttons()));
        assertTrue(ScreenRuntime.eyesOnly(plugin, buttons().fit(false)), "a timed game");
        assertTrue(ScreenRuntime.eyesOnly(plugin, buttons().flat(true)));
        assertTrue(ScreenRuntime.eyesOnly(plugin, ScreenMarkup.parse("g", "<screen flat><text>x</text></screen>", "").screen()));
        assertFalse(ScreenRuntime.eyesOnly(plugin, ScreenMarkup.parse("g", "<screen><text>x</text></screen>", "").screen()));
    }

    @Test
    void aPluginThatDoesNotKnowBoardsIsToldScreenAndDrawnInTheWorld() {
        MenuStyles styles = MenuStyles.of(plugin);
        MenuStyles.override(viewer.player(), null, MenuStyle.BOARD);
        assertEquals(MenuStyle.SCREEN, styles.chosen(viewer.player()), "nothing it does not know");
        assertEquals(MenuStyle.BOARD, styles.staffOverride(viewer.player()));
    }

    @Test
    void nobodyIsAskedToFitAWindowForABoard() {
        LiveScreen live = board(buttons());
        assertEquals(0, live.fitStep());
        assertFalse(live.canFit());
        live.fit(1);
        assertEquals(0, live.fitStep());
        live.close();
    }

    @Test
    void nothingThePlayerHoldsCanLeaveTheirHandsUnseen() {
        Set<DiggingAction> through = java.util.EnumSet.noneOf(DiggingAction.class);
        for (DiggingAction action : DiggingAction.values()) if (!ScreenPackets.stopped(action)) through.add(action);
        assertEquals(Set.of(DiggingAction.CANCELLED_DIGGING, DiggingAction.FINISHED_DIGGING, DiggingAction.RELEASE_USE_ITEM), through);
    }

    @Test
    void theHotbarAndTheOffHandStayEmptyInEitherNumbering() {
        for (int slot = 0; slot < 46; slot++) assertEquals(slot >= 36, ScreenPackets.bared(0, slot), "window slot " + slot);
        for (int slot = 0; slot < 41; slot++) assertEquals(slot < 9 || slot == 40, ScreenPackets.bared(-2, slot), "own slot " + slot);
        assertFalse(ScreenPackets.bared(3, 40), "another window's");
        assertFalse(ScreenPackets.bared(-1, -1), "the cursor");
    }

    @Test
    void usingTheInventoryOverABoardClosesItButNotAScreenAtTheEyes() {
        LiveScreen live = board(buttons());
        live.stand(false);
        FakeServer.tick(4);
        live.inventoryUsed();
        FakeServer.tick(2);
        assertTrue(live.open());
        live.stand(true);
        FakeServer.tick(4);
        live.inventoryUsed();
        FakeServer.tick(2);
        assertFalse(live.open());
    }

    @Test
    void anInventoryAlreadyOpenWhenTheBoardGoesUpDoesNotCloseItUntilTheClientPutItAway() throws Exception {
        LiveScreen live = board(buttons());
        field(LiveScreen.class, "shutAt").set(live, System.nanoTime());
        field(LiveScreen.class, "shutPing").set(live, 7);
        // A second click in it, or its close, sent before the client read ours.
        live.inventoryUsed();
        live.answered(6);
        live.inventoryUsed();
        FakeServer.tick(2);
        assertTrue(live.open());
        live.answered(7);
        live.inventoryUsed();
        FakeServer.tick(2);
        assertFalse(live.open());
        // An answer that never comes does not hold the inventory shut for good.
        LiveScreen mute = board(buttons());
        field(LiveScreen.class, "shutAt").set(mute, System.nanoTime() - 6_000_000_000L);
        field(LiveScreen.class, "shutPing").set(mute, 8);
        mute.inventoryUsed();
        FakeServer.tick(2);
        assertFalse(mute.open());
    }

    @Test
    @SuppressWarnings("unchecked")
    void closeInventoryClosesABoardOnlyWhereItsPluginAskedForOne() throws Exception {
        ThreadLocal<java.util.UUID> chest = (ThreadLocal<java.util.UUID>) field(ScreenRuntime.class, "AS_CHEST").get(null);
        List<Boolean> asChest = new ArrayList<>();
        LiveScreen live = board(Screen.of(session -> Node.column(Node.box().size(100, 30).background("#304050").id("a")
                .onClick(event -> asChest.add(chest.get() != null))).padding(10)));
        look(live, 60, 25);
        click(live, false);
        live.asked = true;
        click(live, false);
        assertEquals(List.of(false, true), asChest);
        live.close();
    }

    private List<WrapperPlayServerEntityMetadata> metadata() {
        List<WrapperPlayServerEntityMetadata> out = new ArrayList<>();
        for (List<?> frame : frames) {
            for (Object packet : frame) if (packet instanceof WrapperPlayServerEntityMetadata data) out.add(data);
        }
        return out;
    }
}
