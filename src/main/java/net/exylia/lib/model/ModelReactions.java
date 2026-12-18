package net.exylia.lib.model;

import org.jetbrains.annotations.NotNull;

import java.time.Duration;

/**
 * How a {@link PlacedModel} answers the players around it: growing while one looks at it,
 * greeting one who walks up, and what a click plays.
 *
 * <pre>{@code
 * ModelReactions reactions = ModelReactions.DEFAULT
 *         .withHover(8.0, 1.15, 0xFFD700, "ITEM_ARMOR_EQUIP_DIAMOND|0.8|1.2");
 * }</pre>
 *
 * <p>Each viewer sees their own copy of the model, so a hover is theirs alone: the player
 * looking at it sees it grow, everybody else sees it as it stands. An animation the model
 * does not have is simply not played.
 *
 * @param hoverRange      how far a player may look at it from, in blocks; {@code 0} for no hover
 * @param hoverScale      how much bigger it grows while looked at, {@code 1} for not at all
 * @param hoverGlow       the outline while looked at, {@code 0xRRGGBB}; {@code -1} for none
 * @param hoverSound      the sound the looker hears, as {@code SOUND|volume|pitch}; empty for none
 * @param hoverAnimation  what it plays as a player starts looking at it; empty for nothing
 * @param greetRange      how close a player has to walk to be greeted, in blocks; {@code 0} for never
 * @param greetCooldown   how long before the same player is greeted again
 * @param greetAnimation  what it plays to greet; empty for nothing
 * @param clickAnimation  what it plays for the player who clicks it; empty for nothing
 * @param clickSound      the sound the clicker hears; empty for none
 * @since 1.800.0
 */
public record ModelReactions(double hoverRange, double hoverScale, int hoverGlow, @NotNull String hoverSound,
                             @NotNull String hoverAnimation, double greetRange, @NotNull Duration greetCooldown,
                             @NotNull String greetAnimation, @NotNull String clickAnimation,
                             @NotNull String clickSound) {

    /** Grows a little and plays {@code notice} when looked at, {@code greet} within 5 blocks, {@code click} on a click. */
    public static final ModelReactions DEFAULT = new ModelReactions(8.0, 1.15, -1, "", "notice",
            5.0, Duration.ofSeconds(30), "greet", "click", "");

    /** Nothing at all: it only stands there and plays its idle. */
    public static final ModelReactions NONE = new ModelReactions(0.0, 1.0, -1, "", "",
            0.0, Duration.ZERO, "", "", "");

    public ModelReactions {
        hoverRange = Math.clamp(hoverRange, 0.0, 64.0);
        hoverScale = Math.clamp(hoverScale, 0.1, 4.0);
        hoverGlow = hoverGlow < 0 ? -1 : hoverGlow & 0xFFFFFF;
        hoverSound = hoverSound == null ? "" : hoverSound.trim();
        hoverAnimation = hoverAnimation == null ? "" : hoverAnimation.trim();
        greetRange = Math.clamp(greetRange, 0.0, 64.0);
        greetCooldown = greetCooldown == null || greetCooldown.isNegative() ? Duration.ZERO : greetCooldown;
        greetAnimation = greetAnimation == null ? "" : greetAnimation.trim();
        clickAnimation = clickAnimation == null ? "" : clickAnimation.trim();
        clickSound = clickSound == null ? "" : clickSound.trim();
    }

    /** The hover: how far, how much it grows, its outline ({@code -1} none) and sound (empty none). */
    public @NotNull ModelReactions withHover(double range, double scale, int glow, @NotNull String sound) {
        return new ModelReactions(range, scale, glow, sound, hoverAnimation, greetRange, greetCooldown,
                greetAnimation, clickAnimation, clickSound);
    }

    /** The animations it plays on a hover, a greeting and a click; empty for nothing. */
    public @NotNull ModelReactions withAnimations(@NotNull String hover, @NotNull String greet, @NotNull String click) {
        return new ModelReactions(hoverRange, hoverScale, hoverGlow, hoverSound, hover, greetRange, greetCooldown,
                greet, click, clickSound);
    }

    /** Who is greeted: within this many blocks ({@code 0} never), at most once per cooldown each. */
    public @NotNull ModelReactions withGreet(double range, @NotNull Duration cooldown) {
        return new ModelReactions(hoverRange, hoverScale, hoverGlow, hoverSound, hoverAnimation, range, cooldown,
                greetAnimation, clickAnimation, clickSound);
    }

    /** The sound the clicker hears, as {@code SOUND|volume|pitch}; empty for none. */
    public @NotNull ModelReactions withClickSound(@NotNull String sound) {
        return new ModelReactions(hoverRange, hoverScale, hoverGlow, hoverSound, hoverAnimation, greetRange,
                greetCooldown, greetAnimation, clickAnimation, sound);
    }

    /** Whether it reacts to being looked at. */
    public boolean hovers() {
        return hoverRange > 0.0;
    }
}
