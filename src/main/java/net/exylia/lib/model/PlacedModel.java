package net.exylia.lib.model;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * A model that stands somewhere until it is removed and reacts to whoever is near: a lobby
 * statue that grows when looked at, greets players who walk up and plays an animation when
 * clicked.
 *
 * <pre>{@code
 * PlacedModel knight = Models.of(this).place("practice", "knight", location,
 *         ModelOptions.DEFAULT.withScale(1.2), ModelReactions.DEFAULT);
 * knight.onClick((player, left) -> send(player, "practice"));
 * }</pre>
 *
 * <p>Every viewer gets a copy of their own, so what one player does to it (looking at it,
 * being greeted) shows only to them. A copy is drawn while the player is within the options'
 * {@link ModelOptions#viewRange() view range}, and taken away a few blocks past it.
 *
 * <p>Bedrock players are never drawn one, since their client draws no display entities: show
 * them something of your own (an NPC, a mob). Every method is safe from any thread.
 *
 * @since 1.800.0
 */
public interface PlacedModel {

    /** The id it was placed under, unique within its plugin. */
    @NotNull String id();

    /** The model it draws, by its name in the plugin's folder. */
    @NotNull String model();

    /** Where it stands, facing the location's yaw; a copy. */
    @NotNull Location location();

    /** Moves it there for everybody, without drawing it again. */
    void moveTo(@NotNull Location to);

    /**
     * Draws another model, or the same one with other options. Every copy is drawn again,
     * so call it only when one of the two really changed.
     */
    void update(@NotNull String model, @NotNull ModelOptions options);

    /** Changes how it answers players; nothing is drawn again. */
    void reactions(@NotNull ModelReactions reactions);

    /** How it answers players now. */
    @NotNull ModelReactions reactions();

    /** Its outline while nobody looks at it, {@code 0xRRGGBB}; {@code -1} for none. */
    void glow(int rgb);

    /** Who may see it, on top of its view range; {@code null} for everybody. */
    void visibleIf(@Nullable Predicate<Player> filter);

    /**
     * What a click does: on the model itself, or anywhere on its hover box while the player
     * looks at it. Runs on the clicking player's thread, once per click.
     *
     * @param handler the player and whether it was a left-click; {@code null} for none
     */
    void onClick(@Nullable BiConsumer<Player, Boolean> handler);

    /**
     * Plays an animation for everybody who sees it.
     *
     * @return whether anybody was shown it
     */
    boolean play(@NotNull String animation);

    /** Plays an animation for one viewer only; {@code false} when they do not see it. */
    boolean play(@NotNull String animation, @NotNull Player viewer);

    /** Stops or resumes its reactions: no hover, greeting or click animation while paused. */
    void paused(boolean paused);

    /** Whether it is paused. */
    boolean isPaused();

    /** Whether this player is looking at it now. */
    boolean isHovered(@NotNull Player viewer);

    /** How many players see it now. */
    int viewerCount();

    /** Whether it was removed. */
    boolean removed();

    /** Takes it off every client and forgets it. */
    void remove();
}
