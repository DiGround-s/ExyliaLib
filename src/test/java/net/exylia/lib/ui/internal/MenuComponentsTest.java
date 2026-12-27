package net.exylia.lib.ui.internal;

import net.exylia.lib.FakeServer;
import net.exylia.lib.action.Actions;
import net.exylia.lib.config.BundledFiles;
import net.exylia.lib.item.Problems;
import net.exylia.lib.ui.Menus;
import net.exylia.lib.ui.PluginMenus;
import net.exylia.lib.ui.UiDefinition;
import net.exylia.lib.ui.UiSounds;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The mechanism, on a catalogue of its own: what the library ships may change with the design and none of this does. */
class MenuComponentsTest {

    private static final List<String> LANGUAGES = List.of("en", "es", "de", "fr", "it", "nb", "pl", "pt", "ru", "tr");

    private static final String LOOK = """
            back:
              params: {to: Before, tone: error}
              slot: bottom+4
              sound: whoosh
              material: ARROW
              name: "{${tone}}Back to ${to}"
              lore: ["Click to go to ${to}"]
              actions: [back]
            pager:
              previous: {slot: bottom+3, material: ARROW, sound: page}
              next: {slot: bottom+5, material: ARROW, sound: page}
            fill: {material: GRAY_STAINED_GLASS_PANE, hide_tooltip: true}
            locked: {material: BARRIER}
            """;

    @TempDir
    private Path plugins;
    private Plugin plugin;
    private final List<String> said = new ArrayList<>();
    private final Problems problems = (where, problem) -> said.add(where + ": " + problem);

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
        Actions.releaseAll();
        net.exylia.lib.config.internal.DefaultUpdates.releaseAll();
        plugin = FakeServer.newPlugin("Mines", plugins.resolve("Mines").toFile());
    }

    @AfterEach
    void tearDown() {
        Actions.releaseAll();
        FakeServer.reset();
    }

    private static YamlConfiguration yaml(String text) {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(text);
        } catch (org.bukkit.configuration.InvalidConfigurationException broken) {
            throw new AssertionError(broken);
        }
        return yaml;
    }

    private ConfigurationSection expand(String menu, String... layers) {
        ConfigurationSection[] read = new ConfigurationSection[layers.length + 1];
        read[0] = yaml(LOOK);
        for (int i = 0; i < layers.length; i++) read[i + 1] = yaml(layers[i]);
        return MenuComponents.of(problems, read).expand(yaml(menu), problems);
    }

    private void write(String file, String text) throws Exception {
        Path to = plugins.resolve(file);
        Files.createDirectories(to.getParent());
        Files.writeString(to, text);
    }

    @Test
    @DisplayName("a file that names no component is the same instance, and no catalogue is read for it")
    void nothingAsked() {
        ConfigurationSection menu = yaml("""
                size: 27
                use: something of the plugin's
                config: {use: also the plugin's}
                items:
                  use: {slot: 1, material: STONE}
                  other: {slot: 2, material: STONE, use: 3}
                """);
        Plugin homeless = FakeServer.newPlugin("Homeless", null);
        assertSame(menu, MenuComponents.expand(homeless, menu, problems));
        assertTrue(said.isEmpty(), said::toString);
    }

    @Test
    @DisplayName("what is written wins key by key, lists replace, and nothing of the component's own is left")
    void writtenWins() {
        ConfigurationSection menu = expand("""
                size: 36
                title: T
                config: {use: kept}
                items:
                  back: {use: back, to: "%arena% 5$ ${to}", material: PAPER, actions: ['mines:list']}
                  other: {slot: 2, material: STONE}
                pagination:
                  slots: 0-8
                  navigation: {use: pager, next: {slot: 35}}
                """);
        ConfigurationSection back = menu.getConfigurationSection("items.back");
        assertEquals(31, back.get("slot"), "the slot counts from the last row");
        assertEquals("PAPER", back.get("material"));
        assertEquals("whoosh", back.get("sound"));
        assertEquals("{error}Back to %arena% 5$ ${to}", back.get("name"), "a parameter is text and is filled once");
        assertEquals(List.of("mines:list"), back.get("actions"));
        assertEquals(Set.of("slot", "sound", "material", "name", "lore", "actions"), back.getKeys(false));
        assertEquals(30, menu.get("pagination.navigation.previous.slot"));
        assertEquals(35, menu.get("pagination.navigation.next.slot"));
        assertEquals("page", menu.get("pagination.navigation.next.sound"));
        assertEquals("kept", menu.get("config.use"), "outside the menu's own blocks the key is the plugin's");
        assertEquals("STONE", menu.get("items.other.material"));
        assertTrue(said.isEmpty(), said::toString);
    }

    @Test
    @DisplayName("[] takes a key away, a missing one is inherited, and slots or click replace slot and actions")
    void noneAndAbsent() {
        ConfigurationSection menu = expand("""
                rows: 3
                items:
                  a: {use: back, sound: [], lore: []}
                  b: {use: back, slots: '1,2', click: ['[SCREEN] hub']}
                  c: {use: back, group: bar, commands: ['player: spawn']}
                pagination: {navigation: {use: pager, next: []}}
                """);
        assertFalse(menu.contains("items.a.sound"));
        assertEquals(List.of(), menu.get("items.a.lore"));
        assertEquals("ARROW", menu.get("items.a.material"));
        assertEquals(22, menu.get("items.a.slot"));
        assertFalse(menu.contains("items.b.slot") || menu.contains("items.b.actions"));
        assertFalse(menu.contains("items.c.slot") || menu.contains("items.c.actions"));
        assertFalse(menu.contains("pagination.navigation.next"));
        assertTrue(said.isEmpty(), said::toString);
    }

    @Test
    @DisplayName("a component serves a row's template and any other block")
    void templates() {
        ConfigurationSection menu = expand("""
                pagination: {locked_template: {use: locked, name: '%x%'}}
                sections: {a: {navigation: {use: pager}}}
                filler: {custom: {edge: {use: fill, slots: 0-8}}}
                """);
        assertEquals("BARRIER", menu.get("pagination.locked_template.material"));
        assertEquals(50, menu.get("sections.a.navigation.next.slot"));
        assertEquals("GRAY_STAINED_GLASS_PANE", menu.get("filler.custom.edge.material"));
        assertTrue(said.isEmpty(), said::toString);
    }

    @Test
    @DisplayName("a component that does not exist is named, and costs at most its own button")
    void unknown() {
        ConfigurationSection menu = expand("""
                size: 27
                items:
                  lost: {use: bak}
                  kept: {use: bak, slot: 3, material: STONE}
                  placeless: {use: locked}
                filler: {global: {use: wallpaper}}
                """);
        assertEquals(Set.of("kept"), menu.getConfigurationSection("items").getKeys(false));
        assertEquals("STONE", menu.get("items.kept.material"));
        assertFalse(menu.contains("filler.global"), "an empty block would be drawn as a real item");
        assertEquals(List.of(
                "items.lost.use: there is no component called \"bak\"; did you mean \"back\"?",
                "items.lost: has no slot, and its component gives none; skipped",
                "items.kept.use: there is no component called \"bak\"; did you mean \"back\"?",
                "items.placeless: has no slot, and its component gives none; skipped",
                "filler.global.use: there is no component called \"wallpaper\"; there are: back, pager, fill, locked"), said);
        assertNotNull(MenuLoader.load("t:t", menu, Actions.of(plugin)::template, UiSounds.DEFAULTS));
    }

    @Test
    @DisplayName("a parameter written almost right is pointed out")
    void parameter() {
        expand("items: {back: {use: back, too: Mines}}\n");
        assertEquals(List.of("items.back.too: component \"back\" takes no \"too\"; did you mean \"to\"?"), said);
    }

    @Test
    @DisplayName("a component inside another is refused, in a menu and in the catalogue, so none can reach itself")
    void nested() {
        ConfigurationSection menu = expand("""
                size: 54
                pagination: {navigation: {use: pager, next: {use: back}}}
                items: {x: {use: loop, slot: 1}}
                """, "loop: {use: loop, material: STONE, muted: {use: back}}\n");
        assertEquals(List.of(
                "loop.use: a component cannot be used inside another, so \"loop\" is ignored",
                "loop.muted.use: a component cannot be used inside another, so \"back\" is ignored",
                "pagination.navigation.next.use: a component cannot be used inside another, so \"back\" is ignored"), said);
        assertEquals(50, menu.get("pagination.navigation.next.slot"));
        assertEquals("STONE", menu.get("items.x.material"));
        assertFalse(menu.getKeys(true).stream().anyMatch(key -> key.endsWith("use")), menu.getKeys(true)::toString);
    }

    @Test
    @DisplayName("the menu wins over the server's file, and over a component, in either spelling of a key")
    void spelling() {
        ConfigurationSection fill = expand("size: 9\nfiller: {global: {use: fill, hide_tooltip: false}}\n", "fill: {hide_tooltip: [], hide-tooltip: true}\n");
        assertFalse(load(fill).fillers().global().item().appearance().hideTooltip(), "the menu wrote false");
        ConfigurationSection glow = expand("size: 9\nitems: {a: {use: own, slot: 0, glowing: 'false'}}\n", "own: {material: STONE, glow: 'true'}\n");
        assertNull(load(glow).items().get(0).item().appearance().glow());
        assertFalse(expand("filler: {global: {use: fill, hide-tooltip: []}}\n").contains("filler.global.hide_tooltip"), "[] too");
        ConfigurationSection merged = expand("items: {a: {use: trimmed, slot: 0, armor_trim: {material: GOLD}}}\n", "trimmed: {armor-trim: {pattern: SILENCE, material: IRON}}\n");
        assertEquals("SILENCE", merged.get("items.a.armor_trim.pattern"));
        assertEquals("GOLD", merged.get("items.a.armor_trim.material"));
        assertEquals(Set.of("a-b", "a_b"), expand("items: {a: {use: own, slot: 0, nbt: {a_b: 2}}}\n", "own: {nbt: {a-b: 1}}\n")
                .getConfigurationSection("items.a.nbt").getKeys(false), "stored names are names, not spellings");
    }

    private UiDefinition load(ConfigurationSection menu) {
        return MenuLoader.load("t:t", menu, Actions.of(plugin)::template, UiSounds.DEFAULTS, (where, problem) -> said.add(where + ": " + problem));
    }

    @Test
    @DisplayName("bottom+N counts in the window the menu opens, chest or not")
    void otherWindows() {
        UiDefinition hopper = load(expand("type: HOPPER\nitems: {back: {use: back, actions: []}}\n"));
        assertEquals(Set.of(4), hopper.items().keySet());
        assertEquals(22, expand("type: BARREL\nitems: {back: {use: back}}\n").get("items.back.slot"));
        assertTrue(said.isEmpty(), said::toString);
    }

    @Test
    @DisplayName("a value a plugin keeps under the name use is not a component")
    void pluginsOwnUse() {
        ConfigurationSection alone = yaml("items: {a: {slot: 0, data: {use: consume}, nbt: {use: consume}}}\npagination: {use: mine}\n");
        assertSame(alone, MenuComponents.of(problems, yaml(LOOK)).expand(alone, problems));
        ConfigurationSection beside = expand("items: {a: {use: own, slot: 0, data: {use: consume}}}\n", "own: {nbt: {use: throw}}\n");
        assertEquals("consume", beside.get("items.a.data.use"));
        assertEquals("throw", beside.get("items.a.nbt.use"));
        assertTrue(said.isEmpty(), said::toString);
    }

    @Test
    @DisplayName("what the server writes wins over the library, loses to the menu, and may add components")
    void layers() {
        ConfigurationSection menu = expand("""
                size: 27
                items: {a: {use: back}, b: {use: back, material: PAPER, slot: 1}, c: {use: shop, slot: 2}}
                """, "back: {name: 'Volver a ${to}', params: {to: Antes}}\n", "back: {material: BARRIER, sound: [], slots: '0,8'}\nshop: {material: EMERALD}\n");
        assertEquals("BARRIER", menu.get("items.a.material"));
        assertEquals("Volver a Antes", menu.get("items.a.name"));
        assertEquals("0,8", menu.get("items.a.slots"));
        assertFalse(menu.contains("items.a.slot") || menu.contains("items.a.sound"));
        assertEquals("PAPER", menu.get("items.b.material"));
        assertEquals("EMERALD", menu.get("items.c.material"));
        assertTrue(said.isEmpty(), said::toString);
    }

    @Test
    @DisplayName("a plugin's menu speaks that plugin's language; a language with no words speaks English")
    void language() throws Exception {
        ConfigurationSection menu = yaml("size: 27\nitems: {back: {use: back, to: X}}\n");
        write("ExyliaLib/config.yml", "language: es\n");
        String spanish = MenuComponents.expand(plugin, menu, problems).getString("items.back.name");
        write("Mines/config.yml", "language: en\n");
        String english = MenuComponents.expand(plugin, menu, problems).getString("items.back.name");
        write("Mines/config.yml", "language: xx # nobody ships this one\n");
        String unknown = MenuComponents.expand(plugin, menu, problems).getString("items.back.name");
        assertNotEqualText(spanish, english);
        assertEquals(english, unknown);
        write("ExyliaLib/lang/xx/components.yml", "back: {name: 'Zpet ${to}'}\n");
        assertEquals("Zpet X", MenuComponents.expand(plugin, menu, problems).getString("items.back.name"),
                "a server can bring the words of a language the library does not have");
        assertTrue(said.isEmpty(), said::toString);
    }

    private static void assertNotEqualText(String one, String two) {
        assertFalse(one.equals(two), one);
    }

    @Test
    @DisplayName("the catalogue is read once per language, and again only when the server's file changes")
    void readOnce() throws Exception {
        MenuComponents first = MenuComponents.of(plugin);
        for (int i = 0; i < 200; i++) assertSame(first, MenuComponents.of(plugin));
        assertSame(first, MenuComponents.of(FakeServer.newPlugin("Crates", plugins.resolve("Crates").toFile())));

        write("ExyliaLib/components.yml", "fill: {material: BLACK_STAINED_GLASS_PANE}\n");
        MenuComponents changed = MenuComponents.of(plugin);
        assertNotSame(first, changed);
        assertEquals("BLACK_STAINED_GLASS_PANE", changed.expand(yaml("filler: {global: {use: fill}}\n"), problems).get("filler.global.material"));

        for (String broken : List.of("fill: {material: [unclosed\n", "fill: &i\n  a: *i\n", "fill:\n  lore: &i\n    - *i\n")) {
            write("ExyliaLib/components.yml", broken);
            assertNotNull(MenuComponents.of(plugin).expand(yaml("filler: {global: {use: fill}}\n"), problems).get("filler.global.material"),
                    "a file that cannot be read leaves the library's look");
        }
    }

    @Test
    @DisplayName("the server's file installs with nothing in it but comments, and stays as the owner writes it")
    void serverFile() throws Exception {
        Plugin library = FakeServer.newPlugin("ExyliaLib", plugins.resolve("ExyliaLib").toFile());
        Path file = plugins.resolve("ExyliaLib/components.yml");
        Class<?> anchor = inJar("components.yml");
        assertTrue(BundledFiles.refresh(library, anchor, "components.yml"));
        assertTrue(Files.readString(file).startsWith("# "));
        assertTrue(yaml(Files.readString(file)).getKeys(false).isEmpty());

        String edited = "fill:\n  material: BLACK_STAINED_GLASS_PANE\n";
        Files.writeString(file, edited);
        assertTrue(BundledFiles.refresh(library, anchor, "components.yml"));
        assertEquals(edited, Files.readString(file));
        assertTrue(net.exylia.lib.config.internal.DefaultUpdates.pending().isEmpty());
    }

    @Test
    @DisplayName("every language has the English words, in the same shape, and says nothing about the look")
    void words() throws Exception {
        YamlConfiguration look = packaged("menu-components.yml");
        Set<String> english = null;
        for (String language : LANGUAGES) {
            YamlConfiguration words = packaged("lang/" + language + "/menu-components.yml");
            Set<String> keys = new TreeSet<>(words.getKeys(true));
            if (english == null) english = keys;
            assertEquals(english, keys, language);
            for (String key : keys) {
                assertFalse(look.contains(key) && !look.isConfigurationSection(key), language + " repeats " + key);
            }
            MenuComponents components = MenuComponents.of(problems, look, packaged("lang/en/menu-components.yml"), words);
            ConfigurationSection menu = components.expand(yaml("""
                    title: T
                    size: 54
                    items: {back: {use: back}, close: {use: close, slot: 0}}
                    pagination: {slots: 0-8, navigation: {use: pager}}
                    filler: {global: {use: fill}, pagination: {use: empty}}
                    """), problems);
            assertFalse(MenuComponents.plain(menu).toString().contains("${"), language);
            List<String> found = new ArrayList<>();
            PluginMenus menus = Menus.of(plugin, "mines");
            UiDefinition definition = MenuLoader.load("t:t", menu, Actions.of(plugin, "mines")::template, UiSounds.DEFAULTS,
                    (where, problem) -> found.add(where + problem));
            assertNotNull(menus);
            assertTrue(found.isEmpty(), found::toString);
            assertEquals(Set.of(0, 49), definition.items().keySet());
            assertNotNull(definition.section().previous());
            assertNotNull(definition.section().next());
            assertNotNull(definition.fillers().global());
        }
        assertTrue(said.isEmpty(), said::toString);
    }

    /** A class whose jar holds that resource, as ExyliaLib's own does; a test's classes and resources are two folders. */
    private Class<?> inJar(String resource) throws Exception {
        String type = Anchor.class.getName().replace('.', '/') + ".class";
        Path jar = plugins.resolve("anchor.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (String name : List.of(type, resource)) {
                out.putNextEntry(new JarEntry(name));
                try (InputStream in = MenuComponents.class.getClassLoader().getResourceAsStream(name)) {
                    in.transferTo(out);
                }
            }
        }
        try (URLClassLoader loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, null)) {
            return loader.loadClass(Anchor.class.getName());
        }
    }

    static final class Anchor { }

    private static YamlConfiguration packaged(String name) throws Exception {
        try (InputStream in = MenuComponents.class.getClassLoader().getResourceAsStream(name)) {
            assertNotNull(in, name);
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    @Test
    @DisplayName("a library without components keeps the menu when the item has its slot, and refuses it when not")
    void olderLibrary() {
        Actions.of(plugin, "mines");
        UiDefinition menu = MenuLoader.load("t:t", yaml("size: 27\nitems: {back: {use: back, slot: 22, to: X}}\n"),
                Actions.of(plugin)::template, UiSounds.DEFAULTS);
        assertTrue(menu.items().get(22).bindings().isEmpty(), "a bare item: no look, no words, no click");
        assertThrows(IllegalArgumentException.class, () -> MenuLoader.load("t:t",
                yaml("size: 27\nitems: {back: {use: back}}\n"), Actions.of(plugin)::template, UiSounds.DEFAULTS));
        UiDefinition list = MenuLoader.load("t:t", yaml("size: 27\npagination: {slots: 0-8, navigation: {use: pager}}\n"),
                Actions.of(plugin)::template, UiSounds.DEFAULTS);
        assertNull(list.section().next(), "a list without arrows");
    }
}
