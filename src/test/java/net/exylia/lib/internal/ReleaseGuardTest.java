package net.exylia.lib.internal;

import net.exylia.lib.ExyliaLib;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Read from the compiled library: a new static collection that keeps something of a plugin, or is keyed by player,
 * fails here until something empties it when the plugin is disabled or the player leaves. The lists below hold the
 * ones that need no release, and why; an entry that no longer applies fails too.
 */
class ReleaseGuardTest {

    private static final Map<String, String> PLUGIN_EXEMPT = new TreeMap<>(Map.ofEntries(
            Map.entry("config/Languages.ACTIVE", "names only, written again on load"),
            Map.entry("config/Languages.CHOSEN", "names only, written again on load"),
            Map.entry("config/internal/InstalledFiles.EDITABLE", "paths only"),
            Map.entry("config/internal/InstalledFiles.OWNED", "paths only"),
            Map.entry("cosmetic/CosmeticScopes.SCOPES", "database scope names, replaced when the plugin sets them"),
            Map.entry("creative/WorldInventories.GROUPS", "KNOWN LEAK: a group is never removed, by contract, so its plugin's predicate stays; dropping it would swap inventories"),
            Map.entry("database/internal/DatabaseRuntime.BUS_REFUSED", "names already warned about"),
            Map.entry("database/internal/DatabaseRuntime.STRANDED_REPORTED", "names already warned about"),
            Map.entry("internal/PluginUpdater.LAST", "last result by plugin name"),
            Map.entry("model/internal/PlacedModelRuntime.FAILED", "weak keys"),
            Map.entry("packet/internal/ItemDecor.ordered", "a copy, made again when a provider goes"),
            Map.entry("objectives/internal/ObjectiveRuntime.SUBS", "one fixed list per type, emptied by Objectives.release"),
            Map.entry("packet/internal/PacketRuntime.CAMERA_HELD_HOOKS", "the library's own modules"),
            Map.entry("packet/internal/PacketRuntime.CAMERA_VIEW_HOOKS", "the library's own modules"),
            Map.entry("packet/internal/PacketRuntime.WARNED", "names already warned about"),
            Map.entry("proxy/internal/ProxyRuntime.PUSHES", "one handler per proxy module, the library's own"),
            Map.entry("region/internal/PolicyLooks.BUILT_IN", "a constant"),
            Map.entry("screen/internal/ScreenCosts.PEAKS", "numbers by plugin name"),
            Map.entry("screen/internal/ScreenRuntime.REVEAL", "weak values"),
            Map.entry("spatial/crate/CrateScene.PLAYING", "its pointer ends with SpatialInput.release, and that ends the scene"),
            Map.entry("spot/internal/SpotsMenu.BACKS", "the back action of an open list, until its viewer leaves"),
            Map.entry("trade/Trades.BUSY", "Trades.release ends the trade, whose callback takes it out"),
            Map.entry("util/preview/internal/PreviewRuntime.ACTIVE", "Previews.release ends the session, whose callback takes it out"),
            Map.entry("util/preview/internal/PreviewRuntime.OWNERS", "Previews.release ends the session, whose callback takes it out"),
            Map.entry("util/wizard/internal/WizardRuntime.ACTIVE", "Wizards.release ends the session, whose callback takes it out"),
            Map.entry("util/wizard/internal/WizardRuntime.OWNERS", "Wizards.release ends the session, whose callback takes it out"),
            Map.entry("util/world/internal/WorldsBackendDetector.FACTORIES", "a constant")));

    private static final Map<String, String> PLAYER_EXEMPT = new TreeMap<>(Map.ofEntries(
            Map.entry("client/internal/TeamRegistry.TEAMS", "keyed by team"),
            Map.entry("cosmetic/CosmeticPurchases.IN_FLIGHT", "ends with the purchase or its timeout"),
            Map.entry("database/wipe/internal/WipeRuntime.LOCKED_PLAYERS", "locks players who are away on purpose, with an expiry"),
            Map.entry("internal/SetupNetwork.DRAFTS", "a staff member's unfinished setup, kept for their return"),
            Map.entry("internal/SetupWizard.INVITED", "who was already invited, once per start"),
            Map.entry("packet/internal/Masks.WORLDS", "keyed by world"),
            Map.entry("placeholder/internal/Deferred.VALUES", "swept with who is online on every pass"),
            Map.entry("placeholder/internal/Deferred.WANTED", "emptied on every pass"),
            Map.entry("placeholder/internal/PapiBridge.VALUES", "swept with who is online on every pass"),
            Map.entry("placeholder/internal/PapiBridge.WANTED", "emptied on every pass"),
            Map.entry("player/internal/PlayerRuntime.BY_ID", "a bounded cache of names"),
            Map.entry("session/internal/Recovering.HOLDS", "ended by the recovery itself, which outlives a quit"),
            Map.entry("spatial/SpatialMenus.HIDDEN", "the menu's pointer ends on quit and closes it"),
            Map.entry("spatial/SpatialMenus.OPEN", "the menu's pointer ends on quit and closes it"),
            Map.entry("spatial/crate/CrateScene.PLAYING", "the scene's pointer ends on quit and closes it"),
            Map.entry("spatial/crate/CrateScene.WAITING", "the wait for the landing ends when they leave"),
            Map.entry("trade/Trades.BUSY", "Trades.left ends the trade, whose callback takes it out"),
            Map.entry("util/combat/internal/CulpritTracker.ENTITIES", "keyed by entity, expires"),
            Map.entry("util/preview/internal/PreviewRuntime.ACTIVE", "the session ends on quit, and its callback takes it out"),
            Map.entry("util/preview/internal/PreviewRuntime.OWNERS", "the session ends on quit, and its callback takes it out"),
            Map.entry("util/teleport/internal/CrossServer.MEMOS", "expires"),
            Map.entry("util/wizard/internal/WizardRuntime.ACTIVE", "the session ends on quit, and its callback takes it out"),
            Map.entry("util/wizard/internal/WizardRuntime.OWNERS", "the session ends on quit, and its callback takes it out")));

    private static StaticState state;

    @BeforeAll
    static void read() throws Exception {
        state = StaticState.read(Path.of(ExyliaLib.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
    }

    @Test
    @DisplayName("every static collection that keeps something of a plugin is emptied when it is disabled")
    void pluginsAreReleased() {
        assertEquals(PLUGIN_EXEMPT.keySet(), left(state.perPlugin(), state.emptiedFrom(StaticState.DISABLE)),
                "release it from ExyliaLib.releaseAfterDisable (or use PerPlugin), or list it here with the reason");
    }

    @Test
    @DisplayName("every static collection keyed by player is emptied when they leave")
    void playersAreReleased() {
        assertEquals(PLAYER_EXEMPT.keySet(), left(state.perPlayer(), state.emptiedFrom(StaticState.QUIT)),
                "empty it on quit, or list it here with the reason");
    }

    @Test
    @DisplayName("no module is let go outside a Teardown step, where its failure would stop the ones after it")
    void everyStepIsIsolated() {
        assertEquals(List.of(), state.calls("net/exylia/lib/ExyliaLib", List.of("onDisable", "onPlayerQuit",
                "onPluginDisable", "releaseAfterDisable"), List.of("net/exylia/lib/internal/Teardown.",
                "net/exylia/lib/task/Tasks.of(", "net/exylia/lib/task/TaskScheduler.run",
                // On a thread of its own.
                "net/exylia/lib/ExyliaLib.checkForUpdates()")));
    }

    @Test
    @DisplayName("the guard is not fooled by a release that reads one collection and clears another")
    void readingIsNotReleasing() throws Exception {
        StaticState fixture = StaticState.read(Path.of(Fooled.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
        String owner = "internal/ReleaseGuardTest$Fooled.";
        Set<String> left = left(fixture.perPlugin(), fixture.emptiedFrom(StaticState.DISABLE));
        left.removeIf(field -> !field.startsWith(owner));
        assertEquals(Set.of(owner + "READ_ONLY", owner + "WORK"), left);
    }

    @Test
    @DisplayName("the guard sees every bare call of a teardown, whatever it is called")
    void bareCallsAreSeen() throws Exception {
        StaticState fixture = StaticState.read(Path.of(Fooled.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
        assertEquals(List.of("net/exylia/lib/internal/ReleaseGuardTest$Fooled.close()V"),
                fixture.calls("net/exylia/lib/internal/ReleaseGuardTest$Fooled", List.of("off"), List.of()));
    }

    /** What the guard has to tell apart; never run. */
    static final class Fooled {
        static final Map<String, Plugin> READ_ONLY = new ConcurrentHashMap<>();
        static final Map<String, Runnable> WORK = new ConcurrentHashMap<>();
        static final Map<String, Plugin> REMOVED = new ConcurrentHashMap<>();
        static final Map<String, Plugin> THROUGH_A_VIEW = new ConcurrentHashMap<>();

        void off(PluginDisableEvent event) {
            close();
            Set<String> unrelated = new HashSet<>();
            if (READ_ONLY.containsKey(event.getPlugin().getName())) unrelated.remove("x");
            REMOVED.remove(event.getPlugin().getName());
            THROUGH_A_VIEW.values().removeIf(plugin -> plugin == event.getPlugin());
        }

        static void close() {
        }
    }

    private static Set<String> left(Set<String> fields, Set<String> emptied) {
        Set<String> left = new TreeSet<>();
        for (String field : fields) if (!emptied.contains(field)) left.add(field.substring("net/exylia/lib/".length()));
        return left;
    }
}
