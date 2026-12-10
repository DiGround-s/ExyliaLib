package net.exylia.lib.placeholder.internal;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.placeholder.Placeholders;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A resolver not declared async is answered on its viewer's thread once an off-thread render asked for it. */
class DeferredTest {

    private FakePlayer player;

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
        Registry.clear();
        PapiBridge.resetForTests();
        player = new FakePlayer("Steve");
        FakeServer.online(player.player());
    }

    @AfterEach
    void tearDown() {
        PapiBridge.resetForTests();
        Registry.clear();
        FakeServer.reset();
    }

    @Test
    void offThreadRendersReadWhatTheViewersThreadResolved() {
        AtomicInteger offThreadCalls = new AtomicInteger();
        AtomicInteger value = new AtomicInteger(1);
        Registry.register("test_block", new Registry.Entry(request -> {
            if (!org.bukkit.Bukkit.isPrimaryThread()) offThreadCalls.incrementAndGet();
            return value.get();
        }, "Test", false, ""));
        Registry.register("test_cached", new Registry.Entry(request -> {
            if (!org.bukkit.Bukkit.isPrimaryThread()) offThreadCalls.incrementAndGet();
            return 7;
        }, "Test", true, ""));

        FakeServer.setPrimaryThread(false);
        // Nothing answered yet: resolved here, as before, and asked for.
        assertEquals("1 7", Placeholders.apply("%test_block% %test_cached%", player.player()));
        assertEquals(2, offThreadCalls.get());

        FakeServer.setPrimaryThread(true);
        value.set(2);
        PapiBridge.refreshWanted();
        FakeServer.setPrimaryThread(false);

        assertEquals("2 7", Placeholders.apply("%test_block% %test_cached%", player.player()));
        // Only the async one ran off the main thread again.
        assertEquals(3, offThreadCalls.get());
    }

    @Test
    void theMainThreadAlwaysResolvesDirectly() {
        AtomicInteger calls = new AtomicInteger();
        Registry.register("test_live", new Registry.Entry(request -> calls.incrementAndGet(), "Test", false, ""));
        assertEquals("1", Placeholders.apply("%test_live%", player.player()));
        assertEquals("2", Placeholders.apply("%test_live%", player.player()));
        assertFalse(Deferred.waiting(player.player()));
        FakeServer.setPrimaryThread(false);
        Placeholders.apply("%test_live%", player.player());
        assertTrue(Deferred.waiting(player.player()));
    }
}
