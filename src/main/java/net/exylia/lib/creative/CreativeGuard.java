package net.exylia.lib.creative;

import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Container;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.SuspiciousStewMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * Keeps hand-crafted items out of creative play: a creative client may put any
 * item it likes in its inventory, with any data, and a spawn egg that summons
 * a thousand armour stands or a chest holding a book that crashes whoever
 * opens it is one packet away. Plot worlds, build contests and creative
 * minigames take the item the player picked and drop what the client added.
 *
 * <pre>{@code
 * CreativeGuard.watch(plugin, player -> plots.isPlotWorld(player.getWorld()) && !player.hasPermission("x.bypass"));
 * }</pre>
 *
 * <p>An item is reset to its plain type, keeping its amount, when it carries
 * data a creative inventory never gives on its own ({@link #STRIPPED}), or
 * goes past one of the {@link Limits}: its size, how deep items nest inside
 * it, enchantment levels, potion effects, firework flight and explosions, and
 * click events in its text. Items inside bundles, containers and crossbows are
 * held to the same limits. Stacks are clamped to the item's own stack size.
 * Everything else passes untouched: names, lore, dyes, banners and trims a
 * player set up in game.
 *
 * @since 1.746.0
 */
public final class CreativeGuard {

    /**
     * Bytes an item may take when serialised; past this it is reset.
     *
     * @deprecated measured compressed, so repetitive data slipped through;
     * the guard now measures {@link Limits#maxSize()} uncompressed.
     */
    @Deprecated
    public static final int MAX_BYTES = 8192;

    /**
     * Item data that is reset on sight: entities and block entities carried by
     * an item, bees in a hive, attribute changes, and food or consumable data
     * that can apply effects or hand back another item.
     */
    public static final Set<String> STRIPPED = Set.of("entity_data", "block_entity_data", "attribute_modifiers",
            "bees", "food", "consumable", "use_remainder", "death_protection");

    /**
     * What an item may carry. Start from {@link #DEFAULT} and change what the
     * game needs: {@code Limits.DEFAULT.withMaxEnchantLevel(10)}.
     *
     * @param maxSize            characters the item's data may take, uncompressed (its component text)
     * @param maxDepth           how deep items may nest (an item in a bundle is 1, a bundle in it 2)
     * @param maxEnchantLevel    highest enchantment level; 0 means each enchantment's own maximum
     * @param maxEffectAmplifier highest custom potion or stew effect amplifier (0 is level I)
     * @param maxEffectTicks     longest custom effect, in ticks; infinite effects never pass
     * @param maxFlight          highest firework flight duration
     * @param maxExplosions      most explosions on one firework rocket
     * @param clickEvents        whether names, lore and book pages may carry click events
     * @param blocked            items refused from the creative inventory and when placed, unless the
     *                           player has {@code blockedPermission + <material>} (since 1.784.0)
     * @param blockedPermission  the permission prefix that allows a blocked item, such as
     *                           {@code exyliaplots.safety.item.}; {@code null} allows none (since 1.784.0)
     * @since 1.783.0
     */
    public record Limits(int maxSize, int maxDepth, int maxEnchantLevel, int maxEffectAmplifier,
                         int maxEffectTicks, int maxFlight, int maxExplosions, boolean clickEvents,
                         @NotNull Set<Material> blocked, @Nullable String blockedPermission) {

        /** The items no survival player can hold: command blocks, structure and jigsaw blocks, barriers, light and the debug stick. */
        public static final Set<Material> BLOCKED = blockedDefaults();

        /** The permission prefix {@link #DEFAULT} uses: {@code exylialib.creative.item.<material>}. */
        public static final String BLOCKED_PERMISSION = "exylialib.creative.item.";

        public Limits {
            blocked = Set.copyOf(blocked);
        }

        /** The limits before blocked items existed: blocks {@link #BLOCKED} under {@link #BLOCKED_PERMISSION}. */
        public Limits(int maxSize, int maxDepth, int maxEnchantLevel, int maxEffectAmplifier,
                      int maxEffectTicks, int maxFlight, int maxExplosions, boolean clickEvents) {
            this(maxSize, maxDepth, maxEnchantLevel, maxEffectAmplifier, maxEffectTicks, maxFlight, maxExplosions,
                    clickEvents, BLOCKED, BLOCKED_PERMISSION);
        }

        /**
         * What survival could make: 16 KB of data, items nested 4 deep, each
         * enchantment's own maximum, effects up to level II and 8 minutes,
         * flight 3 with 7 explosions, no click events.
         */
        public static final Limits DEFAULT = new Limits(16384, 4, 0, 1, 9600, 3, 7, false, BLOCKED, BLOCKED_PERMISSION);

        public Limits withMaxSize(int value) { return new Limits(value, maxDepth, maxEnchantLevel, maxEffectAmplifier, maxEffectTicks, maxFlight, maxExplosions, clickEvents, blocked, blockedPermission); }
        public Limits withMaxDepth(int value) { return new Limits(maxSize, value, maxEnchantLevel, maxEffectAmplifier, maxEffectTicks, maxFlight, maxExplosions, clickEvents, blocked, blockedPermission); }
        public Limits withMaxEnchantLevel(int value) { return new Limits(maxSize, maxDepth, value, maxEffectAmplifier, maxEffectTicks, maxFlight, maxExplosions, clickEvents, blocked, blockedPermission); }
        public Limits withMaxEffectAmplifier(int value) { return new Limits(maxSize, maxDepth, maxEnchantLevel, value, maxEffectTicks, maxFlight, maxExplosions, clickEvents, blocked, blockedPermission); }
        public Limits withMaxEffectTicks(int value) { return new Limits(maxSize, maxDepth, maxEnchantLevel, maxEffectAmplifier, value, maxFlight, maxExplosions, clickEvents, blocked, blockedPermission); }
        public Limits withMaxFlight(int value) { return new Limits(maxSize, maxDepth, maxEnchantLevel, maxEffectAmplifier, maxEffectTicks, value, maxExplosions, clickEvents, blocked, blockedPermission); }
        public Limits withMaxExplosions(int value) { return new Limits(maxSize, maxDepth, maxEnchantLevel, maxEffectAmplifier, maxEffectTicks, maxFlight, value, clickEvents, blocked, blockedPermission); }
        public Limits withClickEvents(boolean value) { return new Limits(maxSize, maxDepth, maxEnchantLevel, maxEffectAmplifier, maxEffectTicks, maxFlight, maxExplosions, value, blocked, blockedPermission); }

        /** The same limits refusing these items instead. @since 1.784.0 */
        public Limits withBlocked(@NotNull Set<Material> value) { return new Limits(maxSize, maxDepth, maxEnchantLevel, maxEffectAmplifier, maxEffectTicks, maxFlight, maxExplosions, clickEvents, value, blockedPermission); }
        /** The same limits allowing a blocked item under this permission prefix ({@code null}: never). @since 1.784.0 */
        public Limits withBlockedPermission(@Nullable String value) { return new Limits(maxSize, maxDepth, maxEnchantLevel, maxEffectAmplifier, maxEffectTicks, maxFlight, maxExplosions, clickEvents, blocked, value); }

        /**
         * Whether a player may hold or place a material: it is not blocked, or
         * they have {@code blockedPermission + material} (lower case) or
         * {@code blockedPermission + "*"}.
         *
         * @since 1.784.0
         */
        public boolean allows(@NotNull Material material, @NotNull Predicate<String> hasPermission) {
            if (!blocked.contains(material)) return true;
            if (blockedPermission == null) return false;
            return hasPermission.test(blockedPermission + material.name().toLowerCase(Locale.ROOT))
                    || hasPermission.test(blockedPermission + "*");
        }

        private static Set<Material> blockedDefaults() {
            Set<Material> found = EnumSet.noneOf(Material.class);
            // By name: test blocks exist from 1.21.5 only, and this runs on 1.21.1 too.
            for (String name : List.of("COMMAND_BLOCK", "CHAIN_COMMAND_BLOCK", "REPEATING_COMMAND_BLOCK",
                    "COMMAND_BLOCK_MINECART", "STRUCTURE_BLOCK", "STRUCTURE_VOID", "JIGSAW", "BARRIER", "LIGHT",
                    "DEBUG_STICK", "TEST_BLOCK", "TEST_INSTANCE_BLOCK")) {
                Material material = Material.getMaterial(name);
                if (material != null) found.add(material);
            }
            return Set.copyOf(found);
        }

        /** Whether an enchantment level passes, given the enchantment's own maximum. */
        public boolean enchantFits(int level, int ownMax) {
            return level <= (maxEnchantLevel > 0 ? maxEnchantLevel : ownMax);
        }

        /** Whether a custom effect passes; a negative duration is infinite. */
        public boolean effectFits(int amplifier, int ticks) {
            return amplifier <= maxEffectAmplifier && ticks >= 0 && ticks <= maxEffectTicks;
        }
    }

    private CreativeGuard() {
        throw new AssertionError("No instances.");
    }

    /**
     * The item made safe under {@link Limits#DEFAULT}: the same instance when
     * nothing had to change, else a plain stack of its type, or the same stack
     * clamped to its stack size.
     */
    public static @NotNull ItemStack clean(@NotNull ItemStack item) {
        return clean(item, Limits.DEFAULT);
    }

    /** {@link #clean(ItemStack)} under the given limits. @since 1.783.0 */
    public static @NotNull ItemStack clean(@NotNull ItemStack item, @NotNull Limits limits) {
        if (item.isEmpty()) return item;
        int amount = Math.min(item.getAmount(), item.getMaxStackSize());
        if (!isSafe(item, limits)) return ItemStack.of(item.getType(), Math.max(1, amount));
        return amount == item.getAmount() ? item : item.asQuantity(amount);
    }

    /** Whether an item carries nothing {@link #clean} would remove (its amount aside). */
    public static boolean isSafe(@NotNull ItemStack item) {
        return isSafe(item, Limits.DEFAULT);
    }

    /** {@link #isSafe(ItemStack)} under the given limits. @since 1.783.0 */
    public static boolean isSafe(@NotNull ItemStack item, @NotNull Limits limits) {
        if (item.isEmpty() || !item.hasItemMeta()) return true;
        // The component text holds every nested item too, so size and stripped data are checked once here.
        String components = item.getItemMeta().getAsComponentString();
        if (components.length() > limits.maxSize()) return false;
        for (String key : STRIPPED) {
            if (components.contains("minecraft:" + key + "=")) return false;
        }
        return fits(item, limits, 0);
    }

    private static boolean fits(@Nullable ItemStack item, Limits limits, int depth) {
        if (item == null || item.isEmpty() || !item.hasItemMeta()) return true;
        ItemMeta meta = item.getItemMeta();
        if (!enchantsFit(meta.getEnchants(), limits)) return false;
        if (meta instanceof EnchantmentStorageMeta stored && !enchantsFit(stored.getStoredEnchants(), limits)) return false;
        if (meta instanceof PotionMeta potion && !effectsFit(potion.getCustomEffects(), limits)) return false;
        if (meta instanceof SuspiciousStewMeta stew && !effectsFit(stew.getCustomEffects(), limits)) return false;
        if (meta instanceof FireworkMeta firework
                && (firework.getPower() > limits.maxFlight() || firework.getEffectsSize() > limits.maxExplosions())) return false;
        if (!limits.clickEvents() && (hasClick(meta.displayName()) || hasClick(meta.itemName())
                || anyClick(meta.lore()) || meta instanceof Book book && anyClick(book.pages()))) return false;
        List<ItemStack> inside = contents(meta);
        if (inside.isEmpty()) return true;
        if (depth >= limits.maxDepth()) return false;
        for (ItemStack nested : inside) {
            if (!fits(nested, limits, depth + 1)) return false;
        }
        return true;
    }

    private static List<ItemStack> contents(ItemMeta meta) {
        if (meta instanceof BundleMeta bundle) return bundle.getItems();
        if (meta instanceof CrossbowMeta crossbow) return crossbow.getChargedProjectiles();
        if (meta instanceof BlockStateMeta block && block.hasBlockState() && block.getBlockState() instanceof Container container) {
            return Arrays.stream(container.getSnapshotInventory().getContents()).filter(i -> i != null && !i.isEmpty()).toList();
        }
        return List.of();
    }

    private static boolean enchantsFit(Map<Enchantment, Integer> enchants, Limits limits) {
        for (Map.Entry<Enchantment, Integer> e : enchants.entrySet()) {
            if (!limits.enchantFits(e.getValue(), e.getKey().getMaxLevel())) return false;
        }
        return true;
    }

    private static boolean effectsFit(List<PotionEffect> effects, Limits limits) {
        for (PotionEffect effect : effects) {
            if (!limits.effectFits(effect.getAmplifier(), effect.isInfinite() ? -1 : effect.getDuration())) return false;
        }
        return true;
    }

    /** Whether a text or any part of it runs, suggests or opens something on click. */
    static boolean hasClick(@Nullable Component text) {
        if (text == null) return false;
        if (text.clickEvent() != null) return true;
        return anyClick(text.children());
    }

    private static boolean anyClick(@Nullable List<Component> texts) {
        if (texts == null) return false;
        for (Component text : texts) {
            if (hasClick(text)) return true;
        }
        return false;
    }

    /**
     * Cleans every item a player takes from the creative inventory while
     * {@code applies} says so, under {@link Limits#DEFAULT}. Registered for the
     * plugin's lifetime.
     */
    public static void watch(@NotNull Plugin plugin, @NotNull Predicate<Player> applies) {
        watch(plugin, applies, Limits.DEFAULT);
    }

    /** {@link #watch(Plugin, Predicate)} under the given limits. @since 1.783.0 */
    public static void watch(@NotNull Plugin plugin, @NotNull Predicate<Player> applies, @NotNull Limits limits) {
        watch(plugin, applies, limits, (player, material) -> { });
    }

    /**
     * {@link #watch(Plugin, Predicate, Limits)}, also refusing the
     * {@link Limits#blocked() blocked} items a player is not allowed, both
     * taken from the creative inventory and placed, and telling
     * {@code refused} each time (it may fire on every click: throttle any
     * message).
     *
     * @since 1.784.0
     */
    public static void watch(@NotNull Plugin plugin, @NotNull Predicate<Player> applies, @NotNull Limits limits,
                             @NotNull BiConsumer<Player, Material> refused) {
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
            public void onCreative(InventoryCreativeEvent event) {
                if (!(event.getWhoClicked() instanceof Player player) || !applies.test(player)) return;
                ItemStack item = event.getCursor();
                if (!item.isEmpty() && !limits.allows(item.getType(), player::hasPermission)) {
                    event.setCursor(ItemStack.empty());
                    event.setCancelled(true);
                    refused.accept(player, item.getType());
                    return;
                }
                ItemStack safe = clean(item, limits);
                if (safe != item) event.setCursor(safe);
            }

            @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
            public void onPlace(BlockPlaceEvent event) {
                Material type = event.getItemInHand().getType();
                if (limits.blocked().contains(type) && applies.test(event.getPlayer())
                        && !limits.allows(type, event.getPlayer()::hasPermission)) {
                    event.setCancelled(true);
                    refused.accept(event.getPlayer(), type);
                }
            }

            @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
            public void onEntityPlace(EntityPlaceEvent event) {
                Player player = event.getPlayer();
                if (player == null) return;
                ItemStack hand = player.getInventory().getItem(event.getHand());
                Material type = hand.getType();
                if (limits.blocked().contains(type) && applies.test(player) && !limits.allows(type, player::hasPermission)) {
                    event.setCancelled(true);
                    refused.accept(player, type);
                }
            }
        }, plugin);
    }
}
