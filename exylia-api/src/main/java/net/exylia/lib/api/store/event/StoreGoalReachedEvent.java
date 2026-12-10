package net.exylia.lib.api.store.event;

import net.exylia.lib.api.store.StoreGoal;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * A community goal reached its target.
 *
 * <p>Fired on the server that recorded it, on whatever thread did; never for test orders.
 *
 * @since 3.11.0
 */
public class StoreGoalReachedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final StoreGoal goal;

    public StoreGoalReachedEvent(@NotNull StoreGoal goal) {
        super(!Bukkit.isPrimaryThread());
        this.goal = goal;
    }

    /** @return the goal */
    @NotNull
    public StoreGoal getGoal() {
        return goal;
    }

    @NotNull
    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    @NotNull
    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
