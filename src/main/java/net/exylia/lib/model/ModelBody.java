package net.exylia.lib.model;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

/**
 * What a model with no entity stands on: a body the library moves, with no
 * server entity at all.
 *
 * <pre>{@code
 * ModelInstance pet = models.spawn(owner, owner.getLocation(), "fox", ModelOptions.DEFAULT
 *         .withBudgeted(true).withOwner(owner.getUniqueId()));
 * ModelBody body = pet.body();
 * body.follow(owner);
 * body.onClick((player, left) -> openPetMenu(player));
 * body.fallback(EntityType.FOX, "snow");
 * }</pre>
 *
 * <p>It walks in straight lines, follows the ground, steps up one block with
 * a short jump, falls, floats on water and plays the model's walk, jump, fall
 * and swim as a mob would. There is no pathfinding: a wall it cannot step
 * over stalls it, and a walk stalled for three seconds ends with a teleport.
 *
 * <p>Every method is safe from any thread; changes are applied on the body's
 * next tick.
 *
 * @since 1.728.0
 */
public interface ModelBody {

    /** Where it stands now, facing its body's yaw. */
    @NotNull Location location();

    /** Puts it there at once, ending any walk. */
    void teleport(@NotNull Location to);

    /**
     * Walks it in a straight line to a place.
     *
     * @return completed on arrival, or as soon as a newer walk, a teleport or a
     *         removal replaces this one; completed on the body's thread
     */
    @NotNull CompletableFuture<Void> moveTo(@NotNull Location target, double blocksPerSecond);

    /**
     * Makes it a companion, like a tamed wolf: past four blocks it walks after
     * the leader and stops two to three blocks short (each body a little
     * different), strolls a little while the leader stands, and is teleported
     * to the leader past twelve blocks, in another world, or after three seconds
     * walled off. {@code null} stops following. A {@link #moveTo} takes over until it ends.
     */
    void follow(@Nullable Entity leader);

    /**
     * Gives it a place of its own beside its leader, so several companions of one
     * leader walk as a pack instead of inside each other. Without one it keeps
     * right behind.
     *
     * @param side blocks to the leader's right, negative for the left
     * @param back blocks further behind than it would stop by itself, 0 or more
     * @since 1.804.0
     */
    void station(double side, double back);

    /** Turns its head towards a point; {@code null} looks at the nearest player again. */
    void lookAt(@Nullable Location point);

    /** Turns its body to this yaw while it stands. */
    void face(float yaw);

    /** A flyer has no gravity: it hovers about 1.2 blocks over the ground and glides. */
    void flying(boolean flying);

    /**
     * Holds it where it is put: no gravity and no ground, standing as if on it. For a body
     * shown on a floor that is not in the world, as a preview's display floor.
     *
     * @since 1.726.0
     */
    void pinned(boolean pinned);

    /**
     * What a click on it does: the model's box, or the Bedrock fallback mob.
     * Runs on the clicking player's thread, only within their reach and line
     * of sight, once a tick at most.
     *
     * @param handler the player and whether it was a left-click; {@code null} for none
     */
    void onClick(@Nullable BiConsumer<Player, Boolean> handler);

    /**
     * What Bedrock players see instead, since their client draws no display
     * entities: a packet mob of this vanilla type that moves with the body.
     * The variant is Minecraft's own name, as in
     * {@link net.exylia.lib.clientmob.ClientMob#variant(String)}; a part
     * {@code baby} (as in {@code "baby/snow"}) draws it as a baby. A {@code null}
     * type draws them nothing, the default.
     */
    void fallback(@Nullable EntityType type, @Nullable String variant);

    /** The name above it (when its options draw a nametag), or {@code null} for none. */
    void name(@Nullable Component name);
}
