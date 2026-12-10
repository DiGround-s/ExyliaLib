package net.exylia.lib.util.world;

import org.bukkit.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Where an unloaded world's files are, on 1.21.x and on 26.x. */
class WorldFolderTest {

    @TempDir
    Path container;

    @Test
    void legacyServerKeepsWorldsInTheContainer() {
        assertEquals(container.resolve("Arena_1"), Worlds.folder(container, null, "Arena_1"));
    }

    @Test
    void dimensionsServerKeepsWorldsUnderTheMainWorld() {
        Path level = container.resolve("world");
        Path dims = level.resolve("dimensions/minecraft");
        assertEquals(dims.resolve("mhfactory_hunt-mxi6hnnd"), Worlds.folder(container, level, "mhfactory_hunt-mxi6hnnd"));
        assertEquals(dims.resolve("my_arena"), Worlds.folder(container, level, "My Arena"));
        assertEquals(dims.resolve("overworld"), Worlds.folder(container, level, "world"));
        assertEquals(dims.resolve("the_nether"), Worlds.folder(container, level, "world_nether"));
        assertEquals(dims.resolve("the_end"), Worlds.folder(container, level, "world_the_end"));
    }

    @Test
    void dimensionsServerFallsBackToALegacyFolderOnlyWhenItAloneExists() throws IOException {
        Path level = container.resolve("world");
        Files.createDirectories(container.resolve("plots"));
        assertEquals(container.resolve("plots"), Worlds.folder(container, level, "plots"));
        Path migrated = Files.createDirectories(level.resolve("dimensions/minecraft/plots"));
        assertEquals(migrated, Worlds.folder(container, level, "plots"));
    }

    @Test
    void savedLevelIsLevelDatOrWorldGenSettings() throws IOException {
        Path legacy = Files.createDirectories(container.resolve("a"));
        Path dimension = Files.createDirectories(container.resolve("b/data/minecraft"));
        assertFalse(Worlds.holdsLevel(legacy));
        Files.createFile(legacy.resolve("level.dat"));
        Files.createFile(dimension.resolve("world_gen_settings.dat"));
        assertTrue(Worlds.holdsLevel(legacy));
        assertTrue(Worlds.holdsLevel(container.resolve("b")));
    }

    @Test
    void environmentFromDimFoldersOrTheNameOn26() throws IOException {
        Path nether = Files.createDirectories(container.resolve("copy_1_nether"));
        assertEquals(World.Environment.NORMAL, Worlds.environmentOf(nether, false));
        assertEquals(World.Environment.NETHER, Worlds.environmentOf(nether, true));
        assertEquals(World.Environment.THE_END, Worlds.environmentOf(container.resolve("copy_1_the_end"), true));
        Files.createDirectories(container.resolve("old/DIM1"));
        assertEquals(World.Environment.THE_END, Worlds.environmentOf(container.resolve("old"), false));
    }
}
