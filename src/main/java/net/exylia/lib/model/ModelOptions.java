package net.exylia.lib.model;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * How one model is worn.
 *
 * <pre>{@code
 * ModelOptions options = ModelOptions.DEFAULT
 *         .withScale(1.4)
 *         .withState(ModelState.ATTACK, "animation.golem.smash");
 * }</pre>
 *
 * <p>Immutable; every {@code with} returns a copy.
 *
 * @param scale       how big it is drawn; 1 is the size it was modelled at.
 *                    Multiplied by the carrier's own {@code scale} attribute,
 *                    so a mob that grows takes its model with it
 * @param states      the animation each state plays, by state
 *                    ({@link ModelState}); a state left out is matched by name
 * @param lookAt      whether a bone called {@code head} turns towards what the
 *                    carrier is looking at
 * @param heads       whether cubes with a design may be drawn as textured heads
 *                    rather than as the block nearest their colours
 * @param viewRange   how far away it is drawn, in blocks
 * @param hitboxes    whether a model bigger than its carrier gets boxes of its
 *                    own that can be hit
 * @param nametag     whether the carrier's name is drawn above the model rather
 *                    than at the carrier's own height
 * @param tweaks      what this wearer changes about the model: where it sits, bones, speeds,
 *                    its box (since 1.321.0)
 * @param budgeted    whether it takes part in each viewer's budget: full detail only for the
 *                    nearest few budgeted models, a head for the next few, nothing for the rest
 *                    ({@code model-budget-full} and {@code model-budget-head} in
 *                    {@code displays.yml}). Off by default (since 1.724.0)
 * @param owner       the player who always gets it in full detail, whatever the budget, or
 *                    {@code null} (since 1.724.0)
 * @param audience    who may be drawn it at all, within its view range; everyone by default.
 *                    Tested from the model's thread and from an async pass, so it must be
 *                    thread-safe (since 1.724.0)
 * @param hdFaces     whether cube faces with more detail than a head's eight texels are drawn as
 *                    pictures over the cube's dominant block, near viewers only (since 1.724.0)
 * @since 1.317.0
 */
public record ModelOptions(double scale, @NotNull Map<String, String> states, boolean lookAt, boolean heads,
                           double viewRange, boolean hitboxes, boolean nametag, @NotNull ModelTweaks tweaks,
                           boolean budgeted, @Nullable UUID owner, @NotNull Predicate<Player> audience,
                           boolean hdFaces) {

    /** Everyone within range. */
    private static final Predicate<Player> EVERYONE = player -> true;

    /** Modelled size, matched animations, a head that looks, textured heads, HD faces, 48 blocks. */
    public static final ModelOptions DEFAULT = new ModelOptions(1, Map.of(), true, true, 48, true, true,
            ModelTweaks.NONE);

    /** The options without HD faces' switch: HD faces on. */
    public ModelOptions(double scale, @NotNull Map<String, String> states, boolean lookAt, boolean heads,
                        double viewRange, boolean hitboxes, boolean nametag, @NotNull ModelTweaks tweaks,
                        boolean budgeted, @Nullable UUID owner, @Nullable Predicate<Player> audience) {
        this(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner, audience, true);
    }

    /** The options without a budget or an audience, as 1.321.0 had them. */
    public ModelOptions(double scale, @NotNull Map<String, String> states, boolean lookAt, boolean heads,
                        double viewRange, boolean hitboxes, boolean nametag, @NotNull ModelTweaks tweaks) {
        this(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, false, null, EVERYONE, true);
    }

    /** The options without tweaks, as 1.317.0 had them. */
    public ModelOptions(double scale, @NotNull Map<String, String> states, boolean lookAt, boolean heads,
                        double viewRange, boolean hitboxes, boolean nametag) {
        this(scale, states, lookAt, heads, viewRange, hitboxes, nametag, ModelTweaks.NONE);
    }

    public ModelOptions {
        tweaks = tweaks == null ? ModelTweaks.NONE : tweaks;
        audience = audience == null ? EVERYONE : audience;
        scale = Double.isFinite(scale) && scale > 0 ? Math.min(scale, 16) : 1;
        Map<String, String> copy = new LinkedHashMap<>();
        if (states != null) {
            states.forEach((state, animation) -> {
                if (state != null && animation != null && !animation.isBlank()) {
                    copy.put(state.trim().toLowerCase(Locale.ROOT), animation.trim());
                }
            });
        }
        states = Map.copyOf(copy);
        viewRange = Double.isFinite(viewRange) && viewRange > 0 ? Math.min(viewRange, 128) : 48;
    }

    public @NotNull ModelOptions withScale(double scale) {
        return new ModelOptions(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner, audience, hdFaces);
    }

    public @NotNull ModelOptions withStates(@NotNull Map<String, String> states) {
        return new ModelOptions(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner, audience, hdFaces);
    }

    /** The same, with one state playing a named animation. */
    public @NotNull ModelOptions withState(@NotNull String state, @NotNull String animation) {
        Map<String, String> copy = new LinkedHashMap<>(states);
        copy.put(state, animation);
        return withStates(copy);
    }

    public @NotNull ModelOptions withLookAt(boolean lookAt) {
        return new ModelOptions(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner, audience, hdFaces);
    }

    public @NotNull ModelOptions withHeads(boolean heads) {
        return new ModelOptions(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner, audience, hdFaces);
    }

    public @NotNull ModelOptions withViewRange(double viewRange) {
        return new ModelOptions(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner, audience, hdFaces);
    }

    public @NotNull ModelOptions withHitboxes(boolean hitboxes) {
        return new ModelOptions(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner, audience, hdFaces);
    }

    public @NotNull ModelOptions withNametag(boolean nametag) {
        return new ModelOptions(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner, audience, hdFaces);
    }

    /** @since 1.321.0 */
    public @NotNull ModelOptions withTweaks(@NotNull ModelTweaks tweaks) {
        return new ModelOptions(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner, audience, hdFaces);
    }

    /**
     * The same, taking part in each viewer's budget or not; see {@link #budgeted()}.
     *
     * @since 1.724.0
     */
    public @NotNull ModelOptions withBudgeted(boolean budgeted) {
        return new ModelOptions(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner,
                audience, hdFaces);
    }

    /**
     * The same, always in full detail for this player; see {@link #owner()}.
     *
     * @since 1.724.0
     */
    public @NotNull ModelOptions withOwner(@Nullable UUID owner) {
        return new ModelOptions(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner,
                audience, hdFaces);
    }

    /**
     * The same, drawn only to the players this accepts (a private preview); {@code null} for everyone.
     * See {@link #audience()}.
     *
     * @since 1.724.0
     */
    public @NotNull ModelOptions withAudience(@Nullable Predicate<Player> audience) {
        return new ModelOptions(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner,
                audience, hdFaces);
    }

    /**
     * Whether detailed faces are drawn as pictures; off draws every cube as before 1.724.0.
     *
     * @since 1.724.0
     */
    public @NotNull ModelOptions withHdFaces(boolean hdFaces) {
        return new ModelOptions(scale, states, lookAt, heads, viewRange, hitboxes, nametag, tweaks, budgeted, owner,
                audience, hdFaces);
    }
}
