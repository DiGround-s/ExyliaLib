package net.exylia.lib.economy;

import net.exylia.lib.economy.internal.BalanceCache;
import net.exylia.lib.economy.internal.CurrencyRegistry;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Money, for every Exylia plugin.
 *
 * <pre>{@code
 * Economy.balance(player);                    // 1250.00
 * Economy.has(player, price);                 // true
 * Economy.charge(player, price);              // withdraw, or fail without touching it
 * Economy.pay(player, reward);                // deposit
 * Economy.transfer(sender, target, amount);   // move between players
 * Economy.of("points").balance(player);       // a named currency
 * }</pre>
 *
 * <p>One facade over however many economies a server runs. A plugin asks for
 * money and the {@code economy.yml} decides which economy serves it; a plugin
 * that cares names a currency by id. Behind the facade, Vault and PlayerPoints
 * are adapted by reflection, so neither is needed at compile time and either
 * can be absent without consequence.
 *
 * <h2>What the numbers are</h2>
 * Every amount is a {@link BigDecimal}, end to end. A balance is the one number
 * a {@code double} must not hold, and the place a double would be introduced —
 * Vault's API — is converted with {@link BigDecimal#valueOf(double)}, which reads
 * the shortest decimal that round-trips rather than the binary noise underneath.
 *
 * <h2>What fails, and how</h2>
 * The ordinary reasons an economy operation fails are returned, not thrown:
 * not enough money, no provider. They are the expected outcome of a purchase,
 * and a command branches on them. What is a programming error — a negative
 * amount, a null player — is an {@link EconomyException}, because that should
 * fail loudly in development, not be reported to a player as "insufficient
 * funds".
 *
 * <h2>What a call costs</h2>
 * A balance read is served from a short cache: these run on every tick of every
 * scoreboard of every player, and asking the economy each time turns our thin
 * wrapper into the bottleneck it was meant to avoid. A balance the library
 * itself changed is refreshed at once; the cache only covers changes made
 * outside it.
 *
 * @since 1.26.0
 */
public final class Economy {

    private Economy() {
        throw new AssertionError("No instances.");
    }

    static Logger logger = Logger.getLogger("ExyliaLib");

    // ------------------------------------------------------------ access

    /**
     * The operations of one named currency.
     *
     * @param id the currency's id, such as {@code "vault"} or {@code "points"}
     * @return the currency's view
     */
    public static @NotNull CurrencyView of(@NotNull String id) {
        return new CurrencyView(id);
    }

    /** Whether any economy is available. */
    public static boolean isAvailable() {
        return CurrencyRegistry.isAvailable();
    }

    /**
     * Registers a currency the library does not know about.
     *
     * @param provider the provider
     * @throws EconomyException when the id is already taken
     */
    public static void register(@NotNull CurrencyProvider provider) {
        CurrencyRegistry.register(provider);
    }

    /**
     * Removes a currency, for a plugin shutting down.
     *
     * @param id the currency's id
     */
    public static void unregister(@NotNull String id) {
        CurrencyRegistry.unregister(id);
    }

    /**
     * The ids of every registered currency, for diagnostics.
     *
     * @return the ids
     */
    public static @NotNull java.util.Set<String> currencies() {
        // Vault served by a currency that is itself registered is that currency
        // under a second name: listing both shows one balance twice.
        boolean alias = CurrencyRegistry.servingVault() != null;
        java.util.Set<String> ids = new java.util.LinkedHashSet<>();
        CurrencyRegistry.providers().forEach((id, provider) -> {
            if (!(alias && provider instanceof net.exylia.lib.economy.internal.VaultCurrency)) {
                ids.add(id);
            }
        });
        return ids;
    }

    /**
     * Every registered currency in the order the owner arranged them, then the rest by id.
     *
     * <p>What a wallet, a top or a currency picker should list: {@link #currencies()} answers in
     * the registry's own order, which is no order at all.
     *
     * @return the ids
     * @since 1.228.0
     */
    public static @NotNull java.util.List<String> ordered() {
        java.util.Map<String, CurrencyProvider> providers = CurrencyRegistry.providers();
        return currencies().stream()
                .sorted(java.util.Comparator
                        .comparingInt((String id) -> providers.containsKey(id) ? providers.get(id).order() : Integer.MAX_VALUE)
                        .thenComparing(java.util.Comparator.naturalOrder()))
                .toList();
    }

    /**
     * Whether a Vault economy service belongs to a registered currency that fires
     * {@link BalanceChangeEvent} for every change made through it, Vault calls included.
     *
     * <p>For a plugin that watches Vault by wrapping its service: such a service is already
     * reported, and wrapping it would report each change twice and hide that currency from the
     * library as Vault's own. Takes {@code Object} so that a caller without Vault, or calling by
     * reflection, can ask.
     *
     * @param service the provider Vault's services manager holds
     * @return whether it is already reported through the library
     * @since 1.372.0
     */
    public static boolean reportsVault(@Nullable Object service) {
        if (service == null) return false;
        for (CurrencyProvider provider : CurrencyRegistry.providers().values()) {
            if (provider.announcesChanges() && provider.vaultService() == service) return true;
        }
        return false;
    }

    /**
     * The id a currency is really kept under.
     *
     * <p>{@code vault} is a second name for the registered currency that serves Vault, when one
     * does: a price in {@code vault} and a price in that currency are the same money, and a rule,
     * a top or a history keyed by one must find the other. Any other id is returned as it is.
     *
     * @param id a currency id
     * @return the id it is kept under
     * @since 1.228.0
     */
    public static @NotNull String canonical(@NotNull String id) {
        if (!id.equalsIgnoreCase("vault")) return id;
        CurrencyProvider serving = CurrencyRegistry.servingVault();
        return serving == null ? id : serving.id();
    }

    /**
     * The default currency's id, the way {@link #canonical} names it.
     *
     * @since 1.228.0
     */
    public static @NotNull String defaultId() {
        return canonical(info(null).id());
    }

    /**
     * Where a currency's balances live; {@link CurrencyKind#UNKNOWN} when nothing is registered
     * under the id.
     *
     * @since 1.228.0
     */
    public static @NotNull CurrencyKind kind(@NotNull String id) {
        CurrencyProvider provider = CurrencyRegistry.providers().get(canonical(id));
        return provider == null ? CurrencyKind.UNKNOWN : provider.kind();
    }

    /**
     * Whether someone may see and use a currency: it names no permission, or they have it.
     *
     * @since 1.228.0
     */
    public static boolean canUse(@NotNull org.bukkit.permissions.Permissible who, @NotNull String id) {
        CurrencyProvider provider = CurrencyRegistry.providers().get(canonical(id));
        String permission = provider == null ? null : provider.permission();
        return permission == null || permission.isBlank() || who.hasPermission(permission);
    }

    /**
     * How a currency presents itself, with the owner's overlay applied.
     *
     * <p>For the default currency, pass {@code null} or the empty id. A
     * currency nothing registered still gets a description — its id read as a
     * name — so a menu never draws a blank.
     *
     * @param id the currency's id, or {@code null} for the default
     * @return the description
     * @since 1.150.0
     */
    public static @NotNull CurrencyInfo info(@Nullable String id) {
        Optional<CurrencyProvider> provider = CurrencyRegistry.resolve(id);
        String resolved = provider.map(CurrencyProvider::id)
                .orElse(id == null || id.isEmpty() ? CurrencyRegistry.defaultId() : id);
        CurrencyInfo base = provider.map(CurrencyProvider::info)
                .orElseGet(() -> CurrencyInfo.of(resolved, "", "", ""));
        return base.overlaid(CurrencyRegistry.overlay(resolved));
    }

    /**
     * An amount of a currency, written the way that currency writes it.
     *
     * @param id     the currency's id, or {@code null} for the default
     * @param amount the amount
     * @return the text, such as {@code $1,250.00} or {@code 3 Tokens}
     * @since 1.150.0
     */
    public static @NotNull String format(@Nullable String id, @NotNull BigDecimal amount) {
        return info(id).format(amount);
    }

    /**
     * An amount of a currency, written short.
     *
     * @since 1.150.0
     */
    public static @NotNull String formatCompact(@Nullable String id, @NotNull BigDecimal amount) {
        return info(id).formatCompact(amount);
    }

    /**
     * Lays the owner's choices over how currencies look.
     *
     * <p>{@link #info(String)} answers with what the provider says and, on
     * top, whatever is laid here under that id: a name, a symbol, an icon, a
     * format. The library reads no file for it. The plugin that keeps the
     * owner's currency file hands the whole set over each time it reads it,
     * and an empty map takes it away.
     *
     * @param overlays currency id → the parts to lay over; blank parts keep the provider's
     * @since 1.159.0
     */
    public static void overlays(@NotNull java.util.Map<String, CurrencyInfo> overlays) {
        CurrencyRegistry.overlays(overlays);
    }

    /**
     * Tells the library what a balance is, when it changed outside it.
     *
     * <p>Balances are read from a short cache, refreshed for every change made
     * through this facade. A provider whose balances also change on their own
     * — loaded when a player joins, fetched for one who is somewhere else —
     * puts the number here, or the reads that follow keep answering whatever
     * the cache held before.
     *
     * @param id      the currency's id
     * @param player  whose balance
     * @param balance what it is now
     * @since 1.159.0
     */
    public static void remember(@NotNull String id, @NotNull UUID player, @NotNull BigDecimal balance) {
        requirePlayer(player);
        BalanceCache.remember(id, player, balance);
    }

    /**
     * Reads an amount the way players type them: {@code 100}, {@code 2.5k},
     * {@code 1m}, {@code 3b}.
     *
     * @return the amount, or {@code null} when the text is not a positive one
     * @since 1.151.0
     */
    public static @Nullable BigDecimal parseAmount(@Nullable String typed) {
        if (typed == null) return null;
        // Same reading (and the same refusal of 1e999999999) as every other
        // amount the lib parses; commas are stripped as before.
        return net.exylia.lib.format.Amounts.parseSigned(typed.replace(",", ""))
                .filter(value -> value.signum() > 0)
                .orElse(null);
    }

    // --------------------------------------------------------- default

    /** A balance in the default currency. */
    public static @NotNull BigDecimal balance(@NotNull UUID player) {
        return of(null).balance(player);
    }

    /** Whether a player has at least an amount in the default currency. */
    public static boolean has(@NotNull UUID player, @NotNull BigDecimal amount) {
        return of(null).has(player, amount);
    }

    /** Removes an amount from the default currency. */
    public static @NotNull EconomyResponse withdraw(@NotNull UUID player, @NotNull BigDecimal amount) {
        return of(null).withdraw(player, amount);
    }

    /** Adds an amount to the default currency. */
    public static @NotNull EconomyResponse deposit(@NotNull UUID player, @NotNull BigDecimal amount) {
        return of(null).deposit(player, amount);
    }

    /**
     * Removes an amount from the default currency, answering only whether it
     * happened.
     *
     * <p>The natural way to buy something: {@code if (Economy.charge(buyer,
     * price))} give them the item. A charge that cannot be made changes nothing.
     *
     * @param player the player
     * @param amount the price
     * @return whether the amount was withdrawn
     */
    public static boolean charge(@NotNull UUID player, @NotNull BigDecimal amount) {
        return of(null).withdraw(player, amount).isSuccess();
    }

    /** Adds an amount to the default currency, answering only whether it happened. */
    public static boolean pay(@NotNull UUID player, @NotNull BigDecimal amount) {
        return of(null).deposit(player, amount).isSuccess();
    }

    /**
     * Moves an amount between two players in the default currency.
     *
     * @param from   the sender
     * @param to     the receiver
     * @param amount the amount
     * @return the outcome, including the partial state that must not be silent
     */
    public static @NotNull TransferResult transfer(
            @NotNull UUID from, @NotNull UUID to, @NotNull BigDecimal amount) {
        return of(null).transfer(from, to, amount);
    }

    // ------------------------------------------------------------- view

    /**
     * The economy operations, bound to one currency.
     *
     * <p>The default view ({@link Economy#of(String) Economy.of(null)}) is what
     * {@code economy.yml} names; every other view is a currency chosen by id.
     * All of them share the validation, the cache and the transfer logic, so a
     * named currency behaves exactly like the default in everything except which
     * balance it touches.
     *
     * @since 1.26.0
     */
    /** How long a receipt of {@link CurrencyView#depositOnce} may be. @since 1.801.0 */
    public static final int RECEIPT_LENGTH = 128;

    /** What a currency that cannot apply a change once by receipt answers. @since 1.801.0 */
    public static final String NO_RECEIPTS = "This currency cannot apply a change exactly once";

    public static final class CurrencyView {

        private final String id;

        private CurrencyView(@Nullable String id) {
            this.id = id;
        }

        /** A balance. */
        public @NotNull BigDecimal balance(@NotNull UUID player) {
            requirePlayer(player);
            return provider()
                    .map(p -> BalanceCache.balance(p.id(), player, () -> p.balance(player)))
                    .orElse(BigDecimal.ZERO);
        }

        /**
         * A balance, fetched rather than remembered.
         *
         * <p>{@link #balance(UUID)} answers from what is in memory, which for
         * a stored currency is the players who are on this server: everybody
         * else reads as zero. This one goes to the database for them, so a
         * command about somebody offline says a true number.
         *
         * <p>Completes off the server thread. Hop back before touching the
         * world with the answer.
         *
         * @param player the player
         * @return their balance
         * @since 1.154.0
         */
        public @NotNull java.util.concurrent.CompletableFuture<BigDecimal> balanceLater(@NotNull UUID player) {
            requirePlayer(player);
            // Asked, never peeked: the cache may hold the placeholder zero a
            // memory read leaves behind for a player nothing here holds.
            return provider()
                    .map(p -> p.balanceLater(player).thenApply(amount -> {
                        BalanceCache.remember(p.id(), player, amount);
                        return amount;
                    }))
                    .orElseGet(() -> java.util.concurrent.CompletableFuture.completedFuture(BigDecimal.ZERO));
        }

        /** Whether a player has at least an amount. */
        public boolean has(@NotNull UUID player, @NotNull BigDecimal amount) {
            requirePlayer(player);
            requireAmount(amount);
            return balance(player).compareTo(amount) >= 0;
        }

        /** Removes an amount. */
        public @NotNull EconomyResponse withdraw(@NotNull UUID player, @NotNull BigDecimal amount) {
            return withdraw(player, amount, Transaction.NONE);
        }

        /**
         * Removes an amount, saying why.
         *
         * @since 1.150.0
         */
        public @NotNull EconomyResponse withdraw(@NotNull UUID player, @NotNull BigDecimal amount,
                                                 @NotNull Transaction transaction) {
            requirePlayer(player);
            requireAmount(amount);
            Optional<CurrencyProvider> provider = provider();
            if (provider.isEmpty()) {
                return EconomyResponse.notAvailable();
            }
            EconomyResponse response = provider.get().withdraw(player, amount, transaction);
            if (response.isSuccess()) {
                changed(provider.get(), player, response.balance().add(response.amount()), response.balance(), transaction);
            }
            return response;
        }

        /**
         * Removes an amount from any thread.
         *
         * <p>{@link #withdraw} is refused off the player's thread for a
         * currency that lives on the player, such as items or experience.
         * This one runs it there, so a charge made from a database callback
         * or an async task works with every currency. Never completes
         * exceptionally: a failure is a {@code FAILURE} response.
         *
         * @since 1.353.0
         */
        public @NotNull java.util.concurrent.CompletableFuture<EconomyResponse> withdrawLater(
                @NotNull UUID player, @NotNull BigDecimal amount, @NotNull Transaction transaction) {
            requirePlayer(player);
            requireAmount(amount);
            Optional<CurrencyProvider> provider = provider();
            if (provider.isEmpty()) {
                return java.util.concurrent.CompletableFuture.completedFuture(EconomyResponse.notAvailable());
            }
            CurrencyProvider p = provider.get();
            java.util.concurrent.CompletableFuture<EconomyResponse> pending;
            try {
                pending = p.withdrawLater(player, amount, transaction);
                if (pending == null) {
                    // A provider's bug, named here: a bare NullPointerException would point at this line instead.
                    logger.warning(p.getClass().getName() + " answered withdrawLater with no future;"
                            + " the charge is refused.");
                    pending = java.util.concurrent.CompletableFuture.completedFuture(null);
                }
            } catch (RuntimeException failure) {
                pending = java.util.concurrent.CompletableFuture.failedFuture(failure);
            }
            return pending.handle((response, failure) -> {
                if (failure != null || response == null) {
                    return EconomyResponse.failure("exception");
                }
                if (response.isSuccess()) {
                    changed(p, player, response.balance().add(response.amount()), response.balance(), transaction);
                }
                return response;
            });
        }

        /**
         * Adds an amount exactly once per receipt, on every server sharing the database.
         *
         * <p>For a grant that may be asked again (a store retrying a delivery, a
         * reward replayed after a crash): the change and its receipt commit
         * together, so a repeat answers {@link EconomyResponse#isAlreadyApplied()}
         * and moves nothing. Works for a player on this server, on another one
         * or offline; the balance change event fires once, where it lands.
         *
         * <p>Completes off the server thread. A {@code FAILURE} response with
         * {@link #UNKNOWN_OUTCOME} means the database did not answer: ask again
         * with the same receipt. A currency that cannot keep receipts refuses
         * with {@link Economy#NO_RECEIPTS}.
         *
         * @param receipt a permanent id for this change, up to {@link Economy#RECEIPT_LENGTH}
         *                characters; never reuse one for a different change
         * @since 1.801.0
         */
        public @NotNull java.util.concurrent.CompletableFuture<EconomyResponse> depositOnce(
                @NotNull UUID player, @NotNull BigDecimal amount, @NotNull Transaction transaction,
                @NotNull String receipt) {
            return once(player, amount, transaction, receipt, true);
        }

        /**
         * Removes an amount exactly once per receipt; see {@link #depositOnce}.
         *
         * @since 1.801.0
         */
        public @NotNull java.util.concurrent.CompletableFuture<EconomyResponse> withdrawOnce(
                @NotNull UUID player, @NotNull BigDecimal amount, @NotNull Transaction transaction,
                @NotNull String receipt) {
            return once(player, amount, transaction, receipt, false);
        }

        /** What {@link #depositOnce} answers when the database's answer was lost. @since 1.801.0 */
        public static final String UNKNOWN_OUTCOME = "Unknown outcome; ask again with the same receipt";

        private java.util.concurrent.CompletableFuture<EconomyResponse> once(
                UUID player, BigDecimal amount, Transaction transaction, String receipt, boolean deposit) {
            requirePlayer(player);
            requireAmount(amount);
            java.util.Objects.requireNonNull(transaction, "transaction");
            if (receipt == null || receipt.isBlank() || receipt.length() > RECEIPT_LENGTH) {
                throw new IllegalArgumentException("receipt must be 1-" + RECEIPT_LENGTH + " characters");
            }
            Optional<CurrencyProvider> provider = provider();
            if (provider.isEmpty()) {
                return java.util.concurrent.CompletableFuture.completedFuture(EconomyResponse.notAvailable());
            }
            // Vault served by one of the registered currencies is that currency: it keeps the receipts.
            CurrencyProvider owner = "vault".equals(provider.get().id()) ? CurrencyRegistry.servingVault() : null;
            CurrencyProvider p = owner != null ? owner : provider.get();
            java.util.concurrent.CompletableFuture<EconomyResponse> pending;
            try {
                pending = deposit ? p.depositOnce(player, amount, transaction, receipt)
                        : p.withdrawOnce(player, amount, transaction, receipt);
                if (pending == null) pending = java.util.concurrent.CompletableFuture.completedFuture(null);
            } catch (RuntimeException failure) {
                pending = java.util.concurrent.CompletableFuture.failedFuture(failure);
            }
            return pending.handle((response, failure) -> {
                if (failure != null || response == null) return EconomyResponse.failure(UNKNOWN_OUTCOME);
                if (response.isSuccess()) {
                    BigDecimal moved = deposit ? response.amount() : response.amount().negate();
                    changed(p, player, response.balance().subtract(moved), response.balance(), transaction);
                }
                return response;
            });
        }

        public @NotNull EconomyResponse deposit(@NotNull UUID player, @NotNull BigDecimal amount) {
            return deposit(player, amount, Transaction.NONE);
        }

        /**
         * Adds an amount, saying why.
         *
         * @since 1.150.0
         */
        public @NotNull EconomyResponse deposit(@NotNull UUID player, @NotNull BigDecimal amount,
                                                @NotNull Transaction transaction) {
            requirePlayer(player);
            requireAmount(amount);
            Optional<CurrencyProvider> provider = provider();
            if (provider.isEmpty()) {
                return EconomyResponse.notAvailable();
            }
            EconomyResponse response = provider.get().deposit(player, amount, transaction);
            if (response.isSuccess()) {
                changed(provider.get(), player, response.balance().subtract(response.amount()), response.balance(), transaction);
            }
            return response;
        }

        public @NotNull EconomyResponse set(@NotNull UUID player, @NotNull BigDecimal amount) {
            return set(player, amount, Transaction.NONE);
        }

        /**
         * Sets a balance, saying why.
         *
         * @since 1.150.0
         */
        public @NotNull EconomyResponse set(@NotNull UUID player, @NotNull BigDecimal amount,
                                            @NotNull Transaction transaction) {
            requirePlayer(player);
            requireNonNegative(amount);
            Optional<CurrencyProvider> provider = provider();
            if (provider.isEmpty()) {
                return EconomyResponse.notAvailable();
            }
            BigDecimal before = balance(player);
            EconomyResponse response = provider.get().set(player, amount, transaction);
            if (response.isSuccess()) {
                changed(provider.get(), player, before, response.balance(), transaction);
            }
            return response;
        }

        /**
         * The currency this view is bound to, as it presents itself.
         *
         * @since 1.150.0
         */
        public @NotNull CurrencyInfo info() {
            return Economy.info(id);
        }

        /**
         * An amount, written the way this currency writes it.
         *
         * @since 1.150.0
         */
        public @NotNull String format(@NotNull BigDecimal amount) {
            return info().format(amount);
        }

        public boolean charge(@NotNull UUID player, @NotNull BigDecimal amount) {
            return withdraw(player, amount).isSuccess();
        }

        /** {@link Economy#pay(UUID, BigDecimal)}, for this currency. */
        public boolean pay(@NotNull UUID player, @NotNull BigDecimal amount) {
            return deposit(player, amount).isSuccess();
        }

        /**
         * {@link #charge(UUID, BigDecimal)} saying why, so a ledger or a statistic
         * can tell where the money went.
         *
         * @since 1.444.0
         */
        public boolean charge(@NotNull UUID player, @NotNull BigDecimal amount, @NotNull Transaction transaction) {
            return withdraw(player, amount, transaction).isSuccess();
        }

        /**
         * {@link #pay(UUID, BigDecimal)} saying why.
         *
         * @since 1.444.0
         */
        public boolean pay(@NotNull UUID player, @NotNull BigDecimal amount, @NotNull Transaction transaction) {
            return deposit(player, amount, transaction).isSuccess();
        }

        /**
         * Moves an amount between two players.
         *
         * <p>Uses the provider's own transfer when it has one — PlayerPoints
         * moves points as a single operation. When it does not, the library does
         * it as withdraw, verify, deposit: the sender is charged only once their
         * balance has actually dropped, and the receiver is credited only after.
         * A deposit that then fails triggers a refund of what was withdrawn, and
         * if that refund is also refused the outcome is {@link
         * TransferResult.Type#PARTIAL}, which the library logs as an error rather
         * than return quietly — that is the state where money left one balance
         * and arrived at none.
         *
         * @param from   the sender
         * @param to     the receiver
         * @param amount the amount
         * @return the outcome
         */
        public @NotNull TransferResult transfer(
                @NotNull UUID from, @NotNull UUID to, @NotNull BigDecimal amount) {
            return transfer(from, to, amount, Transaction.of("transfer").by(from));
        }

        /**
         * Moves an amount between two players, saying why.
         *
         * @since 1.150.0
         */
        public @NotNull TransferResult transfer(
                @NotNull UUID from, @NotNull UUID to, @NotNull BigDecimal amount,
                @NotNull Transaction transaction) {
            requirePlayer(from);
            requirePlayer(to);
            requireAmount(amount);
            if (from.equals(to)) {
                return TransferResult.invalidAmount(amount);
            }

            Optional<CurrencyProvider> provider = provider();
            if (provider.isEmpty()) {
                return TransferResult.notAvailable();
            }
            CurrencyProvider currency = provider.get();

            TransferResult nativeResult = currency.transfer(from, to, amount);
            if (nativeResult != null) {
                if (nativeResult.isSuccess()) {
                    // The backend moved it in one step and reports no balances: read them after.
                    BigDecimal sent = currency.balance(from);
                    BigDecimal received = currency.balance(to);
                    changed(currency, from, sent.add(amount), sent, transaction);
                    changed(currency, to, received.subtract(amount), received, transaction);
                }
                return nativeResult;
            }
            return transferManually(currency, from, to, amount, transaction);
        }

        private @NotNull Optional<CurrencyProvider> provider() {
            return CurrencyRegistry.resolve(id);
        }
    }

    // ------------------------------------------------------------- logic

    /**
     * Withdraw, verify, deposit, refund — for a currency with no native move.
     *
     * <p>The order is the whole point. Money is taken from the sender first and
     * only given to the receiver once the sender's balance has verifiably
     * dropped, so a deposit that invents money can never mint currency: the
     * receiver gets at most what left the sender. The dangerous case is the
     * inverse — paying the receiver before charging the sender — which is how a
     * failed charge still delivers the money.
     */
    /**
     * Drops the cached balance and tells the server.
     *
     * <p>The one place a change becomes visible: the cache is the only thing
     * that could show a stale number, and the event is how anything else
     * hears about it.
     */
    private static void changed(CurrencyProvider currency, UUID player, BigDecimal before,
                                BigDecimal after, Transaction transaction) {
        BalanceCache.invalidate(currency.id(), player);
        // Vault served by a registered currency is that currency under a second
        // name, and the change went through it: one event, under its real id.
        // Otherwise an analytics listener counted every default-currency change
        // twice, once as "vault" and once as the currency itself.
        CurrencyProvider owner = "vault".equals(currency.id()) ? CurrencyRegistry.servingVault() : null;
        if (owner != null) {
            BalanceCache.invalidate(owner.id(), player);
            currency = owner;
        }
        if (currency.announcesChanges()) {
            return;
        }
        try {
            org.bukkit.Bukkit.getPluginManager().callEvent(
                    new BalanceChangeEvent(player, currency.id(), before.max(BigDecimal.ZERO), after, transaction));
        } catch (RuntimeException | LinkageError noServer) {
            // No server behind this call — a test, a tool — and nobody to tell.
        }
    }

    private static TransferResult transferManually(
            CurrencyProvider currency, UUID from, UUID to, BigDecimal amount, Transaction transaction) {

        EconomyResponse withdrawn = currency.withdraw(from, amount, transaction);
        if (!withdrawn.isSuccess()) {
            if (withdrawn.type() == EconomyResponse.Type.INSUFFICIENT_FUNDS) {
                return TransferResult.insufficientFunds(from, to, amount);
            }
            return TransferResult.withdrawFailed(from, to, amount, withdrawn.message());
        }
        BalanceCache.invalidate(currency.id(), from);

        // The sender is now down the amount. Credit the receiver; on failure,
        // refund what was taken rather than leave it gone.
        changed(currency, from, withdrawn.balance().add(amount), withdrawn.balance(), transaction);
        EconomyResponse deposited = currency.deposit(to, amount, transaction);
        if (deposited.isSuccess()) {
            changed(currency, to, deposited.balance().subtract(amount), deposited.balance(), transaction);
            return TransferResult.success(from, to, amount);
        }

        Transaction refund = Transaction.of("transfer:refund");
        EconomyResponse refunded = currency.deposit(from, amount, refund);
        if (refunded.isSuccess()) {
            changed(currency, from, refunded.balance().subtract(amount), refunded.balance(), refund);
            logger.warning("Economy: deposit to " + to + " failed after charging "
                    + from + "; the " + amount + " was refunded. Reason: " + deposited.message());
            return TransferResult.withdrawFailed(from, to, amount,
                    "Deposit failed; sender was refunded");
        }

        // The sender is charged, the receiver has nothing, and the refund was
        // refused. Money is gone from one balance and in no other. This is not a
        // quiet failure: it is logged as an error with everything needed to
        // refund by hand, because it is the one state a player opens a ticket
        // about and the only one a silent boolean could hide.
        logger.severe("Economy: PARTIAL transfer. " + amount + " " + currency.id()
                + " was taken from " + from + " for " + to + ", but the deposit failed"
                + " (" + deposited.message() + ") and the refund failed ("
                + refunded.message() + "). Manual refund required.");
        return TransferResult.partial(from, to, amount,
                "Charged but not delivered; refund refused");
    }

    // --------------------------------------------------------- validation

    private static void requirePlayer(UUID player) {
        if (player == null) {
            throw new EconomyException("player must not be null");
        }
    }

    private static void requireAmount(BigDecimal amount) {
        if (amount == null) {
            throw new EconomyException("amount must not be null");
        }
        if (amount.signum() <= 0) {
            throw new EconomyException(
                    "amount must be positive, got " + amount + " — this is a caller bug, not a balance problem");
        }
    }

    private static void requireNonNegative(BigDecimal amount) {
        if (amount == null) {
            throw new EconomyException("amount must not be null");
        }
        if (amount.signum() < 0) {
            throw new EconomyException("amount must not be negative, got " + amount);
        }
    }
}
