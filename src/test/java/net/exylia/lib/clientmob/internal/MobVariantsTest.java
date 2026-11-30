package net.exylia.lib.clientmob.internal;

import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MobVariantsTest {

    @AfterEach
    void forgetRegistries() {
        MobVariants.REGISTRIES.clear();
    }

    @Test
    void fixedListsAndPacking() {
        assertEquals(1, MobVariants.id(EntityType.MOOSHROOM, "Brown"));
        assertNull(MobVariants.id(EntityType.MOOSHROOM, "blue"));
        // Horse: colour | markings << 8, as the client packs it.
        assertEquals(2 | 3 << 8, MobVariants.id(EntityType.HORSE, "chestnut/white_dots"));
        assertEquals(6, MobVariants.id(EntityType.HORSE, "dark brown"));
        assertEquals(4 | 1 << 8, MobVariants.id(EntityType.HORSE, "BLACK / white"));
        assertNull(MobVariants.id(EntityType.HORSE, "chestnut/spots"));
        // Tropical fish: size | pattern << 8 | body << 16 | pattern colour << 24.
        assertEquals(1 | 5 << 8 | 14 << 16, MobVariants.id(EntityType.TROPICAL_FISH, "clayfish/red/white"));
        assertEquals(0 | 1 << 8 | 0 << 16 | 7 << 24, MobVariants.id(EntityType.TROPICAL_FISH, "sunstreak"));
        assertNull(MobVariants.id(EntityType.TROPICAL_FISH, "kob/red/white/blue"));
        assertTrue(MobVariants.has(EntityType.TROPICAL_FISH));
        assertFalse(MobVariants.has(EntityType.COW));
    }

    @Test
    void registryVariantsFollowTheServersOrder() {
        // Without a server nothing resolves, and nothing throws.
        assertNull(MobVariants.id(EntityType.CAT, "tabby"));
        assertNull(MobVariants.id(EntityType.VILLAGER, "farmer"));
        assertEquals(0, MobVariants.plain(EntityType.WOLF));

        MobVariants.REGISTRIES.put(MobVariants.CAT, List.of("all_black", "black", "tabby"));
        MobVariants.REGISTRIES.put(MobVariants.WOLF, List.of("ashen", "pale", "woods"));
        MobVariants.REGISTRIES.put(MobVariants.VILLAGER_TYPE, List.of("desert", "jungle", "plains"));
        MobVariants.REGISTRIES.put(MobVariants.PROFESSION, List.of("none", "armorer", "farmer", "librarian"));
        assertEquals(2, MobVariants.id(EntityType.CAT, "minecraft:tabby"));
        assertEquals(1, MobVariants.plain(EntityType.CAT));
        assertEquals(2, MobVariants.id(EntityType.WOLF, "Woods"));
        assertEquals(1, MobVariants.plain(EntityType.WOLF));
        assertNull(MobVariants.id(EntityType.WOLF, "tabby"));

        int librarian = MobVariants.id(EntityType.VILLAGER, "desert/librarian/3");
        assertEquals(0, MobVariants.villagerType(librarian));
        assertEquals(3, MobVariants.villagerProfession(librarian));
        assertEquals(3, MobVariants.villagerLevel(librarian));
        int farmer = MobVariants.id(EntityType.ZOMBIE_VILLAGER, "farmer");
        assertEquals(2, MobVariants.villagerType(farmer), "plains by default");
        assertEquals(1, MobVariants.villagerLevel(farmer));
        assertEquals(MobVariants.id(EntityType.VILLAGER, "plains"), MobVariants.plain(EntityType.VILLAGER));
        assertNull(MobVariants.id(EntityType.VILLAGER, "desert/wizard"));
        assertNull(MobVariants.id(EntityType.VILLAGER, "desert/7"));
        assertEquals("librarian", MobVariants.registryName(MobVariants.PROFESSION, 3));
        assertNull(MobVariants.registryName(MobVariants.PROFESSION, 9));
    }

    @Test
    void unknownSlotsAreRefusedNotGuessed() {
        // No server: the new types have no fallback layout, so they draw plain rather than guess an index.
        for (EntityType type : List.of(EntityType.CAT, EntityType.WOLF, EntityType.HORSE, EntityType.MOOSHROOM,
                EntityType.VILLAGER, EntityType.ZOMBIE_VILLAGER, EntityType.TROPICAL_FISH)) {
            assertEquals(-1, MobPackets.variantIndex(type), type.name());
        }
    }
}
