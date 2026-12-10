package net.exylia.lib.map;

import net.exylia.lib.map.internal.BlueMapBackend;
import net.exylia.lib.map.internal.DynmapBackend;
import net.exylia.lib.map.internal.MapBackend;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Markers on BlueMap and Dynmap. Guide: {@code docs/maps.md}.
 *
 * <pre>{@code
 * MapLayer layer = MapLayers.of(plugin, "my-plugin", "My plugin");
 * layer.put(new MapArea("a", "world", 0, 60, 0, 10, 80, 10, "Spawn", null, "#8a51c4", "#aa76de"));
 * }</pre>
 *
 * @since 1.762.0
 */
public final class MapLayers {

    private static final Map<String, MapLayer> LAYERS = new ConcurrentHashMap<>();

    private MapLayers() {
    }

    /**
     * The layer {@code id} of {@code plugin}, created on first call. It is erased and released when the plugin disables.
     * Only the map plugins enabled at that moment are used, so call it from {@code onEnable} (after loading).
     */
    public static @NotNull MapLayer of(@NotNull Plugin plugin, @NotNull String id, @NotNull String label) {
        return LAYERS.computeIfAbsent(plugin.getName() + "/" + id, key -> create(plugin, key, id, label));
    }

    private static MapLayer create(Plugin plugin, String key, String id, String label) {
        List<MapBackend> backends = new ArrayList<>();
        if (Bukkit.getPluginManager().getPlugin("BlueMap") != null) backends.add(new BlueMapBackend(id, label));
        if (Bukkit.getPluginManager().getPlugin("dynmap") != null) backends.add(new DynmapBackend(id, label));
        Layer layer = new Layer(backends);
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onDisable(PluginDisableEvent event) {
                if (event.getPlugin() != plugin) return;
                LAYERS.remove(key);
                layer.release();
            }
        }, plugin);
        return layer;
    }

    private record Layer(List<MapBackend> backends) implements MapLayer {
        @Override
        public void put(@NotNull MapArea area) {
            backends.forEach(b -> b.put(area));
        }

        @Override
        public void remove(@NotNull String id) {
            backends.forEach(b -> b.remove(id));
        }

        @Override
        public void retain(@NotNull Set<String> ids) {
            backends.forEach(b -> b.retain(ids));
        }

        @Override
        public void clear() {
            backends.forEach(MapBackend::clear);
        }

        void release() {
            backends.forEach(MapBackend::release);
        }
    }
}
