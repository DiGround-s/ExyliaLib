package net.exylia.lib.api.store;

import org.jetbrains.annotations.NotNull;

/**
 * A community goal.
 *
 * @param id           its id
 * @param name         its display name
 * @param currentMinor raised so far, in minor units of {@code currency}
 * @param targetMinor  what it needs
 * @param currency     ISO code
 * @param endsAt       epoch milliseconds, {@code 0} for no end
 * @since 3.11.0
 */
public record StoreGoal(@NotNull String id, @NotNull String name, long currentMinor, long targetMinor,
                        @NotNull String currency, long endsAt) {

    /** Progress from 0 to 1, capped at 1. */
    public double progress() {
        return targetMinor <= 0 ? 1 : Math.min(1, (double) currentMinor / targetMinor);
    }
}
