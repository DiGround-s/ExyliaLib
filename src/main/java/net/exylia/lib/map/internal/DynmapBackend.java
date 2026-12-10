package net.exylia.lib.map.internal;

import net.exylia.lib.map.MapArea;
import org.dynmap.DynmapCommonAPI;
import org.dynmap.DynmapCommonAPIListener;
import org.dynmap.markers.AreaMarker;
import org.dynmap.markers.MarkerAPI;
import org.dynmap.markers.MarkerSet;

/** One marker set, one area marker per area. */
public final class DynmapBackend extends MapBackend {

    private final String id;
    private final String label;
    private volatile MarkerSet set;

    private final DynmapCommonAPIListener listener = new DynmapCommonAPIListener() {
        @Override
        public void apiEnabled(DynmapCommonAPI api) {
            MarkerAPI markers = api.getMarkerAPI();
            if (markers == null) return;
            MarkerSet found = markers.getMarkerSet(id);
            set = found != null ? found : markers.createMarkerSet(id, label, null, false);
            areas.values().forEach(DynmapBackend.this::draw);
        }
    };

    public DynmapBackend(String id, String label) {
        this.id = id;
        this.label = label;
        DynmapCommonAPIListener.register(listener);
    }

    @Override
    public void put(MapArea area) {
        areas.put(area.id(), area);
        draw(area);
    }

    @Override
    public void remove(String areaId) {
        areas.remove(areaId);
        MarkerSet current = set;
        AreaMarker marker = current == null ? null : current.findAreaMarker(areaId);
        if (marker != null) marker.deleteMarker();
    }

    @Override
    public void release() {
        DynmapCommonAPIListener.unregister(listener);
        clear();
    }

    private void draw(MapArea area) {
        MarkerSet current = set;
        if (current == null) return;
        double[] xs = {area.minX(), area.maxX() + 1};
        double[] zs = {area.minZ(), area.maxZ() + 1};
        AreaMarker marker = current.findAreaMarker(area.id());
        if (marker != null && !marker.getWorld().equals(area.world())) {
            marker.deleteMarker();
            marker = null;
        }
        if (marker == null) {
            marker = current.createAreaMarker(area.id(), area.label(), false, area.world(), xs, zs, false);
            if (marker == null) return;
        } else {
            marker.setCornerLocations(xs, zs);
            marker.setLabel(area.label());
        }
        if (area.detail() != null) marker.setDescription(html(area.label()) + "<br>" + html(area.detail()));
        marker.setFillStyle(0.2, MapArea.rgb(area.fill()));
        marker.setLineStyle(2, 0.9, MapArea.rgb(area.line()));
        marker.setRangeY(area.maxY() + 1, area.minY());
    }
}
