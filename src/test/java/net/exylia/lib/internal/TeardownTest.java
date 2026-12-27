package net.exylia.lib.internal;

import net.exylia.lib.FakeServer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeardownTest {

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
    }

    @Test
    @DisplayName("a step that throws is logged with its module and plugin, and the next ones still run")
    void failureStopsNothing() {
        List<LogRecord> logged = new ArrayList<>();
        List<String> ran = new ArrayList<>();
        Teardown down = new Teardown(recording(logged), "ExyliaCasino");

        down.step("Menus", () -> ran.add("Menus"));
        down.step("Trades", () -> {
            throw new IllegalStateException("boom");
        });
        down.step("Blocks", () -> {
            throw new NoClassDefFoundError("net/exylia/lib/Gone");
        });
        down.step("Tasks", () -> ran.add("Tasks"));

        assertEquals(List.of("Menus", "Tasks"), ran);
        assertEquals(2, logged.size());
        assertTrue(logged.get(0).getMessage().contains("Trades") && logged.get(0).getMessage().contains("ExyliaCasino"));
        assertEquals("boom", logged.get(0).getThrown().getMessage());
    }

    @Test
    @DisplayName("a reloaded plugin gets a value of its own and the dead load's is closed once")
    void reloadGetsAFreshValue() {
        List<Plugin> closed = new ArrayList<>();
        PerPlugin<Plugin> held = new PerPlugin<>(plugin -> plugin, closed::add);
        Plugin first = FakeServer.newPlugin("Reloaded");
        assertNull(held.peek(first), "looking makes none");
        assertSame(first, held.get(first));

        FakeServer.disable(first);
        assertSame(first, held.get(first), "its own onDisable still finds it");
        Plugin second = FakeServer.newPlugin("Reloaded");
        assertNotSame(first, held.get(second));
        assertEquals(1, closed.size());
        assertSame(first, closed.get(0));

        held.release(first);
        assertSame(second, held.peek(second), "the late release of the old load leaves the new one alone");
        held.release(second);
        held.release(second);
        assertNull(held.peek(second));
        assertEquals(2, closed.size());
    }

    @Test
    @DisplayName("a load that cannot be closed does not keep the next one from its value, and is logged")
    void failingCloseDoesNotStopTheReload() {
        Plugin first = FakeServer.newPlugin("Reloaded");
        Plugin second = FakeServer.newPlugin("Reloaded");
        PerPlugin<Plugin> held = new PerPlugin<>(plugin -> plugin, old -> {
            throw new NoClassDefFoundError("gone");
        });
        held.get(first);
        FakeServer.disable(first);

        List<LogRecord> logged = new ArrayList<>();
        Handler handler = collecting(logged);
        second.getLogger().addHandler(handler);
        try {
            assertSame(second, held.get(second));
        } finally {
            second.getLogger().removeHandler(handler);
        }
        assertSame(second, held.peek(second));
        assertEquals(1, logged.size());
        assertEquals("gone", logged.get(0).getThrown().getMessage());
    }

    @Test
    @DisplayName("a close that asks for the value again gets the new load's")
    void closeMayAskAgain() {
        Plugin first = FakeServer.newPlugin("Reloaded");
        Plugin second = FakeServer.newPlugin("Reloaded");
        List<Plugin> seen = new ArrayList<>();
        List<PerPlugin<Plugin>> self = new ArrayList<>();
        PerPlugin<Plugin> held = new PerPlugin<>(plugin -> plugin, old -> seen.add(self.get(0).get(second)));
        self.add(held);
        held.get(first);
        FakeServer.disable(first);
        assertSame(second, held.get(second));
        assertEquals(1, seen.size());
        assertSame(second, seen.get(0));
    }

    static Logger recording(List<LogRecord> into) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(collecting(into));
        return logger;
    }

    private static Handler collecting(List<LogRecord> into) {
        return new Handler() {
            @Override
            public void publish(LogRecord record) {
                into.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
    }
}
