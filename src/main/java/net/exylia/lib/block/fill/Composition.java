package net.exylia.lib.block.fill;

import net.exylia.lib.schematic.BlockSource;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Blocks with weights, rolled for each position from a seed.
 *
 * <p>The roll is a hash of the seed and the position, so the same seed always gives the same
 * mine, any thread can roll any part of it, and nothing is kept per position.
 *
 * <pre>{@code
 * Composition ores = Composition.builder().add(Material.STONE, 70).add(Material.COAL_ORE, 30).build();
 * fills.box(world, box).source(ores.roll(seed)).start();
 * }</pre>
 *
 * @since 1.748.0
 */
public final class Composition {

    private final BlockData[] blocks;
    private final double[] cumulative;
    private final double total;

    private Composition(List<BlockData> blocks, List<Double> weights) {
        this.blocks = blocks.toArray(BlockData[]::new);
        this.cumulative = new double[weights.size()];
        double sum = 0;
        for (int i = 0; i < weights.size(); i++) {
            sum += weights.get(i);
            cumulative[i] = sum;
        }
        this.total = sum;
    }

    public static @NotNull Builder builder() {
        return new Builder();
    }

    /** A composition from blocks and their weights; entries with no weight are left out. */
    public static @NotNull Composition of(@NotNull Map<BlockData, Double> weights) {
        Builder builder = builder();
        weights.forEach(builder::add);
        return builder.build();
    }

    public boolean isEmpty() {
        return blocks.length == 0;
    }

    /** Each block with its share of the whole, 0 to 1, in the order added. */
    public @NotNull Map<BlockData, Double> shares() {
        Map<BlockData, Double> shares = new LinkedHashMap<>();
        double previous = 0;
        for (int i = 0; i < blocks.length; i++) {
            shares.merge(blocks[i], (cumulative[i] - previous) / total, Double::sum);
            previous = cumulative[i];
        }
        return Collections.unmodifiableMap(shares);
    }

    /** The block a roll of 0 (inclusive) to 1 (exclusive) lands on. */
    public @NotNull BlockData pick(double roll) {
        if (blocks.length == 0) throw new IllegalStateException("empty composition");
        double target = roll * total;
        int low = 0;
        int high = cumulative.length - 1;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (cumulative[mid] > target) high = mid;
            else low = mid + 1;
        }
        return blocks[low];
    }

    /** This composition rolled for every position from one seed. */
    public @NotNull BlockSource roll(long seed) {
        return (x, y, z) -> blocks.length == 0 ? null : pick(unit(seed, x, y, z));
    }

    /** A number from 0 (inclusive) to 1 (exclusive) fixed by the seed and the position. */
    static double unit(long seed, int x, int y, int z) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (y * 0xC2B2AE3D27D4EB4FL) ^ (z * 0x165667B19E3779F9L);
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        h = h ^ (h >>> 31);
        return (h >>> 11) * 0x1.0p-53;
    }

    public static final class Builder {

        private final List<BlockData> blocks = new ArrayList<>();
        private final List<Double> weights = new ArrayList<>();

        private Builder() {
        }

        public @NotNull Builder add(@NotNull BlockData block, double weight) {
            if (weight > 0 && Double.isFinite(weight)) {
                blocks.add(block);
                weights.add(weight);
            }
            return this;
        }

        public @NotNull Builder add(@NotNull Material material, double weight) {
            return add(material.createBlockData(), weight);
        }

        public @NotNull Composition build() {
            return new Composition(blocks, weights);
        }
    }
}
