package net.exylia.lib.creative;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorldInventoriesTest {

    @Test
    void theFirstGroupClaimingAWorldWinsAndTheRestIsDefault() {
        Map<String, Predicate<String>> groups = new LinkedHashMap<>();
        groups.put("exyliaplots", world -> world.startsWith("plots"));
        groups.put("broken", world -> { throw new IllegalStateException("plugin gone"); });
        groups.put("sandbox", world -> world.startsWith("plots") || world.equals("sandbox"));
        assertEquals("exyliaplots", WorldInventories.resolve(groups, "plots_contest"));
        assertEquals("sandbox", WorldInventories.resolve(groups, "sandbox"));
        assertEquals(WorldInventories.DEFAULT, WorldInventories.resolve(groups, "world"));
    }
}
