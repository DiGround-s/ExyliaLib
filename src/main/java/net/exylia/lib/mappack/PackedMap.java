package net.exylia.lib.mappack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.exylia.lib.region.Cuboid;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * One map of a pack, standing in the world: where it was pasted and what its
 * {@code .json} says, with the relative coordinates already made absolute.
 *
 * <p>The {@code .json} is the one the map generator writes. Coordinates are
 * relative to the schematic's origin: points are {@code [x, y, z]} with an
 * optional {@code yaw} and {@code pitch}; boxes are
 * {@code [x0, y0, z0, x1, y1, z1]}, inclusive.
 *
 * <pre>{@code
 * Location lobby = map.point("lobby");
 * List<Location> spawns = map.spawns();
 * Cuboid bounds = map.bounds();
 * int maxPlayers = map.json().getAsJsonObject("settings").get("max-players").getAsInt();
 * }</pre>
 *
 * @param pack      the pack it came from
 * @param map       the map's name in the pack
 * @param id        the install id: the map name, or a variant the consumer asked for
 * @param schematic the schematic name in the consumer's store ({@code pack_<map>})
 * @param origin    where the schematic's origin was pasted
 * @param json      the map's {@code .json}
 * @since 1.745.0
 */
public record PackedMap(@NotNull MapPack pack, @NotNull String map, @NotNull String id,
                        @NotNull String schematic, @NotNull Location origin, @NotNull JsonObject json) {

    /** The world the map stands in. */
    public @NotNull World world() {
        return origin.getWorld();
    }

    /**
     * A named point from {@code points}, made absolute.
     *
     * @param name the key under {@code points} ({@code lobby}, {@code spectator})
     * @return the location, or {@code null} when the map has no such point
     */
    public @Nullable Location point(@NotNull String name) {
        JsonObject points = json.getAsJsonObject("points");
        return points == null || !points.has(name) ? null : location(points.getAsJsonArray(name));
    }

    /** Every entry of {@code spawns}, made absolute, in file order. */
    public @NotNull List<Location> spawns() {
        List<Location> spawns = new ArrayList<>();
        JsonArray list = json.getAsJsonArray("spawns");
        if (list != null) {
            for (JsonElement spawn : list) {
                spawns.add(location(spawn.getAsJsonArray()));
            }
        }
        return spawns;
    }

    /**
     * The playable box: {@code bounds} when the map sets it, else the whole
     * schematic ({@code size} from the origin).
     */
    public @NotNull Cuboid bounds() {
        if (json.has("bounds")) {
            return box(json.getAsJsonArray("bounds"));
        }
        JsonArray size = json.getAsJsonArray("size");
        return Cuboid.blocks(origin.getBlockX(), origin.getBlockY(), origin.getBlockZ(),
                origin.getBlockX() + size.get(0).getAsInt() - 1,
                origin.getBlockY() + size.get(1).getAsInt() - 1,
                origin.getBlockZ() + size.get(2).getAsInt() - 1);
    }

    /**
     * A relative point made absolute.
     *
     * @param xyz {@code [x, y, z]} plus optional {@code yaw}, {@code pitch}
     * @return the location in the map's world
     */
    public @NotNull Location location(@NotNull JsonArray xyz) {
        Location location = new Location(origin.getWorld(),
                xyz.get(0).getAsDouble() + origin.getBlockX(),
                xyz.get(1).getAsDouble() + origin.getBlockY(),
                xyz.get(2).getAsDouble() + origin.getBlockZ());
        if (xyz.size() > 3) {
            location.setYaw(xyz.get(3).getAsFloat());
        }
        if (xyz.size() > 4) {
            location.setPitch(xyz.get(4).getAsFloat());
        }
        return location;
    }

    /**
     * A relative box made absolute.
     *
     * @param box {@code [x0, y0, z0, x1, y1, z1]}, inclusive
     * @return the box in the map's world
     */
    public @NotNull Cuboid box(@NotNull JsonArray box) {
        int ox = origin.getBlockX(), oy = origin.getBlockY(), oz = origin.getBlockZ();
        return Cuboid.blocks(box.get(0).getAsInt() + ox, box.get(1).getAsInt() + oy, box.get(2).getAsInt() + oz,
                box.get(3).getAsInt() + ox, box.get(4).getAsInt() + oy, box.get(5).getAsInt() + oz);
    }
}
