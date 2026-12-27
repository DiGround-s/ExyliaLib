package net.exylia.lib.ui;

import net.exylia.lib.FakeServer;
import net.exylia.lib.action.Actions;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** That both ways a plugin compiles a menu write its components out first. */
class PluginMenusComponentsTest {

    @TempDir
    private Path plugins;
    private PluginMenus menus;

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
        Actions.releaseAll();
        Plugin plugin = FakeServer.newPlugin("Mines", plugins.resolve("Mines").toFile());
        menus = Menus.of(plugin, "mines");
    }

    @AfterEach
    void tearDown() {
        Menus.releaseAll();
        Actions.releaseAll();
        FakeServer.reset();
    }

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    @Test
    @DisplayName("load and check read a menu written with components, and both name one that does not exist")
    void loadAndCheck() throws Exception {
        YamlConfiguration good = yaml("""
                title: Mines
                size: 54
                items: {back: {use: back, to: Mines}}
                pagination: {slots: 0-35, navigation: {use: pager}}
                filler: {global: {use: fill}}
                """);
        List<String> said = new ArrayList<>();
        UiDefinition menu = menus.load("list", good, (where, problem) -> said.add(where + ": " + problem));
        assertFalse(menu.items().get(49).bindings().isEmpty());
        assertNotNull(menu.section().next());
        assertNotNull(menu.fillers().global());
        assertEquals(List.of(), said);
        assertEquals(List.of(), menus.check(good));

        YamlConfiguration bad = yaml("title: Mines\nsize: 27\nitems: {back: {use: bak, slot: 22, material: ARROW}}\n");
        List<String> wrong = List.of("items.back.use: there is no component called \"bak\"; did you mean \"back\"?");
        assertEquals(wrong, menus.check(bad));
        menus.load("bad", bad, (where, problem) -> said.add(where + ": " + problem));
        assertEquals(wrong, said);
    }
}
