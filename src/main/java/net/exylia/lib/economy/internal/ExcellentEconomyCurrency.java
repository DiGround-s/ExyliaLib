package net.exylia.lib.economy.internal;

import net.exylia.lib.economy.CurrencyProvider;
import net.exylia.lib.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * One ExcellentEconomy (formerly CoinsEngine) currency, reached through pure reflection.
 *
 * <p>ExcellentEconomy keeps several currencies, and Vault only ever sees one of them, so a
 * server paying a reward in its second currency had no way to do it. Every currency is
 * registered here under its own id ({@code sweetz}, {@code gems}), so a price, a reward or a
 * top can name it. The one ExcellentEconomy hands to Vault {@linkplain #servesVault() serves
 * Vault}, which makes {@code vault} and its id the same money.
 *
 * <p>Not a compile dependency, for the reason Vault and PlayerPoints are not: the API is found
 * in Bukkit's services by class name, and every handle comes from the API's own interface, so
 * nothing here loads a class of the plugin's on a server without it. The API sits under
 * {@code su.nightexpress.excellenteconomy.api} since CoinsEngine 2.7.0, and the plugin is
 * named ExcellentEconomy since 2.8.0.
 *
 * <p>Balances of online players are the plugin's cached ones and answer at once. An offline
 * player is read and written through its async calls, waited on for {@link #WAIT_SECONDS} at
 * most: there is no synchronous call for them.
 *
 * @since 1.727.0
 */
public final class ExcellentEconomyCurrency implements CurrencyProvider {

    static final String API_CLASS = "su.nightexpress.excellenteconomy.api.ExcellentEconomyAPI";
    private static final String VAULT_ECONOMY = "net.milkbowl.vault.economy.Economy";
    private static final long WAIT_SECONDS = 3;

    /** The plugin's API and the handles every currency shares, resolved once. */
    private record Api(Object api, Plugin plugin, Object context,
                       Method getCurrencies, Method hasCurrency, Method getCurrency,
                       Method balance, Method balanceAsync,
                       Method deposit, Method depositAsync,
                       Method withdraw, Method withdrawAsync,
                       Method set, Method setAsync,
                       Method success, Method isPrimary, Method isInteger) {
    }

    private final Api api;
    private final String id;
    private final String name;
    private final String symbol;

    private ExcellentEconomyCurrency(Api api, String id, String name, String symbol) {
        this.api = api;
        this.id = id;
        this.name = name;
        this.symbol = symbol;
    }

    /**
     * One provider per currency the plugin holds now, or none when it is absent or its API
     * cannot be reached.
     *
     * @return the providers, never {@code null}
     */
    public static @NotNull List<ExcellentEconomyCurrency> tryCreateAll() {
        RegisteredServiceProvider<?> registration = registration(API_CLASS);
        if (registration == null || !registration.getPlugin().isEnabled()) {
            return List.of();
        }
        try {
            Api api = resolve(registration);
            List<ExcellentEconomyCurrency> found = new ArrayList<>();
            Method getId = null, getName = null, getSymbol = null;
            for (Object currency : (Collection<?>) api.getCurrencies().invoke(api.api())) {
                if (getId == null) {
                    Class<?> type = api.getCurrency().getReturnType();
                    getId = type.getMethod("getId");
                    getName = type.getMethod("getName");
                    getSymbol = type.getMethod("getSymbol");
                }
                String currencyId = (String) getId.invoke(currency);
                if (currencyId == null || currencyId.isBlank()) continue;
                found.add(new ExcellentEconomyCurrency(api, currencyId,
                        plain((String) getName.invoke(currency), currencyId),
                        plain((String) getSymbol.invoke(currency), "")));
            }
            return found;
        } catch (Throwable e) {
            Logger.getLogger("ExyliaLib").warning(
                    "ExcellentEconomy is installed but its API could not be reached: " + describe(e));
            return List.of();
        }
    }

    private static Api resolve(RegisteredServiceProvider<?> registration) throws ReflectiveOperationException {
        Class<?> type = registration.getService();
        Object api = registration.getProvider();
        Class<?> currency = type.getMethod("getCurrency", String.class).getReturnType();
        Method deposit = null;
        for (Method method : type.getMethods()) {
            Class<?>[] params = method.getParameterTypes();
            if (method.getName().equals("deposit") && params.length == 4
                    && params[0] == Player.class && params[1] == String.class) {
                deposit = method;
            }
        }
        if (deposit == null) throw new NoSuchMethodException("deposit(Player, String, double, OperationContext)");
        Class<?> contextType = deposit.getParameterTypes()[3];
        ClassLoader loader = contextType.getClassLoader();
        String operations = contextType.getPackageName();
        Class<?> targetType = loader.loadClass(operations + ".NotificationTarget");
        // Silent to the player and the console: the plugin paying says what it paid. The
        // plugin's own transaction file still records it.
        Object targets = java.lang.reflect.Array.newInstance(targetType, 3);
        java.lang.reflect.Array.set(targets, 0, enumConstant(targetType, "USER"));
        java.lang.reflect.Array.set(targets, 1, enumConstant(targetType, "EXECUTOR"));
        java.lang.reflect.Array.set(targets, 2, enumConstant(targetType, "CONSOLE_LOGGER"));
        Object context = contextType.getMethod("custom", String.class).invoke(null, "ExyliaLib");
        context = contextType.getMethod("silentFor", targets.getClass()).invoke(context, targets);
        Class<?> resultType = loader.loadClass(operations + ".OperationResult");
        return new Api(api, registration.getPlugin(), context,
                type.getMethod("getCurrencies"),
                type.getMethod("hasCurrency", String.class),
                type.getMethod("getCurrency", String.class),
                type.getMethod("getBalance", Player.class, String.class),
                type.getMethod("getBalanceAsync", UUID.class, String.class),
                deposit, type.getMethod("depositAsync", UUID.class, String.class, double.class, contextType),
                type.getMethod("withdraw", Player.class, String.class, double.class, contextType),
                type.getMethod("withdrawAsync", UUID.class, String.class, double.class, contextType),
                type.getMethod("setBalance", Player.class, String.class, double.class, contextType),
                type.getMethod("setBalanceAsync", UUID.class, String.class, double.class, contextType),
                resultType.getMethod("success"),
                currency.getMethod("isPrimary"),
                currency.getMethod("isInteger"));
    }

    @Override
    public @NotNull String id() {
        return id;
    }

    @Override
    public @NotNull String displayName() {
        return "ExcellentEconomy (" + name + ")";
    }

    @Override
    public boolean isAvailable() {
        try {
            return api.plugin().isEnabled() && (Boolean) api.hasCurrency().invoke(api.api(), id);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    @Override
    public @NotNull BigDecimal balance(@NotNull UUID player) {
        try {
            Player online = Bukkit.getPlayer(player);
            double balance = online != null
                    ? (Double) api.balance().invoke(api.api(), online, id)
                    : await(api.balanceAsync().invoke(api.api(), player, id), Double.class);
            return BigDecimal.valueOf(balance);
        } catch (Exception e) {
            // Zero fails closed: it blocks a purchase, it never lets one through on invented funds.
            return BigDecimal.ZERO;
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public @NotNull CompletableFuture<BigDecimal> balanceLater(@NotNull UUID player) {
        if (Bukkit.getPlayer(player) != null) return CompletableFuture.completedFuture(balance(player));
        try {
            return ((CompletableFuture<Double>) api.balanceAsync().invoke(api.api(), player, id))
                    .thenApply(BigDecimal::valueOf)
                    .exceptionally(failure -> BigDecimal.ZERO);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return CompletableFuture.completedFuture(BigDecimal.ZERO);
        }
    }

    @Override
    public @NotNull EconomyResponse deposit(@NotNull UUID player, @NotNull BigDecimal amount) {
        if (amount.signum() <= 0 || !representable(amount)) return EconomyResponse.invalidAmount();
        return operate("deposit", api.deposit(), api.depositAsync(), player, amount);
    }

    @Override
    public @NotNull EconomyResponse withdraw(@NotNull UUID player, @NotNull BigDecimal amount) {
        if (amount.signum() <= 0 || !representable(amount)) return EconomyResponse.invalidAmount();
        // Checked here, at the mutation, so a balance never goes below zero through the library.
        BigDecimal current = balance(player);
        if (current.compareTo(amount) < 0) return EconomyResponse.insufficientFunds(amount, current);
        return operate("withdrawal", api.withdraw(), api.withdrawAsync(), player, amount);
    }

    @Override
    public @NotNull EconomyResponse set(@NotNull UUID player, @NotNull BigDecimal amount) {
        if (amount.signum() < 0 || !representable(amount)) return EconomyResponse.invalidAmount();
        return operate("set", api.set(), api.setAsync(), player, amount);
    }

    private EconomyResponse operate(String what, Method online, Method offline,
                                    UUID player, BigDecimal amount) {
        try {
            Player present = Bukkit.getPlayer(player);
            boolean ok;
            if (present != null) {
                ok = (Boolean) online.invoke(api.api(), present, id, amount.doubleValue(), api.context());
            } else {
                Object result = await(offline.invoke(api.api(), player, id, amount.doubleValue(), api.context()), Object.class);
                ok = (Boolean) api.success().invoke(result);
            }
            return ok
                    ? EconomyResponse.success(amount, balance(player))
                    : EconomyResponse.failure("ExcellentEconomy refused the " + what + " in " + id);
        } catch (Exception e) {
            return EconomyResponse.failure("ExcellentEconomy " + what + " in " + id + " failed: " + describe(e));
        }
    }

    @Override
    public boolean servesVault() {
        try {
            Object currency = api.getCurrency().invoke(api.api(), id);
            if (currency == null || !(Boolean) api.isPrimary().invoke(currency)) return false;
            RegisteredServiceProvider<?> vault = registration(VAULT_ECONOMY);
            return vault != null && vault.getPlugin() == api.plugin();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    @Override
    public @NotNull String currencyName(boolean plural) {
        return name;
    }

    @Override
    public @NotNull String symbol() {
        return symbol;
    }

    /** Whether the currency can hold this amount: a whole-number currency takes no fraction. */
    private boolean representable(BigDecimal amount) {
        try {
            Object currency = api.getCurrency().invoke(api.api(), id);
            if (currency == null) return false;
            if (!(Boolean) api.isInteger().invoke(currency)) return true;
            amount.setScale(0, RoundingMode.UNNECESSARY);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    // ponytail: blocks the caller up to WAIT_SECONDS for an offline player, the plugin has no sync call for them
    private static <T> T await(Object future, Class<T> type) throws Exception {
        return type.cast(((CompletableFuture<?>) future).get(WAIT_SECONDS, TimeUnit.SECONDS));
    }

    private static @Nullable RegisteredServiceProvider<?> registration(String serviceClass) {
        for (Class<?> known : Bukkit.getServicesManager().getKnownServices()) {
            if (known.getName().equals(serviceClass)) {
                return Bukkit.getServicesManager().getRegistration(known);
            }
        }
        return null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object enumConstant(Class<?> type, String name) {
        return Enum.valueOf((Class) type, name);
    }

    /** A name as the plugin writes it can carry colour tags; a currency name here is plain text. */
    private static String plain(@Nullable String text, String fallback) {
        if (text == null) return fallback;
        String stripped = text.replaceAll("<[^>]*>", "").replaceAll("[&§][0-9a-fk-orA-FK-OR]", "").trim();
        return stripped.isEmpty() ? fallback : stripped;
    }

    private static String describe(Throwable e) {
        Throwable cause = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
        String message = cause.getMessage();
        return message != null ? message : cause.getClass().getSimpleName();
    }
}
