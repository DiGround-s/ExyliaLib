package net.exylia.lib.spatial;

import net.exylia.lib.util.preview.PreviewSettings;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpatialPreviewTest {

    private static Player player() {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> null;
                });
    }

    @Test
    void liveNpcsWithTheSameSkinAreOnePreview() {
        Player viewer = player();
        // A menu builds a fresh supplier on every redraw: that must not redraw the body.
        assertEquals(SpatialPreview.npc(viewer, Map::of), SpatialPreview.npc(viewer, () -> Map.of()));
        assertFalse(SpatialPreview.npc(viewer, Map::of).equals(SpatialPreview.npc(player(), Map::of)));
    }

    @Test
    void mannequinSkinsDefaultToOthersThenViewer() {
        assertEquals(List.of("others", "viewer"), new PreviewSettings.Mannequin().skins());
        assertEquals(List.of("viewer"), new PreviewSettings.Mannequin(List.of(), 30, 12, false, 1, List.of("viewer")).skins());
        assertTrue(new PreviewSettings.Mannequin(List.of(), 30, 12, false, 1).skins().contains("others"));
    }

    @Test
    void modelPreviewsAreKeyedByWhatTheyShow() {
        org.bukkit.plugin.Plugin plugin = (org.bukkit.plugin.Plugin) Proxy.newProxyInstance(
                org.bukkit.plugin.Plugin.class.getClassLoader(), new Class<?>[]{org.bukkit.plugin.Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> null;
                });
        // Rebuilt on every redraw, equal: the model is not respawned.
        assertEquals(SpatialPreview.model(plugin, "fox"), SpatialPreview.model(plugin, "fox", "idle", 1));
        assertEquals(SpatialPreview.model(plugin, "fox"), SpatialPreview.model(plugin, " fox ", " ", Double.NaN));
        assertFalse(SpatialPreview.model(plugin, "fox").equals(SpatialPreview.model(plugin, "fox", "walk", 1)));
        assertFalse(SpatialPreview.model(plugin, "fox").equals(SpatialPreview.model(plugin, "fox", null, 2)));
        assertEquals(SpatialPreview.none(), SpatialPreview.model(plugin, " "));
    }
}
