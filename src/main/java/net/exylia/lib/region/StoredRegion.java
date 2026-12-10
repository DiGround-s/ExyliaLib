package net.exylia.lib.region;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * One module's cuboid region, as a database column, readable in the shape
 * ExyliaCommons wrote.
 *
 * <h2>Why this is not {@code RegionData}</h2>
 * {@link RegionCodec} writes its own shape, keyed by world UUID. The rows on
 * a live server were written by ExyliaCommons' {@code RegionSerializer}, which
 * wrote a different one — a whole {@code Region} bean with a nested
 * {@code selection}, a {@code flags} object, owners, members and metadata. A
 * column that only reads the new shape would find nothing in any of them, and
 * every portal, duel room, AFK zone and regen zone on the server would quietly stop
 * existing. Register the column once, before the first repository that holds one:
 * {@code Databases.codec(StoredRegion.class, Codec.of(StoredRegion::encode, StoredRegion::decode))}.
 *
 * <p>So this reads <b>both</b>. What it writes is its own compact shape; what it
 * reads is that or ExyliaCommons', decided by which keys are present. A row is
 * rewritten in the new shape the first time its module saves it, and nothing has
 * to be converted in advance.
 *
 * <h2>What is kept, and what is not</h2>
 * The two corners, the world, the flags a server owner set, the materials the
 * two block-list flags need, and how long a temporary block lasts. Owners,
 * members, the description, the priority name and the metadata are dropped:
 * nothing that moved off Commons read them — a portal finds itself by id, not
 * by the metadata key ExyliaCommons needed because its regions had no owner.
 *
 * <h2>Flags a plugin adds</h2>
 * Flags are stored by their Commons name ({@link CommonRegionPolicies#commonsNames()}).
 * A plugin with its own boolean flag ({@code KEEP_INVENTORY}) passes its lookup to
 * {@link #policies(Function)}, {@link #editable(Function)} and {@link #withEdited(PolicySet, Map)}.
 *
 * <p>Moved here from ExyliaSurvivalCore and ExyliaWarzone, which kept identical copies
 * (guide: {@code docs/regions.md}, "Rows written by ExyliaCommons").
 *
 * @param world  the world's name, which is what the old rows stored
 * @param minX   the lower corner
 * @param minY   the lower corner
 * @param minZ   the lower corner
 * @param maxX   the upper corner
 * @param maxY   the upper corner
 * @param maxZ   the upper corner
 * @param flags  the policies the owner set, by their ExyliaCommons name
 * @param allowedBlocks the materials the two block-list flags allow, by name
 * @param temporaryBlocksSeconds how long a temporary block stays
 * @since 1.785.0
 */
public record StoredRegion(String world,
                           double minX, double minY, double minZ,
                           double maxX, double maxY, double maxZ,
                           Map<String, Boolean> flags,
                           Set<String> allowedBlocks,
                           int temporaryBlocksSeconds) {

    /** What ExyliaCommons defaulted a temporary block's life to. */
    public static final int DEFAULT_TEMPORARY_SECONDS = 30;

    /** Deeply immutable, so a row handed out cannot be edited behind the module's back. */
    public StoredRegion {
        flags = flags == null ? Map.of() : Map.copyOf(flags);
        allowedBlocks = allowedBlocks == null ? Set.of() : Set.copyOf(allowedBlocks);
    }

    /**
     * What an admin's block selection describes.
     *
     * <p>The two corners come back in whichever order they were clicked, which
     * is why {@link #of} sorts them.
     *
     * @param selection what the wizard answered with
     * @return the area, ready to store
     */
    public static StoredRegion from(SelectionResult selection) {
        return of(worldName(selection),
                selection.first().x(), selection.first().y(), selection.first().z(),
                selection.second().x(), selection.second().y(), selection.second().z());
    }

    /** The world's live name, or the one recorded when it was selected. */
    private static String worldName(SelectionResult selection) {
        World loaded = Bukkit.getWorld(selection.world().id());
        return loaded == null ? selection.world().fallbackName() : loaded.getName();
    }

    /** The two corners a selection produced, with nothing configured yet. */
    public static StoredRegion of(String world, double x1, double y1, double z1,
                                  double x2, double y2, double z2) {
        return new StoredRegion(world,
                Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2),
                Map.of(), Set.of(), DEFAULT_TEMPORARY_SECONDS);
    }

    /** Whether the world it names is loaded on this server. */
    public boolean isLoaded() {
        return world() != null && Bukkit.getWorld(world) != null;
    }

    /** The world's id, or {@code null} when it is not loaded here. */
    public UUID worldId() {
        World loaded = world == null ? null : Bukkit.getWorld(world);
        return loaded == null ? null : loaded.getUID();
    }

    /**
     * The lower corner as a location, or {@code null} when the world is not
     * loaded here.
     */
    public Location minimum() {
        World loaded = world == null ? null : Bukkit.getWorld(world);
        return loaded == null ? null : new Location(loaded, minX, minY, minZ);
    }

    /** The upper corner, on the same terms as {@link #minimum()}. */
    public Location maximum() {
        World loaded = world == null ? null : Bukkit.getWorld(world);
        return loaded == null ? null : new Location(loaded, maxX, maxY, maxZ);
    }

    /**
     * Whether a point is inside this area.
     *
     * <p>Block-inclusive on both corners, matching {@link #shape()} and what
     * ExyliaCommons' selection did, so a player standing on the far edge of a
     * region is in it.
     *
     * @param where the point, in any world
     * @return {@code false} when the point is in a different world
     */
    public boolean contains(Location where) {
        if (where == null || where.getWorld() == null) return false;
        if (!where.getWorld().getName().equals(world)) return false;
        return where.getBlockX() >= Math.floor(minX) && where.getBlockX() <= Math.floor(maxX)
                && where.getBlockY() >= Math.floor(minY) && where.getBlockY() <= Math.floor(maxY)
                && where.getBlockZ() >= Math.floor(minZ) && where.getBlockZ() <= Math.floor(maxZ);
    }

    /** The shape, with both corners inside it. */
    public Cuboid shape() {
        return Cuboid.blocks((int) Math.floor(minX), (int) Math.floor(minY), (int) Math.floor(minZ),
                (int) Math.floor(maxX), (int) Math.floor(maxY), (int) Math.floor(maxZ));
    }

    /**
     * The same region with one flag set, or left to whatever contains it.
     *
     * @param value {@code null} to stop declaring the flag at all
     */
    public StoredRegion withFlag(String flag, Boolean value) {
        Map<String, Boolean> changed = new LinkedHashMap<>(flags);
        String key = flag.toUpperCase(Locale.ROOT);
        if (value == null) {
            changed.remove(key);
        } else {
            changed.put(key, value);
        }
        return new StoredRegion(world, minX, minY, minZ, maxX, maxY, maxZ,
                changed, allowedBlocks, temporaryBlocksSeconds);
    }

    /** The same region, allowing these materials. */
    public StoredRegion withAllowedBlocks(Set<String> materials) {
        return new StoredRegion(world, minX, minY, minZ, maxX, maxY, maxZ,
                flags, materials, temporaryBlocksSeconds);
    }

    /** The same region, with temporary blocks lasting that long. */
    public StoredRegion withTemporaryBlocksSeconds(int seconds) {
        return new StoredRegion(world, minX, minY, minZ, maxX, maxY, maxZ,
                flags, allowedBlocks, seconds);
    }

    /**
     * The policies this region declares.
     *
     * <p>A flag nothing recognises is skipped rather than failing the load: the
     * fifteen ExyliaCommons names all have a counterpart, and one that does not
     * belonged to a version of the file nothing wrote any more.
     */
    public PolicySet policies() {
        return policies(CommonRegionPolicies::byCommonsName);
    }

    /**
     * The policies this region declares, with a plugin's own flags.
     *
     * @param flags the key each stored name stands for, {@code null} for none
     * @return the declared policies
     */
    public PolicySet policies(Function<String, PolicyKey<Boolean>> flags) {
        PolicySet set = PolicySet.empty();
        for (Map.Entry<String, Boolean> flag : this.flags.entrySet()) {
            PolicyKey<Boolean> key = flags.apply(flag.getKey());
            if (key != null) {
                set = set.with(key, flag.getValue());
            }
        }
        // The library removes temporary blocks itself and reads their life off
        // the same region; left undeclared it reads zero, which never removes them.
        if (Boolean.TRUE.equals(flag("TEMPORARY_BLOCKS"))) {
            set = set.with(CommonRegionPolicies.TEMPORARY_BLOCKS_SECONDS, temporaryBlocksSeconds);
        }
        // One list serves both block-list flags. Declared only beside the flag that
        // turns it on, so the region deciding "only these" also decides which.
        MaterialSet materials = MaterialSet.of(allowedBlocks.stream()
                .map(Material::getMaterial).filter(Objects::nonNull).toList());
        if (Boolean.TRUE.equals(flag("ALLOWED_BLOCKS_ONLY"))) {
            set = set.with(CommonRegionPolicies.ALLOWED_BLOCKS, materials);
        }
        if (Boolean.TRUE.equals(flag("BREAKABLE_BLOCKS_ONLY"))) {
            set = set.with(CommonRegionPolicies.BREAKABLE_BLOCKS, materials);
        }
        return set;
    }

    /**
     * What the flag editor shows: every flag this region declares, the shared
     * block list as {@link CommonRegionPolicies#ALLOWED_BLOCKS} and the block
     * lifetime, each declared only when it differs from what an unset one reads.
     */
    public PolicySet editable() {
        return editable(CommonRegionPolicies::byCommonsName);
    }

    /**
     * What the flag editor shows, with a plugin's own flags.
     *
     * @param flags the key each stored name stands for, {@code null} for none
     * @return the editable policies
     */
    public PolicySet editable(Function<String, PolicyKey<Boolean>> flags) {
        PolicySet set = PolicySet.empty();
        for (Map.Entry<String, Boolean> flag : this.flags.entrySet()) {
            PolicyKey<Boolean> key = flags.apply(flag.getKey());
            if (key != null) set = set.with(key, flag.getValue());
        }
        if (!allowedBlocks.isEmpty()) {
            set = set.with(CommonRegionPolicies.ALLOWED_BLOCKS, MaterialSet.of(allowedBlocks.stream()
                    .map(Material::getMaterial).filter(Objects::nonNull).toList()));
        }
        if (temporaryBlocksSeconds != DEFAULT_TEMPORARY_SECONDS) {
            set = set.with(CommonRegionPolicies.TEMPORARY_BLOCKS_SECONDS, temporaryBlocksSeconds);
        }
        return set;
    }

    /** The same area with what the flag editor saved; the inverse of {@link #editable()}. */
    public StoredRegion withEdited(PolicySet edited) {
        return withEdited(edited, CommonRegionPolicies.commonsNames());
    }

    /**
     * The same area with what the flag editor saved, keeping only the flags offered.
     *
     * <p>A stored flag not in {@code offered} is dropped, which is how a plugin retires
     * one it no longer applies.
     *
     * @param edited  what the editor saved
     * @param offered every flag the editor shows, by stored name
     * @return the edited region
     */
    public StoredRegion withEdited(PolicySet edited, Map<String, PolicyKey<Boolean>> offered) {
        Map<String, Boolean> changed = new LinkedHashMap<>();
        for (Map.Entry<String, PolicyKey<Boolean>> flag : offered.entrySet()) {
            edited.explicit(flag.getValue()).ifPresent(value -> changed.put(flag.getKey(), value));
        }
        Set<String> materials = edited.explicit(CommonRegionPolicies.ALLOWED_BLOCKS)
                .map(set -> set.materials().stream().map(Material::name)
                        .collect(java.util.stream.Collectors.toSet()))
                .orElse(Set.of());
        int seconds = edited.explicit(CommonRegionPolicies.TEMPORARY_BLOCKS_SECONDS)
                .orElse(DEFAULT_TEMPORARY_SECONDS);
        return new StoredRegion(world, minX, minY, minZ, maxX, maxY, maxZ, changed, materials, seconds);
    }

    /**
     * This area, with the rules another one declared.
     *
     * <p>Re-selecting an area is how an admin corrects its shape; losing its
     * flags, block list and timing with it is never what they meant.
     *
     * @param previous the area being replaced, or {@code null} for none
     */
    public StoredRegion withRulesOf(StoredRegion previous) {
        return previous == null ? this : new StoredRegion(world, minX, minY, minZ, maxX, maxY, maxZ,
                previous.flags, previous.allowedBlocks, previous.temporaryBlocksSeconds);
    }

    /** What a flag is set to here, or {@code null} when the region is silent about it. */
    public Boolean flag(String name) {
        return flags.get(name.toUpperCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------ column

    /** What goes in the column. */
    public String encode() {
        JsonObject json = new JsonObject();
        json.addProperty("world", world);
        json.addProperty("minX", minX);
        json.addProperty("minY", minY);
        json.addProperty("minZ", minZ);
        json.addProperty("maxX", maxX);
        json.addProperty("maxY", maxY);
        json.addProperty("maxZ", maxZ);
        JsonObject written = new JsonObject();
        flags.forEach(written::addProperty);
        json.add("flags", written);
        com.google.gson.JsonArray materials = new com.google.gson.JsonArray();
        allowedBlocks.forEach(materials::add);
        json.add("allowedBlocks", materials);
        json.addProperty("temporaryBlocksSeconds", temporaryBlocksSeconds);
        return json.toString();
    }

    /**
     * Reads a column, in either shape.
     *
     * @param stored the column value
     * @return the region, or {@code null} when there is nothing readable there
     */
    public static StoredRegion decode(String stored) {
        if (stored == null || stored.isBlank()) {
            return null;
        }
        JsonObject json;
        try {
            JsonElement root = JsonParser.parseString(stored);
            if (!root.isJsonObject()) return null;
            json = root.getAsJsonObject();
        } catch (RuntimeException malformed) {
            return null;
        }
        try {
            return json.has("selection") ? fromCommons(json) : fromOwn(json);
        } catch (RuntimeException incomplete) {
            // A corner or the world missing, or a value of the wrong type: the row
            // cannot describe an area, and one bad row must not stop the rest loading.
            return null;
        }
    }

    private static StoredRegion fromOwn(JsonObject json) {
        if (!json.has("minX")) return null;
        return new StoredRegion(
                json.get("world").getAsString(),
                json.get("minX").getAsDouble(), json.get("minY").getAsDouble(),
                json.get("minZ").getAsDouble(), json.get("maxX").getAsDouble(),
                json.get("maxY").getAsDouble(), json.get("maxZ").getAsDouble(),
                readFlags(json, false), readMaterials(json), readSeconds(json));
    }

    /**
     * Reads what ExyliaCommons' {@code RegionSerializer} wrote.
     *
     * <p>Its {@code selection} carries one world name and two loose corners in
     * whichever order the admin clicked them, which is why they are sorted here
     * rather than trusted.
     */
    private static StoredRegion fromCommons(JsonObject json) {
        JsonObject selection = json.getAsJsonObject("selection");
        if (selection == null || !selection.has("world")) return null;
        return of(selection.get("world").getAsString(),
                selection.get("x1").getAsDouble(), selection.get("y1").getAsDouble(),
                selection.get("z1").getAsDouble(), selection.get("x2").getAsDouble(),
                selection.get("y2").getAsDouble(), selection.get("z2").getAsDouble())
                .withFlags(readFlags(json, true))
                .withAllowedBlocks(readMaterials(json))
                .withTemporaryBlocksSeconds(readSeconds(json));
    }

    /** The same region declaring these flags, and nothing else changed. */
    public StoredRegion withFlags(Map<String, Boolean> read) {
        return new StoredRegion(world, minX, minY, minZ, maxX, maxY, maxZ,
                read, allowedBlocks, temporaryBlocksSeconds);
    }

    /** The block list, written the same way by both shapes. */
    private static Set<String> readMaterials(JsonObject json) {
        com.google.gson.JsonArray array = json.getAsJsonArray("allowedBlocks");
        if (array == null) return Set.of();
        Set<String> materials = new java.util.LinkedHashSet<>();
        array.forEach(element -> {
            if (element.isJsonPrimitive()) materials.add(element.getAsString());
        });
        return materials;
    }

    private static int readSeconds(JsonObject json) {
        JsonElement value = json.get("temporaryBlocksSeconds");
        return value == null || !value.isJsonPrimitive()
                ? DEFAULT_TEMPORARY_SECONDS
                : value.getAsInt();
    }

    /**
     * The flags block, in either spelling.
     *
     * <p>ExyliaCommons wrote a tri-state — {@code ALLOW}, {@code DENY} or
     * {@code DEFAULT} — and this stores a boolean, because a flag left at its
     * default is one the region does not declare at all. That is the same
     * distinction ExyliaLib's {@code PolicySet} makes, and it is what lets a
     * small region inside a big one stay silent instead of overriding it.
     */
    private static Map<String, Boolean> readFlags(JsonObject json, boolean tristate) {
        JsonObject block = json.getAsJsonObject("flags");
        if (block == null) return Map.of();
        Map<String, Boolean> read = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : block.entrySet()) {
            if (!entry.getValue().isJsonPrimitive()) continue;
            if (!tristate) {
                read.put(entry.getKey().toUpperCase(Locale.ROOT), entry.getValue().getAsBoolean());
                continue;
            }
            String state = entry.getValue().getAsString().toUpperCase(Locale.ROOT);
            if (state.equals("ALLOW")) {
                read.put(entry.getKey().toUpperCase(Locale.ROOT), true);
            } else if (state.equals("DENY")) {
                read.put(entry.getKey().toUpperCase(Locale.ROOT), false);
            }
            // DEFAULT is left out: a region that says nothing about a flag lets
            // whatever contains it decide, which is the whole point of a policy
            // set over a map of every flag.
        }
        return read;
    }

}
