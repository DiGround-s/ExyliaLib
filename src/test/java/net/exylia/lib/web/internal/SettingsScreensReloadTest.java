package net.exylia.lib.web.internal;

import net.exylia.lib.FakeServer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** A plugin loaded again under its own name shows the settings screens of the jar it was loaded from. */
class SettingsScreensReloadTest {

    @BeforeEach
    @AfterEach
    void clean() {
        FakeServer.install();
        SettingsScreens.forget();
    }

    @Test
    void aReloadedPluginIsReadFromItsNewJar() {
        Plugin old = plugin(new Jar("Before"));
        Plugin loaded = plugin(new Jar("After"));
        assertEquals(old, loaded, "Bukkit compares plugins by name");

        assertEquals("Before", about(old));
        assertEquals("After", about(loaded));
        assertSame(SettingsScreens.of(loaded), SettingsScreens.of(loaded), "read once");
    }

    private static String about(Plugin plugin) {
        return SettingsScreens.of(plugin).about().byLocale().get("en").get(0);
    }

    /** A plugin whose class belongs to a loader of its own, as each load of a jar has. */
    private static Plugin plugin(ClassLoader loader) {
        Plugin real = FakeServer.newPlugin("Reloaded");
        return (Plugin) Proxy.newProxyInstance(loader, new Class<?>[] {Plugin.class},
                (proxy, method, args) -> method.invoke(real, args));
    }

    /** One build of the plugin, its files held in memory as the licensed loader holds them. */
    private static final class Jar extends ClassLoader {

        private final Map<String, byte[]> files;

        Jar(String about) {
            super(SettingsScreensReloadTest.class.getClassLoader());
            files = Map.of("lang/en/menus/settings.yml", """
                    items:
                      header:
                        slot: 4
                        lore: ['{primary}✎ Information', ' {letters}%s']
                      page:
                        slot: 11
                        material: STONE
                        name: 'Page'
                        actions: ['reloaded:settings_page page']
                    """.formatted(about).getBytes(StandardCharsets.UTF_8),
                    "lang/en/menus/settings_page.yml", """
                    items:
                      size:
                        slot: 11
                        material: STONE
                        name: 'Size'
                        actions: ['reloaded:setting page size']
                    """.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public InputStream getResourceAsStream(String name) {
            byte[] held = files.get(name);
            return held == null ? super.getResourceAsStream(name) : new ByteArrayInputStream(held);
        }
    }
}
