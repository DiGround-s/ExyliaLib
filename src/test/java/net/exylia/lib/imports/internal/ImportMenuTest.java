package net.exylia.lib.imports.internal;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The screens keep the suite's slots: a compact list and a detail. */
class ImportMenuTest {

    @Test
    void theSourcesScreenIsACompactList() {
        YamlConfiguration yaml = ImportMenu.sourcesScreen();
        assertEquals(36, yaml.getInt("size"));
        assertEquals("10-16,19-25", yaml.getString("pagination.slots"));
        assertEquals(4, yaml.getInt("items.header.slot"));
        assertEquals(30, yaml.getInt("pagination.navigation.previous.slot"));
        assertEquals(32, yaml.getInt("pagination.navigation.next.slot"));
        assertEquals(31, yaml.getInt("items.back.slot"));
        assertEquals("%import_has_back% == true", yaml.getString("items.back.condition"));
        assertEquals(List.of("exylialib:import_preview %import_plugin% %import_id%"),
                yaml.getStringList("pagination.item_template.actions"));
        assertTrue(yaml.isConfigurationSection("pagination.missing_template"), "a source not found has its own look");
    }

    @Test
    void thePreviewIsADetailWithTheImportBesideWhatItBrings() {
        YamlConfiguration yaml = ImportMenu.previewScreen();
        assertEquals(27, yaml.getInt("size"));
        assertEquals(12, yaml.getInt("items.found.slot"));
        assertEquals(13, yaml.getInt("items.left.slot"));
        assertEquals(14, yaml.getInt("items.go.slot"));
        assertEquals(List.of("exylialib:import_confirm"), yaml.getStringList("items.go.actions"));
        assertEquals(22, yaml.getInt("items.back.slot"));
    }
}
