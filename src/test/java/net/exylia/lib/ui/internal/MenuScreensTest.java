package net.exylia.lib.ui.internal;

import net.exylia.lib.ui.ClickBindings;
import net.exylia.lib.ui.ClickKind;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MenuScreensTest {

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @Test
    void cardsShowTheSubjectOfAName() {
        Component name = Component.text("Mine ", NamedTextColor.WHITE)
                .append(Component.text("▸ ", NamedTextColor.DARK_GRAY))
                .append(Component.text("Reset", NamedTextColor.LIGHT_PURPLE));
        assertEquals("Reset", plain(MenuScreens.subject(name)));
        assertEquals("Next page", plain(MenuScreens.subject(Component.text("Next page"))));
        assertEquals("Job hub", plain(MenuScreens.subject(Component.text("Back ▸ Job hub"))));
    }

    @Test
    void sprintHeldNeverMakesAClickDead() {
        ClickBindings leftOnly = new ClickBindings.Builder().addCommand("left: player: spawn").build();
        // Toggle sprint holds sprint on every click: a button that binds no shift click takes the plain one.
        assertEquals(ClickKind.LEFT, MenuScreens.kindOf(false, true, leftOnly));
        assertEquals(ClickKind.RIGHT, MenuScreens.kindOf(true, false, leftOnly));
        ClickBindings shifted = new ClickBindings.Builder().addCommand("shift_left: player: spawn").build();
        assertEquals(ClickKind.SHIFT_LEFT, MenuScreens.kindOf(false, true, shifted));
        ClickBindings any = new ClickBindings.Builder().addCommand("player: spawn").build();
        assertEquals(ClickKind.SHIFT_LEFT, MenuScreens.kindOf(false, true, any));
    }

    @Test
    void theBackButtonSaysBack() {
        Component back = Component.text("Back ", NamedTextColor.WHITE)
                .append(Component.text("▸ ", NamedTextColor.DARK_GRAY))
                .append(Component.text("Job hub", NamedTextColor.RED));
        assertEquals("Back", plain(MenuScreens.context(back)));
        assertEquals(null, MenuScreens.context(Component.text("Next page")));
    }

    @Test
    void aNeutralBackButtonSaysBackToo() {
        Component back = Component.text("Back ▸ Job hub", NamedTextColor.WHITE);
        assertEquals("Back", plain(MenuScreens.label(back, true, true)));
        assertEquals("Job hub", plain(MenuScreens.label(back, true, false)));
        assertEquals("Job hub", plain(MenuScreens.label(back, false, true)));
    }

    @Test
    void theBackButtonIsToldByWhatItDoes() {
        net.exylia.lib.FakeServer.install();
        net.exylia.lib.FakeServer.reset();
        net.exylia.lib.ui.Menus.of(net.exylia.lib.FakeServer.newPlugin("Jobs", null), "jobs");
        try {
            assertEquals(true, leadsBack("back: {slot: 0, material: STONE, commands: ['player: jobs']}"), "by its id");
            assertEquals(true, leadsBack("up: {slot: 0, material: STONE, role: back}"), "by its role");
            assertEquals(true, leadsBack("up: {slot: 0, material: STONE, actions: ['back']}"), "by its action");
            assertEquals(true, leadsBack("up: {slot: 0, material: STONE, actions: ['left: jobs:back']}"));
            assertEquals(false, leadsBack("save: {slot: 0, material: STONE, actions: ['refresh', 'back']}"));
            assertEquals(false, leadsBack("save: {slot: 0, material: STONE, commands: ['player: jobs save'], actions: ['back']}"));
            assertEquals(false, leadsBack("delete: {slot: 0, material: STONE, actions: ['close']}"));
        } finally {
            net.exylia.lib.ui.Menus.releaseAll();
            net.exylia.lib.action.Actions.releaseAll();
            net.exylia.lib.FakeServer.reset();
        }
    }

    private static boolean leadsBack(String item) {
        org.bukkit.configuration.file.YamlConfiguration config = new org.bukkit.configuration.file.YamlConfiguration();
        try {
            config.loadFromString("items:\n  " + item);
        } catch (org.bukkit.configuration.InvalidConfigurationException invalid) {
            throw new IllegalStateException(invalid);
        }
        net.exylia.lib.action.PluginActions actions = net.exylia.lib.action.Actions.of(net.exylia.lib.FakeServer.newPlugin("Jobs", null), "jobs");
        return MenuScreens.leadsBack(Rendered.of(MenuLoader.load("jobs:x", config, actions::template,
                net.exylia.lib.ui.UiSounds.DEFAULTS).items().get(0)));
    }

    @Test
    void adminMenusAreToldByTheirPath() {
        org.junit.jupiter.api.Assertions.assertTrue(MenuScreens.admin("exyliamarket:menus/admin/settings"));
        org.junit.jupiter.api.Assertions.assertTrue(MenuScreens.admin("jobs:admin_hub"));
        org.junit.jupiter.api.Assertions.assertTrue(MenuScreens.admin("exylialib:config_fields"));
        org.junit.jupiter.api.Assertions.assertFalse(MenuScreens.admin("jobs:player/jobs"));
        org.junit.jupiter.api.Assertions.assertFalse(MenuScreens.admin("x:menus/administrator"));
    }
}
