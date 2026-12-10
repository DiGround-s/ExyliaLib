package net.exylia.lib.schematic;

import net.exylia.lib.schematic.internal.SchematicRuntime;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * A schematic's blocks held in memory, to compose, turn or sample before anything is placed.
 *
 * <p>For a plugin that builds one box out of several pieces (an island map assembled per match, a
 * plot from a template) and hands the result to {@link PluginSchematics#fill} as a
 * {@link BlockSource}. Blocks are palette indices: turn or recolour each palette entry once, not
 * each block. Block entities and entities are not kept.
 *
 * <pre>{@code
 * SchematicBlocks piece = SchematicBlocks.read(plugin.getResource("pieces/spawn_1.schem"));
 * BlockData[] states = piece.palette().stream().map(Bukkit::createBlockData).toArray(BlockData[]::new);
 * BlockData at = states[piece.state(x, y, z)];
 * }</pre>
 *
 * @since 1.755.0
 */
public final class SchematicBlocks {

    private final int width;
    private final int height;
    private final int length;
    private final List<String> palette;
    private final int[] states;

    /** Built by the library's reader; use {@link #read}. */
    @ApiStatus.Internal
    public SchematicBlocks(int width, int height, int length, @NotNull List<String> palette, int @NotNull [] states) {
        if (states.length != width * height * length) throw new IllegalArgumentException("states do not fill the box");
        this.width = width;
        this.height = height;
        this.length = length;
        this.palette = List.copyOf(palette);
        this.states = states;
    }

    /**
     * Reads a Sponge schematic (versions 1 to 3, gzipped or not). The stream is not closed.
     *
     * @throws IOException when it is not a schematic the built-in engine can read
     */
    public static @NotNull SchematicBlocks read(@NotNull InputStream in) throws IOException {
        return SchematicRuntime.readBlocks(in);
    }

    /** Blocks along x. */
    public int width() {
        return width;
    }

    /** Blocks along y. */
    public int height() {
        return height;
    }

    /** Blocks along z. */
    public int length() {
        return length;
    }

    /** Every block state the schematic holds, as {@code minecraft:oak_stairs[facing=north,...]}. */
    public @NotNull List<String> palette() {
        return palette;
    }

    /**
     * The palette index of the block at a position inside the box, counted from its lowest corner.
     *
     * @throws IndexOutOfBoundsException outside the box
     */
    public int state(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= width || y >= height || z >= length) {
            throw new IndexOutOfBoundsException(x + "," + y + "," + z + " is outside " + width + "x" + height + "x" + length);
        }
        return states[(y * length + z) * width + x];
    }
}
