package net.exylia.lib.ui.internal;

import net.exylia.lib.placeholder.internal.Registry;
import net.exylia.lib.text.internal.TextEngine;
import net.exylia.lib.ui.UiDefinition;
import net.exylia.lib.ui.UiEntry;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** An update leaves the window as a full redraw would, and renders only the slots that read what changed. */
class SessionUpdateTest {

    /** Everything a slot can depend on, in one menu. */
    private static final String EVERYTHING = """
            title: Orders
            size: 54
            editable_slots: '44'
            filler:
              global: {material: GRAY_STAINED_GLASS_PANE, name: ' '}
              pagination: {material: LIGHT_GRAY_STAINED_GLASS_PANE, name: 'No more %c0%'}
              custom:
                panel: {slots: '0-2', material: BLACK_STAINED_GLASS_PANE, name: 'Panel %c3%'}
            groups:
              cards: {slots: '45-47'}
            items:
              header: {slot: 4, material: '%icon%', amount: '%c2%', name: 'Header %c1%', glow: '%glow%'}
              plain: {slot: 5, material: STONE, name: '{primary}Nothing to read', lore: ['{letters}100% static']}
              on: {slot: 49, material: LIME_DYE, name: 'On', condition: '%c0% == 1'}
              off: {slot: 49, material: GRAY_DYE, name: 'Off %nested%'}
              gone: {slot: 53, material: BARRIER, name: 'Delete', condition: '%c1% == 2'}
              tagged: {slot: 8, material: STONE, name: '<color:%colour%>Tagged %literal%'}
              count: {slot: 7, material: STONE, name: '%c2% %c2:open order|open orders%'}
              ping: {slot: 6, material: STONE, name: 'Ping %b2_ping%', lore: ['%b2_none|nobody at all%']}
              book: {slot: 3, material: BOOK, name: 'Book', enchantments: {'%ench%': 1}}
              under: {slot: 48, material: BOOK, name: 'Under the arrow %c2%'}
              one: {group: cards, material: STONE, name: 'One', condition: '%c2% != 0'}
              two: {group: cards, material: STONE, name: 'Two %c3%'}
            pagination:
              slots: '10-16,19-25'
              item_template: {material: '%mat%', name: 'Order %name%', lore: ['Left %left%', 'Server %c3%', '%note%'], condition: '%left% != hidden'}
              locked_template: {material: BARRIER, name: 'Locked %name%'}
              navigation:
                previous: {slot: 48, material: ARROW, name: 'Page %page%/%pages%'}
                next: {slot: 50, material: ARROW, name: 'Page %page%/%pages%'}
            """;

    /** The usual board: 28 rows on show, eight cards of which six read one value each, a frame and two arrows. */
    static String board() {
        StringBuilder yaml = new StringBuilder("title: Orders\nsize: 54\nfiller:\n"
                + "  global: {material: GRAY_STAINED_GLASS_PANE, name: ' '}\n"
                + "  pagination: {material: LIGHT_GRAY_STAINED_GLASS_PANE, name: '{muted}No more orders'}\nitems:\n");
        int[] slots = {4, 45, 46, 47, 49, 51, 52, 53};
        for (int i = 0; i < slots.length; i++) {
            yaml.append("  card").append(i).append(": {slot: ").append(slots[i]).append(", material: STONE, name: 'Card ")
                    .append(i).append(i < 6 ? " %c" + i + "%" : "").append("'}\n");
        }
        return yaml.append("""
                pagination:
                  slots: '10-16,19-25,28-34,37-43'
                  item_template: {material: PAPER, name: 'Order %name%', lore: ['Price %price%', 'Left %left%']}
                  navigation:
                    previous: {slot: 48, material: ARROW, name: 'Page %page%/%pages%'}
                    next: {slot: 50, material: ARROW, name: 'Page %page%/%pages%'}
                """).toString();
    }

    static List<UiEntry> rows(int changed) {
        List<UiEntry> rows = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            rows.add(UiEntry.of(i).with("name", "Order " + i).with("price", i * 10).with("left", i < changed ? "9m" : "10m").build());
        }
        return rows;
    }

    static Map<String, Object> values() {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < 10; i++) values.put("c" + i, "v" + i);
        return values;
    }

    private Plugin plugin;
    private Player viewer;
    private final AtomicInteger ping = new AtomicInteger();

    @BeforeEach
    void setUp() {
        MenuBench.install();
        plugin = net.exylia.lib.FakeServer.newPlugin("Bench");
        viewer = new MenuBench.Guest("Steve").player;
        Registry.register("b2_ping", new Registry.Entry(request -> ping.get(), "Bench", true, ""));
    }

    @AfterEach
    void tearDown() {
        Registry.unregisterAll("Bench");
        MenuBench.uninstall();
    }

    private Session session(UiDefinition menu, ItemStack[] window, Map<String, Object> context) {
        return new Session(MenuRuntime.of(plugin), viewer, menu, MenuBench::render, MenuBench.window(window), 1, context);
    }

    private Session board(ItemStack[] window) {
        Session session = session(MenuBench.menu("test:orders", board()), window, values());
        session.seed(Map.of("main", rows(0)));
        session.draw();
        MenuBench.reset();
        return session;
    }

    @Test
    @DisplayName("after any sequence of updates the window reads as a full redraw of the same state")
    void updateEqualsRedraw() {
        UiDefinition menu = MenuBench.menu("test:orders", EVERYTHING);
        Random random = new Random(57);
        Map<String, Object> context = new LinkedHashMap<>(Map.of("c0", 0, "c1", 0, "c2", 1, "c3", 0, "icon", "STONE",
                "glow", "false", "nested", "plain", "colour", "red", "literal", "x", "ench", "sharpness"));
        ItemStack[] shown = new ItemStack[54];
        Session session = session(menu, shown, context);
        MenuBench.Look mine = new MenuBench.Look("the player's own");
        shown[44] = mine;
        List<UiEntry> rows = List.of();
        int[] live = {0};
        session.draw();
        for (int step = 0; step < 2500; step++) {
            Map<String, Object> change = new LinkedHashMap<>();
            for (int i = random.nextInt(3); i > 0; i--) change.put("c" + random.nextInt(4), random.nextInt(4));
            if (random.nextInt(5) == 0) change.put("icon", random.nextBoolean() ? "STONE" : "%c3%");
            if (random.nextInt(5) == 0) change.put("glow", random.nextBoolean());
            if (random.nextInt(5) == 0) change.put("nested", random.nextBoolean() ? "plain" : "{info}%c1%");
            if (random.nextInt(5) == 0) change.put("colour", List.of("red", "blue", "%c9%").get(random.nextInt(3)));
            if (random.nextInt(5) == 0) change.put("c9", random.nextBoolean() ? "green" : "yellow");
            if (random.nextInt(5) == 0) change.put("literal", random.nextBoolean() ? "x" : "%c2%");
            if (random.nextInt(9) == 0) change.put("ench", random.nextBoolean() ? "sharpness" : "mending");
            if (random.nextInt(9) == 0) change.put("c3", (Supplier<Object>) () -> "live" + live[0]);
            if (random.nextInt(4) == 0) live[0]++;
            if (random.nextInt(4) == 0) ping.incrementAndGet();
            if (random.nextInt(50) == 0) TextEngine.invalidate();
            if (random.nextInt(10) == 0) shown[random.nextInt(44)] = random.nextBoolean() ? null : new MenuBench.Look("a stranger's");
            List<UiEntry> next = null;
            if (random.nextInt(2) == 0) {
                next = new ArrayList<>();
                for (int i = random.nextInt(40); i > 0; i--) {
                    UiEntry.Builder row = UiEntry.of(i).with("name", "n" + i)
                            .with("mat", random.nextInt(3) == 0 ? "%tier%" : "PAPER").with("tier", random.nextBoolean() ? "DIRT" : "STONE")
                            .with("left", random.nextInt(6) == 0 ? "hidden" : random.nextInt(3))
                            .template(random.nextInt(6) == 0 ? "locked" : null);
                    switch (random.nextInt(6)) {
                        case 0 -> row.withFormatted("note", "{info}two<nl>lines");
                        case 1 -> row.withVerbatim("note", "{info}Kept");
                        case 2 -> row.with("note", (Supplier<Object>) () -> "row" + live[0]);
                        case 3 -> row.item(new MenuBench.Look("brought " + random.nextInt(3)));
                        case 4 -> row.with("c3", "the row's own");
                        default -> row.with("note", "plain");
                    }
                    next.add(row.build());
                }
                rows = next;
            }
            context.putAll(change);
            session.update(change, next);
            if (random.nextInt(4) == 0) session.nextPage();
            if (random.nextInt(8) == 0) session.previousPage();
            if (random.nextInt(20) == 0) TextEngine.smallText(random.nextBoolean());
            session.update(Map.of(), null);

            ItemStack[] expected = new ItemStack[54];
            expected[44] = mine;
            Session fresh = session(menu, expected, context);
            fresh.restorePages(Map.of("main", session.page("main")));
            fresh.seed(Map.of("main", rows));
            fresh.draw();
            assertEquals(looks(expected), looks(shown), "step " + step + " changed " + change);
            for (int slot = 0; slot < 54; slot++) {
                Rendered want = fresh.renderedAt(slot), got = session.renderedAt(slot);
                assertEquals(want == null ? null : want.item(), got == null ? null : got.item(), "click target of slot " + slot);
                assertEquals(want == null || want.entry() == null ? null : want.entry().value(),
                        got == null || got.entry() == null ? null : got.entry().value(), "row behind slot " + slot);
            }
        }
        TextEngine.smallText(false);
    }

    private static List<String> looks(ItemStack[] window) {
        return Arrays.stream(window).map(String::valueOf).toList();
    }

    @Test
    @DisplayName("one changed value renders the slot that reads it, and nothing else")
    void rendersOnlyWhatChanged() {
        Session session = board(new ItemStack[54]);

        session.update(Map.of("c0", "moved"), rows(0));
        assertEquals(1, MenuBench.renders, "one card reads c0");
        assertEquals(1, MenuBench.writes, "and one slot is written");

        MenuBench.reset();
        session.update(Map.of(), rows(1));
        assertEquals(1, MenuBench.renders, "one row moved");

        MenuBench.reset();
        session.update(Map.of("unread", "x"), null);
        assertEquals(0, MenuBench.renders, "nobody reads it");
        assertEquals(0, MenuBench.writes);

        MenuBench.reset();
        session.context("c1", "moved").refresh();
        assertEquals(39, MenuBench.renders, "a refresh is still a full redraw");
    }

    @Test
    @DisplayName("a timed redraw renders the slot whose value moved, and reads a live value once")
    void tickRendersOnlyWhatChanged() {
        int[] reads = {0};
        ItemStack[] window = new ItemStack[54];
        MenuBench.Guest guest = new MenuBench.Guest("Alex");
        MenuRuntime runtime = MenuRuntime.of(plugin);
        runtime.renderer(MenuBench::render);
        Map<String, Object> values = values();
        values.put("c0", (Supplier<Object>) () -> "t" + ++reads[0]);
        runtime.open(guest.player, MenuBench.menu("test:orders", board()), values, Map.of("main", rows(0)));
        net.exylia.lib.FakeServer.tick(25);
        MenuBench.reset();
        reads[0] = 0;
        net.exylia.lib.FakeServer.tick(20);
        assertEquals(1, reads[0]);
        assertEquals(1, MenuBench.renders);
        assertEquals(1, MenuBench.writes);
        MenuRuntime.release("Bench");
    }

    @Test
    @DisplayName("a button whose condition stops passing leaves, and a click on it finds nothing")
    void hiddenButtonLeaves() {
        ItemStack[] window = new ItemStack[9];
        Session session = session(MenuBench.menu("test:shop", """
                title: Shop
                size: 9
                items:
                  delete: {slot: 4, material: BARRIER, name: 'Delete', condition: '%owner% == yes'}
                """), window, Map.of("owner", "yes"));
        session.draw();
        assertNotNull(window[4]);

        session.update(Map.of("owner", "no"), null);

        assertNull(window[4]);
        assertNull(session.renderedAt(4));
    }

    @Test
    @DisplayName("a value a count's words are picked by is one the slot reads")
    void countWordsFollowTheirCount() {
        ItemStack[] window = new ItemStack[9];
        Session session = session(MenuBench.menu("test:keys", """
                title: Keys
                size: 9
                items:
                  keys: {slot: 4, material: STONE, name: 'You hold %keys:one key only|many keys%'}
                """), window, Map.of("keys", 1));
        session.draw();
        ItemStack one = window[4];

        MenuBench.reset();
        session.update(Map.of(), null);
        assertEquals(0, MenuBench.renders);
        session.update(Map.of("keys", 2), null);

        assertEquals(1, MenuBench.renders);
        org.junit.jupiter.api.Assertions.assertNotEquals(one, window[4]);
    }

    @Test
    @DisplayName("a placeholder nobody handed over is asked again on every update")
    void externalPlaceholderIsAsked() {
        ItemStack[] window = new ItemStack[9];
        Session session = session(MenuBench.menu("test:ping", """
                title: Ping
                size: 9
                items:
                  ping: {slot: 4, material: STONE, name: 'Ping %b2_ping|not measured yet%'}
                """), window, Map.of("other", 1));
        session.draw();
        ItemStack before = window[4];
        ping.set(80);

        session.update(Map.of(), null);

        org.junit.jupiter.api.Assertions.assertNotEquals(before, window[4], "it was frozen");
    }

    @Test
    @DisplayName("a mutable value handed over again by the same reference is read again")
    void mutatedValueIsRead() {
        StringBuilder name = new StringBuilder("a");
        Session session = board(new ItemStack[54]);
        session.update(Map.of("c0", name), null);
        MenuBench.reset();
        name.append("b");

        session.update(Map.of("c0", name), null);

        assertEquals(1, MenuBench.renders);
    }

    @Test
    @DisplayName("a new palette draws every slot again, though no value changed")
    void paletteRedraws() {
        Session session = board(new ItemStack[54]);
        TextEngine.invalidate();

        session.update(Map.of(), null);

        assertEquals(39, MenuBench.renders, "8 cards, 28 rows, the background and 2 arrows");
    }

    @Test
    @DisplayName("what something else put in the window goes, and an editable slot keeps the player's item")
    void foreignItemsGo() {
        ItemStack[] window = new ItemStack[27];
        Session session = session(MenuBench.menu("test:apply", """
                title: Apply
                size: 27
                editable_slots: '11'
                items:
                  go: {slot: 15, material: STONE, name: 'Go'}
                """), window, Map.of());
        session.draw();
        ItemStack button = window[15];
        ItemStack book = new MenuBench.Look("book");
        window[11] = book;
        window[15] = new MenuBench.Look("stranger");
        window[3] = new MenuBench.Look("stranger");

        session.update(Map.of(), null);

        assertSame(book, window[11]);
        assertEquals(button, window[15]);
        assertNull(window[3]);
    }

    @Test
    @DisplayName("an item that reads no value is rendered without any, so the shared item cache answers")
    void rendersWithWhatItReads() {
        List<Map<String, String>> given = new ArrayList<>();
        Session session = new Session(MenuRuntime.of(plugin), viewer, MenuBench.menu("test:two", """
                title: Two
                size: 9
                items:
                  still: {slot: 0, material: STONE, name: 'Still'}
                  reads: {slot: 1, material: STONE, name: 'Reads %c1%'}
                  asks: {slot: 2, material: STONE, name: 'Asks %b2_ping%'}
                """), (item, player, values, formatted, verbatim) -> {
                    given.add(values);
                    return new MenuBench.Look("x");
                }, MenuBench.window(new ItemStack[9]), 1, Map.of("c1", 1, "c2", 2));

        session.draw();

        assertEquals(3, given.size());
        assertEquals(Set.of(Map.of(), Map.of("c1", "1"), Map.of("c1", "1", "c2", "2")), Set.copyOf(given));
    }

    @Test
    @DisplayName("a head that lands after an update that skipped its slot is still drawn")
    void lateHead() {
        List<java.util.function.Consumer<ItemStack>> waiting = new ArrayList<>();
        net.exylia.lib.skull.SkullHandle head = (net.exylia.lib.skull.SkullHandle) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {net.exylia.lib.skull.SkullHandle.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("onReady")) throw new UnsupportedOperationException(method.getName());
                    waiting.add((java.util.function.Consumer<ItemStack>) args[0]);
                    return method.getReturnType() == void.class ? null : proxy;
                });
        boolean[] landed = {false};
        ItemStack[] window = new ItemStack[9];
        Session session = new Session(MenuRuntime.of(plugin), viewer, MenuBench.menu("test:head", """
                title: Head
                size: 9
                items:
                  head: {slot: 0, material: STONE, name: 'Head'}
                  other: {slot: 1, material: STONE, name: 'Other %c0%'}
                """), (item, player, values, formatted, verbatim) -> net.exylia.lib.skull.internal.PendingHeads.collect(
                        () -> new MenuBench.Look(item.name() + (landed[0] ? " textured" : " plain")),
                        new ArrayList<>(item.name().equals("Head") && !landed[0] ? List.of(head) : List.of())),
                MenuBench.window(window), 1, Map.of("c0", 0));
        MenuBench.open().put(viewer.getUniqueId(), session);
        session.draw();

        session.update(Map.of("c0", 1), null);
        assertEquals("Head plain", window[0].toString());
        landed[0] = true;
        waiting.forEach(ready -> ready.accept(null));
        MenuBench.open().clear();

        assertEquals("Head textured", window[0].toString());
    }

    @Test
    @DisplayName("a button under a page arrow is not drawn only to be covered")
    void buttonUnderAnArrow() {
        Session session = session(MenuBench.menu("test:under", """
                title: Under
                size: 18
                items:
                  under: {slot: 17, material: BOOK, name: 'Under'}
                pagination:
                  slots: '0-1'
                  item_template: {material: PAPER, name: '%name%'}
                  navigation:
                    next: {slot: 17, material: ARROW, name: 'Next'}
                """), new ItemStack[18], Map.of());
        session.seed(Map.of("main", rows(0)));
        session.draw();
        MenuBench.reset();

        session.update(Map.of(), null);
        assertEquals(0, MenuBench.renders);

        session.update(Map.of(), rows(0).subList(0, 1));
        assertSame(session.definition().items().get(17), session.renderedAt(17).item(), "the arrow left it free");
    }

    @Test
    @DisplayName("a menu a routed screen draws renders no slot, until it falls back to a window")
    void routedDrawsNothing() {
        ItemStack[] window = new ItemStack[54];
        Session session = session(MenuBench.menu("test:orders", board()), window, values());
        int[] painted = {0};
        session.headless(() -> painted[0]++, true);
        session.seed(Map.of("main", rows(0)));
        MenuBench.reset();

        session.draw();
        session.update(Map.of("c0", "x"), rows(1));
        session.nextPage();
        session.refresh();

        assertEquals(0, MenuBench.renders);
        assertEquals(true, painted[0] >= 4, "the screen is told each time: " + painted[0]);

        session.headless(null);
        session.draw();
        assertEquals(54, Arrays.stream(window).filter(java.util.Objects::nonNull).count());
    }
}
