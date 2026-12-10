package net.exylia.lib.api.store;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Unmodifiable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Reading ExyliaStore: what a player bought and the community goal.
 *
 * <pre>{@code
 * ExyliaAPI.get(StoreService.class).ifPresent(store ->
 *     store.orders(player.getUniqueId(), 5).thenAccept(orders -> ...));
 * }</pre>
 *
 * <p>Registered when ExyliaStore enables. Money is in minor units (cents) of the order's currency, never a floating
 * point number. Test orders are never returned.
 *
 * @since 3.11.0
 */
public interface StoreService {

    /**
     * A player's orders as buyer or recipient, newest first.
     *
     * @param player who
     * @param limit  at most this many
     * @return completes off the main thread
     */
    @NotNull
    CompletableFuture<@Unmodifiable List<StoreOrder>> orders(@NotNull UUID player, int limit);

    /**
     * The goal running now, if any. Memory only, any thread.
     *
     * @return the goal, or empty
     */
    @NotNull
    Optional<StoreGoal> activeGoal();
}
