package net.exylia.lib.economy;

import net.exylia.lib.database.Databases;
import net.exylia.lib.database.Repository;
import net.exylia.lib.economy.internal.StoredBalance;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A currency a plugin owns and the library keeps: tokens, gems, cash.
 *
 * <pre>{@code
 * StoredCurrency tokens = StoredCurrency.of(plugin, "tokens")
 *         .names("Token", "Tokens").symbol("⛁")
 *         .scope(NetworkGroups.scope(plugin, settings.tokensScope()))
 *         .register();
 * Economy.of("tokens").deposit(player.getUniqueId(), BigDecimal.TEN);
 * }</pre>
 *
 * <p>Balances live in the owning plugin's database ({@code exylia_stored_balances}, one row per
 * player and currency) and in memory for the players on this server, loaded before they join.
 * Every change is one atomic increment in the database, so a deposit to an offline player and a
 * purchase on another server of the same scope never overwrite each other. Amounts are kept in
 * whole steps of {@link Builder#decimals(int)} (none by default: whole tokens).
 *
 * <p>An offline player's balance answers zero on the synchronous calls and its real value on
 * {@link #balanceLater}; deposits to them land at once, and withdrawals go through
 * {@link #withdrawLater}, which checks the stored value before taking it.
 *
 * @since 1.748.0
 */
public final class StoredCurrency implements CurrencyProvider {

    private final Plugin plugin;
    private final String id;
    private final String singular;
    private final String plural;
    private final String symbol;
    private final String display;
    private final int decimals;
    private final int order;
    private final Repository<StoredBalance> rows;
    private final Map<UUID, Long> loaded = new ConcurrentHashMap<>();
    private final Listener listener = new Watch();

    private StoredCurrency(Builder builder) {
        this.plugin = builder.plugin;
        this.id = builder.id;
        this.singular = builder.singular;
        this.plural = builder.plural;
        this.symbol = builder.symbol;
        this.display = builder.display == null ? builder.plural : builder.display;
        this.decimals = builder.decimals;
        this.order = builder.order;
        this.rows = Databases.of(plugin).repository(StoredBalance.class, builder.scope);
    }

    /**
     * Starts describing a stored currency.
     *
     * @param plugin the plugin whose database keeps it, and whose disable unregisters it
     * @param id     the currency id, as {@code Economy.of(id)} names it
     * @return the builder
     */
    public static @NotNull Builder of(@NotNull Plugin plugin, @NotNull String id) {
        return new Builder(plugin, id);
    }

    @Override
    public @NotNull String id() {
        return id;
    }

    @Override
    public @NotNull String displayName() {
        return display;
    }

    @Override
    public boolean isAvailable() {
        return plugin.isEnabled();
    }

    @Override
    public @NotNull CurrencyKind kind() {
        return CurrencyKind.STORED;
    }

    @Override
    public int order() {
        return order;
    }

    @Override
    public @NotNull String currencyName(boolean plural) {
        return plural ? this.plural : singular;
    }

    @Override
    public @NotNull String symbol() {
        return symbol;
    }

    /** Whether this server holds the player's balance in memory. */
    public boolean isLoaded(@NotNull UUID player) {
        return loaded.containsKey(player);
    }

    @Override
    public @NotNull BigDecimal balance(@NotNull UUID player) {
        Long units = loaded.get(player);
        return units == null ? BigDecimal.ZERO : amount(units);
    }

    @Override
    public @NotNull CompletableFuture<BigDecimal> balanceLater(@NotNull UUID player) {
        Long units = loaded.get(player);
        if (units != null) return CompletableFuture.completedFuture(amount(units));
        return rows.findFresh(StoredBalance.id(id, player))
                .thenApply(row -> row.map(found -> amount(found.units())).orElse(BigDecimal.ZERO));
    }

    @Override
    public @NotNull EconomyResponse deposit(@NotNull UUID player, @NotNull BigDecimal amount) {
        long units = units(amount);
        if (units <= 0) return EconomyResponse.invalidAmount();
        Long after = loaded.computeIfPresent(player, (who, now) -> Math.addExact(now, units));
        rows.increment(new StoredBalance(StoredBalance.id(id, player), player, id, units), "units");
        return EconomyResponse.success(amount(units), after == null ? BigDecimal.ZERO : amount(after));
    }

    @Override
    public @NotNull EconomyResponse withdraw(@NotNull UUID player, @NotNull BigDecimal amount) {
        long units = units(amount);
        if (units <= 0) return EconomyResponse.invalidAmount();
        if (!loaded.containsKey(player)) return EconomyResponse.failure("The player's balance is not loaded on this server");
        boolean[] taken = {false};
        long[] balance = {0L};
        Long present = loaded.computeIfPresent(player, (who, now) -> {
            taken[0] = now >= units;
            balance[0] = taken[0] ? now - units : now;
            return balance[0];
        });
        if (present == null) return EconomyResponse.failure("The player's balance is not loaded on this server");
        if (!taken[0]) return EconomyResponse.insufficientFunds(amount(units), amount(balance[0]));
        rows.increment(new StoredBalance(StoredBalance.id(id, player), player, id, -units), "units");
        return EconomyResponse.success(amount(units), amount(balance[0]));
    }

    @Override
    public @NotNull CompletableFuture<EconomyResponse> withdrawLater(@NotNull UUID player, @NotNull BigDecimal amount,
                                                                     @NotNull Transaction transaction) {
        if (loaded.containsKey(player)) return CompletableFuture.completedFuture(withdraw(player, amount, transaction));
        long units = units(amount);
        if (units <= 0) return CompletableFuture.completedFuture(EconomyResponse.invalidAmount());
        String key = StoredBalance.id(id, player);
        return rows.findFresh(key).thenCompose(row -> {
            long now = row.map(StoredBalance::units).orElse(0L);
            if (now < units) return CompletableFuture.completedFuture(EconomyResponse.insufficientFunds(amount(units), amount(now)));
            return rows.updateIf(new StoredBalance(key, player, id, now - units), "units", now)
                    .thenCompose(won -> won
                            ? CompletableFuture.completedFuture(EconomyResponse.success(amount(units), amount(now - units)))
                            : withdrawLater(player, amount, transaction));
        });
    }

    @Override
    public @NotNull EconomyResponse set(@NotNull UUID player, @NotNull BigDecimal amount) {
        long units = units(amount);
        if (units < 0) return EconomyResponse.invalidAmount();
        if (!loaded.containsKey(player)) {
            rows.save(new StoredBalance(StoredBalance.id(id, player), player, id, units));
            return EconomyResponse.success(amount, amount);
        }
        Long before = loaded.put(player, units);
        long change = units - (before == null ? 0 : before);
        if (change != 0) rows.increment(new StoredBalance(StoredBalance.id(id, player), player, id, change), "units");
        return EconomyResponse.success(amount, amount);
    }

    /**
     * The players with the most of this currency, read from the database.
     *
     * @param limit how many
     * @return each player and balance, highest first
     */
    public @NotNull CompletableFuture<List<Map.Entry<UUID, BigDecimal>>> top(int limit) {
        return rows.where("currency", id).orderByDescending("units").limit(Math.max(1, limit)).find()
                .thenApply(list -> list.stream()
                        .map(row -> Map.entry(row.player(), amount(row.units())))
                        .toList());
    }

    /**
     * Every balance of this currency back to zero, in the database and in memory: a season rollover.
     *
     * @return completes when the rows are gone
     */
    public @NotNull CompletableFuture<Void> clear() {
        loaded.replaceAll((player, units) -> 0L);
        return rows.where("currency", id).delete().thenApply(ignored -> null);
    }

    /** Loads a player's balance into memory; done before every join, and for players already online at register. */
    public @NotNull CompletableFuture<BigDecimal> load(@NotNull UUID player) {
        return rows.findFresh(StoredBalance.id(id, player)).thenApply(row -> {
            long units = row.map(StoredBalance::units).orElse(0L);
            loaded.put(player, units);
            return amount(units);
        });
    }

    private BigDecimal amount(long units) {
        return BigDecimal.valueOf(units, decimals);
    }

    private long units(BigDecimal amount) {
        return amount.setScale(decimals, RoundingMode.DOWN).unscaledValue().longValueExact();
    }

    private StoredCurrency start() {
        Economy.register(this);
        Bukkit.getPluginManager().registerEvents(listener, plugin);
        for (Player online : Bukkit.getOnlinePlayers()) load(online.getUniqueId());
        return this;
    }

    private final class Watch implements Listener {

        @EventHandler(priority = EventPriority.MONITOR)
        public void onPreLogin(AsyncPlayerPreLoginEvent event) {
            if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
            // Already on a login thread: waiting here costs nobody a tick.
            load(event.getUniqueId()).join();
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onQuit(PlayerQuitEvent event) {
            loaded.remove(event.getPlayer().getUniqueId());
        }

        @EventHandler
        public void onDisable(PluginDisableEvent event) {
            if (event.getPlugin() != plugin) return;
            HandlerList.unregisterAll(this);
            Economy.unregister(id);
            loaded.clear();
        }
    }

    /** What a stored currency is called, how it is scoped and how fine its steps are. */
    public static final class Builder {

        private final Plugin plugin;
        private final String id;
        private String singular;
        private String plural;
        private String symbol = "";
        private @Nullable String display;
        private @Nullable String scope;
        private int decimals;
        private int order = Integer.MAX_VALUE;

        private Builder(Plugin plugin, String id) {
            this.plugin = plugin;
            this.id = id;
            this.singular = id;
            this.plural = id;
        }

        /** The names a count reads with: {@code 1 Token}, {@code 5 Tokens}. */
        public @NotNull Builder names(@NotNull String singular, @NotNull String plural) {
            this.singular = singular;
            this.plural = plural;
            return this;
        }

        public @NotNull Builder symbol(@NotNull String symbol) {
            this.symbol = symbol;
            return this;
        }

        /** The name currency lists show; the plural name when not set. */
        public @NotNull Builder displayName(@NotNull String display) {
            this.display = display;
            return this;
        }

        /**
         * Which servers share these balances: a scope from {@code NetworkGroups.scope}, or blank for
         * every server on the plugin's database.
         */
        public @NotNull Builder scope(@Nullable String scope) {
            this.scope = scope;
            return this;
        }

        /** Digits after the point an amount keeps; 0 (whole units) by default, at most 6. */
        public @NotNull Builder decimals(int decimals) {
            if (decimals < 0 || decimals > 6) throw new IllegalArgumentException("decimals must be 0 to 6");
            this.decimals = decimals;
            return this;
        }

        /** Where it sits in currency lists; lower first. */
        public @NotNull Builder order(int order) {
            this.order = order;
            return this;
        }

        /** Registers the currency with {@link Economy} and starts keeping balances; unregistered on the plugin's disable. */
        public @NotNull StoredCurrency register() {
            return new StoredCurrency(this).start();
        }
    }

    /** For tests: the balance in memory, if loaded. */
    @NotNull Optional<BigDecimal> cached(@NotNull UUID player) {
        return Optional.ofNullable(loaded.get(player)).map(this::amount);
    }
}
