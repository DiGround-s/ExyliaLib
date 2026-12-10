# Dues

`net.exylia.lib.dues.Dues` (since 1.778.0): a recurring charge — upkeep, rent,
a resident or nation tax — worked out from one stored timestamp. Pure logic:
no clock, no thread, no money moves inside it. Lifted from ExyliaProtections'
upkeep (`Account#settle`), which now runs on it.

## Model

The only state a caller stores is `paidUntil`: when the next payment falls due
(epoch millis; `0` while the clock has not started). Nothing runs per period;
whenever the caller looks (a timer every few minutes, a join, a menu) it
settles up to now.

```java
Dues dues = new Dues(Duration.ofDays(1).toMillis(), new BigDecimal("250"), 3);

Dues.Settlement s = dues.settle(row.paidUntil(), System.currentTimeMillis(),
        (periods, amount) -> Clans.withdraw(clanId, amount.doubleValue()) ? periods : 0,
        missed -> evict(row));
save(row.withPaidUntil(s.paidUntil()));
```

- `settle(paidUntil, now, payer[, onMissed])`: with `paidUntil == 0` it starts
  the clock (`now + period`) and charges nothing. Otherwise it forgives arrears
  past the grace limit, asks the `Payer` once for every due period, moves the
  due date on by what it paid and reports a `Settlement(paidUntil, paid,
  unpaid, defaulted)`.
- `Payer.pay(periods, amount)` takes the money from wherever it comes from and
  answers how many whole periods it paid (clamped to `0..periods`). A payer that
  can pay part of it uses `affordable(balance, periods)`. It is never asked
  when nothing is due or when `cost` is 0.
- `onMissed` runs when the result is `defaulted` (arrears reached
  `gracePeriods`) — on every such settle, so a caller acting once (abandon,
  evict, return a plot) keeps its own "already handled" state or clears the
  row in the callback.

## Arrears and grace

- `unpaid(paidUntil, now)`: periods due and not paid, never more than
  `gracePeriods`. `debt` is what they cost.
- `caughtUp(paidUntil, now)`: a due date further back than the grace limit
  moves on by whole periods, so a charge that was down for a month never bills
  the month when it comes back.
- `paused(paidUntil, now)`: while the charge is switched off, keep storing this
  so turning it back on bills nothing for the time it was off.
- `defaulted(paidUntil, now)`: whether the arrears reached the grace limit.

## Contracts

- Immutable record; `periodMillis >= 1`, `cost >= 0`, `gracePeriods >= 1` are
  enforced by the constructor.
- Money is exact (`BigDecimal`). Scale the cost to what the currency holds
  before building `Dues` (`Economy.info(id).scale(...)`), so a period never
  costs a fraction nobody can pay.
- Atomicity is the caller's: settle while holding whatever lock guards the
  stored `paidUntil` and the source of the money (ExyliaProtections settles
  inside its account lease; `Clans.withdraw` is all or nothing on its own).

## Code

- `src/main/java/net/exylia/lib/dues/Dues.java`
- Tests: `src/test/java/net/exylia/lib/dues/DuesTest.java`
