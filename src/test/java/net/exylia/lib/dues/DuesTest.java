package net.exylia.lib.dues;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DuesTest {

    private static final long P = 1_000L;
    private final Dues dues = new Dues(P, new BigDecimal("10"), 3);

    @Test
    void firstSettleStartsTheClockWithoutCharging() {
        AtomicInteger asked = new AtomicInteger();
        Dues.Settlement s = dues.settle(0, 5_000, (n, a) -> asked.incrementAndGet());
        assertEquals(6_000, s.paidUntil());
        assertEquals(0, s.paid());
        assertEquals(0, asked.get());
    }

    @Test
    void notDueYetChargesNothing() {
        Dues.Settlement s = dues.settle(10_000, 9_999, (n, a) -> { throw new AssertionError(); });
        assertEquals(10_000, s.paidUntil());
        assertFalse(s.defaulted());
    }

    @Test
    void paysEveryDuePeriodWhenThePayerCan() {
        // Due at 10_000; at 12_500 three periods (10k, 11k, 12k) fell due.
        Dues.Settlement s = dues.settle(10_000, 12_500, (n, amount) -> {
            assertEquals(3, n);
            assertEquals(0, new BigDecimal("30").compareTo(amount));
            return n;
        });
        assertEquals(13_000, s.paidUntil());
        assertEquals(3, s.paid());
        assertEquals(0, s.unpaid());
        assertFalse(s.defaulted());
    }

    @Test
    void partialPaymentLeavesArrearsInsideGrace() {
        Dues.Settlement s = dues.settle(10_000, 11_500, (n, a) -> 1);
        assertEquals(11_000, s.paidUntil());
        assertEquals(1, s.paid());
        assertEquals(1, s.unpaid());
        assertFalse(s.defaulted());
    }

    @Test
    void unpaidUpToGraceIsAMissedPaymentAndCallsBack() {
        AtomicInteger missed = new AtomicInteger();
        Dues.Settlement s = dues.settle(10_000, 12_000, (n, a) -> 0, x -> missed.incrementAndGet());
        assertEquals(3, s.unpaid());
        assertTrue(s.defaulted());
        assertEquals(1, missed.get());
        assertEquals(10_000, s.paidUntil());
    }

    @Test
    void arrearsPastGraceAreForgivenNotBilled() {
        // Due at 0+1000, settled 100 periods later: only the last 3 periods are owed.
        long due = 1_000;
        long now = due + 100 * P + 10;
        assertEquals(3, dues.unpaid(due, now));
        Dues.Settlement s = dues.settle(due, now, (n, a) -> {
            assertEquals(3, n);
            return n;
        });
        assertEquals(0, s.unpaid());
        assertTrue(s.paidUntil() > now);
        assertEquals(s.paidUntil() - P <= now, true);
    }

    @Test
    void payerAnswerIsClamped() {
        Dues.Settlement over = dues.settle(10_000, 10_500, (n, a) -> 99);
        assertEquals(1, over.paid());
        Dues.Settlement under = dues.settle(10_000, 10_500, (n, a) -> -4);
        assertEquals(0, under.paid());
    }

    @Test
    void freePeriodsArePaidWithoutAskingThePayer() {
        Dues free = new Dues(P, BigDecimal.ZERO, 2);
        Dues.Settlement s = free.settle(10_000, 12_500, (n, a) -> { throw new AssertionError(); });
        assertEquals(13_000, s.paidUntil());
        assertFalse(s.defaulted());
    }

    @Test
    void affordableCountsWholePeriods() {
        assertEquals(2, dues.affordable(new BigDecimal("29.99"), 5));
        assertEquals(3, dues.affordable(new BigDecimal("1000"), 3));
        assertEquals(0, dues.affordable(BigDecimal.ZERO, 3));
        assertEquals(0, dues.affordable(null, 3));
    }

    @Test
    void pausedMovesAPassedDueDateOnByWholePeriods() {
        assertEquals(13_000, dues.paused(10_000, 12_500));
        assertEquals(20_000, dues.paused(20_000, 12_500));
        assertEquals(0, dues.paused(0, 12_500));
    }

    @Test
    void caughtUpOwesAtMostGrace() {
        long moved = dues.caughtUp(1_000, 50_000);
        assertEquals(3, dues.unpaid(moved, 50_000));
        assertEquals(0, (moved - 1_000) % P);
        assertEquals(new BigDecimal("30"), dues.debt(moved, 50_000));
    }
}
