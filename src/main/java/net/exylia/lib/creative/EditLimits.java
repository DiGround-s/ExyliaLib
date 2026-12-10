package net.exylia.lib.creative;

import net.exylia.lib.creative.internal.WorldEditLimits;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.BoundingBox;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Keeps WorldEdit and FastAsyncWorldEdit inside the area a player may build in:
 * a plot, a contest arena, a claim. Every edit session in a world the rule
 * covers is wrapped so blocks, biomes and entities outside the allowed area are
 * dropped, whatever the command (a //set across a road, a //paste into the
 * neighbour, a brush thrown at the spawn).
 *
 * <pre>{@code
 * EditLimits.register(plugin, (player, world) -> {
 *     if (!isPlotWorld(world)) return EditLimits.UNLIMITED;
 *     if (player == null || bypass(player)) return EditLimits.UNLIMITED;
 *     return (x, y, z) -> canBuild(player, world, x, z);
 * });
 * }</pre>
 *
 * <p>The rule is asked once per edit session, on the thread that starts it; the
 * area it returns is asked for every block, on whatever thread WorldEdit or
 * FAWE writes from, so it reads memory only. Without WorldEdit or FAWE this
 * does nothing.
 *
 * @since 1.753.0
 */
public final class EditLimits {

    /** An area that allows everything: what a rule returns for worlds and players it leaves alone. */
    public static final Area UNLIMITED = (x, y, z) -> true;

    /** Which blocks an edit session may change. */
    @FunctionalInterface
    public interface Area {
        boolean allows(int x, int y, int z);
    }

    /** Decides, per edit session, where the player behind it may edit. */
    @FunctionalInterface
    public interface Rule {
        /**
         * @param player the player editing, or {@code null} for the console and command blocks
         * @param world  the world being edited
         * @return the area; {@link #UNLIMITED} to leave the session alone
         */
        @NotNull Area area(@Nullable UUID player, @NotNull World world);

        /**
         * The box FAWE's {@code region-restrictions} let a player edit while
         * standing at a block (their plot, their claim), or {@code null} for
         * none. Without one, FAWE refuses every edit of a player lacking
         * {@code fawe.bypass} with "No allowed region". Asked on FAWE's thread
         * before each edit, so it reads memory only.
         *
         * @return whole blocks, as {@link BoundingBox#of(org.bukkit.block.Block, org.bukkit.block.Block)} gives them
         * @since 1.758.0
         */
        default @Nullable BoundingBox editBox(@NotNull UUID player, @NotNull World world, int x, int y, int z) {
            return null;
        }
    }

    private EditLimits() {
        throw new AssertionError("No instances.");
    }

    /**
     * Applies a rule to every WorldEdit or FAWE session until the plugin stops.
     *
     * @return whether WorldEdit or FAWE was found
     */
    public static boolean register(@NotNull Plugin plugin, @NotNull Rule rule) {
        if (!isAvailable()) return false;
        WorldEditLimits.register(plugin, rule);
        return true;
    }

    /** Whether WorldEdit or FAWE is enabled on this server. */
    public static boolean isAvailable() {
        var plugins = Bukkit.getPluginManager();
        return isOn(plugins.getPlugin("FastAsyncWorldEdit")) || isOn(plugins.getPlugin("WorldEdit"));
    }

    private static boolean isOn(@Nullable Plugin plugin) {
        return plugin != null && plugin.isEnabled();
    }
}
