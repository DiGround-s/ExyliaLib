package net.exylia.lib.spatial;

import net.exylia.lib.FakeServer;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenuLeftBehindTest {

    private final World world = FakeServer.newWorld("one");

    @Test
    void aTeleportLeavesTheMenuBehindAndAWalkDoesNot() {
        Location from = new Location(world, 0, 64, 0);
        assertFalse(MenuSession.leftBehind(from, new Location(world, 0.2, 64, 0), true), "held, and nudged");
        assertTrue(MenuSession.leftBehind(from, new Location(world, 3, 64, 0), true), "held, and moved by the server");
        assertFalse(MenuSession.leftBehind(from, new Location(world, 3, 64, 0), false), "free to run");
        assertTrue(MenuSession.leftBehind(from, new Location(world, 40, 64, 0), false));
        assertTrue(MenuSession.leftBehind(from, new Location(FakeServer.newWorld("two"), 0, 64, 0), false), "another world");
    }
}
