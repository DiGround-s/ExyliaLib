package net.exylia.lib.screen.internal;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.action.ActionResult;
import net.exylia.lib.action.Actions;
import net.exylia.lib.screen.ScreenMarkup;
import net.exylia.lib.ui.UiEntry;
import org.bukkit.Location;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which box a key reaches: the hold under the cursor, the box bound to it, or nothing under an overlay. */
class ScreenKeysTest {

    private static final int A = 2;
    private static final int SPACE = 16;
    private static final int HOLD = 24;
    private static final String BID = "<button id=\"bid\" key=\"space\" action=\"keys:run bid\">Bid</button>";
    private static final String BUY = "<button id=\"buy\" action=\"keys:run buy\" action-hold=\"24t\">Hold to buy</button>";

    private PacketEventsAPI<?> previous;
    private Plugin plugin;
    /** Held here: a Location only has a weak reference to its world. */
    private org.bukkit.World world;
    private FakePlayer viewer;
    private final List<String> ran = new ArrayList<>();
    private LiveScreen live;

    @BeforeEach
    void setUp() throws Exception {
        previous = PacketEvents.getAPI();
        if (previous == null) PacketEvents.setAPI(new ScreenWireTest.MappingsOnly());
        FakeServer.install();
        FakeServer.reset();
        plugin = FakeServer.newPlugin("ScreenKeys", null);
        field(ScreenRuntime.class, "library").set(null, FakeServer.newPlugin("ExyliaLib", null));
        viewer = new FakePlayer("Viewer").at(new Location(world = FakeServer.newWorld("keys"), 0, 64, 0));
        viewer.inventory(Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{PlayerInventory.class},
                (self, method, args) -> FakeServer.defaultValue(method.getReturnType())));
        FakeServer.online(viewer.player());
        Actions.of(plugin, "keys").registerSync("run", (context, args) -> {
            ran.add(String.join(" ", args.values()));
            return ActionResult.success();
        });
    }

    @AfterEach
    void tearDown() throws Exception {
        if (live != null) live.close();
        Actions.releaseAll();
        field(ScreenRuntime.class, "library").set(null, null);
        FakeServer.reset();
        PacketEvents.setAPI(previous);
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private void open(String body) {
        open(ScreenMarkup.parse("keys", "<screen><column>" + body + "</column></screen>", ""));
    }

    private void open(ScreenMarkup markup) {
        assertEquals(List.of(), markup.problems());
        AtomicInteger ids = new AtomicInteger(1000);
        live = new LiveScreen(plugin, viewer.player(), markup.screen(), new ScreenPackets.Wire(packet -> { }), ids::incrementAndGet);
        live.start();
        FakeServer.tick(3);
    }

    /** Puts the cursor on a box's centre, as a mouse move does. */
    private void point(String id) throws Exception {
        Object view = field(LiveScreen.class, "view").get(live);
        Method placed = view.getClass().getDeclaredMethod("placed");
        placed.setAccessible(true);
        for (Object one : (List<?>) placed.invoke(view)) {
            Layout.Placed box = (Layout.Placed) one;
            if (!id.equals(box.node().id())) continue;
            double unit = field(LiveScreen.class, "unit").getDouble(live);
            field(LiveScreen.class, "cursorX").setDouble(live, (box.x() + box.w() / 2 - live.screen().width() / 2) * unit);
            field(LiveScreen.class, "cursorY").setDouble(live, (live.screen().height() / 2 - box.y() - box.h() / 2) * unit);
            for (String name : new String[]{"pointerMoved", "hoverMoved"}) {
                Method moved = LiveScreen.class.getDeclaredMethod(name);
                moved.setAccessible(true);
                moved.invoke(live);
            }
            FakeServer.tick(2);
            return;
        }
        throw new AssertionError("no box " + id);
    }

    private Object hold() throws Exception {
        return field(LiveScreen.class, "hold").get(live);
    }

    private void tap(int key) {
        live.keys(key);
        live.keys(0);
        FakeServer.tick(3);
    }

    // ── The hold under the cursor and the box bound to Space ──────────────

    @Test
    void theHoldUnderTheCursorBeatsTheBoxBoundToSpace() throws Exception {
        open(BID + BUY);
        point("buy");
        live.keys(SPACE);
        FakeServer.tick(3);
        assertEquals(List.of(), ran, "nothing before it is full");
        FakeServer.tick(HOLD);
        assertEquals(List.of("buy"), ran);
    }

    @Test
    void lettingGoEarlyRunsNeither() throws Exception {
        open(BID + BUY);
        point("buy");
        tap(SPACE);
        FakeServer.tick(HOLD);
        assertEquals(List.of(), ran);
    }

    @Test
    void aDisabledHoldUnderTheCursorTakesSpaceAndRefuses() throws Exception {
        open(BID + BUY.replace("<button", "<button disabled=\"true\""));
        point("buy");
        viewer.clear();
        live.keys(SPACE);
        FakeServer.tick(HOLD + 5);
        assertEquals(List.of(), ran);
        assertEquals(true, viewer.sounds().contains("entity.villager.no"), "the refusal is heard");
    }

    @Test
    void aTooltipInsideTheHoldButtonIsStillTheButton() throws Exception {
        open(BID + "<column id=\"buy\" action=\"keys:run buy\" action-hold=\"24t\"><text id=\"price\" tooltip=\"Taxes included\">$250</text></column>");
        point("price");
        live.keys(SPACE);
        FakeServer.tick(HOLD + 5);
        assertEquals(List.of("buy"), ran);
    }

    @Test
    void withTheCursorElsewhereSpaceClicksItsBox() throws Exception {
        open(BID + BUY + "<button id=\"other\" action=\"keys:run other\">Other</button>");
        point("other");
        tap(SPACE);
        assertEquals(List.of("bid"), ran);
    }

    @Test
    void aHoldBoundToSpaceStillWorksFromAnywhere() throws Exception {
        open(BUY.replace("<button", "<button key=\"space\"") + "<button id=\"other\" action=\"keys:run other\">Other</button>");
        point("other");
        live.keys(SPACE);
        FakeServer.tick(HOLD + 5);
        assertEquals(List.of("buy"), ran);
    }

    // ── Overlays and the screen's own keys ────────────────────────────────

    private static final String ASK = "<modal if=\"ask\"><text>Sure?</text></modal>";

    @Test
    void nothingUnderADialogTakesAKeyOrStartsAHold() throws Exception {
        open(BID + BUY + "<button id=\"page\" key=\"a\" action=\"keys:run page\">A</button>" + ASK);
        point("buy");
        live.set("ask", true);
        FakeServer.tick(3);
        live.keys(SPACE | A);
        FakeServer.tick(2);
        assertNull(hold(), "the cursor has not moved, but the dialog is over the button");
        FakeServer.tick(HOLD + 5);
        assertEquals(List.of(), ran);
    }

    @Test
    void aDialogThatOpensEndsTheHoldForGood() throws Exception {
        open(BID + BUY + ASK);
        point("buy");
        live.keys(SPACE);
        FakeServer.tick(4);
        assertNotNull(hold());
        live.set("ask", true);
        FakeServer.tick(4);
        live.set("ask", null);
        FakeServer.tick(HOLD + 5);
        assertEquals(List.of(), ran);
    }

    @Test
    void aTourEndsTheHold() throws Exception {
        open(BID + BUY);
        point("buy");
        live.keys(SPACE);
        FakeServer.tick(4);
        live.coach(List.of(new net.exylia.lib.screen.ScreenSession.Mark("buy", "This buys")), null);
        FakeServer.tick(4);
        assertNull(hold());
        FakeServer.tick(HOLD + 5);
        assertEquals(List.of(), ran);
    }

    @Test
    void sprintAndJumpOnlyOpensTheSettings() throws Exception {
        open(BID + BUY);
        point("buy");
        live.sprint(true);
        live.keys(SPACE);
        FakeServer.tick(4);
        assertEquals(true, field(LiveScreen.class, "settingsOpen").getBoolean(live));
        assertNull(hold());
        FakeServer.tick(HOLD + 5);
        live.keys(0);
        live.sprint(false);
        tap(SPACE);
        assertEquals(List.of(), ran, "nor under the open panel");
    }

    @Test
    void theSettingsOpenedDuringAHoldEndIt() throws Exception {
        open(BID + BUY.replace("<button", "<button key=\"a\""));
        live.keys(A);
        FakeServer.tick(4);
        assertNotNull(hold());
        live.sprint(true);
        live.keys(A | SPACE);
        FakeServer.tick(3);
        live.keys(A);
        live.keys(A | SPACE);
        FakeServer.tick(HOLD + 5);
        assertEquals(false, field(LiveScreen.class, "settingsOpen").getBoolean(live));
        assertEquals(List.of(), ran);
    }

    @Test
    void anInputOpenedDuringAHoldEndsIt() throws Exception {
        open(BID + BUY);
        point("buy");
        live.keys(SPACE);
        FakeServer.tick(4);
        live.aside(CompletableFuture::new);
        FakeServer.tick(HOLD + 5);
        assertEquals(List.of(), ran, "nothing is bought behind an input");
    }

    @Test
    void aClosedScreenFinishesNoHold() throws Exception {
        open(BID + BUY);
        point("buy");
        live.keys(SPACE);
        FakeServer.tick(4);
        live.shift(true);
        FakeServer.tick(HOLD + 5);
        assertEquals(false, live.open());
        assertEquals(List.of(), ran);
    }

    // ── A render during the hold ──────────────────────────────────────────

    private final List<UiEntry> rows = new ArrayList<>();

    private void listing(String id, int seconds) {
        rows.clear();
        rows.add(UiEntry.of(new Object()).with("id", id).with("left", seconds).build());
    }

    private ScreenMarkup market(String action) {
        return ScreenMarkup.parse("keys", "<screen><column>" + BID + "<detail source=\"rows\" key=\"id\" state=\"pick\">"
                + "<button id=\"buy\" action=\"" + action + "\" action-hold=\"24t\">Hold to buy</button>"
                + "<text>%left%s</text></detail></column></screen>", "").rows("rows", session -> List.copyOf(rows));
    }

    @Test
    void aHoldEndsWhenItsButtonComesToBuySomethingElse() throws Exception {
        // The second listing is told apart by the row alone: the action does not name it.
        for (String action : List.of("keys:run buy %id%", "keys:run buy")) {
            listing("one", 9);
            open(market(action));
            point("buy");
            live.keys(SPACE);
            FakeServer.tick(4);
            assertNotNull(hold());
            listing("two", 9);
            live.redraw();
            FakeServer.tick(HOLD + 5);
            assertEquals(List.of(), ran, action);
            live.keys(0);
            live.close();
        }
    }

    @Test
    void aHoldGoesOnWhileItsRowCountsDown() throws Exception {
        listing("one", 9);
        open(market("keys:run buy"));
        point("buy");
        live.keys(SPACE);
        FakeServer.tick(4);
        listing("one", 8);
        live.redraw();
        FakeServer.tick(HOLD + 5);
        assertEquals(List.of("buy"), ran);
    }

    @Test
    void outsideRowsAnAmountMayMoveDuringTheHoldButNotWhatItRuns() throws Exception {
        Map<String, String> values = new java.util.HashMap<>(Map.of("max", "5", "what", "rebirth"));
        open(ScreenMarkup.parse("keys", "<screen><column><button id=\"buy\" action=\"keys:run %what% %max%\""
                + " action-hold=\"24t\">Hold</button></column></screen>", "")
                .value("max", session -> values.get("max")).value("what", session -> values.get("what")));
        point("buy");
        live.keys(SPACE);
        FakeServer.tick(4);
        values.put("max", "1,250");
        live.redraw();
        FakeServer.tick(HOLD + 5);
        assertEquals(1, ran.size());
        assertTrue(ran.get(0).startsWith("rebirth"), ran.toString());
        live.keys(0);
        ran.clear();

        live.keys(SPACE);
        FakeServer.tick(4);
        values.put("what", "prestige");
        live.redraw();
        FakeServer.tick(HOLD + 5);
        assertEquals(List.of(), ran);
    }

    @Test
    void aHoldEndsWhenAnotherButtonTakesItsPlace() throws Exception {
        open("<button id=\"cancel\" if=\"moved\" action=\"keys:run cancel\">Hold to buy</button>" + BUY
                + "<button id=\"last\" if=\"not moved\" action=\"keys:run last\">Hold to buy</button>");
        point("buy");
        live.keys(SPACE);
        FakeServer.tick(4);
        live.set("moved", true);
        FakeServer.tick(4);
        assertNull(hold());
        FakeServer.tick(HOLD);
        assertEquals(List.of(), ran);
    }

    @Test
    void aHoldEndsWhenItsButtonIsDisabled() throws Exception {
        open(BID + BUY.replace("<button", "<button disabled=\"${sold}\""));
        point("buy");
        live.keys(SPACE);
        FakeServer.tick(4);
        live.set("sold", true);
        FakeServer.tick(4);
        assertNull(hold());
        FakeServer.tick(HOLD);
        assertEquals(List.of(), ran);
    }

    // ── Two pagers on the same keys ───────────────────────────────────────

    @Test
    void aPagerOfOnePageLeavesItsKeysToAnother() {
        ScreenMarkup markup = ScreenMarkup.parse("keys", """
                <screen><column>
                  <grid source="few" columns="1" rows="2"><text>%id%</text></grid><pager for="few" keys="a d" single-page="show"/>
                  <grid source="many" columns="1" rows="2"><text>%id%</text></grid><pager for="many" keys="a d"/>
                </column></screen>""", "");
        markup.source("few", session -> List.of(Map.of("id", "x")));
        markup.source("many", session -> List.of(Map.of("id", "1"), Map.of("id", "2"), Map.of("id", "3")));
        open(markup);
        tap(8);
        assertEquals(2, live.<Object>state("scroll.many", 0));
        tap(A);
        assertEquals(0, live.<Object>state("scroll.many", -1));
    }

    @Test
    void ofTwoPagersOnTheSameKeysTheListUnderTheCursorTurns() throws Exception {
        ScreenMarkup markup = ScreenMarkup.parse("keys", """
                <screen><column>
                  <grid source="left" columns="1" rows="2"><text id="%id%">%id%</text></grid><pager for="left" keys="a d"/>
                  <grid id="own" source="right" columns="1" rows="2"><text>%id%</text></grid><pager for="right" keys="a d"/>
                  <button id="aside" action="keys:run aside">Aside</button>
                </column></screen>""", "");
        for (String name : List.of("left", "right")) {
            markup.source(name, session -> List.of(Map.of("id", "1"), Map.of("id", "2"), Map.of("id", "3")));
        }
        open(markup);
        point("own");
        tap(8);
        assertEquals(0, live.<Object>state("scroll.left", 0));
        assertEquals(2, live.<Object>state("scroll.right", 0));
        point("left");
        tap(8);
        assertEquals(2, live.<Object>state("scroll.left", 0));
        point("aside");
        tap(A);
        assertEquals(0, live.<Object>state("scroll.left", -1), "over neither, the first one");
        assertEquals(2, live.<Object>state("scroll.right", 0));
    }
}
