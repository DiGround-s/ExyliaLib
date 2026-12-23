package net.exylia.lib.economy;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * A source of one currency.
 *
 * <p>Implement this to hand the library a currency it does not know about —
 * one a custom economy plugin tracks, one backed by a web service, one that is
 * just another database column. Register it with
 * {@link Economy#register(CurrencyProvider)} and every method of {@link Economy}
 * can take its {@link #id()}.
 *
 * <p>Only standard types appear here: a {@link UUID}, a {@link BigDecimal}, a
 * string. That is deliberate. A provider backed by Vault, by PlayerPoints or by
 * something that does not exist yet all implement the same interface, and none
 * of them need to know which Bukkit object stands behind a balance. The two
 * built-in providers adapt Vault and PlayerPoints to this exact contract.
 *
 * <h2>Precision</h2>
 * Every amount is a {@link BigDecimal}, because a balance is the one number a
 * {@code double} must not hold: adding {@code 0.1} to {@code 0.2} in a double is
 * {@code 0.30000000000000004}, and a shop that sums prices that way shows a
 * total a player can prove wrong. A provider whose own backend holds a double —
 * Vault does — converts through {@link BigDecimal#valueOf(double)}, which reads
 * the shortest decimal that round-trips rather than the binary noise underneath.
 *
 * <h2>Threading</h2>
 * Implementations must be safe from any thread. Balances are read on every tick
 * of every scoreboard of every player, and written from command handlers that
 * the library may run off the main thread.
 *
 * @since 1.26.0
 */
public interface CurrencyProvider {

    /**
     * The identifier this currency answers to.
     *
     * <p>Lowercase, stable, and unique across every registered provider. It is
     * the key a config writes and the value {@link Economy#of(String)} takes.
     *
     * @return the id, such as {@code "vault"} or {@code "points"}
     */
    @NotNull String id();

    /**
     * A name a player reads, such as {@code "Vault"} or {@code "PlayerPoints"}.
     *
     * @return the display name
     */
    @NotNull String displayName();

    /**
     * Whether this provider can serve requests right now.
     *
     * <p>Called when the library decides which currency answers an operation,
     * and again on the fallback path when a provider goes away. It should be
     * cheap to call: a flag, not a network round-trip.
     *
     * @return {@code true} when the underlying source is present
     */
    boolean isAvailable();

    /**
     * Reads a balance.
     *
     * @param player the player
     * @return the balance, never negative, never {@code null}
     */
    @NotNull BigDecimal balance(@NotNull UUID player);

    /**
     * Reads a balance, allowed to go and fetch it.
     *
     * <p>{@link #balance(UUID)} answers from memory because it is called from
     * scoreboards and placeholders, which means a provider that keeps only the
     * players who are here answers zero for everybody else. A command asking
     * about somebody offline needs the real number, and can wait for it.
     *
     * <p>The default is the memory answer, already complete: a provider whose
     * reads never leave the process — Vault, PlayerPoints, an item in an
     * inventory — has nothing to add. The stored currencies override it with
     * the row from the database.
     *
     * <p>The future completes off the server thread. Hop back before touching
     * the world with what it carries.
     *
     * @param player the player
     * @return their balance
     * @since 1.154.0
     */
    default @NotNull CompletableFuture<BigDecimal> balanceLater(@NotNull UUID player) {
        return CompletableFuture.completedFuture(balance(player));
    }

    /**
     * Adds to a balance.
     *
     * <p>Amounts are positive and already validated by the library; a provider
     * is not expected to defend against a negative or a zero.
     *
     * @param player the player
     * @param amount the amount to add, greater than zero
     * @return the result, with the new balance when it succeeded
     */
    @NotNull EconomyResponse deposit(@NotNull UUID player, @NotNull BigDecimal amount);

    /**
     * Removes from a balance.
     *
     * <p>The library checks for sufficient funds before calling this, but a
     * provider must not rely on that check alone: another plugin touching the
     * same balance between the check and the call is the normal case, not a
     * race to be surprised by.
     *
     * @param player the player
     * @param amount the amount to remove, greater than zero
     * @return the result, with the new balance when it succeeded
     */
    @NotNull EconomyResponse withdraw(@NotNull UUID player, @NotNull BigDecimal amount);

    /**
     * Sets a balance to an exact value.
     *
     * <p>Default implemented as a deposit or withdraw of the difference, which
     * is what a currency with no "set" operation — Vault — has to do. Override
     * it when the backend can set directly, as PlayerPoints can.
     *
     * @param player the player
     * @param amount the value to set, zero or more
     * @return the result, with the new balance when it succeeded
     */
    default @NotNull EconomyResponse set(@NotNull UUID player, @NotNull BigDecimal amount) {
        BigDecimal current = balance(player);
        int change = amount.compareTo(current);
        if (change > 0) {
            return deposit(player, amount.subtract(current));
        }
        if (change < 0) {
            return withdraw(player, current.subtract(amount));
        }
        return EconomyResponse.success(BigDecimal.ZERO, amount);
    }

    /**
     * Moves an amount between two players atomically, when the backend can.
     *
     * <p>PlayerPoints has a native {@code pay}; most currencies do not. The
     * default returns {@code null}, which tells the library to do the transfer
     * itself as withdraw, verify, deposit — never returning money to the sender
     * on a failed deposit, because that is how money is created from nothing.
     *
     * <p>Override it only when the backend performs the move as one operation.
     * A "transfer" that is really a withdraw then a deposit belongs in the
     * library, where the failure handling is written once.
     *
     * @param from   the sender
     * @param to     the receiver
     * @param amount the amount, greater than zero
     * @return the result when the backend did it, or {@code null} to let the
     *         library transfer instead
     */
    default @Nullable TransferResult transfer(
            @NotNull UUID from, @NotNull UUID to, @NotNull BigDecimal amount) {
        return null;
    }

    /**
     * How this currency presents itself.
     *
     * <p>Built from {@link #currencyName} and {@link #symbol()} unless the
     * provider knows better — a stored currency answers with everything its
     * file says. What a plugin should read is {@link Economy#info(String)},
     * which lays the owner's overlay ({@link Economy#overlays}) on top of this.
     *
     * @return the description
     * @since 1.150.0
     */
    default @NotNull CurrencyInfo info() {
        return CurrencyInfo.of(id(), currencyName(false), currencyName(true), symbol());
    }

    /**
     * Whether Vault hands out this currency right now.
     *
     * <p>A plugin that publishes one of its own currencies as the server's
     * Vault economy answers {@code true} while that registration is the one
     * Vault serves. The {@code vault} currency is then this one under a second
     * name, and {@link Economy#currencies()} lists it once. Asked on every
     * call of {@code currencies()}: a service lookup at most.
     *
     * @return whether the {@code vault} currency is this one
     * @since 1.159.0
     */
    /**
     * Where this currency's balances live.
     *
     * @since 1.228.0
     */
    default @NotNull CurrencyKind kind() {
        return CurrencyKind.EXTERNAL;
    }

    /**
     * Where this currency comes in a list of currencies: lower first.
     *
     * <p>The registry is a hash map with no order of its own; a plugin that lets the owner arrange
     * its currencies answers that arrangement here, and {@link Economy#ordered()} lists by it.
     *
     * @return the position; currencies with none come last, by id
     * @since 1.228.0
     */
    default int order() {
        return Integer.MAX_VALUE;
    }

    /**
     * The permission a player needs to see and use this currency, or {@code null} for everybody.
     *
     * @since 1.228.0
     */
    default @Nullable String permission() {
        return null;
    }

    default boolean servesVault() {
        return false;
    }

    /**
     * The object this provider published as Vault's economy service, or {@code null} when it
     * published none.
     *
     * <p>Unlike {@link #servesVault()}, this holds while another plugin wraps that service: a
     * plugin that puts a pass-through in front of Vault asks {@link Economy#reportsVault(Object)}
     * whether what it would wrap is already announced, and leaves it alone if so.
     *
     * @return the published service, or {@code null}
     * @since 1.372.0
     */
    default @Nullable Object vaultService() {
        return null;
    }

    /**
     * Whether this provider fires {@link BalanceChangeEvent} itself.
     *
     * <p>The library fires the event when an operation returns, from what the
     * response says. That is the truth for a provider that changes the balance
     * on the spot. It is not for one that queues a change for another server,
     * or writes it later: the response then holds no balance, and the change
     * that finally lands would go unannounced. Such a provider answers
     * {@code true} and fires the event where each change really lands, once per
     * change across the network; the library then only drops its cached balance.
     *
     * @return whether the library must leave the event to the provider
     * @since 1.183.0
     */
    default boolean announcesChanges() {
        return false;
    }

    /**
     * Adds to a balance, carrying why.
     *
     * <p>A provider that keeps a ledger overrides this; every other one gets
     * the plain call. The library always calls this form.
     *
     * @since 1.150.0
     */
    default @NotNull EconomyResponse deposit(@NotNull UUID player, @NotNull BigDecimal amount,
                                             @NotNull Transaction transaction) {
        return deposit(player, amount);
    }

    /**
     * Removes from a balance, carrying why.
     *
     * @since 1.150.0
     */
    default @NotNull EconomyResponse withdraw(@NotNull UUID player, @NotNull BigDecimal amount,
                                              @NotNull Transaction transaction) {
        return withdraw(player, amount);
    }

    /**
     * Removes from a balance wherever it can be done, carrying why.
     *
     * <p>The default is {@link #withdraw(UUID, BigDecimal, Transaction)},
     * already complete. A currency that lives on the player (items,
     * experience) runs it on the player's thread instead, so a caller on a
     * database callback can still charge it.
     *
     * @since 1.353.0
     */
    default @NotNull CompletableFuture<EconomyResponse> withdrawLater(@NotNull UUID player, @NotNull BigDecimal amount,
                                                                      @NotNull Transaction transaction) {
        return CompletableFuture.completedFuture(withdraw(player, amount, transaction));
    }

    /**
     * Adds to a balance exactly once per receipt, across every server sharing the database.
     *
     * <p>A provider that can make the change and remember its receipt in one
     * commit overrides this. The default refuses, with nothing moved: a
     * currency that cannot promise "once" must not pretend to.
     *
     * @param receipt a permanent id for this change, never reused for another one
     * @return {@link EconomyResponse#isAlreadyApplied() already applied} on a
     *         repeat; completes exceptionally only when the outcome is unknown,
     *         and asking again with the same receipt is then safe
     * @since 1.801.0
     */
    default @NotNull CompletableFuture<EconomyResponse> depositOnce(@NotNull UUID player, @NotNull BigDecimal amount,
                                                                    @NotNull Transaction transaction,
                                                                    @NotNull String receipt) {
        return CompletableFuture.completedFuture(EconomyResponse.failure(Economy.NO_RECEIPTS));
    }

    /**
     * Removes from a balance exactly once per receipt; see {@link #depositOnce}.
     *
     * @since 1.801.0
     */
    default @NotNull CompletableFuture<EconomyResponse> withdrawOnce(@NotNull UUID player, @NotNull BigDecimal amount,
                                                                     @NotNull Transaction transaction,
                                                                     @NotNull String receipt) {
        return CompletableFuture.completedFuture(EconomyResponse.failure(Economy.NO_RECEIPTS));
    }

    /**
     * Sets a balance, carrying why.
     *
     * @since 1.150.0
     */
    default @NotNull EconomyResponse set(@NotNull UUID player, @NotNull BigDecimal amount,
                                         @NotNull Transaction transaction) {
        return set(player, amount);
    }

    /**
     * The name of one unit of this currency, such as {@code "dollar"} or
     * {@code "point"}.
     *
     * @param plural {@code true} for the plural form
     * @return the unit name
     */
    @NotNull String currencyName(boolean plural);

    /**
     * The symbol shown with an amount, such as {@code "$"} or {@code "★"}.
     *
     * @return the symbol
     */
    @NotNull String symbol();
}
