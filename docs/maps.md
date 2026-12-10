# Web maps

Markers on BlueMap and Dynmap from one call, for a plugin that draws land, arenas or zones on the server's web map.
Package `net.exylia.lib.map` (since 1.762.0). Both map plugins are optional: each backend is loaded only when its
plugin is installed, and a layer with neither installed does nothing.

```java
MapLayer layer = MapLayers.of(plugin, "my-plugin", "My plugin");   // set id, set label
layer.put(new MapArea("spawn", "world", 0, 60, 0, 10, 80, 10, "Spawn", "Owned by Steve", "#8a51c4", "#aa76de"));
layer.retain(Set.of("spawn"));   // removes every other area
layer.remove("spawn");
layer.clear();
```

- `MapArea(id, world, minX, minY, minZ, maxX, maxY, maxZ, label, detail, fill, line)`: inclusive block bounds, `detail`
  nullable (plain text, shown on click), colours `#rrggbb`. Putting an id again redraws it (also across worlds).
- BlueMap draws an extruded box (fill 20 %, line 90 % opaque) on every map of the world and redraws everything each time
  BlueMap (re)loads its maps; Dynmap draws an area marker over the same Y range.
- Call `MapLayers.of` from `onEnable`: the map plugins enabled then are the ones used. The same plugin and id returns
  the same layer. The layer erases itself and stops listening when the owning plugin disables.
- Draw only what this server owns; the layer keeps no state beyond the current areas.
