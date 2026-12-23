# Economy

Money, for every Exylia plugin. One facade over however many economies a server
runs.

```java
Economy.balance(player);                    // 1250.00
Economy.has(player, price);                 // true
Economy.charge(player, price);              // withdraw, or fail without touching it
Economy.pay(player, reward);                // deposit
Economy.transfer(sender, target, amount);   // move between players

Economy.of("points").balance(player);       // a named currency
```

Every amount is a `BigDecimal` and every player is a `UUID`. Vault,
PlayerPoints and ExcellentEconomy are adapted by reflection, so none is needed at
compile time and any can be absent without consequence.

Since 1.26.0.

**ExcellentEconomy (formerly CoinsEngine, 1.727.0+).** Every currency it holds is
registered under its own id (`Economy.of("gems")`), so a reward or a price can pay
a currency Vault never sees. The one ExcellentEconomy hands to Vault answers to
`vault` too. Online balances are read from its cache; an offline player waits up to
3 seconds for its async calls. A plugin that registers its own currency under the
same id takes the id over.

---

## Why this is in the library

A plugin that names an economy plugin has chosen one for the whole server. The
ecosystem is full of that choice: a shop hard-wired to Vault, a crate paying
PlayerPoints, and no way to change either without a build.

This module inverts it. A plugin asks for *money*; `plugins/ExyliaLib/economy.yml`
decides which economy serves it. A plugin that genuinely cares about a second
currency names it by id — `Economy.of("points")` — and everything else follows
the owner's file.

The failure being prevented is not "the wrong symbol appears". Without a written
choice, the economy that serves is whichever provider happened to register
first, which changes silently the day a plugin is added or removed. A shop that
moved from Vault to another currency overnight takes every balance with it: the
money is still there, under a currency nothing asks for any more, and the
players report it as money that disappeared.

The second reason is that transfers have to be written once, correctly. See
[Transfers](#transfers) — the version being replaced never worked at all.

---

## The API

`net.exylia.lib.economy.Economy`. Static, thread-safe, no instance to hold.

| Call | Contract |
| --- | --- |
| `Economy.of(id)` | a `CurrencyView` bound to one currency |
| `Economy.isAvailable()` | whether **any** registered provider can serve right now |
| `Economy.register(provider)` | add a currency; throws when the id is taken |
| `Economy.unregister(id)` | remove one, for a plugin shutting down |
| `Economy.currencies()` | every registered id, for diagnostics |
| `Economy.balance(uuid)` | the balance in the default currency; `ZERO` when nothing serves |
| `Economy.has(uuid, amount)` | balance ≥ amount |
| `Economy.withdraw(uuid, amount)` | `EconomyResponse` |
| `Economy.deposit(uuid, amount)` | `EconomyResponse` |
| `Economy.charge(uuid, amount)` | `withdraw(...).isSuccess()` |
| `Economy.pay(uuid, amount)` | `deposit(...).isSuccess()` |
| `Economy.transfer(from, to, amount)` | `TransferResult` |

`Economy.CurrencyView` — what `of(id)` returns — has the same operations bound to
one currency, plus one the top-level facade does not expose:

| Call | Contract |
| --- | --- |
| `view.balance / has / withdraw / deposit / charge / pay / transfer` | as above, on this currency |
| `view.set(uuid, amount)` | set the balance to an exact value; **zero is allowed here**, unlike everywhere else |
| `view.balanceLater(uuid)` | the balance of somebody who may not be here, fetched: a `CompletableFuture` |
| `view.withdrawLater(uuid, amount, transaction)` | a withdraw that works from any thread, for items and experience too: a `CompletableFuture<EconomyResponse>` (1.353.0) |

`balance` answers from memory, because scoreboards and placeholders read it
every tick — and for a stored currency memory is the players on this server, so
everybody else reads zero. A command about an offline player wants
`balanceLater`, which goes to the row and completes **off the server thread**:

```java
Economy.of("coins").balanceLater(target).thenAccept(amount ->
        Tasks.of(plugin).run(() -> sender.sendMessage(Economy.format("coins", amount))));
```

A custom provider inherits `balanceLater` as "the memory answer, already
complete", which is right for anything whose reads never leave the process.

`set` is only on the view — there is deliberately no `Economy.set` shortcut,
because setting a balance is an admin operation and not the thing a shop should
reach for. For the default currency, ask for the empty id: `Economy.of("")` is
the default view, since an empty id means "whatever `economy.yml` names".

`charge` is the one to use for a purchase:

```java
if (Economy.charge(buyer, price)) {
    give(item);
}
```

A charge that cannot be made changes nothing.

---

## `EconomyResponse`

The outcome of one balance operation. Never thrown — the ordinary reasons an
economy call fails are what a command branches on.

| `Type` | Means |
| --- | --- |
| `SUCCESS` | it happened |
| `INSUFFICIENT_FUNDS` | the player did not have enough |
| `INVALID_AMOUNT` | the currency cannot represent the amount |
| `NOT_AVAILABLE` | no provider could serve this currency |
| `FAILURE` | the provider was called and refused, giving a reason |
| `ALREADY_APPLIED` | a change by receipt was made before under that receipt; nothing moved (since 1.801.0) |

| Accessor | |
| --- | --- |
| `type()` | one of the above |
| `isSuccess()` | |
| `isAlreadyApplied()` | the `ALREADY_APPLIED` type (since 1.801.0) |
| `message()` | the provider's reason, or `null` |
| `amount()` | the amount that moved, or was asked for |
| `balance()` | the balance afterwards, or the balance that was too low |
| `shortfall()` | how much *more* the player needed |

`shortfall()` is `amount - balance` on `INSUFFICIENT_FUNDS`, clamped at zero, and
plain zero on every other type. It exists so a message can be written without
arithmetic at the call site:

```java
EconomyResponse response = Economy.withdraw(player, price);
if (response.type() == EconomyResponse.Type.INSUFFICIENT_FUNDS) {
    Text.of("{error}You need " + Formats.money(response.shortfall()) + " more.").send(player);
}
```

Equality compares amounts with `compareTo`, so `10` and `10.00` are the same
response. A `BigDecimal` `equals` would say otherwise, and the scale a provider
happens to return is not information.

---

## `TransferResult`

A transfer is two balance operations, and its truth does not fit in a boolean.

| `Type` | Money moved? |
| --- | --- |
| `SUCCESS` | the amount reached the receiver |
| `INSUFFICIENT_FUNDS` | nothing moved |
| `INVALID_AMOUNT` | nothing moved — also what a transfer to oneself returns |
| `NOT_AVAILABLE` | nothing moved |
| `WITHDRAW_FAILED` | nothing moved, or it moved and came back (see below) |
| `PARTIAL` | **the sender was charged and the receiver got nothing** |

Accessors: `type()`, `isSuccess()`, `isPartial()`, `from()`, `to()`, `amount()`,
`message()`. `from()` and `to()` are `null` on `INVALID_AMOUNT` and
`NOT_AVAILABLE`, where there was no meaningful pair.

`PARTIAL` is the whole reason this type exists instead of a `boolean`. A boolean
has one word for "the money is still where it was" and "the money is gone from
one balance and in no other", and they are not the same event: the first is a
message to the player, the second is a ticket, a manual refund and an admin who
needs to know *tonight*. A caller that treats `PARTIAL` as an ordinary failure
tells a player their payment did not go through while their balance says it did.

`WITHDRAW_FAILED` covers two things. The plain case is a refused withdrawal —
nothing moved. It is also returned when the withdrawal succeeded, the deposit
failed, and the refund put the money back: the net effect on both balances is
nil, so "nothing moved" is the honest answer, and `message()` reads
`"Deposit failed; sender was refunded"`. That case is logged at `WARNING`.

---

## Transfers

The order is the whole point.

```
withdraw from the sender
  ↓ only if that succeeded
deposit to the receiver
  ↓ only if that failed
refund the sender
  ↓ only if that failed too
PARTIAL, logged SEVERE
```

**Why the sender first.** Paying the receiver first mints money. If the receiver
is credited and the sender's charge is then refused — a frozen account, a
provider that went away between the two calls, a backend that rejects the write —
the amount now exists twice on the server. Nobody reports that bug, because
nobody loses anything by it; the server's total balance simply grows, and it
grows fastest for whoever finds the way to make the second half fail on purpose.

Charging first cannot mint: the receiver gets at most what verifiably left the
sender.

**Why the refund.** Charging first has the inverse risk, and it is a real one: a
failed deposit leaves the sender down the amount with nobody up it. So a deposit
that fails is followed immediately by a deposit of the same amount back to the
sender.

**Why `PARTIAL` is loud.** If the refund is refused as well, the money is
genuinely gone, and there is nothing left the library can do about it in code.
What it can do is refuse to be quiet. It logs at `SEVERE`, with the amount, the
currency id, both UUIDs, the deposit's reason and the refund's reason — that is
everything an admin needs to refund by hand:

```
SEVERE  Economy: PARTIAL transfer. 40 vault was taken from <uuid> for <uuid>,
        but the deposit failed (receiver account frozen) and the refund failed
        (storage offline). Manual refund required.
```

and it returns `TransferResult.Type.PARTIAL`, which `isPartial()` reports and no
`isSuccess()` check can mistake for anything else.

**A provider with a native transfer skips all of this.** `CurrencyProvider.transfer`
returns `null` by default, meaning "the library should do it". A provider that
overrides it — PlayerPoints, whose backend has an atomic `pay(from, to, amount)` —
performs the move as one operation, and the withdraw-verify-deposit path never
runs for that currency. `PARTIAL` is therefore impossible on PlayerPoints.

A transfer to oneself is refused as `INVALID_AMOUNT` before any provider is
called.

Every one of these paths is a test in `EconomyTest`, including the two that only
happen under load on a live server: the refunded deposit, and the refused refund.

---

## Precision

`BigDecimal` end to end. A balance is the one number a `double` must not hold:
`0.1 + 0.2` in a double is `0.30000000000000004`, and a shop that sums prices
that way shows a total a player can prove wrong.

**Doubles are converted with `BigDecimal.valueOf(double)`, never
`new BigDecimal(double)`.** The constructor takes the exact binary value, so the
double nearest `0.1` becomes
`0.1000000000000000055511151231257827021181583404541015625`. `valueOf` goes
through the shortest decimal string that round-trips — the `0.1` the economy
plugin meant. This is pinned by `PrecisionTest`, so a future "simplification"
fails there rather than on a live server.

Vault's API is `double`, so that is where the conversion lives: balances come out
through `valueOf`, and an amount goes in as `doubleValue()`, because that is the
only thing Vault accepts. The library's own accounting stays exact.

**PlayerPoints refuses what it cannot hold rather than reshaping it.** A point is
an integer. An amount with a fraction, or one outside the `int` range, comes back
as `EconomyResponse.invalidAmount()`:

| Amount | PlayerPoints |
| --- | --- |
| `64` | accepted |
| `1.5` | `INVALID_AMOUNT` |
| `3000000000` | `INVALID_AMOUNT` |

Truncating `1.9` to `1` destroys 0.9 points somebody may have paid for; rounding
it to `2` mints 0.9 out of nothing; `intValue()` on three billion wraps to a
negative balance. Any of the three breaks the one invariant an economy has — that
the sum of all balances matches what was deposited. Refusing is the only answer
that does not. The conversion is `setScale(0, UNNECESSARY).intValueExact()`, so
both rejections ride the same `ArithmeticException` and there is no silent path.

Reading points is exact: an `int` through `BigDecimal.valueOf(long)` cannot lose
anything.

---

## The balance cache

A balance read is served from a short cache, keyed by (currency id, player).

**What it buys.** Balances are read on hot paths — a scoreboard refresh, a
placeholder, a shop preview — several times per tick per player, and the economy
behind them answers from its own cache at best and a database at worst. Without
this, a ten-line scoreboard on a twenty-player server asks the economy thousands
of times a second, and the thin wrapper becomes the bottleneck it exists to
avoid. `EconomyTest` pins it: three reads in one tick ask the provider once.

**The TTL** is `balance-cache-millis` in `economy.yml`, default **500 ms** (or written out, `500ms`),
`expireAfterWrite`, up to 4096 entries. Values below 1 ms are floored at 1 ms, so
a misconfigured `0` cannot turn the cache off and read as a library slowdown.

**The library's own writes invalidate instantly.** Every successful `deposit`,
`withdraw` and `set` drops that entry, and a transfer drops both sides. So the
only staleness anyone can see is a change another plugin made *directly* against
the economy, bypassing the library — and half a second of that is the price being
paid deliberately.

This matters more than the TTL does. A scoreboard still showing the old balance
right after a purchase is a "my money disappeared" ticket even when the database
is perfectly correct.

The whole cache is dropped when the set of providers changes: on
`Economy.unregister`, on reload, and on shutdown. A currency id that means one
economy before a reload and another after must not keep serving the first one's
numbers.

---

## `economy.yml`

Generated at `plugins/ExyliaLib/economy.yml` on first start, reloaded by
`/exylialib reload` alongside the palette and `formats.yml`. Keys are kebab-case
and values are lowercase, as everywhere in the config module.

```yaml
# Economy for every Exylia plugin.
#
# Plugins never name an economy plugin themselves: they ask for money
# and this file decides which economy serves it. Change the currency
# here and every shop, kit and reward follows.
#
# Run /exylialib reload after editing. No restart is needed.
# The currency that answers when an operation does not name one.
# The id of a registered provider: 'vault' or 'points' of the
# built-in ones, or the id of any currency a plugin has added.
default-currency: vault
# The order to try other currencies when the default is not
# available. The first available one in this list serves the
# operation, and the switch is announced rather than silent —
# a currency changing on its own is how a balance disappears.
fallback: []
# How long a balance, once read, may be reused, in milliseconds.
# Balances are shown on scoreboards that refresh every tick,
# and asking the economy on every tick makes our thin wrapper
# the bottleneck it was meant to avoid. A balance a plugin
# changed through the library is refreshed at once; this only
# governs changes made outside it.
balance-cache-millis: 500
# Layout version of this file. ExyliaLib uses it to upgrade the file automatically.
# Do not edit.
config-version: 1
```

| Key | Default | |
| --- | --- | --- |
| `default-currency` | `vault` | the id that answers when an operation names none |
| `fallback` | `[]` | the order to try when the default is not available |
| `balance-cache-millis` | `500` | how long a read balance may be reused |

The built-in ids are `vault` and `points` — lowercase provider ids, not enum
names. `EconomyFileTest` generates this file and asserts every key, every
default, and that editing `default-currency` really changes which currency
serves; a documented key that does not exist is otherwise the hardest kind of
mistake to notice, because the owner edits it, nothing happens, and the shop goes
on charging the economy they were trying to leave.

### Fallback

When the **default** currency is not registered or reports itself unavailable,
the `fallback` list is walked in order and the first available provider serves.
A server whose economy plugin disappeared keeps working instead of reporting a
balance of zero to everybody.

**Fallback applies only to the default.** A caller that names a currency —
`Economy.of("points")` — gets that currency or nothing. Falling back from a named
id would mean a plugin asking to charge 500 points, finding points unavailable,
and charging 500 from the player's money instead: the right number in the wrong
currency, which is worse than the operation failing. A named currency that is
down returns `NOT_AVAILABLE`.

The switch is logged once per change, never per call, and so is the return to the
named currency when it comes back. A scoreboard resolves the currency every tick,
and a warning printed every tick is a warning nobody reads.

When nothing at all can serve, operations return `NOT_AVAILABLE` and `balance`
returns zero. A server with no economy plugin still starts and still runs every
plugin; features that cost money can check `Economy.isAvailable()` and say so.

---

## Writing your own currency

Implement `CurrencyProvider` and register it. Only standard types appear in the
interface — a `UUID`, a `BigDecimal`, a `String` — so a provider backed by a web
service or a database column looks exactly like the built-in ones.

```java
public final class CoinsCurrency implements CurrencyProvider {

    @Override public @NotNull String id() { return "coins"; }
    @Override public @NotNull String displayName() { return "Coins"; }
    @Override public boolean isAvailable() { return storage.isConnected(); }

    @Override public @NotNull BigDecimal balance(@NotNull UUID player) { ... }
    @Override public @NotNull EconomyResponse deposit(@NotNull UUID player, @NotNull BigDecimal amount) { ... }
    @Override public @NotNull EconomyResponse withdraw(@NotNull UUID player, @NotNull BigDecimal amount) { ... }

    @Override public @NotNull String currencyName(boolean plural) { return plural ? "coins" : "coin"; }
    @Override public @NotNull String symbol() { return "⛃"; }
}
```

```java
@Override
public void onEnable() {
    Economy.register(new CoinsCurrency(storage));
}

@Override
public void onDisable() {
    Economy.unregister("coins");
}
```

Then `Economy.of("coins")` works everywhere, and a server owner can put
`default-currency: coins` in `economy.yml` and have every Exylia shop use it.

**Contract.**

- `id()` is lowercase, stable and unique. A taken id throws `EconomyException`
  rather than overwriting: two plugins both believing they own `coins` and taking
  turns serving it splits balances across two backends, and that must surface
  while the second plugin is being written.
- `isAvailable()` is called on every resolution. Make it a flag or a cheap
  lookup, never a network round-trip.
- Implementations must be **safe from any thread**. Balances are read on
  scoreboard ticks and written from command handlers.
- Amounts reaching `deposit` and `withdraw` are already validated as positive by
  the library. A provider does not need to defend against a negative — though
  both built-ins do, cheaply, because a direct caller can bypass the facade.
- `balance()` has no failure channel. Both built-ins return zero on error, which
  fails closed: zero blocks a purchase, an invented number lets one through that
  the backend may not honour.

**Override `set` when the backend can set directly.** The default does a
`balance()` then a deposit-or-withdraw of the difference, which is the only
honest implementation when there is no native set (Vault). It is two operations
with a read in between, so a concurrent change makes the difference wrong.
PlayerPoints overrides it.

**Answer `announcesChanges()` when changes land somewhere else or later** (since
1.183.0). `BalanceChangeEvent` is fired by the library from the response, once
per change. A provider that queues a change for the server holding the player,
or writes it after a delay, returns no real balance, so the event it would get is
wrong or missing. It answers `true` and fires the event itself where each change
lands, exactly once across the network; the library then only drops its cached
balance.

**Override `transfer` only when the backend moves money atomically.** The default
returns `null`, which tells the library to run withdraw → verify → deposit →
refund. A "transfer" that is really a withdraw then a deposit belongs in the
library, where the failure handling is written once and tested. PlayerPoints
overrides it because `pay(from, to, amount)` is a single storage operation.

---

## What throws and what returns

The line is: a caller bug throws, an economy outcome is returned.

| | |
| --- | --- |
| **`EconomyException`** | a null player; a null amount; a zero or negative amount on `has`, `withdraw`, `deposit`, `charge`, `pay` and `transfer`; a negative amount on `set`; registering an id that is already taken |
| **`EconomyResponse` / `TransferResult`** | insufficient funds; no provider available; an amount the currency cannot represent; the provider refusing with a reason; a partial transfer |

`set` is the one exception to "positive": it accepts zero, because setting a
balance to nothing is a legitimate admin action, and rejects only negatives.

The reasoning is that "insufficient funds" is the expected outcome of a purchase
and belongs in a value a command branches on, while a negative amount is a bug
that should fail loudly during development rather than reach a player as
"insufficient funds" — a message that sends the developer looking at the wrong
thing entirely.

One thing that does **not** throw: asking for a currency id nobody registered.
That resolves through the fallback list, and if nothing can serve, returns
`NOT_AVAILABLE`.

---

## With the format module

`Economy` produces numbers; the [format module](formats.md) turns them into
something a player reads, through the owner's `formats.yml`.

```java
Formats.money(Economy.balance(player));   // "$1,250"
```

`Formats.money(BigDecimal)` keeps the value exact end to end, so a balance never
takes a detour through a `double` on its way to the screen.

### A complete `/pay <player> 10M`

`Amounts.parse` reads what the player typed — suffixes, thousands separators —
and refuses anything ambiguous rather than guessing:

```java
public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
    if (!(sender instanceof Player payer) || args.length < 2) {
        return false;
    }

    Player target = Bukkit.getPlayerExact(args[0]);
    if (target == null) {
        Text.of("{error}That player is not online.").send(payer);
        return true;
    }

    Optional<BigDecimal> parsed = Amounts.parse(args[1]);     // "10M" -> 10000000
    if (parsed.isEmpty() || parsed.get().signum() <= 0) {
        Text.of("{error}Enter an amount, such as 500 or 10M.").send(payer);
        return true;
    }
    BigDecimal amount = parsed.get();

    TransferResult result = Economy.transfer(payer.getUniqueId(), target.getUniqueId(), amount);
    switch (result.type()) {
        case SUCCESS -> {
            Text.of("{success}Sent " + Formats.money(amount) + " to " + target.getName()).send(payer);
            Text.of("{success}" + payer.getName() + " sent you " + Formats.money(amount)).send(target);
        }
        case INSUFFICIENT_FUNDS ->
                Text.of("{error}You do not have " + Formats.money(amount) + ".").send(payer);
        case INVALID_AMOUNT ->
                Text.of("{error}You cannot pay yourself.").send(payer);
        case NOT_AVAILABLE ->
                Text.of("{error}The economy is not available right now.").send(payer);
        case WITHDRAW_FAILED ->
                Text.of("{error}The payment did not go through. Nothing was taken.").send(payer);
        case PARTIAL ->
                Text.of("{error}Payment interrupted. Staff have been notified — "
                        + "your money is not lost.").send(payer);
    }
    return true;
}
```

Three things worth noting.

**Check the sign yourself.** `Amounts.parse` refuses negatives but accepts `0`,
and `Economy.transfer` throws `EconomyException` on a zero amount, because zero
is a caller bug rather than an economy outcome. `signum() <= 0` at the boundary
is where a player's typo becomes a message instead of a stack trace.

**`PARTIAL` gets its own branch.** Collapsing it into the generic failure is
exactly the mistake `TransferResult` exists to make impossible: the player's
money really is gone, the console already has a `SEVERE` line with everything
needed to refund by hand, and the player should be told the truth rather than
"payment failed".

**The amount round-trips.** A player reads `10M` on a scoreboard, types `10M`
into `/pay`, and the number they meant is the number that moves.

---

## Migrating from ExyliaCommons

`EconomyAPI` has 59 references in ExyliaSurvivalCore and 8 in ExyliaClans.
Audited call sites, by method: `format` 17, `isAvailable` 12, `has` 8,
`withdraw` 4, `charge` 4, `getBalance` 2, `deposit` 2, `pay` 1.

| ExyliaCommons | ExyliaLib |
| --- | --- |
| `EconomyAPI.initialize(plugin)` | — the library does it at its own enable |
| `EconomyAPI.isAvailable()` | `Economy.isAvailable()` |
| `EconomyAPI.isAvailable(type)` | `Economy.currencies().contains(id)` for "is it registered"; otherwise branch on `NOT_AVAILABLE` from the operation itself |
| `EconomyAPI.getBalance(player)` | `Economy.balance(uuid)` |
| `EconomyAPI.has(player, amount)` | `Economy.has(uuid, amount)` |
| `EconomyAPI.withdraw(player, amount)` | `Economy.withdraw(uuid, amount)` |
| `EconomyAPI.deposit(player, amount)` | `Economy.deposit(uuid, amount)` |
| `EconomyAPI.charge(player, amount)` | `Economy.charge(uuid, amount)` |
| `EconomyAPI.pay(player, amount)` | `Economy.pay(uuid, amount)` |
| `EconomyAPI.set(player, amount)` | `Economy.of("").set(uuid, amount)` |
| `EconomyAPI.transfer(from, to, amount)` | `Economy.transfer(from, to, amount)` — **and it works now** |
| `EconomyAPI.format(amount)` | **`Formats.money(amount)`** — the [format module](formats.md), not this one |
| `CurrencyType.VAULT` | the id `"vault"` |
| `CurrencyType.PLAYER_POINTS` | the id `"points"` |
| `EconomyAPI.getProvider()` / `getRegisteredProviders()` | `Economy.currencies()` for diagnostics |
| `EconomyAPI.reload()` / `shutdown()` | `/exylialib reload`; the library owns the lifecycle |

Three differences to plan for.

**`OfflinePlayer` becomes `UUID`.** Commons took `OfflinePlayer` and the
providers called `Bukkit.getOfflinePlayer` internally anyway. A `UUID` is what
every call site already has, and it is the only thing that works off the main
thread. `player.getUniqueId()` at the call site is the whole migration.

**`format` moves modules.** All 17 sites go to `Formats.money(...)`, which reads
the server owner's `formats.yml` — the same symbol, position and compaction as
every other number the server shows. An economy plugin's own `format()` is a
per-plugin choice; the point of `formats.yml` is that there is only one.

**Commons' transfer never worked.** `EconomyManager.transfer` was a
`TODO(human)` returning `TransferResult.failure("Not implemented")`, for both the
default and the typed overload. Every call site got a failure, so nothing depends
on transfer behaviour today, and the withdraw-verify-deposit-refund path here is
new rather than a replacement. Anything that "paid" a player by calling
`withdraw` then `deposit` by hand should move to `Economy.transfer` — that
open-coded pair is precisely the sequence with no refund on a failed deposit.

Two other things Commons could not do that the file now decides: the choice of
economy was the first provider that happened to load, and there was no cache, so
every scoreboard line went to the economy plugin.

---

## Money supply

`MoneySupply` holds the latest money supply of each currency: every balance
added up and how many players hold some. The plugin that stores the balances
reports it (`MoneySupply.report(currency, total, holders)`; ExyliaEconomy does
so a minute after start and every ten minutes after), and a plugin that steers
prices by how much money is around reads `MoneySupply.latest(currency)`, which
is `null` until the first report. Nothing is persisted and nothing is queried:
reading it is a map lookup, safe from any thread.

## Where the code is

| | |
| --- | --- |
| Public API | `economy/Economy` (with `Economy.CurrencyView`), `CurrencyProvider`, `EconomyResponse`, `TransferResult`, `EconomySettings`, `EconomyException`, `ItemCurrency`, `ExperienceCurrency` |
| Internal | `economy/internal/CurrencyRegistry`, `BalanceCache`, `VaultCurrency`, `PlayerPointsCurrency`, `ExcellentEconomyCurrency`, `PlayerThreadBalances` |
| Lifecycle | `ExyliaLib` — `economy.yml` read, settings applied, providers detected at enable; re-applied on `/exylialib reload` |
| Tests | `src/test/java/net/exylia/lib/economy/internal/` — `EconomyTest`, `PrecisionTest`, `EconomyFileTest`; `economy/ExperienceCurrencyTest` |

---

## Currencies of your own

The library talks to economies and mostly keeps no balances: `currencies.yml`,
the ledger and a currency published to Vault are ExyliaSurvivalCore's
`economy` module. A plugin with a currency of its own (tokens, gems, cash)
does not write its table either:

### Stored currencies (since 1.748.0)

```java
StoredCurrency tokens = StoredCurrency.of(plugin, "tokens")
        .names("Token", "Tokens").symbol("⛁")
        .scope(NetworkGroups.scope(plugin, settings.tokensScope()))
        .decimals(0)                 // whole tokens; up to 6
        .register();                 // Economy.of("tokens") works everywhere; unregistered on disable
```

- Balances live in the plugin's database (`exylia_stored_balances`, `DataKind.PROGRESS`, one row per player and currency) and in memory for players on this server, loaded before they join.
- Every change is one atomic increment, so a deposit to an offline player and a purchase on another server of the same scope never overwrite each other.
- Offline players: `balance` answers zero, `balanceLater` the stored value, `deposit` lands at once, `withdraw` refuses and `withdrawLater` checks the stored value before taking it (compare-and-set).
- `top(limit)` reads the richest players from the database.

What stays here is what every currency shares, whoever keeps it.

### Items and experience (since 1.163.0)

Two providers whose balance is on the player rather than in a table, built by
the plugin that registers them:

```java
PluginRewards rewards = Rewards.of(this)
        .overflow(OverflowPolicy.QUEUE)
        .pending(PendingRewards.database(this));

Economy.register(ItemCurrency.of(rewards, emeraldInfo, new ItemStack(Material.EMERALD)));
Economy.register(ExperienceCurrency.levels(rewards));   // xp_levels
Economy.register(ExperienceCurrency.points(rewards));   // xp_points
```

- **Only the player's thread touches them.** A balance asked anywhere else — an
  async scoreboard, a database callback — answers the last count taken on the
  player's thread and asks for a fresh one, at most one pending per player;
  `balanceLater` waits for the fresh count. A withdraw off that thread is
  refused; **charge from anywhere with `withdrawLater`** (since 1.353.0),
  which runs the withdraw on the player's thread for these currencies and
  completes at once for every other one:

  ```java
  Economy.of(currency).withdrawLater(player, price, Transaction.of("shop:buy"))
          .thenAccept(response -> { if (response.isSuccess()) give(); });
  ```

  Code that charges after a database write, in an async task or on a timer
  must use it, or an item or experience price always fails. A `has` check
  off that thread may read zero for the same reason: let the withdraw decide.
- **A deposit is a reward delivery, never an item on the ground.** On the
  player's thread items go through `PluginRewards` under its overflow policy, so
  `QUEUE` keeps what does not fit for the next join. Anywhere else the deposit
  is scheduled on the player's thread, and a player who is not on this server,
  or who leaves before it runs, is owed it through `giveLater`. Without a
  pending store that deposit answers a failure rather than vanishing. Owed
  levels are kept as the vanilla `xp add <name> <n> levels` command, because
  what a level is worth depends on the level the player will be at.
- Amounts are whole units: a fraction is dropped, and anything past
  `Integer.MAX_VALUE` is an invalid amount. Two items are the same currency
  when `ItemStack.isSimilar` says so.

### Transactions

Say why money moved:

```java
Economy.of("coins").withdraw(buyer, price, Transaction.of("market:buy"));
Economy.of("coins").deposit(target, amount, Transaction.of("admin:give").by(staff));
```

Every operation without one carries `Transaction.NONE`. Whatever the currency,
a successful change fires `BalanceChangeEvent` (before, after, transaction),
so a scoreboard or a quest reacts without knowing which economy is underneath.
Once per change: when Vault is served by a registered currency (its provider
answers `servesVault()`), a change made through `vault` is that currency's, and
fires once under **its** id — or not at all from the library when that provider
announces its own changes. Before 1.184.0 it fired a second time as `vault`.
A provider that keeps a ledger overrides the `Transaction` forms of
`CurrencyProvider`; the library always calls those.

Vault's API has no room for a reason, so a change made through `vault` reaches
the Vault backend bare. While the library is inside that Vault call,
`Transaction.relayed()` (since 1.460.0) returns the caller's transaction on that
thread: a backend publishing a currency to Vault (ExyliaEconomy) or a
pass-through in front of Vault (ExyliaAnalytics) keeps `sell:shop` instead of
guessing `vault:<plugin>` from the stack. Outside such a call it is `null`.

### Exactly once, by receipt (since 1.801.0)

A grant that may be asked again — a store retrying a delivery, a reward replayed
after a crash — carries a permanent receipt id:

```java
Economy.of("gems").depositOnce(uuid, amount, Transaction.of("rewards:daily"), "rewards:daily:" + uuid + ":" + day)
        .thenAccept(response -> {
            if (response.isSuccess()) { ... }             // paid now
            else if (response.isAlreadyApplied()) { ... } // paid before: nothing moved
            else { ... }                                  // refused, or the outcome is unknown
        });
```

`withdrawOnce` is the same for a charge. The provider commits the change and the
receipt together, so a repeat answers `ALREADY_APPLIED` (not a success: a caller
that hands something over on success does not hand it over twice). A `FAILURE`
carrying `CurrencyView.UNKNOWN_OUTCOME` means the database's answer was lost:
ask again with the same receipt. Both complete off the server thread and never
complete exceptionally. A receipt is 1 to `Economy.RECEIPT_LENGTH` (128)
characters and is never reused for a different change.

The plain `deposit`/`withdraw` calls are unchanged. A provider that can keep
receipts overrides `CurrencyProvider#depositOnce` and `#withdrawOnce`; the
defaults refuse with `Economy.NO_RECEIPTS` and move nothing, because a currency
that cannot promise "once" must not pretend to. ExyliaEconomy's stored
currencies implement them for players on this server, on another server and
offline, and fire `BalanceChangeEvent` once where the change lands. Through
`vault`, the currency serving Vault answers.

### How a currency looks

`Economy.info(id)` is a `CurrencyInfo`: name, plural, symbol, icon, decimals
and two formats. `Economy.format(id, amount)` writes an amount the way *that*
currency writes it — `$1,250`, `3 Tokens`, `1.2k⛃`. The plugin that keeps
the owner's currency file lays their choices over any provider with
`Economy.overlays(map)` (since 1.159.0), replacing whatever it laid before.
`Formats.money` keeps formatting the default currency.

### A provider whose balances change on their own (since 1.159.0)

Reads are cached and every change made through the facade refreshes the cache.
A provider whose numbers move without it — a balance loaded when a player
joins, one fetched for a player on another server — calls
`Economy.remember(id, uuid, balance)`, or reads keep the old number until the
cache window ends.

A provider published as the server's Vault economy answers `servesVault()`
with `true` while Vault serves it. The `vault` currency is then that currency
under a second name, and `Economy.currencies()` leaves `vault` out so a wallet
lists the balance once.

Such a provider also answers `vaultService()` with the object it registered
with Vault (since 1.372.0). That answer holds while another plugin wraps the
service. A plugin that watches Vault by putting a pass-through in front of it
asks `Economy.reportsVault(service)` first and leaves the service alone when
the answer is `true`: that currency already fires `BalanceChangeEvent` for
every change, and a wrapper would count each one twice and stop the library
from knowing that the currency serves Vault.

### Reading what players type

`Economy.parseAmount("2.5k")` reads `100`, `2.5k`, `1m` and `3b`, and answers
`null` for anything that is not a positive amount.

### Placeholders

The library registers none. The plugin that keeps the currencies owns
`%economy_...%` (balances, names, symbols, leaderboards), so PlaceholderAPI
answers them under that plugin's identifier.
