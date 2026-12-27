package net.exylia.lib.input.internal;

import net.exylia.lib.FakeServer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;

/** A server without PacketEvents declines a dialog quietly, instead of failing to link it on every question. */
class DialogTransportTest {

    /** Loads the dialog classes itself and has never heard of PacketEvents. */
    private static final class WithoutPacketEvents extends ClassLoader {

        WithoutPacketEvents() {
            super(DialogTransportTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("com.github.retrooper.")) throw new ClassNotFoundException(name);
            Class<?> loaded = findLoadedClass(name);
            if (loaded != null) return loaded;
            if (!name.startsWith("net.exylia.lib.input.internal.Dialog")) return super.loadClass(name, resolve);
            try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                byte[] bytes = in.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (IOException failure) {
                throw new ClassNotFoundException(name, failure);
            }
        }
    }

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
    }

    @Test
    @DisplayName("without PacketEvents the dialog steps aside without an error")
    void declines() throws ReflectiveOperationException {
        Plugin plugin = FakeServer.newPlugin("Kits");
        InputSession session = new InputSession("Kits", UUID.randomUUID(), new Object(), Duration.ofSeconds(1));
        Transport dialogs = (Transport) new WithoutPacketEvents()
                .loadClass("net.exylia.lib.input.internal.DialogTransport")
                .getConstructor(Plugin.class).newInstance(plugin);

        assertFalse(dialogs.show(session));
        dialogs.close(session);
    }
}
