package net.exylia.lib.api.store;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * One paid order.
 *
 * @param gateway     {@code tebex}, {@code paynow}, {@code craftingstore} or {@code local}
 * @param transaction the gateway's transaction id
 * @param buyer       who paid
 * @param recipient   who receives it: the buyer, or a gift's recipient
 * @param offers      the offer ids bought
 * @param amountMinor what was paid, in minor units of {@code currency}
 * @param currency    ISO code, or a server currency's id for local orders
 * @param status      {@code PAID}, {@code REFUNDED} or {@code CHARGEBACK}
 * @param createdAt   epoch milliseconds
 * @since 3.11.0
 */
public record StoreOrder(@NotNull String gateway, @NotNull String transaction, @Nullable UUID buyer,
                         @Nullable UUID recipient, @NotNull List<String> offers, long amountMinor,
                         @NotNull String currency, @NotNull String status, long createdAt) {
}
