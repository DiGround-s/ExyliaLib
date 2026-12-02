package net.exylia.lib.imports;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImportsTest {

    private static org.bukkit.plugin.Plugin plugin() {
        return (org.bukkit.plugin.Plugin) java.lang.reflect.Proxy.newProxyInstance(ImportsTest.class.getClassLoader(),
                new Class<?>[]{org.bukkit.plugin.Plugin.class}, (proxy, method, args) -> method.getName().equals("getName") ? "Test" : null);
    }

    private static final ImportReader NOTHING = context -> ImportPlan.builder().build();

    @Test
    void sourceIdsAreCommandWords() {
        ImportSource source = ImportSource.of("ExcellentCrates", "ExcellentCrates", NOTHING);
        assertEquals("excellentcrates", source.id());
        assertEquals("ExcellentCrates", source.folder());
        assertThrows(IllegalArgumentException.class,
                () -> new ImportSource("two words", "X", "X", "CHEST", List.of(), NOTHING));
    }

    @Test
    void withersKeepTheRest() {
        ImportSource source = ImportSource.of("ess", "EssentialsX", NOTHING).folder("Essentials").icon("NAME_TAG")
                .about("Homes and warps.");
        assertEquals("Essentials", source.folder());
        assertEquals("NAME_TAG", source.icon());
        assertEquals(List.of("Homes and warps."), source.about());
        assertEquals("EssentialsX", source.name());
    }

    @Test
    void countsWithTheSameLabelAddUp() {
        ImportPlan plan = ImportPlan.builder().found("Crates", 2).found("Keys", 5).found("Crates", 3)
                .writes(run -> { }).build();
        assertEquals(List.of(new ImportPlan.Count("Crates", 5), new ImportPlan.Count("Keys", 5)), plan.found());
        assertFalse(plan.empty());
    }

    @Test
    void aPlanWithNothingToWriteIsEmpty() {
        assertTrue(ImportPlan.builder().found("Crates", 3).build().empty(), "no writer");
        assertTrue(ImportPlan.builder().found("Crates", 0).writes(run -> { }).build().empty(), "all zero");
        assertTrue(ImportPlan.builder().writes(run -> { }).build().empty(), "nothing counted");
    }

    @Test
    void aMissingFileIsNamedFromThePluginsFolder(@TempDir Path plugins) throws Exception {
        ImportContext context = new ImportContext(plugin(), plugins.resolve("ExcellentCrates"), plugins);
        NoSuchFileException missing = assertThrows(NoSuchFileException.class, context::requireFolder);
        assertEquals("ExcellentCrates", missing.getMessage());
        Files.createDirectories(plugins.resolve("ExcellentCrates/crates"));
        assertEquals(plugins.resolve("ExcellentCrates"), context.requireFolder());
        NoSuchFileException file = assertThrows(NoSuchFileException.class, () -> context.require("crates", "vote.yml"));
        assertEquals(Path.of("ExcellentCrates", "crates", "vote.yml").toString(), file.getMessage());
        Files.writeString(plugins.resolve("ExcellentCrates/crates/vote.yml"), "x: 1");
        assertTrue(Files.isRegularFile(context.require("crates", "vote.yml")));
    }
}
