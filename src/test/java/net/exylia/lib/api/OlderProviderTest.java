package net.exylia.lib.api;

import net.exylia.lib.api.events.EventsService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** A plugin older than a method of its service must answer for it, not throw at whoever asks. */
class OlderProviderTest {

    @Test
    @DisplayName("an ExyliaEvents older than forceJoin and teamOf answers no")
    void eventsFromBefore() {
        // Implements nothing: only what the interface answers by itself is left.
        EventsService older = (EventsService) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{EventsService.class}, InvocationHandler::invokeDefault);

        assertEquals(Optional.empty(), older.teamOf(UUID.randomUUID()));
        assertFalse(older.forceJoin(null, "run"));
    }
}
