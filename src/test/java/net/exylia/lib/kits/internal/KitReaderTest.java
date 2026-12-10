package net.exylia.lib.kits.internal;

import net.exylia.lib.kits.Kit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KitReaderTest {

    @Test
    void slotNamesAreLoadoutPositions() {
        assertEquals(0, KitReader.position("helmet"));
        assertEquals(3, KitReader.position("BOOTS"));
        assertEquals(4, KitReader.position("off_hand"));
        assertEquals(32, KitReader.position("hotbar-0"));
        assertEquals(40, KitReader.position("hotbar.8"));
        assertEquals(5, KitReader.position("storage-0"));
        assertEquals(31, KitReader.position("storage_26"));
        assertEquals(12, KitReader.position("12"));
        assertEquals(-1, KitReader.position("hotbar-9"));
        assertEquals(-1, KitReader.position("41"));
        assertEquals(-1, KitReader.position("pocket"));
    }

    @Test
    void cooldownsReadAsWritten() {
        assertEquals(Duration.ofMinutes(90), KitReader.cooldown("1h30m"));
        assertEquals(Duration.ofSeconds(30), KitReader.cooldown("30"));
        assertEquals(Duration.ZERO, KitReader.cooldown("soon"));
        assertEquals(Duration.ZERO, KitReader.cooldown(null));
    }

    @Test
    void aSectionReadsIntoAKit() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                name: '{primary}Starter'
                permission: kits.starter
                cooldown: 10m
                one-time: true
                equip-armor: false
                effects: ['SPEED|2|30']
                items:
                  helmet: IRON_HELMET
                  hotbar-1: IRON_SWORD
                  pocket: STONE
                """);
        int[] read = {0};
        Kit kit = KitReader.read("starter", yaml, entry -> {
            read[0]++;
            return null;
        });
        assertEquals("starter", kit.id());
        assertEquals("{primary}Starter", kit.name());
        assertEquals("kits.starter", kit.permission());
        assertEquals(Duration.ofMinutes(10), kit.cooldown());
        assertTrue(kit.oneTime());
        assertFalse(kit.equipArmor());
        assertEquals(1, kit.effects().size());
        assertEquals("SPEED", kit.effects().get(0).name().toUpperCase());
        assertEquals(1, kit.effects().get(0).amplifier());
        assertEquals(2, read[0], "the unknown slot is skipped");
    }
}
