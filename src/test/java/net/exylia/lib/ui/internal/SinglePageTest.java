package net.exylia.lib.ui.internal;

import net.exylia.lib.ui.UiDefinition;
import net.exylia.lib.ui.UiEntry;
import net.exylia.lib.ui.UiSection;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Arrows and page counts of a list with one page, and where the rows of an incomplete line go. */
class SinglePageTest {

    private static final String TITLE = "{primary}&lKITS {muted}%current_page%/%total_pages%";

    private Plugin plugin;
    private Player viewer;

    @BeforeEach
    void setUp() {
        MenuBench.install();
        plugin = net.exylia.lib.FakeServer.newPlugin("Bench");
        viewer = new MenuBench.Guest("Steve").player;
    }

    @AfterEach
    void tearDown() {
        MenuBench.uninstall();
    }

    private static UiDefinition kits(String title, String options) {
        return MenuBench.menu("test:kits", """
                title: '%s'
                size: 27
                filler:
                  global: {material: GRAY_STAINED_GLASS_PANE, name: 'Frame'}
                  pagination: {material: LIGHT_GRAY_STAINED_GLASS_PANE, name: 'Empty'}
                  custom:
                    page_first: {slots: '21', material: GRAY_DYE, name: 'First page'}
                    page_last: {slots: '23', material: GRAY_DYE, name: 'Last page'}
                pagination:
                  slots: '1-7,10-16'
                  %s
                  item_template: {material: PAPER, name: 'Kit %%name%%', glow: '%%worn%%'}
                  navigation:
                    previous: {slot: 21, material: ARROW, name: 'Back a page', muted: {material: GRAY_DYE, name: 'Muted'}}
                    next: {slot: 23, material: ARROW, name: 'On a page', muted: {material: GRAY_DYE, name: 'Muted'}}
                """.formatted(title, options));
    }

    private Session session(UiDefinition menu, ItemStack[] window, int rows) {
        Session session = new Session(MenuRuntime.of(plugin), viewer, menu, MenuBench::render, MenuBench.window(window), 1, Map.of());
        session.seed(Map.of("main", rows(rows)));
        session.draw();
        return session;
    }

    private static List<UiEntry> rows(int count) {
        return IntStream.range(0, count).mapToObj(i -> UiEntry.of(i).with("name", i).with("worn", i == 0).build()).toList();
    }

    private static String title(Session session) {
        return PlainTextComponentSerializer.plainText().serialize(session.currentTitle());
    }

    private static boolean says(ItemStack item, String text) {
        return String.valueOf(item).contains(text);
    }

    @Test
    @DisplayName("one page draws neither arrows nor count; a second brings both, and leaves with them")
    void followsTheList() {
        ItemStack[] window = new ItemStack[27];
        Session session = session(kits(TITLE, ""), window, 14);
        for (int slot : new int[] {21, 23}) {
            assertEquals(true, says(window[slot], "Frame"), "the old muted panel goes with the arrow: " + window[slot]);
            assertSame(Rendered.FILLER, session.renderedAt(slot));
        }
        assertEquals("KITS", title(session));

        session.entries("main", rows(15));
        assertEquals(true, says(window[21], "Muted"));
        assertEquals(true, says(window[23], "On a page"));
        assertEquals("KITS 1/2", title(session));

        session.nextPage();
        assertEquals("KITS 2/2", title(session));
        session.entries("main", rows(3));
        assertEquals(true, says(window[21], "Frame"));
        assertEquals("KITS", title(session));
    }

    @Test
    @DisplayName("a followed list that crosses a page moves the arrows on the timed redraw")
    void liveList() {
        List<UiEntry> kits = new ArrayList<>(rows(14));
        MenuRuntime runtime = MenuRuntime.of(plugin);
        runtime.renderer(MenuBench::render);
        MenuBench.Guest guest = new MenuBench.Guest("Alex");
        Session session = runtime.open(guest.player, kits(TITLE, ""), Map.of(), Map.of("main", kits));
        session.entries("main", (Supplier<List<UiEntry>>) () -> kits);
        assertEquals(true, says(session.inventory().getItem(23), "Frame"));

        kits.addAll(rows(1));
        net.exylia.lib.FakeServer.tick(25);
        assertEquals(true, says(session.inventory().getItem(23), "On a page"));
        assertEquals("KITS 1/2", title(session));

        kits.remove(0);
        net.exylia.lib.FakeServer.tick(25);
        assertEquals(true, says(session.inventory().getItem(23), "Frame"));
        MenuRuntime.release("Bench");
    }

    @Test
    @DisplayName("single-page: show keeps the muted arrows and the count")
    void shown() {
        ItemStack[] window = new ItemStack[27];
        Session session = session(kits(TITLE, "single-page: show"), window, 3);

        assertEquals(true, says(window[21], "Muted"));
        assertEquals(true, says(window[23], "Muted"));
        assertEquals("KITS 1/1", title(session));
    }

    @Test
    @DisplayName("the count leaves every way a title writes it, and stays where the title would break")
    void titles() {
        String count = "%current_page%/%total_pages%";
        assertEquals("{primary}&lKITS", bare("{primary}&lKITS {muted}" + count));
        assertEquals("{primary}&lKITS {letters_black}» {highlight}%kit%", bare("{primary}&lKITS {letters_black}» {highlight}%kit% {neutral}" + count));
        assertEquals("KITS", bare("KITS {letters_black}(%page%/%pages%)"));
        assertEquals("KITS", bare("KITS &8[&7%current_page%&8/&7%total_pages%&8]"));
        assertEquals("<b>KITS</b>", bare("<b>KITS</b> <gray>" + count + "</gray>"));
        assertEquals("KITS", bare("KITS » Page " + count));
        assertEquals("HOMEPAGE", bare("HOMEPAGE " + count));
        for (String kept : List.of("{muted}" + count, "Page " + count, count + " kits", "KITS %current_page%", "KITS")) {
            assertEquals(kept, bare(kept));
        }
    }

    private static String bare(String title) {
        return Session.writtenTitle(kits(title, ""), 1);
    }

    @Test
    @DisplayName("align: center moves only the incomplete line, with its fillers and clicks")
    void centred() {
        ItemStack[] window = new ItemStack[27];
        Session session = session(kits(TITLE, "align: center"), window, 9);

        assertEquals(6, session.entryAt(7).orElseThrow().value(), "a full line stays");
        assertEquals(7, session.entryAt(12).orElseThrow().value());
        assertEquals(8, session.entryAt(14).orElseThrow().value());
        for (int empty : new int[] {10, 11, 13, 15, 16}) {
            assertEquals(true, says(window[empty], "Empty"));
            assertEquals(true, session.entryAt(empty).isEmpty());
        }

        session.entries("main", rows(1));
        assertEquals(0, session.entryAt(4).orElseThrow().value());
        assertEquals(true, says(window[1], "Empty"));

        session.entries("main", rows(17));
        session.nextPage();
        assertEquals(List.of(14, 15, 16), IntStream.of(3, 4, 5).mapToObj(slot -> session.entryAt(slot).orElseThrow().value()).toList());
    }

    @Test
    @DisplayName("a line is what the window shows as one, whatever its gaps")
    void realSlots() {
        UiSection list = new UiSection("kits", List.of(10, 11, 12, 14, 15, 16, 19), Map.of(), null, null, null, null, true);

        assertEquals(List.of(12, 14), list.slotsFor(2));
        assertEquals(List.of(10, 11, 12, 14, 15, 16), list.slotsFor(6));
        assertEquals(List.of(), list.slotsFor(0));
        assertEquals(List.of(10, 11), new UiSection("kits", list.slots(), Map.of(), null, null, null).slotsFor(2));
    }

    @Test
    @DisplayName("other templates leave the list's options alone")
    void otherTemplates() {
        UiSection list = kits(TITLE, "single-page: show\nalign: center".replace("\n", "\n  ")).section();
        assertEquals(list, list.withTemplates(Map.of()).withTemplates(list.templates()));
        assertEquals(Map.of(), list.withTemplates(Map.of()).templates());
    }

    @Test
    @DisplayName("a shelf card or gap the file does not declare is an empty slot, not one more row")
    void bareShelf() {
        ItemStack[] window = new ItemStack[27];
        Session session = session(kits(TITLE, ""), window, 1);
        session.entries("main", List.of(UiEntry.row().template("shelf_gap").build(), UiEntry.of("mine").with("name", "mine").build()));
        assertEquals(true, says(window[1], "Empty"));
        assertEquals(true, session.entryAt(1).isEmpty());
        assertEquals("mine", session.entryAt(2).orElseThrow().value());
    }

    @Test
    @DisplayName("a glow written as a value follows it, row by row")
    void glow() {
        ItemStack[] window = new ItemStack[27];
        session(kits(TITLE, ""), window, 2);

        assertEquals(true, says(window[1], "true"));
        assertEquals(true, says(window[2], "false"));
    }

    @Test
    @DisplayName("a word neither option knows is reported and changes nothing")
    void unknownWords() throws Exception {
        List<String> found = new ArrayList<>();
        org.bukkit.configuration.file.YamlConfiguration config = new org.bukkit.configuration.file.YamlConfiguration();
        config.loadFromString("pagination: {slots: '0-8', align: middle, single-page: never}");
        UiSection list = MenuLoader.load("test:x", config, line -> null, net.exylia.lib.ui.UiSounds.DEFAULTS,
                (where, problem) -> found.add(where)).section();

        assertEquals(2, found.size(), found.toString());
        assertNull(list.singlePage());
        assertEquals(false, list.centred());
    }
}
