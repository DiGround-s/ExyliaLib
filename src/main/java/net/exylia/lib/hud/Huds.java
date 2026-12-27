package net.exylia.lib.hud;

import net.exylia.lib.guide.internal.GuideRuntime;
import net.exylia.lib.internal.PerPlugin;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;


/**
 * Text on a player's screen that never takes their controls: widgets that stay (money, health, a quest tracker),
 * notices that pop in and out ("+120 coins", a kill), and big centre moments ("DOUBLE KILL").
 *
 * <pre>{@code
 * Huds huds = Huds.of(this);
 * HudHandle money = huds.show(player, HudWidget.of("money", HudAnchor.TOP_LEFT, p -> balanceLine(p)));
 * huds.notify(player, HudNotice.of(killLine).group("kill"));
 * huds.notify(player, HudNotice.moment(Text.of("{error}&lDOUBLE KILL").build()));
 * }</pre>
 *
 * <h2>How it stays put</h2>
 * Each element is a text display riding the player on their client alone, the way a guide's view text does
 * ({@code docs/guide.md}): the client carries it with the view every frame, so walking, jumping and turning cost no
 * packet and nothing trails. Only a changed text, a condition flipping, or a pitch change of a few degrees sends
 * anything. One display per element, nothing layered.
 *
 * <p>It steps aside while a screen is open, while a camera shot plays, while dead and in spectator mode, and while
 * another plugin's stay keeps the player (since 1.722.0), and comes back after. Every method is safe from any thread; without PacketEvents nothing is drawn and the handles still work.
 *
 * @since 1.566.0
 */
public final class Huds {

    private static final PerPlugin<Huds> BY_PLUGIN = new PerPlugin<>(Huds::new);

    private final Plugin plugin;

    private Huds(Plugin plugin) {
        this.plugin = plugin;
    }

    public static @NotNull Huds of(@NotNull Plugin plugin) {
        return BY_PLUGIN.get(plugin);
    }

    /** Forgets a disabled plugin's instance. Called by the library. */
    public static void release(@NotNull Plugin plugin) {
        BY_PLUGIN.release(plugin);
    }

    /**
     * Puts a widget on the player's HUD, or replaces the one with the same id in place.
     *
     * @return its handle
     */
    public @NotNull HudHandle show(@NotNull Player player, @NotNull HudWidget widget) {
        return GuideRuntime.hud(plugin, player).show(widget);
    }

    /** Slides a notice onto the player's HUD. */
    public void notify(@NotNull Player player, @NotNull HudNotice notice) {
        GuideRuntime.hud(plugin, player).notify(notice);
    }

    /** {@link #notify(Player, HudNotice)} with a three-second notice at the top right. */
    public void notify(@NotNull Player player, @NotNull Component text) {
        notify(player, HudNotice.of(text));
    }

    /** Takes the widget with this id off the player's HUD; nothing when there is none. */
    public void remove(@NotNull Player player, @NotNull String id) {
        GuideRuntime.hud(plugin, player).remove(id);
    }

    /** Takes everything this plugin shows on the player's HUD off it. */
    public void clear(@NotNull Player player) {
        GuideRuntime.hud(plugin, player).clear();
    }

    /**
     * Hides every plugin's HUD for this player, or shows it again: a player's own choice. Kept on the player, so it
     * lasts across restarts. On the player's thread.
     */
    public static void hidden(@NotNull Player player, boolean hide) {
        GuideRuntime.hudHidden(player, hide);
    }

    /** Whether the player chose to hide the HUD. */
    public static boolean hidden(@NotNull Player player) {
        return GuideRuntime.hudHidden(player);
    }

    /**
     * Whether this player's client can draw a HUD at all: PacketEvents is here, the player is on Java (not Bedrock
     * through Geyser) and their client is 1.20.2 or newer, the floor screens share. An unknown client version counts as
     * the server's. A HUD shown to a player who fails this is never drawn.
     *
     * @since 1.591.0
     */
    public static boolean supports(@NotNull Player player) {
        return net.exylia.lib.ui.MenuStyles.canShowScreens(player);
    }

    /**
     * Whether a HUD shown to this player is drawn: {@link #supports(Player) supported} and not {@link #hidden(Player)
     * hidden} by their own choice. The test for showing something else instead (a sidebar, a boss bar); also
     * {@code %player_hud%}.
     *
     * @since 1.591.0
     */
    public static boolean visible(@NotNull Player player) {
        return supports(player) && !hidden(player);
    }

    /**
     * Whether what this plugin shows on the player's HUD is drawn right now: {@link #visible(Player)}, and nothing makes
     * the HUD step aside (they are dead, spectating, filmed, behind an open screen, or kept by another plugin's
     * {@link net.exylia.lib.session.Stays stay}). A notice sent while this is {@code false} is lost: say it in chat.
     * On the player's thread; from any other on Folia it answers {@link #visible(Player)} alone.
     *
     * @since 1.811.0
     */
    public boolean drawable(@NotNull Player player) {
        if (!visible(player)) return false;
        // Another thread's player on Folia cannot be asked: as before, only whether they can see a HUD at all.
        if (net.exylia.lib.platform.Platform.isFolia() && !org.bukkit.Bukkit.isOwnedByCurrentRegion(player)) return true;
        return !net.exylia.lib.guide.internal.LiveHud.stepsAside(player, plugin.getName());
    }
}
