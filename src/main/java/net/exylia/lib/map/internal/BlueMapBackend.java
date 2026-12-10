package net.exylia.lib.map.internal;

import de.bluecolored.bluemap.api.BlueMapAPI;
import de.bluecolored.bluemap.api.BlueMapMap;
import de.bluecolored.bluemap.api.markers.ExtrudeMarker;
import de.bluecolored.bluemap.api.markers.MarkerSet;
import de.bluecolored.bluemap.api.math.Color;
import de.bluecolored.bluemap.api.math.Shape;
import net.exylia.lib.map.MapArea;
import org.bukkit.Bukkit;
import org.bukkit.World;

import java.util.function.Consumer;

/** One marker set, one extruded box per area on every map of its world. */
public final class BlueMapBackend extends MapBackend {

    private final String set;
    private final String label;
    /** BlueMap loads its maps after the server starts, and again on every reload: everything known is drawn each time. */
    private final Consumer<BlueMapAPI> enabled = api -> areas.values().forEach(area -> draw(api, area));

    public BlueMapBackend(String set, String label) {
        this.set = set;
        this.label = label;
        BlueMapAPI.onEnable(enabled);
    }

    @Override
    public void put(MapArea area) {
        MapArea previous = areas.put(area.id(), area);
        BlueMapAPI.getInstance().ifPresent(api -> {
            if (previous != null && !previous.world().equals(area.world())) erase(api, previous);
            draw(api, area);
        });
    }

    @Override
    public void remove(String id) {
        MapArea previous = areas.remove(id);
        if (previous != null) BlueMapAPI.getInstance().ifPresent(api -> erase(api, previous));
    }

    @Override
    public void release() {
        BlueMapAPI.unregisterListener(enabled);
        clear();
    }

    private void draw(BlueMapAPI api, MapArea area) {
        World world = Bukkit.getWorld(area.world());
        if (world == null) return;
        api.getWorld(world).ifPresent(maps -> {
            ExtrudeMarker.Builder builder = ExtrudeMarker.builder()
                    .label(area.label())
                    .shape(Shape.createRect(area.minX(), area.minZ(), area.maxX() + 1, area.maxZ() + 1), area.minY(), area.maxY() + 1)
                    .fillColor(new Color(MapArea.rgb(area.fill()), 0.2f))
                    .lineColor(new Color(MapArea.rgb(area.line()), 0.9f))
                    .lineWidth(2)
                    .centerPosition();
            if (area.detail() != null) builder.detail(html(area.label()) + "<br>" + html(area.detail()));
            ExtrudeMarker marker = builder.build();
            for (BlueMapMap map : maps.getMaps()) {
                map.getMarkerSets().computeIfAbsent(set, key -> MarkerSet.builder().label(label).build()).put(area.id(), marker);
            }
        });
    }

    private void erase(BlueMapAPI api, MapArea area) {
        World world = Bukkit.getWorld(area.world());
        if (world == null) return;
        api.getWorld(world).ifPresent(maps -> {
            for (BlueMapMap map : maps.getMaps()) {
                MarkerSet found = map.getMarkerSets().get(set);
                if (found != null) found.remove(area.id());
            }
        });
    }
}
