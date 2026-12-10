package net.exylia.lib.terrain;

import org.bukkit.Keyed;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.generator.BiomeProvider;
import org.jetbrains.annotations.NotNull;

import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * The biomes of a square of a world, read from its vanilla biome provider, which answers from the seed alone: no
 * chunk is generated or loaded, so a seed can be judged in milliseconds before anything is built on it.
 *
 * <pre>{@code
 * BiomeSurvey survey = BiomeSurvey.of(world, 0, 0, 1500, 32);
 * double ocean = survey.share(BiomeSurvey.OCEAN);
 * boolean wetCentre = survey.any(BiomeSurvey.OCEAN, 100);
 * int variety = survey.biomes(BiomeSurvey.OCEAN.negate()).size();
 * }</pre>
 *
 * <p>Samples are taken every {@code step} blocks at {@link #SAMPLE_Y}: above lowland ground and inside mountains' own
 * surface biomes, so cave biomes under a mountain do not count as its surface. Safe from any thread (the provider
 * reads no chunk); the survey is immutable.
 *
 * @since 1.759.0
 */
public final class BiomeSurvey {

    /** The height biomes are sampled at. */
    public static final int SAMPLE_Y = 90;

    /** Every ocean biome (deep, frozen, warm...). */
    public static final Predicate<String> OCEAN = key -> key.contains("ocean");

    /** Where a survey reads its biomes from: the biome key ({@code plains}, {@code deep_ocean}) at a block x, z. */
    @FunctionalInterface
    public interface Lookup {
        @NotNull String biome(int x, int z);
    }

    private final int centreX;
    private final int centreZ;
    private final int[] xs;
    private final int[] zs;
    private final String[] keys;

    private BiomeSurvey(int centreX, int centreZ, int[] xs, int[] zs, String[] keys) {
        this.centreX = centreX;
        this.centreZ = centreZ;
        this.xs = xs;
        this.zs = zs;
        this.keys = keys;
    }

    /**
     * Surveys the square of {@code radius} blocks around a centre through the world's vanilla biome provider.
     *
     * @param step blocks between samples (at least 1; 16 to 32 is plenty for a map of a few thousand blocks)
     */
    public static @NotNull BiomeSurvey of(@NotNull World world, int centreX, int centreZ, int radius, int step) {
        BiomeProvider provider = world.vanillaBiomeProvider();
        return of((x, z) -> key(provider.getBiome(world, x, SAMPLE_Y, z)), centreX, centreZ, radius, step);
    }

    /** Surveys through any lookup: another provider, a cache, or a fake in tests. */
    public static @NotNull BiomeSurvey of(@NotNull Lookup lookup, int centreX, int centreZ, int radius, int step) {
        if (radius < 0 || step < 1) throw new IllegalArgumentException("radius " + radius + ", step " + step);
        int perSide = radius * 2 / step + 1;
        int[] xs = new int[perSide * perSide];
        int[] zs = new int[xs.length];
        String[] keys = new String[xs.length];
        int i = 0;
        for (int dx = -radius; dx <= radius; dx += step) {
            for (int dz = -radius; dz <= radius; dz += step) {
                xs[i] = centreX + dx;
                zs[i] = centreZ + dz;
                keys[i] = lookup.biome(xs[i], zs[i]);
                i++;
            }
        }
        return new BiomeSurvey(centreX, centreZ, xs, zs, keys);
    }

    /** How many points were sampled. */
    public int samples() {
        return keys.length;
    }

    /** The share of samples (0 to 1) whose biome matches. */
    public double share(@NotNull Predicate<String> biome) {
        int count = 0;
        for (String key : keys) if (biome.test(key)) count++;
        return keys.length == 0 ? 0 : count / (double) keys.length;
    }

    /** Whether any sample within {@code distance} blocks of the centre (round) matches. */
    public boolean any(@NotNull Predicate<String> biome, double distance) {
        for (int i = 0; i < keys.length; i++) {
            if (Math.hypot(xs[i] - centreX, zs[i] - centreZ) <= distance && biome.test(keys[i])) return true;
        }
        return false;
    }

    /** The distinct biomes sampled that match, sorted by key. */
    public @NotNull Set<String> biomes(@NotNull Predicate<String> biome) {
        Set<String> out = new TreeSet<>();
        for (String key : keys) if (biome.test(key)) out.add(key);
        return out;
    }

    /** A biome's key without namespace ({@code plains}). {@code Biome} is an enum on 1.21.1 and an interface on 1.21.4; going through {@link Keyed} works on both. */
    public static @NotNull String key(@NotNull Biome biome) {
        return ((Keyed) biome).getKey().getKey();
    }
}
