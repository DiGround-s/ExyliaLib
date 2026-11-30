package net.exylia.lib.display;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Particles made of displays, for one viewer: bursts, sparks, rings, rising text and coins. Most players turn vanilla
 * particles off; displays they always see. Each effect is a handful of short-lived displays that the client animates
 * and that remove themselves, so nothing here is ticked by the server.
 *
 * <pre>{@code
 * DisplayBursts fx = DisplayBursts.of(Displays.of(plugin));
 * fx.burst(player, at, List.of(Material.GOLD_BLOCK.createBlockData()), 14, 2.4, 0.3f);
 * fx.rise(player, at.clone().add(0, 2, 0), Component.text("+120"), 1.6f);
 * fx.coins(player, from, to, 3);
 * }</pre>
 *
 * <p>Never fireworks, never {@code spawnParticle}: this is what a celebration is made of.
 *
 * @since 1.688.0
 */
public final class DisplayBursts {

    private static final BlockData SPARK = Material.YELLOW_CONCRETE.createBlockData();
    private static final BlockData FLASH = Material.WHITE_STAINED_GLASS.createBlockData();
    private static final ItemStack COIN = new ItemStack(Material.GOLD_NUGGET);
    private static final int RING = 6, SPARKS = 3;

    private final PluginDisplays displays;

    private DisplayBursts(PluginDisplays displays) {
        this.displays = displays;
    }

    /** Effects drawn through a plugin's displays. */
    public static @NotNull DisplayBursts of(@NotNull PluginDisplays displays) {
        return new DisplayBursts(displays);
    }

    /**
     * Bits of {@code blocks} thrown out from {@code at} in every direction, up and falling back, turning and shrinking.
     *
     * @param blocks what the bits are, taken in turn
     * @param count  how many bits
     * @param spread how far out they land, in blocks
     * @param size   how big each bit starts
     */
    public void burst(@NotNull Player viewer, @NotNull Location at, @NotNull List<BlockData> blocks, int count,
                      double spread, float size) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < count; i++) {
            double angle = 2 * Math.PI * (i + r.nextDouble(0.6)) / count, out = spread * r.nextDouble(0.6, 1);
            double dx = Math.cos(angle) * out, dz = Math.sin(angle) * out, up = spread * r.nextDouble(0.5, 0.9);
            long life = 600 + r.nextLong(300);
            List<DisplayKeyframe> poses = new ArrayList<>();
            for (int k = 0; k <= 6; k++) {
                double t = k / 6.0;
                float s = Math.max(0.01f, (float) (size * (1 - t * t)));
                // A thrown arc: out at an even pace, up then back down.
                poses.add(new DisplayKeyframe(Math.round(life * t), (float) (dx * t), (float) (4 * up * t * (1 - t)),
                        (float) (dz * t), Rotation.around(Rotation.Axis.Y, angle + 3 * t), s, s, s));
            }
            displays.show(DisplayModel.block(blocks.get(i % blocks.size())).light(15), DisplayMotion.of(poses, life + 50),
                    at, List.of(viewer));
        }
    }

    /**
     * Something was worked on: a ring of chips in {@code glow} slides out flat from under {@code at}, and a few sparks
     * fly up off it. Nothing boxes the spot in.
     *
     * @param at    the surface under the thing worked on
     * @param glow  the chips' colour (half the sparks too; the other half are yellow)
     * @param delay how long until it shows, in milliseconds (the moment a press lands), or 0
     */
    public void spark(@NotNull Player viewer, @NotNull Location at, @NotNull BlockData glow, long delay) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double turn = r.nextDouble(Math.PI);
        for (int i = 0; i < RING; i++) {
            double angle = turn + 2 * Math.PI * i / RING, cos = Math.cos(angle), sin = Math.sin(angle);
            // Flat on the surface, from the middle out about a block, thinning as it goes.
            bit(viewer, at.clone().add(0, 0.03, 0), glow, delay, List.of(
                    new float[]{0, (float) (0.3 * cos), 0, (float) (0.3 * sin), 0.11f, 0.05f},
                    new float[]{280, (float) (1.05 * cos), 0, (float) (1.05 * sin), 0.03f, 0.02f}));
        }
        for (int i = 0; i < SPARKS; i++) {
            double angle = turn + 2 * Math.PI * (i + r.nextDouble(0.5)) / SPARKS, out = r.nextDouble(0.45, 0.75);
            double dx = Math.cos(angle) * out, dz = Math.sin(angle) * out, up = r.nextDouble(0.5, 0.8);
            List<float[]> arc = new ArrayList<>();
            for (int k = 0; k <= 4; k++) {
                double t = k / 4.0;
                float size = (float) (0.09 * (1 - t * t)) + 0.01f;
                arc.add(new float[]{Math.round(420 * t), (float) (dx * t), (float) (4 * up * t * (1 - t)), (float) (dz * t), size, size});
            }
            bit(viewer, at.clone().add(0, 0.75, 0), i % 2 == 0 ? glow : SPARK, delay, arc);
        }
    }

    /** A small bit of {@code block} hidden until {@code delay}, then through {@code poses}: {t, x, y, z, width, height}. */
    private void bit(Player viewer, Location at, BlockData block, long delay, List<float[]> poses) {
        List<DisplayKeyframe> keys = new ArrayList<>();
        float[] first = poses.getFirst(), last = poses.getLast();
        if (delay > 0) keys.add(new DisplayKeyframe(0, first[1], first[2], first[3], Rotation.NONE, 0.01f, 0.01f, 0.01f));
        for (float[] p : poses) keys.add(new DisplayKeyframe(delay + (long) p[0], p[1], p[2], p[3], Rotation.NONE, p[4], p[5], p[4]));
        long life = delay + (long) last[0];
        keys.add(new DisplayKeyframe(life + 50, last[1], last[2], last[3], Rotation.NONE, 0.01f, 0.01f, 0.01f));
        displays.show(DisplayModel.block(block).light(15), DisplayMotion.of(keys, life + 100), at, List.of(viewer));
    }

    /** A line that pops in at {@code at}, floats up about a block and a half and shrinks away (1.4 s). */
    public void rise(@NotNull Player viewer, @NotNull Location at, @NotNull Component text, float scale) {
        List<DisplayKeyframe> poses = List.of(
                new DisplayKeyframe(0, 0, 0, 0, Rotation.NONE, 0.01f, 0.01f, 0.01f),
                new DisplayKeyframe(150, 0, 0.25f, 0, Rotation.NONE, scale * 1.25f, scale * 1.25f, scale * 1.25f),
                new DisplayKeyframe(300, 0, 0.4f, 0, Rotation.NONE, scale, scale, scale),
                new DisplayKeyframe(1100, 0, 1.4f, 0, Rotation.NONE, scale, scale, scale),
                new DisplayKeyframe(1400, 0, 1.7f, 0, Rotation.NONE, 0.01f, 0.01f, 0.01f));
        displays.show(DisplayModel.text(text).billboard("CENTER"), DisplayMotion.of(poses, 1450), at, List.of(viewer));
    }

    /** Gold nuggets arcing from {@code from} to {@code to}, one after another. */
    public void coins(@NotNull Player viewer, @NotNull Location from, @NotNull Location to, int count) {
        coins(viewer, from, to, count, COIN);
    }

    /** {@code coin}s arcing from {@code from} to {@code to}, one every 120 ms, each flight 0.7 s. */
    public void coins(@NotNull Player viewer, @NotNull Location from, @NotNull Location to, int count, @NotNull ItemStack coin) {
        double dx = to.getX() - from.getX(), dy = to.getY() - from.getY(), dz = to.getZ() - from.getZ();
        double high = Math.max(1.2, Math.hypot(dx, dz) * 0.35);
        for (int i = 0; i < count; i++) {
            long delay = i * 120L, life = delay + 700;
            List<DisplayKeyframe> poses = new ArrayList<>();
            poses.add(new DisplayKeyframe(0, 0, 0, 0, Rotation.NONE, 0.01f, 0.01f, 0.01f));
            for (int k = 0; k <= 7; k++) {
                double t = k / 7.0;
                float s = k == 7 ? 0.01f : 0.45f;
                poses.add(new DisplayKeyframe(delay + Math.round(700 * t), (float) (dx * t), (float) (dy * t + 4 * high * t * (1 - t)),
                        (float) (dz * t), Rotation.around(Rotation.Axis.Y, 6 * t), s, s, s));
            }
            displays.show(DisplayModel.item(coin).light(15), DisplayMotion.of(poses, life + 50), from, List.of(viewer));
        }
    }

    /** A kick as something leaves a spout: a bit of {@code item} swells, squashes and is gone (0.22 s). */
    public void kick(@NotNull Player viewer, @NotNull Location at, @NotNull ItemStack item) {
        displays.show(DisplayModel.item(item).light(15), DisplayMotion.of(List.of(
                new DisplayKeyframe(0, 0, 0, 0, Rotation.NONE, 0.25f, 0.25f, 0.25f),
                new DisplayKeyframe(80, 0, 0.1f, 0, Rotation.NONE, 0.4f, 0.2f, 0.4f),
                new DisplayKeyframe(220, 0, 0.2f, 0, Rotation.NONE, 0.01f, 0.01f, 0.01f)), 260), at, List.of(viewer));
    }

    /** Something became payable or available: a white ring sweeps out along the floor and a few sparks pop up. */
    public void ready(@NotNull Player viewer, @NotNull Location at) {
        ring(viewer, at, FLASH, 1.6);
        burst(viewer, at.clone().add(0, 0.3, 0), List.of(SPARK, FLASH), 6, 0.8, 0.1f);
    }

    /**
     * A ring of {@code block} that sweeps out from {@code at} along the floor to {@code radius} and breaks up: small flat
     * tiles on a circle, so it reads as a ring at every moment (one block stretched flat read as a slab). Since 1.691.0.
     */
    public void ring(@NotNull Player viewer, @NotNull Location at, @NotNull BlockData block, double radius) {
        int tiles = (int) Math.max(10, Math.min(22, Math.round(2 * Math.PI * radius / 0.55)));
        float tile = (float) Math.max(0.16, Math.min(0.3, radius * 0.16)), thin = 0.06f;
        for (int i = 0; i < tiles; i++) {
            double a = 2 * Math.PI * i / tiles, cx = Math.cos(a), cz = Math.sin(a);
            float x0 = (float) (cx * 0.2), z0 = (float) (cz * 0.2), x1 = (float) (cx * radius), z1 = (float) (cz * radius);
            float x2 = (float) (cx * radius * 1.12), z2 = (float) (cz * radius * 1.12);
            displays.show(DisplayModel.block(block).light(15), DisplayMotion.of(List.of(
                    new DisplayKeyframe(0, x0, 0.05f, z0, Rotation.NONE, 0.05f, thin, 0.05f),
                    new DisplayKeyframe(350, x1, 0.05f, z1, Rotation.NONE, tile, thin, tile),
                    new DisplayKeyframe(600, x2, 0.05f, z2, Rotation.NONE, 0.01f, 0.01f, 0.01f)), 650), at, List.of(viewer));
        }
    }
}
