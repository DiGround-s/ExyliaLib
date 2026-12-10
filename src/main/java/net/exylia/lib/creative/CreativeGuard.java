package net.exylia.lib.creative;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.Set;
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
 * data a creative inventory never gives on its own ({@link #STRIPPED}), or when
 * it serialises to more than {@link #MAX_BYTES}. Stacks are clamped to the
 * item's own stack size. Everything else passes untouched: names, lore, dyes,
 * banners and trims a player set up in game.
 *
 * @since 1.746.0
 */
public final class CreativeGuard {

    /** Bytes an item may take when serialised; past this it is reset. */
    public static final int MAX_BYTES = 8192;

    /** Item data that is reset on sight: entities and block entities carried by an item, and attribute changes. */
    public static final Set<String> STRIPPED = Set.of("entity_data", "block_entity_data", "attribute_modifiers");

    private CreativeGuard() {
        throw new AssertionError("No instances.");
    }

    /**
     * The item made safe: the same instance when nothing had to change, else a
     * plain stack of its type, or the same stack clamped to its stack size.
     */
    public static @NotNull ItemStack clean(@NotNull ItemStack item) {
        if (item.isEmpty()) return item;
        int amount = Math.min(item.getAmount(), item.getMaxStackSize());
        if (!isSafe(item)) return ItemStack.of(item.getType(), Math.max(1, amount));
        return amount == item.getAmount() ? item : item.asQuantity(amount);
    }

    /** Whether an item carries nothing {@link #clean} would remove (its amount aside). */
    public static boolean isSafe(@NotNull ItemStack item) {
        if (item.isEmpty() || !item.hasItemMeta()) return true;
        String components = item.getItemMeta().getAsComponentString();
        for (String key : STRIPPED) {
            if (components.contains("minecraft:" + key + "=")) return false;
        }
        return item.serializeAsBytes().length <= MAX_BYTES;
    }

    /**
     * Cleans every item a player takes from the creative inventory while
     * {@code applies} says so. Registered for the plugin's lifetime.
     */
    public static void watch(@NotNull Plugin plugin, @NotNull Predicate<Player> applies) {
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
            public void onCreative(InventoryCreativeEvent event) {
                if (!(event.getWhoClicked() instanceof Player player) || !applies.test(player)) return;
                ItemStack item = event.getCursor();
                ItemStack safe = clean(item);
                if (safe != item) event.setCursor(safe);
            }
        }, plugin);
    }
}
