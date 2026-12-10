package net.exylia.lib.schematic.internal;

import net.exylia.lib.schematic.PasteOptions;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Chest;
import org.bukkit.block.structure.Mirror;
import org.bukkit.block.structure.StructureRotation;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Turns, flips and recolours a schematic in memory, producing a new one that
 * either engine pastes unchanged.
 *
 * <p>Working on the file rather than inside each engine keeps one
 * implementation for FastAsyncWorldEdit and the built-in engine, and keeps it
 * testable with no server: the block states are mapped through a function the
 * runtime fills with the server's own {@code BlockData} rules.
 */
@ApiStatus.Internal
final class SchematicTransforms {

    private SchematicTransforms() {
    }

    /**
     * The schematic as {@code options} would place it, its origin unchanged.
     *
     * @param in      the schematic as saved
     * @param options the turn, flip and swaps; positions only, states through {@code states}
     * @param states  what each palette entry becomes
     * @return a new schematic, without loose entities
     */
    static @NotNull SpongeSchematic transform(@NotNull SpongeSchematic in, @NotNull PasteOptions options,
                                              @NotNull UnaryOperator<String> states) {
        int w = in.width();
        int h = in.height();
        int l = in.length();
        int[] a = options.block(in.offsetX(), in.offsetY(), in.offsetZ());
        int[] b = options.block(in.offsetX() + w - 1, in.offsetY(), in.offsetZ() + l - 1);
        int minX = Math.min(a[0], b[0]);
        int minZ = Math.min(a[2], b[2]);
        boolean sideways = (options.quarterTurns() & 1) == 1;
        int newW = sideways ? l : w;
        int newL = sideways ? w : l;

        String[] oldPalette = in.palette();
        Map<String, Integer> ids = new LinkedHashMap<>();
        int[] mapped = new int[oldPalette.length];
        for (int id = 0; id < oldPalette.length; id++) {
            String state = oldPalette[id] == null ? SpongeSchematic.AIR : states.apply(oldPalette[id]);
            mapped[id] = ids.computeIfAbsent(state, key -> ids.size());
        }
        String[] palette = ids.keySet().toArray(String[]::new);

        int volume = w * h * l;
        SpongeSchematic.Indices blocks = SpongeSchematic.Indices.of(palette.length, volume);
        Map<Integer, Integer> moved = new HashMap<>();
        for (int y = 0; y < h; y++) {
            for (int z = 0; z < l; z++) {
                for (int x = 0; x < w; x++) {
                    int from = in.index(x, y, z);
                    int[] to = options.block(x + in.offsetX(), y, z + in.offsetZ());
                    int target = (y * newL + (to[2] - minZ)) * newW + (to[0] - minX);
                    blocks.set(target, mapped[in.stateAt(from)]);
                    if (in.blockEntities().containsKey(from)) {
                        moved.put(from, target);
                    }
                }
            }
        }
        Map<Integer, SpongeSchematic.BlockEntity> entities = new HashMap<>();
        moved.forEach((from, to) -> entities.put(to, in.blockEntities().get(from)));

        return new SpongeSchematic(newW, h, newL, minX, in.offsetY(), minZ, in.recordedMin(),
                in.dataVersion(), palette, blocks, entities, List.of());
    }

    /**
     * The server's rules for one palette entry: flip, turn, then swap the
     * material keeping shared properties. Needs a running server.
     *
     * @param options the transform
     * @return the state mapper for {@link #transform}
     */
    static @NotNull UnaryOperator<String> serverStates(@NotNull PasteOptions options) {
        StructureRotation rotation = switch (options.quarterTurns()) {
            case 1 -> StructureRotation.CLOCKWISE_90;
            case 2 -> StructureRotation.CLOCKWISE_180;
            case 3 -> StructureRotation.COUNTERCLOCKWISE_90;
            default -> StructureRotation.NONE;
        };
        Map<String, String> seen = new HashMap<>();
        return state -> seen.computeIfAbsent(state, key -> {
            BlockData data;
            try {
                data = Bukkit.createBlockData(key);
            } catch (IllegalArgumentException unknown) {
                // A state this server does not know is left as written: the
                // engine reports it the way it reports it untransformed.
                return key;
            }
            data.mirror(options.mirror());
            if (options.mirror() != Mirror.NONE && data instanceof Chest chest && chest.getType() != Chest.Type.SINGLE) {
                // Vanilla turns a mirrored chest but keeps its half, so the
                // two halves of a double chest would point away from each other.
                chest.setType(chest.getType() == Chest.Type.LEFT ? Chest.Type.RIGHT : Chest.Type.LEFT);
            }
            data.rotate(rotation);
            Material swap = options.remap().get(data.getMaterial());
            if (swap != null) {
                BlockData into = swap.createBlockData();
                data.copyTo(into);
                data = into;
            }
            return data.getAsString();
        });
    }

    /**
     * A file name for one source and one set of options, changing whenever the
     * source file does.
     */
    static @NotNull String cacheName(@NotNull String name, long modified, long size, @NotNull PasteOptions options) {
        int hash = (options.quarterTurns() + "|" + options.mirror() + "|" + options.remap() + "|" + modified + "|" + size)
                .hashCode();
        return name + "@" + Integer.toHexString(hash) + SchematicStore.EXTENSION;
    }
}
