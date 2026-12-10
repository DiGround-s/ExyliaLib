package net.exylia.lib.region;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Rows written by ExyliaCommons and by the compact shape both read back the same region. */
class StoredRegionTest {

    private static final String COMMONS = """
            {"id":"duel1","selection":{"world":"arena","x1":10,"y1":80,"z1":-5,"x2":0,"y2":60,"z2":5},
             "flags":{"PVP":"ALLOW","BUILD":"DENY","ITEM_DROP":"DEFAULT","TEMPORARY_BLOCKS":"ALLOW",
                      "ALLOWED_BLOCKS_ONLY":"ALLOW","KEEP_INVENTORY":"ALLOW"},
             "allowedBlocks":["STONE","NOT_A_BLOCK"],"temporaryBlocksSeconds":12,
             "owners":[],"members":[],"metadata":{"module":"duels"}}""";

    @Test
    void readsTheCommonsShapeAndSortsItsCorners() {
        StoredRegion region = StoredRegion.decode(COMMONS);
        assertEquals("arena", region.world());
        assertEquals(0, region.minX());
        assertEquals(10, region.maxX());
        assertEquals(60, region.minY());
        assertEquals(Map.of("PVP", true, "BUILD", false, "TEMPORARY_BLOCKS", true,
                "ALLOWED_BLOCKS_ONLY", true, "KEEP_INVENTORY", true), region.flags());
        assertNull(region.flag("ITEM_DROP"), "DEFAULT is left to whatever contains the region");
        assertEquals(12, region.temporaryBlocksSeconds());
    }

    @Test
    void writesTheCompactShapeAndReadsItBack() {
        StoredRegion region = StoredRegion.decode(COMMONS);
        String compact = region.encode();
        assertFalse(compact.contains("selection"));
        assertEquals(region, StoredRegion.decode(compact));
    }

    @Test
    void mapsCommonsNamesToSharedPolicies() {
        PolicySet policies = StoredRegion.decode(COMMONS).policies();
        assertEquals(Boolean.TRUE, policies.explicit(CommonRegionPolicies.PVP).orElseThrow());
        assertEquals(Boolean.FALSE, policies.explicit(CommonRegionPolicies.BUILD).orElseThrow());
        assertEquals(12, policies.explicit(CommonRegionPolicies.TEMPORARY_BLOCKS_SECONDS).orElseThrow());
        assertEquals(Set.of(Material.STONE),
                policies.explicit(CommonRegionPolicies.ALLOWED_BLOCKS).orElseThrow().materials());
        assertTrue(policies.explicit(CommonRegionPolicies.BREAKABLE_BLOCKS).isEmpty());
        assertEquals(CommonRegionPolicies.ITEM_DROP, CommonRegionPolicies.byCommonsName("item_drop"));
        assertNull(CommonRegionPolicies.byCommonsName("KEEP_INVENTORY"));
    }

    @Test
    void aPluginFlagIsKeptThroughItsOwnLookup() {
        PolicyKey<Boolean> keep = PolicyKey.of(new RegionId("test", "keep_inventory"), Boolean.class, false);
        StoredRegion region = StoredRegion.decode(COMMONS);
        PolicySet policies = region.policies(name -> name.equals("KEEP_INVENTORY")
                ? keep : CommonRegionPolicies.byCommonsName(name));
        assertEquals(Boolean.TRUE, policies.explicit(keep).orElseThrow());

        StoredRegion edited = region.withEdited(PolicySet.empty().with(keep, false)
                .with(CommonRegionPolicies.PVP, false), Map.of("KEEP_INVENTORY", keep, "PVP", CommonRegionPolicies.PVP));
        assertEquals(Map.of("KEEP_INVENTORY", false, "PVP", false), edited.flags());
    }

    @Test
    void unreadableRowsAreNull() {
        assertNull(StoredRegion.decode(null));
        assertNull(StoredRegion.decode("not json"));
        assertNull(StoredRegion.decode("[1,2]"));
        assertNull(StoredRegion.decode("{\"selection\":{\"world\":\"w\",\"x1\":1}}"));
        assertNull(StoredRegion.decode("{\"minX\":1}"));
    }
}
