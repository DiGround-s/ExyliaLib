package net.exylia.lib.scoreboard.internal;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.scoreboard.Board;
import net.exylia.lib.scoreboard.Scoreboards;
import net.exylia.lib.scoreboard.SidebarConfig;
import net.exylia.lib.text.Colors;
import net.exylia.lib.text.Palette;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link Scoreboards#hide(Plugin, org.bukkit.entity.Player)}: a plugin takes down its own boards and nobody else's. */
class BoardHideOwnTest {

    private final List<FakeSidebar> created = new ArrayList<>();
    private Plugin lobby;
    private Plugin event;
    private FakePlayer viewer;

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
        Colors.apply(new Palette());
        lobby = FakeServer.newPlugin("LobbyPlugin", null);
        event = FakeServer.newPlugin("EventPlugin", null);
        BoardManager.init(lobby, (player, max) -> {
            FakeSidebar sidebar = new FakeSidebar();
            created.add(sidebar);
            return sidebar;
        });
        viewer = new FakePlayer("Steve");
    }

    @AfterEach
    void tearDown() {
        BoardManager.stopEverything();
        FakeServer.reset();
    }

    private Board show(Plugin plugin) {
        return Scoreboards.show(plugin, viewer.player(), new SidebarConfig(true, List.of("T"), List.of("line"),
                new SidebarConfig.Update()));
    }

    @Test
    void aPausedBoardGoesAndTheOneOnScreenStays() {
        show(lobby);
        Board shown = show(event);
        assertTrue(Scoreboards.hide(lobby, viewer.player()));
        assertSame(shown, Scoreboards.get(viewer.player()).orElseThrow());
        assertTrue(created.get(1).visible());
        assertFalse(Scoreboards.hide(lobby, viewer.player()), "nothing of theirs is left");
    }

    @Test
    void theOneUnderneathComesBackOnceAndOnlyWhenItIsAnothers() {
        Board under = show(lobby);
        show(event);
        show(event);
        created.get(1).clear();
        assertTrue(Scoreboards.hide(event, viewer.player()));
        assertSame(under, Scoreboards.get(viewer.player()).orElseThrow());
        assertTrue(created.get(0).visible());
        assertEquals(0, created.get(1).countStartingWith("show"), "a board on its way out is never drawn again");
    }
}
