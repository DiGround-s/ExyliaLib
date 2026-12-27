package net.exylia.lib.ui.internal;

import net.exylia.lib.FakeServer;
import net.exylia.lib.item.internal.ItemCache;
import net.exylia.lib.ui.UiDefinition;
import net.exylia.lib.ui.UiEntry;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenuTrailTest {
    static final String LIST = """
            title: List
            size: 18
            pagination:
              slots: '0-8'
              item_template: {material: PAPER, name: '%name%'}
            """;
    Plugin plugin; MenuRuntime runtime; MenuBench.Guest guest; Player viewer;

    @BeforeEach void setUp() {
        MenuBench.install(); MenuBench.open().clear(); MenuBench.shown().clear();
        plugin = FakeServer.newPlugin("Lifecycle"); runtime = MenuRuntime.of(plugin); runtime.renderer(MenuBench::render);
        guest = new MenuBench.Guest("Steve"); viewer = guest.player;
    }
    @AfterEach void tearDown() {
        MenuBench.open().clear(); MenuBench.shown().clear();
        MenuRuntime.release("Lifecycle"); MenuRuntime.release("Other"); MenuBench.uninstall();
    }
    UiDefinition register(MenuRuntime in, String id, String yaml) { UiDefinition m = MenuBench.menu(id, yaml); in.register(m); return m; }
    static List<UiEntry> rows(int n, String name) {
        List<UiEntry> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) rows.add(UiEntry.of(i).with("name", name + i).build());
        return rows;
    }

    /** Every UiEntry the history of a runtime reaches. */
    static int held(Object from, Set<Object> seen) throws Exception {
        if (from == null || !seen.add(from)) return 0;
        if (from instanceof UiEntry) return 1;
        int n = 0;
        if (from instanceof Map<?, ?> m) { for (Object v : m.values()) n += held(v, seen); return n; }
        if (from instanceof Collection<?> c) { for (Object v : c) n += held(v, seen); return n; }
        if (!from.getClass().getName().startsWith("net.exylia.lib.ui.internal")) return 0;
        for (Field f : from.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
            f.setAccessible(true); n += held(f.get(from), seen);
        }
        return n;
    }
    int heldRows() throws Exception {
        Field f = MenuRuntime.class.getDeclaredField("history"); f.setAccessible(true);
        return held(f.get(runtime), Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    @Test @DisplayName("an ended visit does not come back through another plugin's menu")
    void endedVisitThroughAnotherPlugin() {
        UiDefinition main = register(runtime, "t:main", LIST), child = register(runtime, "t:child", LIST);
        MenuRuntime other = MenuRuntime.of(FakeServer.newPlugin("Other")); other.renderer(MenuBench::render);
        runtime.open(viewer, main, Map.of(), Map.of("main", rows(3, "a")));
        runtime.open(viewer, child, Map.of(), Map.of("main", rows(3, "b")));
        guest.close(InventoryCloseEvent.Reason.PLAYER);
        other.open(viewer, register(other, "o:hub", LIST), Map.of());
        runtime.open(viewer, child, Map.of(), Map.of("main", rows(3, "b")));
        boolean history = runtime.hasHistory(viewer);
        assertFalse(history, "ESC ended that visit");
    }

    @Test @DisplayName("a window a plugin closed does not leave every row of the visit in memory")
    void rowsHeld() throws Exception {
        UiDefinition main = register(runtime, "t:main", LIST);
        for (int i = 0; i < 17; i++) runtime.open(viewer, main, Map.of("tab", i), Map.of("main", rows(1000, "tab" + i + "-")));
        viewer.closeInventory(); // the close action of a button, a command, an input
        assertTrue(heldRows() <= 2000, "rows held: " + heldRows());
    }

    int shownRows() { return MenuBench.open().get(viewer.getUniqueId()).entries("main").size(); }

    @Test @DisplayName("a short list keeps its rows although a long one was opened after it")
    void shortListBehindALongOne() {
        UiDefinition groups = register(runtime, "t:groups", LIST), all = register(runtime, "t:all", LIST), one = register(runtime, "t:one", LIST);
        runtime.open(viewer, groups, Map.of(), Map.of("main", rows(5, "c")));
        runtime.open(viewer, all, Map.of(), Map.of("main", rows(1200, "p")));
        runtime.open(viewer, one, Map.of("x", 1));
        runtime.back(viewer);
        assertEquals(1200, shownRows());
        runtime.back(viewer);
        assertEquals(5, shownRows());
    }

    @Test @DisplayName("a followed list is asked again however long it is")
    void followedListOverTheLimit() {
        UiDefinition all = register(runtime, "t:all", LIST), hub = register(runtime, "t:hub", LIST), one = register(runtime, "t:one", LIST);
        runtime.openFollowing(viewer, all, Map.of(), Map.of("main", () -> rows(1200, "p")));
        runtime.open(viewer, hub, Map.of(), Map.of("main", rows(4, "h")));
        runtime.open(viewer, one, Map.of("x", 1));
        runtime.back(viewer);
        assertEquals(4, shownRows());
        runtime.back(viewer);
        assertEquals(1200, shownRows());
    }

    @Test @DisplayName("an item of a pack plugin that finished loading reaches an open menu on its next update")
    void customItemsLoaded() {
        String[] look = {"PAPER"};
        UiDefinition menu = MenuBench.menu("t:m", "title: M\nsize: 9\nitems:\n  a: {slot: 0, material: 'nexo:ruby', name: 'A'}\n");
        ItemStack[] window = new ItemStack[9];
        Session session = new Session(runtime, viewer, menu, (item, v, a, b, c) -> new MenuBench.Look(look[0]),
                MenuBench.window(window), 1, Map.of("x", 1));
        session.draw();
        look[0] = "RUBY";
        ItemCache.invalidateAll();
        session.update(Map.of("x", 1), null);
        assertEquals("RUBY", window[0].toString());
    }
}
