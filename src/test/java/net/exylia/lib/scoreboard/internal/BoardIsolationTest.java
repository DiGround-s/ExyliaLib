package net.exylia.lib.scoreboard.internal;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.scoreboard.Scoreboards;
import net.exylia.lib.scoreboard.SidebarConfig;
import net.exylia.lib.text.Colors;
import net.exylia.lib.text.Palette;
import net.kyori.adventure.text.Component;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A sidebar whose packets fail costs nobody else theirs. */
class BoardIsolationTest {

    private final AtomicLong clock = new AtomicLong(10_000L);
    private final AtomicInteger reclaims = new AtomicInteger();
    private final List<FakePlayer> viewers = new ArrayList<>();

    /** Every call but the first writes throws, as a sidebar whose player is half gone does. */
    private record Broken(boolean onReclaim) implements SidebarHandle {
        @Override public void show() { }
        @Override public void hide() { if (!onReclaim) throw new IllegalStateException("gone"); }
        @Override public void reclaim() { if (onReclaim) throw new IllegalStateException("gone"); }
        @Override public void close() { }
        @Override public boolean closed() { return false; }
        @Override public void title(Component title) { }
        @Override public void line(int index, Component line) { }
    }

    private Plugin plugin;

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
        Colors.apply(new Palette());
        plugin = FakeServer.newPlugin("Boards", null);
        BoardManager.clock(clock::get);
    }

    @AfterEach
    void tearDown() {
        BoardManager.stopEverything();
        BoardManager.clock(null);
        FakeServer.reset();
    }

    private void show(boolean onReclaim) {
        AtomicInteger made = new AtomicInteger();
        BoardManager.init(plugin, (player, max) -> made.getAndIncrement() == 1 ? new Broken(onReclaim) : new FakeSidebar() {
            @Override public void reclaim() { reclaims.incrementAndGet(); }
        });
        for (int i = 0; i < 6; i++) {
            FakePlayer viewer = new FakePlayer("Viewer" + i);
            viewers.add(viewer);
            Scoreboards.show(plugin, viewer.player(), new SidebarConfig(true, List.of("T"), List.of("line"),
                    new SidebarConfig.Update()));
        }
        FakeServer.tick(2);
    }

    @Test
    void aSweepReachesEveryBoardPastABrokenOne() {
        show(true);
        clock.addAndGet(4_000L);
        FakeServer.tick(1);
        assertEquals(5, reclaims.get());
    }

    @Test
    void aDisableStopsEveryBoardPastABrokenOne() {
        show(false);
        BoardManager.stopAll("Boards");
        for (FakePlayer viewer : viewers) assertTrue(Scoreboards.get(viewer.player()).isEmpty(), "kept a board");
        assertEquals(0, FakeServer.liveRepeatingTasks());
    }
}
