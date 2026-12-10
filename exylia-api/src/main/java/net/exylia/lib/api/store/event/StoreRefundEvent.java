package net.exylia.lib.api.store.event;

import net.exylia.lib.api.store.StoreOrder;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * An order was refunded or charged back; {@link StoreOrder#status()} says which.
 *
 * <p>Fired on the server that recorded it, on whatever thread did; never for test orders.
 *
 * @since 3.11.0
 */
public class StoreRefundEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final StoreOrder order;

    public StoreRefundEvent(@NotNull StoreOrder order) {
        super(!Bukkit.isPrimaryThread());
        this.order = order;
    }

    /** @return the order, with its new status */
    @NotNull
    public StoreOrder getOrder() {
        return order;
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
