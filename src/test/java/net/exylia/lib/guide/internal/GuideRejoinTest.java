package net.exylia.lib.guide.internal;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class GuideRejoinTest {

    @AfterEach
    void tearDown() throws Exception {
        GuideRuntime.release("GuideRejoin");
        available(false);
        FakeServer.reset();
    }

    private static void available(boolean value) throws Exception {
        Field field = GuideRuntime.class.getDeclaredField("available");
        field.setAccessible(true);
        field.set(null, value);
    }

    /** The same account logged in again: another Player with the same id. */
    private static Player again(Player before) {
        Player fresh = new FakePlayer("Again").player();
        return (Player) Proxy.newProxyInstance(GuideRejoinTest.class.getClassLoader(), new Class<?>[]{Player.class},
                (self, method, args) -> {
                    if (method.getName().equals("getUniqueId")) return before.getUniqueId();
                    if (method.getName().equals("equals")) return self == args[0];
                    try {
                        return method.invoke(fresh, args);
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }

    @Test
    void aHudShownWhileQuittingDoesNotTakeTheNextLoginsPlace() throws Exception {
        FakeServer.install();
        FakeServer.reset();
        available(true);
        Plugin plugin = FakeServer.newPlugin("GuideRejoin", null);
        FakePlayer first = new FakePlayer("First");
        GuideRuntime.hud(plugin, first.player());
        first.disconnect();
        Player second = again(first.player());
        assertSame(second, GuideRuntime.hud(plugin, second).session.player(), "draws to the connection that is here");
        assertEquals(1, FakeServer.liveRepeatingTasks());
    }
}
