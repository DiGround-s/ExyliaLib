package net.exylia.lib.display;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

/**
 * Displays that hurt: a saw, a pendulum, a crusher whose hit box is the box the display fills, wherever its motion
 * has taken it.
 *
 * <pre>{@code
 * DisplayHazards hazards = DisplayHazards.of(plugin);
 * DisplayHazard saw = hazards.show(DisplayModel.block(Material.IRON_BLOCK.createBlockData()), spinning, pivot, 48,
 *         hit -> game.eliminate(hit.player()));
 * saw.size(1, 1, 1).rewind(250);   // the whole bar; judge each player against what their client drew
 * ...
 * saw.stop();                      // and the display goes with it
 * }</pre>
 *
 * <p>How a hit is decided, every tick on the thread that owns the hazard's place (a Folia region):
 * <ul>
 *   <li>The volume is the display's own box at its current pose ({@link DisplayHandle#pose()}): centred where it is
 *       drawn, turned with it, half its scale on each side, times {@link DisplayHazard#size}. A block display at
 *       scale 1 fills one block; scale the hazard for an item or a thin blade.</li>
 *   <li>It is <b>swept</b>: the box is tested at enough points between the last tick and this one that nothing
 *       passes through a player between ticks, however fast it spins.</li>
 *   <li>Against each player's own bounding box, so a smaller or sneaking player is a smaller target.</li>
 *   <li>Judged against the pose the player's client was drawing: the pose of {@code ping} milliseconds ago, capped by
 *       {@link DisplayHazard#rewind}. A runner who sees the blade pass is not hit by where the server has it now.</li>
 *   <li>Once a pass: the callback runs when a player starts touching it, and again only after they have been clear
 *       of it for a tick. Staying under a spinning blade is one hit a turn, not twenty a second.</li>
 * </ul>
 *
 * <p>The callback runs on the hazard's region thread, which on Folia owns the players it reports (they stand in that
 * region). It decides what a hit does: the library deals no damage itself, so a game's own rules (an elimination, a
 * shield) never fight with other plugins' damage rules. A hazard stops when {@link DisplayHazard#stop()} is called,
 * when its display ends, or when the plugin is disabled.
 *
 * @since 1.790.0
 */
public final class DisplayHazards {

    private final Plugin plugin;

    private DisplayHazards(Plugin plugin) {
        this.plugin = plugin;
    }

    /** The hazards of one plugin. Cheap: holds nothing but the plugin. */
    public static @NotNull DisplayHazards of(@NotNull Plugin plugin) {
        return new DisplayHazards(plugin);
    }

    /** A hit: who touched which hazard. */
    public record Hit(@NotNull Player player, @NotNull DisplayHazard hazard) {
    }

    /**
     * Shows a display to whoever is within {@code radius} of it and makes it a hazard.
     *
     * @return the hazard, or {@code null} when the display cannot be shown (no PacketEvents, budget full)
     */
    public @Nullable DisplayHazard show(@NotNull DisplayModel model, @NotNull DisplayMotion motion,
                                        @NotNull Location at, double radius, @NotNull Consumer<Hit> onHit) {
        DisplayHandle handle = Displays.of(plugin).show(model, motion, at, radius);
        return handle == null ? null : watch(handle, at, onHit).removesDisplay(true);
    }

    /**
     * Makes a display already shown a hazard.
     *
     * @param handle the display
     * @param at     the location it was shown at (its poses are offsets from there)
     * @param onHit  what a hit does, on the hazard's region thread
     * @return the hazard, already checking
     */
    public @NotNull DisplayHazard watch(@NotNull DisplayHandle handle, @NotNull Location at, @NotNull Consumer<Hit> onHit) {
        DisplayHazard hazard = new DisplayHazard(plugin, handle, at.clone(), onHit);
        hazard.start();
        return hazard;
    }
}
