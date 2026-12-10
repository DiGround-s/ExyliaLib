package net.exylia.lib.schematic;

import org.bukkit.ExplosionResult;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shell floor (y below 64 here) is changed by nothing but its builders. */
class ShellGuardTest {

    private final Shells.Guard guard = new Shells.Guard(block -> block.getY() < 64, "test.bypass");

    private static Block at(int y) {
        return (Block) Proxy.newProxyInstance(Block.class.getClassLoader(), new Class<?>[]{Block.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getY" -> y;
                    case "getRelative" -> at(y + ((BlockFace) a[0]).getModY());
                    case "hashCode" -> System.identityHashCode(p);
                    case "equals" -> p == a[0];
                    default -> null;
                });
    }

    @Test
    void explosionsSpareTheShell() {
        Block shellBlock = at(63);
        Block outside = at(70);
        BlockExplodeEvent event = new BlockExplodeEvent(outside, null, new ArrayList<>(List.of(shellBlock, outside)),
                4f, ExplosionResult.DESTROY);
        guard.onBlockExplode(event);
        assertEquals(List.of(outside), event.blockList());
    }

    @Test
    void liquidsAndPistonsStopAtTheShell() {
        BlockFromToEvent flow = new BlockFromToEvent(at(64), at(63));
        guard.onFlow(flow);
        assertTrue(flow.isCancelled());

        BlockFromToEvent above = new BlockFromToEvent(at(70), at(69));
        guard.onFlow(above);
        assertFalse(above.isCancelled());

        BlockPistonExtendEvent push = new BlockPistonExtendEvent(at(65), List.of(at(64)), BlockFace.DOWN);
        guard.onPush(push);
        assertTrue(push.isCancelled(), "pushes a block into the shell");
    }
}
