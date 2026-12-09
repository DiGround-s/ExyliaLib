package net.exylia.lib.economy.internal;

import net.exylia.lib.FakeServer;
import net.exylia.lib.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import su.nightexpress.excellenteconomy.api.ExcellentEconomyAPI;
import su.nightexpress.excellenteconomy.api.currency.ExcellentCurrency;
import su.nightexpress.excellenteconomy.api.currency.operation.NotificationTarget;
import su.nightexpress.excellenteconomy.api.currency.operation.OperationContext;
import su.nightexpress.excellenteconomy.api.currency.operation.OperationResult;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ExcellentEconomy's currencies reached by reflection, against a stand-in of its API. */
class ExcellentEconomyCurrencyTest {

    private final UUID player = UUID.randomUUID();
    private final Fake fake = new Fake();

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
        Bukkit.getServicesManager().register(ExcellentEconomyAPI.class, fake,
                FakeServer.newPlugin("ExcellentEconomy"), ServicePriority.Normal);
    }

    @AfterEach
    void tearDown() {
        FakeServer.reset();
    }

    private ExcellentEconomyCurrency currency(String id) {
        return ExcellentEconomyCurrency.tryCreateAll().stream()
                .filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("every currency is found under its own id, with a plain name")
    void findsEveryCurrency() {
        List<ExcellentEconomyCurrency> all = ExcellentEconomyCurrency.tryCreateAll();
        assertEquals(List.of("sweetz", "gems"), all.stream().map(ExcellentEconomyCurrency::id).toList());
        assertEquals("Sweetz", all.get(0).currencyName(false));
        assertTrue(all.get(0).isAvailable());
    }

    @Test
    @DisplayName("money paid to an offline player lands in that currency, silently for the player")
    void depositsOffline() {
        EconomyResponse paid = currency("sweetz").deposit(player, new BigDecimal("100"));
        assertTrue(paid.isSuccess(), paid.message());
        assertEquals(0, new BigDecimal("100").compareTo(currency("sweetz").balance(player)));
        assertEquals(0, BigDecimal.ZERO.compareTo(currency("gems").balance(player)));
        assertEquals("ExyliaLib", fake.lastContext.executor);
        assertTrue(fake.lastContext.silenced.contains(NotificationTarget.USER));
        assertFalse(fake.lastContext.silenced.contains(NotificationTarget.FILE_LOGGER));
    }

    @Test
    @DisplayName("a withdrawal beyond the balance is refused, and a whole-number currency takes no fraction")
    void refusesWhatItCannotDo() {
        currency("gems").deposit(player, new BigDecimal("5"));
        assertFalse(currency("gems").withdraw(player, new BigDecimal("6")).isSuccess());
        assertFalse(currency("gems").deposit(player, new BigDecimal("1.5")).isSuccess());
        assertTrue(currency("gems").withdraw(player, new BigDecimal("5")).isSuccess());
        assertEquals(0, BigDecimal.ZERO.compareTo(currency("gems").balance(player)));
    }

    @Test
    @DisplayName("the primary currency serves Vault only while ExcellentEconomy is Vault's economy")
    void servesVaultOnlyWhenItIs() {
        assertFalse(currency("sweetz").servesVault());
        assertFalse(currency("gems").servesVault());
    }

    @Test
    @DisplayName("without the plugin there is nothing to register")
    void absentIsEmpty() {
        FakeServer.reset();
        assertTrue(ExcellentEconomyCurrency.tryCreateAll().isEmpty());
    }

    /** A two-currency ExcellentEconomy: sweetz (primary, decimal) and gems (whole numbers). */
    static final class Fake implements ExcellentEconomyAPI {
        final Map<String, ExcellentCurrency> currencies = new java.util.LinkedHashMap<>();
        final Map<String, Double> balances = new HashMap<>();
        OperationContext lastContext;

        Fake() {
            currencies.put("sweetz", currency("sweetz", "<gradient:#ff0:#f0f>Sweetz</gradient>", true, false));
            currencies.put("gems", currency("gems", "Gems", false, true));
        }

        private static ExcellentCurrency currency(String id, String name, boolean primary, boolean integer) {
            return new ExcellentCurrency() {
                public String getId() { return id; }
                public String getName() { return name; }
                public String getSymbol() { return "$"; }
                public boolean isPrimary() { return primary; }
                public boolean isInteger() { return integer; }
            };
        }

        private CompletableFuture<OperationResult> change(UUID who, String id, double to, OperationContext context) {
            lastContext = context;
            balances.put(who + id, to);
            return CompletableFuture.completedFuture(OperationResult.SUCCESS);
        }

        private double of(UUID who, String id) { return balances.getOrDefault(who + id, 0.0); }

        public boolean hasCurrency(String id) { return currencies.containsKey(id); }
        public Set<ExcellentCurrency> getCurrencies() { return new LinkedHashSet<>(currencies.values()); }
        public ExcellentCurrency getCurrency(String id) { return currencies.get(id); }
        public CompletableFuture<Double> getBalanceAsync(UUID p, String c) { return CompletableFuture.completedFuture(of(p, c)); }
        public double getBalance(Player p, String c) { return of(p.getUniqueId(), c); }
        public CompletableFuture<OperationResult> depositAsync(UUID p, String c, double a, OperationContext x) { return change(p, c, of(p, c) + a, x); }
        public boolean deposit(Player p, String c, double a, OperationContext x) { return depositAsync(p.getUniqueId(), c, a, x).join().success(); }
        public CompletableFuture<OperationResult> withdrawAsync(UUID p, String c, double a, OperationContext x) { return change(p, c, of(p, c) - a, x); }
        public boolean withdraw(Player p, String c, double a, OperationContext x) { return withdrawAsync(p.getUniqueId(), c, a, x).join().success(); }
        public CompletableFuture<OperationResult> setBalanceAsync(UUID p, String c, double a, OperationContext x) { return change(p, c, a, x); }
        public boolean setBalance(Player p, String c, double a, OperationContext x) { return setBalanceAsync(p.getUniqueId(), c, a, x).join().success(); }
    }
}
