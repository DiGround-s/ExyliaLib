package net.exylia.lib.kits.internal;

import net.exylia.lib.input.InputParser;
import net.exylia.lib.item.Items;
import net.exylia.lib.kits.Kit;
import net.exylia.lib.util.Effects;
import net.exylia.lib.util.editor.Loadout;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * Reads a kit written in YAML.
 *
 * <pre>{@code
 * starter:
 *   name: '{primary}Starter'
 *   icon: IRON_SWORD
 *   permission: ''          # blank: everyone
 *   cooldown: 10m           # 30s, 1h30m, or bare seconds; 0 for none
 *   one-time: false
 *   equip-armor: true
 *   effects: ['SPEED|1|30']
 *   items:
 *     helmet: IRON_HELMET               # an icon source: material, bytes:, item:...
 *     hotbar-0: {material: IRON_SWORD}  # or an item section
 *     storage-4: 'bytes:...'
 *     12: COOKED_BEEF                   # or a raw loadout position
 * }</pre>
 */
@ApiStatus.Internal
public final class KitReader {

    private KitReader() {
    }

    /**
     * Reads one kit.
     *
     * @param plugin  whose items render the item sections
     * @param id      the kit's id
     * @param section its section
     * @return the kit
     */
    public static @NotNull Kit read(@NotNull Plugin plugin, @NotNull String id, @NotNull ConfigurationSection section) {
        return read(id, section, entry -> render(plugin, entry));
    }

    /** The same, with how an item entry becomes a stack handed in: the testable half. */
    static @NotNull Kit read(@NotNull String id, @NotNull ConfigurationSection section,
                                 @NotNull Function<Object, ItemStack> items) {
        List<ItemStack> loadout = new ArrayList<>();
        ConfigurationSection itemSection = section.getConfigurationSection("items");
        if (itemSection != null) {
            for (Map.Entry<String, Object> entry : itemSection.getValues(false).entrySet()) {
                int position = position(entry.getKey());
                if (position < 0) continue;
                while (loadout.size() <= position) loadout.add(null);
                loadout.set(position, items.apply(entry.getValue()));
            }
        }
        String icon = section.getString("icon", "");
        return new Kit(id,
                section.getString("name", id),
                loadout,
                Effects.parse(section.getStringList("effects")),
                icon.isBlank() ? null : Items.icon(icon),
                section.getString("permission", ""),
                cooldown(section.getString("cooldown", "0")),
                section.getBoolean("one-time", false),
                section.getBoolean("equip-armor", true));
    }

    private static @Nullable ItemStack render(Plugin plugin, Object entry) {
        if (entry instanceof ConfigurationSection item) return Items.of(plugin).render(Items.parse(item), null);
        return entry == null ? null : Items.icon(String.valueOf(entry));
    }

    /**
     * The loadout position a slot name stands for.
     *
     * @param name {@code helmet}, {@code chestplate}, {@code leggings},
     *             {@code boots}, {@code offhand}, {@code hotbar-N} (0-8),
     *             {@code storage-N} (0-26) or a position 0-40
     * @return the position, or {@code -1} when it names none
     */
    public static int position(@NotNull String name) {
        String key = name.trim().toLowerCase(Locale.ROOT).replace('_', '-').replace('.', '-');
        switch (key) {
            case "helmet": return 0;
            case "chestplate": return 1;
            case "leggings": return 2;
            case "boots": return 3;
            case "offhand", "off-hand": return Loadout.OFFHAND;
            default: break;
        }
        try {
            if (key.startsWith("hotbar-")) {
                int offset = Integer.parseInt(key.substring(7));
                return offset >= 0 && offset < Loadout.HOTBAR_COUNT ? Loadout.hotbar(offset) : -1;
            }
            if (key.startsWith("storage-")) {
                int offset = Integer.parseInt(key.substring(8));
                return offset >= 0 && offset < Loadout.STORAGE_COUNT ? Loadout.storage(offset) : -1;
            }
            int position = Integer.parseInt(key);
            return position >= 0 && position < Loadout.SIZE ? position : -1;
        } catch (NumberFormatException notASlot) {
            return -1;
        }
    }

    /**
     * A cooldown as written: {@code 30s}, {@code 1h30m}, bare seconds, or
     * anything unreadable as none.
     *
     * @param raw the text
     * @return the duration
     */
    public static @NotNull Duration cooldown(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return Duration.ZERO;
        return InputParser.duration().parse(raw).optional().orElse(Duration.ZERO);
    }
}
