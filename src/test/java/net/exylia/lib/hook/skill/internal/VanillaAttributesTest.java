package net.exylia.lib.hook.skill.internal;

import org.bukkit.NamespacedKey;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VanillaAttributesTest {

    private static AttributeModifier mod(String key, double amount, Operation operation) {
        return new AttributeModifier(NamespacedKey.fromString(key), amount, operation, EquipmentSlotGroup.ANY);
    }

    @Test
    void theMultiplierTakesAModdedValueBackToVanilla() {
        // Base raised to 30, +10 from a hearts plugin, x1.5 from a skill: 60 now, 20 vanilla.
        List<AttributeModifier> modifiers = List.of(
                mod("hearts:bonus", 10, Operation.ADD_NUMBER),
                mod("skills:vitality", 0.5, Operation.MULTIPLY_SCALAR_1),
                mod("minecraft:armor.chestplate", 0, Operation.ADD_NUMBER));
        Set<String> owners = Set.of("exyliaevents", "exylialib");
        double now = VanillaAttributes.raw(30, modifiers, m -> true);
        double vanilla = VanillaAttributes.raw(20, modifiers,
                m -> VanillaAttributes.isVanilla(m.getKey(), owners, Set.of()));
        assertEquals(60, now, 1e-9);
        assertEquals(20, vanilla, 1e-9);
        assertEquals(20, now * (1 + VanillaAttributes.multiplier(now, vanilla)), 1e-9);
    }

    @Test
    void additionsBeforeBaseMultipliersBeforeTotals() {
        List<AttributeModifier> modifiers = List.of(
                mod("a:x", 0.5, Operation.MULTIPLY_SCALAR_1),
                mod("a:y", 1.0, Operation.ADD_SCALAR),
                mod("a:z", 2, Operation.ADD_NUMBER));
        assertEquals((4 + 2) * 2 * 1.5, VanillaAttributes.raw(4, modifiers, m -> true), 1e-9);
    }

    @Test
    void whatCountsAsVanilla() {
        Set<String> owners = Set.of("exyliaevents");
        Set<NamespacedKey> worn = Set.of(NamespacedKey.fromString("kits:sword_damage"));
        assertTrue(VanillaAttributes.isVanilla(NamespacedKey.minecraft("sprinting"), owners, worn));
        assertFalse(VanillaAttributes.isVanilla(
                NamespacedKey.minecraft("0e1a2b3c-1111-2222-3333-444455556666"), owners, worn));
        assertTrue(VanillaAttributes.isVanilla(NamespacedKey.fromString("exyliaevents:scale"), owners, worn));
        assertTrue(VanillaAttributes.isVanilla(NamespacedKey.fromString("kits:sword_damage/mainhand"), owners, worn));
        assertFalse(VanillaAttributes.isVanilla(NamespacedKey.fromString("auraskills:health"), owners, worn));
    }

    @Test
    void nothingToScaleFromZero() {
        assertEquals(0, VanillaAttributes.multiplier(0, 5), 1e-9);
        assertEquals(0, VanillaAttributes.multiplier(5, 5), 1e-9);
    }
}
