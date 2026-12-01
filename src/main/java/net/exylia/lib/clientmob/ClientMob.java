package net.exylia.lib.clientmob;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;

/**
 * A mob that only one player sees: it walks, looks around and animates on that
 * player's client and does not exist on the server.
 *
 * <p>The server never ticks it. Movement is one shared async ticker that runs
 * only while some mob is walking. Every method may be called from any thread.
 */
public interface ClientMob {

    /** The one player who sees it. */
    @NotNull Player viewer();

    /**
     * Where it stands now, also while it walks.
     *
     * @return a copy
     */
    @NotNull Location location();

    /**
     * Walks it in a straight line to {@code target}, turning body and head the
     * way it goes. The mob does no pathfinding: the caller picks a line that is
     * clear.
     *
     * @param target         where to, in the mob's world
     * @param blocksPerSecond how fast, above 0
     * @return completes when it arrives, or when a newer move, a teleport or a
     *         removal replaces this one
     */
    @NotNull CompletableFuture<Void> moveTo(@NotNull Location target, double blocksPerSecond);

    /**
     * Keeps it near a leader, like a tamed wolf: once the leader is about 5 blocks away it walks after them and stops a
     * couple of blocks short. A {@link ClientMobs#spawnReal real mob} walks on its own vanilla navigation, strolls
     * around its leader now and then and watches them while they stand, and is teleported to them only when it falls
     * 12 blocks behind, changes world or stays walled off for 3 seconds. A packet mob walks a straight line after its
     * leader and jumps to them past 12 blocks.
     *
     * <p>Call it again as the leader moves (every few ticks is plenty). A {@link #moveTo} takes over until it ends,
     * then the mob follows again. Following is off by default.
     *
     * @param leader where the leader stands now, or {@code null} to stop following
     * @since 1.700.0
     */
    void follow(@Nullable Location leader);

    /** Puts it at {@code to} at once, cancelling a walk in progress. */
    void teleport(@NotNull Location to);

    /** Turns body and head towards a point. A walk keeps turning it the way it goes. */
    void lookAt(@NotNull Location point);

    /**
     * The attack arm swing: the golem's, ravager's, hoglin's and warden's own
     * attack animation, the main-arm swing for every other living mob.
     */
    void swing();

    /** A raw entity status (hurt, death, attack, love hearts...), as the client defines them for the type. */
    void status(byte status);

    /**
     * A name floating above its head.
     *
     * @param miniMessage the name, or {@code null} for none
     */
    void name(@Nullable String miniMessage);

    /**
     * Outlines it in the nearest of the sixteen chat colours, or takes the outline off.
     *
     * @param color the outline, or {@code null} for none
     */
    void glow(@Nullable Color color);

    /**
     * A waiting pose. Wolves, cats and foxes sit; camels lie down; every other
     * type crouches.
     */
    void sitting(boolean sitting);

    /** Draws it as a baby, for the types that have one. Ignored by the others. */
    void baby(boolean baby);

    /**
     * Draws it this many times its normal size (the {@code scale} attribute, 1.20.5+ clients; older ones through
     * ViaBackwards may draw it at its normal size).
     *
     * @param scale the size factor, 0.0625 to 16
     * @since 1.698.0
     */
    void scale(double scale);

    /**
     * Draws it as one of its type's variants, by Minecraft's own name in any case: a sheep's wool colour
     * ({@code pink}), an axolotl ({@code lucy wild gold cyan blue}), a frog ({@code temperate warm cold}), a llama or
     * trader llama ({@code creamy white brown gray}), a parrot ({@code red blue green cyan gray}), a fox
     * ({@code red snow}) or a rabbit ({@code brown white black black_and_white gold salt_and_pepper the_killer_bunny}).
     * Since 1.692.0 also a mooshroom ({@code red brown}), a cat or a wolf (any entry of the server's registry:
     * {@code tabby}, {@code calico}, {@code snowy}...), and compound ones whose parts are split by {@code /}: a horse
     * ({@code colour[/markings]}, {@code chestnut/white_dots}), a villager or zombie villager ({@code type},
     * {@code profession} and level 1-5 in any order, {@code desert/librarian/3}) and a tropical fish
     * ({@code pattern[/body colour[/pattern colour]]}, {@code clayfish/red/white}). See {@code docs/clientmobs.md}.
     *
     * <p>A server whose entity layout the library cannot read safely draws the plain mob instead of risking a packet
     * the client refuses.
     *
     * @param variant the variant, or {@code null} for the type's plain look
     * @return whether the type has that variant; {@code false} leaves the mob as it was
     * @since 1.688.0
     */
    boolean variant(@Nullable String variant);

    /**
     * Lets clicks pass through it: a click on it lands on the viewer's
     * {@link net.exylia.lib.node.ClientNode} behind it, if any, and the mob
     * click handler is not told. For companions that wander in front of what
     * the player is clicking. Off by default.
     *
     * @since 1.655.0
     */
    void clickThrough(boolean through);

    /** Takes it off its viewer's screen for good. */
    void remove();

    /** Whether {@link #remove()} was called, or its viewer or plugin went away. */
    boolean isRemoved();
}
