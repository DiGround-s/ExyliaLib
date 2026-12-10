package net.exylia.lib.api.store.event;

import net.exylia.lib.api.store.StoreOrder;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * A paid order was recorded, once per transaction across the network.
 *
 * <p>Fired on the server that recorded it, on whatever thread did; never for test orders.
 *
 * @since 3.11.0
 */
public class StorePurchaseEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final StoreOrder order;

    public StorePurchaseEvent(@NotNull StoreOrder order) {
        super(!Bukkit.isPrimaryThread());
        this.order = order;
    }

    /** @return the order */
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
