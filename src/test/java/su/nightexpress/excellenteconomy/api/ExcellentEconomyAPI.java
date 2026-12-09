package su.nightexpress.excellenteconomy.api;

import org.bukkit.entity.Player;
import su.nightexpress.excellenteconomy.api.currency.ExcellentCurrency;
import su.nightexpress.excellenteconomy.api.currency.operation.OperationContext;
import su.nightexpress.excellenteconomy.api.currency.operation.OperationResult;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** The slice of ExcellentEconomy 2.8.0's API the library reflects on, signatures as shipped. */
public interface ExcellentEconomyAPI {
    boolean hasCurrency(String id);
    Set<ExcellentCurrency> getCurrencies();
    ExcellentCurrency getCurrency(String id);
    CompletableFuture<Double> getBalanceAsync(UUID player, String currency);
    double getBalance(Player player, String currency);
    CompletableFuture<OperationResult> depositAsync(UUID player, String currency, double amount, OperationContext context);
    boolean deposit(Player player, String currency, double amount, OperationContext context);
    CompletableFuture<OperationResult> withdrawAsync(UUID player, String currency, double amount, OperationContext context);
    boolean withdraw(Player player, String currency, double amount, OperationContext context);
    CompletableFuture<OperationResult> setBalanceAsync(UUID player, String currency, double amount, OperationContext context);
    boolean setBalance(Player player, String currency, double amount, OperationContext context);
}
