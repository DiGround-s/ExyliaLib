package net.exylia.lib.web.internal;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Where a viewer came into the settings from is kept while they and that plugin are there, and no longer. */
class ConfigMenuEntriesTest {

    private Plugin plugin;
    private Player viewer;

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
        ConfigMenu.release();
        plugin = FakeServer.newPlugin("Hub");
        Player real = new FakePlayer("Steve").player();
        viewer = (Player) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Player.class},
                (proxy, method, args) -> method.getName().equals("hasPermission") ? args[0].equals("hub.admin") : method.invoke(real, args));
        ConfigMenu.open(viewer, plugin, "hub.admin", player -> { });
        assertTrue(ConfigMenu.allowed(viewer, plugin));
    }

    @AfterEach
    void tearDown() {
        ConfigMenu.release();
    }

    @Test
    void aViewerWhoLeavesIsForgotten() throws Exception {
        ConfigMenu.forget(viewer.getUniqueId());

        assertFalse(ConfigMenu.allowed(viewer, plugin));
        assertTrue(entries().isEmpty());
    }

    @Test
    void aDisabledPluginTakesItsOwnEntriesOnly() throws Exception {
        ConfigMenu.release("Other");
        assertTrue(ConfigMenu.allowed(viewer, plugin));

        ConfigMenu.release("Hub");
        assertFalse(ConfigMenu.allowed(viewer, plugin));
        assertTrue(entries().isEmpty());
    }

    private static Map<?, ?> entries() throws Exception {
        Field field = ConfigMenu.class.getDeclaredField("ENTRIES");
        field.setAccessible(true);
        return (Map<?, ?>) field.get(null);
    }
}
