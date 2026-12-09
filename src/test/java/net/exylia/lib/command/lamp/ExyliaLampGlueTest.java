package net.exylia.lib.command.lamp;

import net.exylia.lib.FakeServer;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import revxrsal.commands.Lamp;
import revxrsal.commands.brigadier.BrigadierParser;
import revxrsal.commands.bukkit.BukkitLamp;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ExyliaLamp works with whichever copy of Lamp the calling plugin sees. */
class ExyliaLampGlueTest {

    private static JavaPlugin plugin;

    @BeforeAll
    static void server() throws Exception {
        FakeServer.install();
        plugin = TestPlugin.create();
    }

    @Test
    void aPluginWithItsOwnLampGetsItsOwnLamp() throws Exception {
        ClassLoader own = new OwnLamp();
        Class<?> side = own.loadClass(GluePluginSide.class.getName());
        assertSame(own, side.getClassLoader());
        AtomicReference<Object> seen = new AtomicReference<>();

        Object lamp = side.getMethod("build", JavaPlugin.class, AtomicReference.class).invoke(null, plugin, seen);

        assertEquals(Lamp.class.getName(), lamp.getClass().getName());
        assertNotEquals(Lamp.class, lamp.getClass(), "the plugin's copy, not this library's");
        assertSame(own, lamp.getClass().getClassLoader());
        assertSame(own, seen.get().getClass().getClassLoader(), "configure is handed the plugin's builder");
    }

    @Test
    void theIdsFactoryRunsInsideThePluginsCopy() throws Exception {
        ClassLoader own = new OwnLamp();
        Class<?> side = own.loadClass(GluePluginSide.class.getName());
        Object unknown = own.loadClass(GluePluginSide.Unknown.class.getName()).getConstructor().newInstance();

        // The plugin's Lamp reads @Ids through the library's factory: an unregistered set is refused while the
        // command is parsed, before Lamp ever reaches the server's command map.
        InvocationTargetException failed = assertThrows(InvocationTargetException.class,
                () -> side.getMethod("register", JavaPlugin.class, Object.class).invoke(null, plugin, unknown));
        assertTrue(failed.getCause() instanceof IllegalStateException, String.valueOf(failed.getCause()));
        assertTrue(failed.getCause().getMessage().contains("@Ids(\"nothing\")"), failed.getCause().getMessage());
    }

    @Test
    void aPluginSharingThisLibrarysLampGetsItDirectly() {
        Lamp<?> lamp = ExyliaLamp.of(plugin).build();
        assertSame(Lamp.class, lamp.getClass());
    }

    /** A plugin class loader with Lamp in its own libraries, defining the plugin's classes itself. */
    private static final class OwnLamp extends URLClassLoader {

        OwnLamp() {
            super(new URL[]{jar(Lamp.class), jar(BukkitLamp.class), jar(BrigadierParser.class),
                    jar(GluePluginSide.class)}, ExyliaLampGlueTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("revxrsal.") && !name.startsWith(GluePluginSide.class.getName())) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                return loaded != null ? loaded : findClass(name);
            }
        }

        private static URL jar(Class<?> type) {
            return type.getProtectionDomain().getCodeSource().getLocation();
        }
    }

    /** A JavaPlugin without the server's plugin loader behind it. */
    static final class TestPlugin extends JavaPlugin {

        static JavaPlugin create() throws Exception {
            Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            JavaPlugin plugin = (JavaPlugin) ((sun.misc.Unsafe) field.get(null)).allocateInstance(TestPlugin.class);
            org.bukkit.plugin.PluginDescriptionFile description =
                    new org.bukkit.plugin.PluginDescriptionFile("GlueTest", "1.0", "test.Main");
            set(plugin, "description", description);
            set(plugin, "pluginMeta", description);
            set(plugin, "server", org.bukkit.Bukkit.getServer());
            set(plugin, "logger", java.util.logging.Logger.getLogger("GlueTest"));
            return plugin;
        }

        private static void set(JavaPlugin plugin, String name, Object value) throws Exception {
            for (Class<?> type = JavaPlugin.class; type != Object.class; type = type.getSuperclass()) {
                try {
                    Field field = type.getDeclaredField(name);
                    field.setAccessible(true);
                    field.set(plugin, value);
                    return;
                } catch (NoSuchFieldException elsewhere) {
                    // Declared higher up.
                }
            }
        }
    }
}
