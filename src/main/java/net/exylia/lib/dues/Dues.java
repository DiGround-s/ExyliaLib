package net.exylia.lib.dues;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.function.Consumer;

/**
 * A recurring charge worked out from one timestamp: upkeep, rent, a tax.
 *
 * <p>Nothing runs per period. The only state is {@code paidUntil}, the moment
 * the next payment falls due (0 while the clock has not started). Whenever the
 * caller looks — a timer every few minutes, a join, a menu — {@link #settle}
 * charges every period that fell due since, through a {@link Payer} that pays
 * what it can, and says whether the debt reached the grace limit.
 *
 * <h2>Arrears and grace</h2>
 * Periods that fell due and were not paid are the arrears ({@link #unpaid}).
 * They never grow past {@code gracePeriods}: owing that many is a missed payment
 * ({@link Settlement#defaulted()}), and anything that fell due before is
 * forgiven by moving the due date on by whole periods ({@link #caughtUp}), so a
 * charge that was down for a month never bills the month when it comes back.
 *
 * <p>Pure and immutable: no clock, no thread, no money moves here. The caller
 * stores {@link Settlement#paidUntil()} and does what a missed payment means
 * for it (abandon land, evict a resident).
 *
 * @param periodMillis time between two payments, at least 1
 * @param cost         what one period costs; never negative, 0 makes every period free
 * @param gracePeriods unpaid periods that make a missed payment, at least 1
 * @since 1.778.0
 */
public record Dues(long periodMillis, @NotNull BigDecimal cost, int gracePeriods) {

    public Dues {
        periodMillis = Math.max(1L, periodMillis);
        cost = cost == null || cost.signum() < 0 ? BigDecimal.ZERO : cost;
        gracePeriods = Math.max(1, gracePeriods);
    }

    /**
     * Pays some of what fell due.
     *
     * <p>Asked once per {@link #settle}, with how many periods are due and what
     * they cost together. It takes the money from wherever it comes from (a bank
     * balance, a player, a clan) and answers how many whole periods it paid, from
     * 0 to {@code periods}; anything else is clamped into that range. It is not
     * asked when nothing is due or when periods are free.
     */
    @FunctionalInterface
    public interface Payer {
        int pay(int periods, @NotNull BigDecimal amount);
    }

    /**
     * Where a charge stands after {@link #settle}.
     *
     * @param paidUntil the new due date, to store
     * @param paid      periods paid by this settle
     * @param unpaid    periods still owed (the arrears), at most {@code gracePeriods}
     * @param defaulted whether the arrears reached {@code gracePeriods}: a missed payment
     */
    public record Settlement(long paidUntil, int paid, int unpaid, boolean defaulted) {}

    /** A charge whose first payment falls due one period after {@code now}. */
    public long start(long now) {
        return now + periodMillis;
    }

    /**
     * Periods that are due and unpaid at {@code now}, never more than {@code gracePeriods}:
     * owing that many is already a missed payment, and what fell due before is forgiven.
     */
    public int unpaid(long paidUntil, long now) {
        if (paidUntil <= 0 || now < paidUntil) return 0;
        return (int) Math.min(gracePeriods, (now - paidUntil) / periodMillis + 1);
    }

    /** What {@link #unpaid} periods cost. */
    public @NotNull BigDecimal debt(long paidUntil, long now) {
        return cost.multiply(BigDecimal.valueOf(unpaid(paidUntil, now)));
    }

    /** Whether the arrears reached the grace limit at {@code now}. */
    public boolean defaulted(long paidUntil, long now) {
        return unpaid(paidUntil, now) >= gracePeriods;
    }

    /**
     * The due date owing at most {@code gracePeriods} periods: a due date further back moves
     * on by whole periods, so what {@link #unpaid} forgives is never charged later either.
     */
    public long caughtUp(long paidUntil, long now) {
        long floor = now - gracePeriods * periodMillis;
        if (paidUntil <= 0 || paidUntil > floor) return paidUntil;
        long skipped = (floor - paidUntil) / periodMillis + 1;
        return paidUntil + skipped * periodMillis;
    }

    /**
     * The due date while the charge is switched off: a due date that passed moves on by whole
     * periods, so switching it back on bills nothing for the time it was off.
     */
    public long paused(long paidUntil, long now) {
        if (paidUntil <= 0 || paidUntil > now) return paidUntil;
        return paidUntil + ((now - paidUntil) / periodMillis + 1) * periodMillis;
    }

    /** How many of {@code periods} a balance covers. */
    public int affordable(@Nullable BigDecimal balance, int periods) {
        if (periods <= 0) return 0;
        if (cost.signum() == 0) return periods;
        if (balance == null || balance.signum() <= 0) return 0;
        return balance.divideToIntegralValue(cost).min(BigDecimal.valueOf(periods)).intValue();
    }

    /**
     * Brings a charge up to {@code now}.
     *
     * <p>Starts the clock when {@code paidUntil} is 0 (nothing is charged then),
     * forgives arrears past the grace limit, asks {@code payer} for every due
     * period and moves the due date on by what it paid.
     */
    public @NotNull Settlement settle(long paidUntil, long now, @NotNull Payer payer) {
        return settle(paidUntil, now, payer, null);
    }

    /**
     * {@link #settle(long, long, Payer)} that also calls {@code onMissed} when the result is a
     * missed payment ({@link Settlement#defaulted()}). It is called on every settle that ends in
     * default, so a caller acting once keeps its own "already handled" state.
     */
    public @NotNull Settlement settle(long paidUntil, long now, @NotNull Payer payer,
                                      @Nullable Consumer<Settlement> onMissed) {
        if (paidUntil <= 0) return new Settlement(start(now), 0, 0, false);
        long current = caughtUp(paidUntil, now);
        int due = unpaid(current, now);
        int paid = 0;
        if (due > 0) {
            paid = cost.signum() == 0 ? due : Math.max(0, Math.min(due, payer.pay(due, cost.multiply(BigDecimal.valueOf(due)))));
            current += paid * periodMillis;
        }
        int left = unpaid(current, now);
        Settlement settlement = new Settlement(current, paid, left, left >= gracePeriods);
        if (settlement.defaulted() && onMissed != null) onMissed.accept(settlement);
        return settlement;
    }
}
