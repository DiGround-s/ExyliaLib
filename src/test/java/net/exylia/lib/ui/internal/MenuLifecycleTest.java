package net.exylia.lib.ui.internal;

import net.exylia.lib.FakeServer;
import net.exylia.lib.screen.Screen;
import net.exylia.lib.screen.ScreenMarkup;
import net.exylia.lib.screen.ScreenSession;
import net.exylia.lib.screen.internal.ScreenRoutes;
import net.exylia.lib.ui.PluginMenus;
import net.exylia.lib.ui.UiDefinition;
import net.exylia.lib.ui.UiEntry;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a menu leaves behind when it ends, however it ends, and what going back brings with it. */
class MenuLifecycleTest {

    private static final String LIST = """
            title: 'List %current_page%/%total_pages%'
            size: 27
            pagination:
              slots: '0-8'
              item_template: {material: PAPER, name: '%name%'}
            """;

    private Plugin plugin;
    private MenuRuntime runtime;
    private MenuBench.Guest guest;
    private Player viewer;
    private final MenuScreens.Opener real = MenuScreens.opener;

    @BeforeEach
    void setUp() {
        MenuBench.install();
        MenuBench.open().clear();
        MenuBench.shown().clear();
        plugin = FakeServer.newPlugin("Lifecycle");
        runtime = MenuRuntime.of(plugin);
        runtime.renderer(MenuBench::render);
        guest = new MenuBench.Guest("Steve");
        viewer = guest.player;
    }

    @AfterEach
    void tearDown() {
        MenuScreens.opener = real;
        ScreenRoutes.release(plugin);
        MenuBench.open().clear();
        MenuBench.shown().clear();
        MenuRuntime.release("Lifecycle");
        MenuRuntime.release("Other");
        MenuBench.uninstall();
    }

    private UiDefinition register(String id, String yaml) {
        UiDefinition menu = MenuBench.menu("t:" + id, yaml);
        runtime.register(menu);
        return menu;
    }

    private static List<UiEntry> rows(int count, String name) {
        List<UiEntry> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) rows.add(UiEntry.of(i).with("name", name + i).build());
        return rows;
    }

    private static Map<String, Object> live() {
        return new HashMap<>(Map.of("time", (Supplier<Object>) System::nanoTime));
    }

    /** A screen that is only its state; its close tells nobody, as for a player who left or a plugin going away. */
    private static final class FakeScreen {
        final Map<String, Object> state = new HashMap<>();
        boolean open = true;
        final ScreenSession session = (ScreenSession) Proxy.newProxyInstance(FakeScreen.class.getClassLoader(),
                new Class<?>[] {ScreenSession.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "state" -> state.getOrDefault((String) args[0], args[1]);
                    case "set" -> args[1] == null ? state.remove(args[0]) : state.put((String) args[0], args[1]);
                    case "open" -> open;
                    case "close" -> {
                        open = false;
                        yield null;
                    }
                    case "redraw" -> null;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    /** What {@code open} does for a player who sees menus as screens, short of asking their client whether it can. */
    private Session onScreen(UiDefinition menu, FakeScreen screen, Map<String, Object> context, List<UiEntry> rows) {
        MenuScreens.opener = (owner, player, shown, board) -> {
            screen.state.putAll(shown.state());
            return screen.session;
        };
        Session session = new Session(runtime, viewer, menu, MenuBench::render,
                MenuBench.window(new org.bukkit.inventory.ItemStack[menu.size()]), 1, context);
        session.headless(() -> { });
        session.seed(menu.section() == null ? Map.of() : Map.of("main", rows));
        session.draw();
        assertTrue(MenuScreens.show(session));
        MenuBench.open().put(viewer.getUniqueId(), session);
        session.startRefreshing();
        return session;
    }

    @Test
    @DisplayName("a closed window leaves no timer, no session and nothing to go back to by accident")
    void closedWindow() {
        runtime.open(viewer, register("main", LIST), live(), Map.of("main", rows(30, "n")));
        assertEquals(1, FakeServer.liveRepeatingTasks());

        guest.close(InventoryCloseEvent.Reason.PLAYER);

        assertEquals(0, FakeServer.liveRepeatingTasks());
        assertTrue(MenuBench.open().isEmpty());
    }

    @Test
    @DisplayName("a player who leaves with a menu on a screen leaves nothing")
    void quitWithAScreen() {
        FakeScreen screen = new FakeScreen();
        onScreen(register("main", LIST), screen, live(), rows(30, "n"));
        assertEquals(1, FakeServer.liveRepeatingTasks());

        screen.session.close();
        MenuRuntime.forgetEverywhere(viewer.getUniqueId());

        assertTrue(MenuBench.shown().isEmpty(), "the screen still holds the session, and with it the player");
        assertTrue(MenuBench.open().isEmpty());
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }

    @Test
    @DisplayName("a plugin going away takes its screens' menus with it, though their close can no longer be told")
    void disableWithAScreen() {
        FakeServer.online(viewer);
        FakeScreen screen = new FakeScreen();
        onScreen(register("main", LIST), screen, live(), rows(30, "n"));

        // The order of ExyliaLib#onPluginDisable: the screens first, the menus later.
        screen.session.close();
        MenuRuntime.release("Lifecycle");

        assertTrue(MenuBench.shown().isEmpty());
        assertTrue(MenuBench.open().isEmpty());
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }

    @Test
    @DisplayName("closing a menu whose screen already closed ends it")
    void closeAfterTheScreen() {
        FakeScreen screen = new FakeScreen();
        Session session = onScreen(register("main", LIST), screen, live(), rows(3, "n"));
        screen.session.close();

        session.close();

        assertFalse(session.isOpen());
        assertTrue(MenuBench.shown().isEmpty());
    }

    @Test
    @DisplayName("an opening another plugin cancelled registers nothing and closes the window the client still shows")
    void cancelledOpening() {
        Session first = runtime.open(viewer, register("main", LIST), live(), Map.of("main", rows(30, "n")));
        guest.refusesWindows = true;

        Session second = runtime.open(viewer, register("child", LIST), live(), Map.of("main", rows(30, "c")));

        assertFalse(first.isOpen());
        assertFalse(second.isOpen());
        assertTrue(MenuBench.open().isEmpty(), "a session nobody sees");
        assertEquals(0, FakeServer.liveRepeatingTasks());
        assertEquals(1, guest.closePackets);
        assertFalse(runtime.hasHistory(viewer), "the step led nowhere");
    }

    @Test
    @DisplayName("a menu another one opened from inside the opening is the one left open")
    void openedInsideAnOpening() {
        runtime.open(viewer, register("main", LIST), live(), Map.of("main", rows(3, "n")));
        UiDefinition other = register("other", LIST);
        Session[] inner = {null};
        Player busy = (Player) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Player.class}, (proxy, method, args) -> {
            Object result = method.invoke(viewer, args);
            // Its own listener answers the first opening with a menu of its own.
            if (method.getName().equals("openInventory") && inner[0] == null) {
                inner[0] = new Session(runtime, viewer, other, MenuBench::render, null, 1, Map.of());
                inner[0] = runtime.open(viewer, other, Map.of(), Map.of("main", rows(1, "o")));
            }
            return result;
        });

        Session covered = runtime.open(busy, register("child", LIST), live(), Map.of("main", rows(3, "c")));

        assertFalse(covered.isOpen());
        assertSame(inner[0], MenuBench.open().get(viewer.getUniqueId()));
        assertEquals(0, guest.closePackets);
        assertEquals(0, FakeServer.liveRepeatingTasks(), "only the other one is open, and nothing in it is live");
    }

    @Test
    @DisplayName("going back brings the rows and the page")
    void backKeepsRowsAndPage() {
        Session main = runtime.open(viewer, register("main", LIST), Map.of("shop", "a"), Map.of("main", rows(30, "n")));
        main.verbatim("shop");
        main.page(3);
        runtime.open(viewer, register("child", LIST), Map.of(), Map.of("main", rows(2, "c")));

        assertTrue(runtime.back(viewer));

        Session again = MenuBench.open().get(viewer.getUniqueId());
        assertEquals("t:main", again.menuId());
        assertEquals(30, again.entries("main").size());
        assertEquals(3, again.page("main"));
        assertEquals("a", again.context().get("shop"));
        assertEquals(18, again.entryAt(0).orElseThrow().value(), "drawn on that page from the start");
        assertFalse(runtime.hasHistory(viewer), "going back is not a step forward");
    }

    @Test
    @DisplayName("a followed list comes back with the rows it has now, still followed")
    void backAsksAFollowedList() {
        List<UiEntry> stock = new ArrayList<>(rows(30, "n"));
        runtime.openFollowing(viewer, register("main", LIST), Map.of(), Map.of("main", () -> stock)).page(4);
        runtime.open(viewer, register("child", LIST), Map.of());
        stock.subList(12, 30).clear();

        runtime.back(viewer);

        Session again = MenuBench.open().get(viewer.getUniqueId());
        assertEquals(12, again.entries("main").size());
        assertEquals(2, again.page("main"), "the page that is left");
        assertEquals(1, FakeServer.liveRepeatingTasks());
        stock.clear();
        FakeServer.tick(25);
        assertTrue(again.entries("main").isEmpty());
    }

    @Test
    @DisplayName("going back with nothing open takes one step, not two")
    void backWithNothingOpen() {
        runtime.open(viewer, register("one", LIST), Map.of(), Map.of("main", rows(1, "a")));
        runtime.open(viewer, register("two", LIST), Map.of(), Map.of("main", rows(1, "b")));
        runtime.open(viewer, register("three", LIST), Map.of(), Map.of("main", rows(1, "c")));
        viewer.closeInventory();

        runtime.back(viewer);
        assertEquals("t:two", MenuBench.open().get(viewer.getUniqueId()).menuId());
        runtime.back(viewer);
        assertEquals("t:one", MenuBench.open().get(viewer.getUniqueId()).menuId());
    }

    @Test
    @DisplayName("a visit the player ended is not where the next one goes back to, and one a plugin closed is")
    void escapeEndsTheVisit() {
        UiDefinition main = register("main", LIST);
        UiDefinition child = register("child", LIST);
        runtime.open(viewer, main, Map.of(), Map.of("main", rows(1, "a")));
        runtime.open(viewer, child, Map.of(), Map.of("main", rows(1, "b")));
        viewer.closeInventory();
        runtime.open(viewer, child, Map.of(), Map.of("main", rows(1, "b")));
        assertTrue(runtime.hasHistory(viewer), "closed to ask something: still the same visit");

        guest.close(InventoryCloseEvent.Reason.PLAYER);
        runtime.open(viewer, child, Map.of(), Map.of("main", rows(1, "b")));

        assertFalse(runtime.hasHistory(viewer));
    }

    @Test
    @DisplayName("another plugin's menu is not a step of this one's")
    void otherPluginsMenu() {
        MenuRuntime other = MenuRuntime.of(FakeServer.newPlugin("Other"));
        other.renderer(MenuBench::render);
        runtime.open(viewer, register("main", LIST), Map.of(), Map.of("main", rows(1, "a")));
        other.open(viewer, MenuBench.menu("o:menu", LIST), Map.of());
        runtime.open(viewer, register("child", LIST), Map.of());

        assertFalse(other.hasHistory(viewer));
        assertFalse(runtime.hasHistory(viewer), "a step this plugin could not open again");
        assertFalse(runtime.back(viewer));
    }

    @Test
    @DisplayName("one screen drawing two menus does not carry the first list's scroll into the second, and back restores it")
    void scrollStaysWithItsMenu() {
        ScreenMarkup markup = ScreenMarkup.parse("lists", "<screen><text>x</text></screen>", "");
        ScreenRoutes.declare(plugin, markup, "main:tab=main child:tab=child");
        UiDefinition main = register("main", LIST);
        UiDefinition child = register("child", LIST);
        FakeScreen screen = new FakeScreen();
        Session first = onScreen(main, screen, Map.of(), rows(30, "n"));
        screen.state.putAll(Map.of("scroll.main", 9, "page.main", 2, "pagesync.main", 2, "search", "abc"));

        // The same menu again is the same list.
        first = onScreen(main, screen, Map.of(), rows(30, "n"));
        assertEquals(9, screen.state.get("scroll.main"));

        Session.Stop left = first.stop();
        onScreen(child, screen, Map.of(), rows(30, "c"));
        assertNull(screen.state.get("scroll.main"));
        assertNull(screen.state.get("page.main"));
        assertEquals("child", screen.state.get("tab"));
        assertEquals("abc", screen.state.get("search"), "the screen's own state stays");

        Session back = new Session(runtime, viewer, main, MenuBench::render, null, 1, Map.of());
        back.restore(left);
        assertTrue(MenuScreens.show(back));
        assertEquals(9, screen.state.get("scroll.main"));
    }

    @Test
    @DisplayName("an update from another thread is made on the player's, and answers whether the menu was open")
    void updateFromAnotherThread() {
        PluginMenus menus = net.exylia.lib.ui.Menus.of(plugin, "t");
        Map<String, Object> context = new LinkedHashMap<>(Map.of("a", "old"));
        Session session = runtime.open(viewer, register("main", LIST), context, Map.of("main", rows(1, "a")));
        List<UiEntry> rows = new ArrayList<>(rows(2, "b"));
        FakeServer.setPrimaryThread(false);

        assertFalse(menus.update(viewer, "child", Map.of("a", "new")));
        Map<String, Object> values = new LinkedHashMap<>(Map.of("a", "new"));
        assertTrue(menus.update(viewer, "main", values, rows));
        assertEquals("old", session.context().get("a"), "not on this thread");
        values.put("a", "changed since");
        rows.clear();
        FakeServer.setPrimaryThread(true);
        FakeServer.tick(2);

        assertEquals("new", session.context().get("a"));
        assertEquals(2, session.entries("main").size());
    }
}
