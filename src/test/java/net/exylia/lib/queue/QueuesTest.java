package net.exylia.lib.queue;

import net.exylia.lib.FakeServer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Forming: countdown from the minimum, cut when full, parties kept whole, one queue per player. */
class QueuesTest {

    private Plugin plugin;

    @AfterEach
    void tearDown() {
        if (plugin != null) Queues.release(plugin);
    }

    @Test
    void formsAfterTheCountdownAndKeepsPartiesWhole() {
        FakeServer.install();
        FakeServer.reset();
        plugin = FakeServer.newPlugin("QueuesTest");
        List<Queues.Formed> formed = new ArrayList<>();
        Queues.Queue queue = Queues.of(plugin, "classic", () -> new Queues.Settings(2, 3, 5, 1), formed::add);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID(), d = UUID.randomUUID();

        queue.add(List.of(a), "runner");
        queue.tick();
        assertEquals(-1, queue.seconds(), "one player: no countdown");

        queue.add(List.of(b, c), null);           // a party of two
        queue.tick();
        assertEquals(1, queue.seconds(), "full at 3: cut to the full countdown");
        queue.add(List.of(d), null);              // does not fit this group
        queue.tick();
        assertEquals(1, formed.size());
        assertEquals(List.of(a, b, c), formed.get(0).players());
        assertEquals("runner", formed.get(0).entries().get(0).preference());
        assertTrue(queue.contains(d) && !queue.contains(a));

        Queues.Queue other = Queues.of(plugin, "assassin", () -> new Queues.Settings(2, 4, 5, 1), formed::add);
        other.add(List.of(d), null);
        assertFalse(queue.contains(d), "joining another queue leaves the first");
    }

    @Test
    void holdsWhileNotReady() {
        FakeServer.install();
        FakeServer.reset();
        plugin = FakeServer.newPlugin("QueuesTest2");
        List<Queues.Formed> formed = new ArrayList<>();
        boolean[] ready = {false};
        Queues.Queue queue = Queues.of(plugin, "q", () -> new Queues.Settings(1, 2, 1, 0), formed::add).ready(() -> ready[0]);
        queue.add(List.of(UUID.randomUUID()), null);
        queue.tick();
        queue.tick();
        assertTrue(formed.isEmpty());
        assertTrue(queue.held());
        ready[0] = true;
        queue.tick();
        assertEquals(1, formed.size());
    }
}
