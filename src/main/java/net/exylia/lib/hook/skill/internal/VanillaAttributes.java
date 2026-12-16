package net.exylia.lib.hook.skill.internal;

import net.exylia.lib.platform.Attributes;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attributable;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Every attribute of a player as a vanilla player has it, for the owners that
 * asked for it: the base value a player is born with plus the modifiers the
 * game itself adds (equipment, sprinting, potion effects, enchantments), the
 * items the player wears now and the owners' own modifiers.
 *
 * <p>Nothing another plugin wrote is touched. One transient multiplier per
 * attribute, under {@link #KEY}, scales the value the player has now to the
 * vanilla one; plugins keep reading, replacing and removing their own
 * modifiers and base values as usual, and the multiplier follows them twice a
 * second. Transient modifiers are never saved, so a crash or a quit leaves
 * nothing behind; on undo the multiplier is simply removed.
 */
@ApiStatus.Internal
final class VanillaAttributes implements StatHolds.Hold {

    static final NamespacedKey KEY = new NamespacedKey("exylialib", "vanilla_attributes");

    /** A modifier the game converted from a plugin's old UUID id: {@code minecraft:<uuid>}. */
    private static final Pattern UUID_PATH = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final double EPSILON = 1.0e-9;
    /** A player's slots; newer servers add slots (body, saddle) a player has no item in. */
    private static final EquipmentSlot[] WORN = {EquipmentSlot.HAND, EquipmentSlot.OFF_HAND,
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private static volatile @Nullable Attributable playerDefaults;
    private static volatile boolean noDefaults;

    /** Players carrying the multiplier now, so a held player who never asked costs nothing. */
    private final Set<UUID> applied = ConcurrentHashMap.newKeySet();

    @Override
    public void apply(Player player) {
        if (!SkillHookRuntime.isVanilla(player.getUniqueId())) {
            if (applied.contains(player.getUniqueId())) undo(player);
            return;
        }
        applied.add(player.getUniqueId());
        Set<String> owners = SkillHookRuntime.ownerNamespaces(player.getUniqueId());
        Set<NamespacedKey> worn = wornKeys(player);
        Predicate<AttributeModifier> kept = modifier -> isVanilla(modifier.getKey(), owners, worn);
        for (Attribute attribute : Registry.ATTRIBUTE) {
            AttributeInstance instance = player.getAttribute(attribute);
            if (instance != null) hold(instance, vanillaBase(attribute, instance), kept);
        }
    }

    @Override
    public void undo(Player player) {
        applied.remove(player.getUniqueId());
        for (Attribute attribute : Registry.ATTRIBUTE) {
            AttributeInstance instance = player.getAttribute(attribute);
            if (instance != null) instance.removeModifier(KEY);
        }
    }

    @Override
    public void forget(UUID player) {
        // The multiplier lives on the player and is never saved: nothing to hand back.
        applied.remove(player);
    }

    private static void hold(AttributeInstance instance, double vanillaBase, Predicate<AttributeModifier> kept) {
        Predicate<AttributeModifier> notMine = modifier -> !KEY.equals(modifier.getKey());
        double now = raw(instance.getBaseValue(), instance.getModifiers(), notMine);
        double vanilla = raw(vanillaBase, instance.getModifiers(), notMine.and(kept));
        double amount = multiplier(now, vanilla);
        AttributeModifier current = instance.getModifier(KEY);
        if (current != null && Math.abs(current.getAmount() - amount) < EPSILON) return;
        if (current != null) instance.removeModifier(KEY);
        if (Math.abs(amount) < EPSILON) return;
        instance.addTransientModifier(new AttributeModifier(KEY, amount,
                AttributeModifier.Operation.MULTIPLY_SCALAR_1, EquipmentSlotGroup.ANY));
    }

    /**
     * The total multiplier (minus one) that takes {@code now} to {@code vanilla}.
     * Zero when they match, or when {@code now} is zero and nothing scales it.
     */
    static double multiplier(double now, double vanilla) {
        if (Math.abs(now) < EPSILON) return 0.0d;
        return vanilla / now - 1.0d;
    }

    /** The value before the attribute's own range is applied, as the game computes it. */
    static double raw(double base, Iterable<AttributeModifier> modifiers, Predicate<AttributeModifier> counted) {
        double added = base;
        for (AttributeModifier modifier : modifiers) {
            if (counted.test(modifier) && modifier.getOperation() == AttributeModifier.Operation.ADD_NUMBER) {
                added += modifier.getAmount();
            }
        }
        double total = added;
        for (AttributeModifier modifier : modifiers) {
            if (counted.test(modifier) && modifier.getOperation() == AttributeModifier.Operation.ADD_SCALAR) {
                total += added * modifier.getAmount();
            }
        }
        for (AttributeModifier modifier : modifiers) {
            if (counted.test(modifier) && modifier.getOperation() == AttributeModifier.Operation.MULTIPLY_SCALAR_1) {
                total *= 1.0d + modifier.getAmount();
            }
        }
        return total;
    }

    /** The game's own modifiers, an owner's, and the ones on the items the player wears now. */
    static boolean isVanilla(NamespacedKey key, Set<String> owners, Set<NamespacedKey> worn) {
        if (key.getNamespace().equals(NamespacedKey.MINECRAFT)) return !UUID_PATH.matcher(key.getKey()).matches();
        if (owners.contains(key.getNamespace())) return true;
        for (NamespacedKey item : worn) {
            if (item.getNamespace().equals(key.getNamespace())
                    && (key.getKey().equals(item.getKey()) || key.getKey().startsWith(item.getKey() + "/"))) {
                return true;
            }
        }
        return false;
    }

    /** Modifiers written on the items the player has on: the kit the minigame gave them. */
    private static Set<NamespacedKey> wornKeys(Player player) {
        Set<NamespacedKey> keys = new HashSet<>();
        EntityEquipment equipment = player.getEquipment();
        for (EquipmentSlot slot : WORN) {
            ItemStack item = equipment.getItem(slot);
            if (item.isEmpty() || !item.hasItemMeta()) continue;
            ItemMeta meta = item.getItemMeta();
            if (!meta.hasAttributeModifiers() || meta.getAttributeModifiers() == null) continue;
            for (AttributeModifier modifier : meta.getAttributeModifiers().values()) keys.add(modifier.getKey());
        }
        return keys;
    }

    /** The base value a new player has: the player's own defaults, else the attribute's. */
    private static double vanillaBase(Attribute attribute, AttributeInstance instance) {
        Attributable defaults = playerDefaults;
        if (defaults == null && !noDefaults) {
            try {
                defaults = Bukkit.getUnsafe().getDefaultEntityAttributes(EntityType.PLAYER.getKey());
                playerDefaults = defaults;
            } catch (LinkageError removed) {
                // Gone from the API on 26.x: asked once, then the known player bases below.
                noDefaults = true;
            }
        }
        AttributeInstance base = defaults == null ? null : defaults.getAttribute(attribute);
        if (base != null) return base.getBaseValue();
        return playerBase(attribute, instance.getDefaultValue());
    }

    /** The only two attributes a player is born with off the attribute's own default. */
    static double playerBase(Attribute attribute, double attributeDefault) {
        if (attribute == Attributes.MOVEMENT_SPEED) return 0.1d;
        if (attribute == Attributes.ATTACK_DAMAGE) return 1.0d;
        return attributeDefault;
    }
}
