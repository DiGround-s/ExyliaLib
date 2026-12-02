package net.exylia.lib.internal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarOutputStream;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LibrarySelfInstallTest {

    private static final Logger LOG = Logger.getLogger("test");

    @TempDir
    Path plugins;

    private Path update() throws IOException {
        return Files.createDirectories(plugins.resolve("update"));
    }

    private static Path jar(Path file, String name, String version) throws IOException {
        try (OutputStream out = Files.newOutputStream(file); JarOutputStream jar = new JarOutputStream(out)) {
            jar.putNextEntry(new ZipEntry("plugin.yml"));
            jar.write(("name: " + name + "\nversion: '" + version + "'\n").getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return file;
    }

    private static String version(Path jar) {
        return PluginUpdater.describe(jar).version();
    }

    @Test
    void aNewerStagedJarReplacesTheInstalledOneWhateverItsName() throws IOException {
        Path installed = jar(plugins.resolve("ExyliaLib-1.600.0.jar"), "ExyliaLib", "1.600.0");
        Path staged = jar(update().resolve("ExyliaLib.jar"), "ExyliaLib", "1.703.1");

        assertEquals(installed, LibrarySelfInstall.install(plugins, update(), "1.600.0", LOG));
        assertEquals("1.703.1", version(installed));
        assertFalse(Files.exists(staged));
    }

    @Test
    void aSecondLibraryJarIsSetAside() throws IOException {
        Path running = jar(plugins.resolve("ExyliaLib.jar"), "ExyliaLib", "1.600.0");
        Path other = jar(plugins.resolve("ExyliaLib-1.500.0.jar"), "ExyliaLib", "1.500.0");
        jar(update().resolve("ExyliaLib.jar"), "ExyliaLib", "1.703.1");

        LibrarySelfInstall.install(plugins, update(), "1.600.0", LOG);

        assertEquals("1.703.1", version(running));
        assertFalse(Files.exists(other));
        assertTrue(Files.exists(plugins.resolve("ExyliaLib-1.500.0.jar.duplicate")));
    }

    @Test
    void theNewestOfSeveralStagedJarsWinsAndTheRestAreCleared() throws IOException {
        Path running = jar(plugins.resolve("ExyliaLib.jar"), "ExyliaLib", "1.600.0");
        Path older = jar(update().resolve("ExyliaLib-a.jar"), "ExyliaLib", "1.650.0");
        jar(update().resolve("ExyliaLib.jar"), "ExyliaLib", "1.703.1");

        LibrarySelfInstall.install(plugins, update(), "1.600.0", LOG);

        assertEquals("1.703.1", version(running));
        assertFalse(Files.exists(older));
    }

    @Test
    void aStagedJarNoNewerIsClearedSoItCannotDowngrade() throws IOException {
        Path running = jar(plugins.resolve("ExyliaLib.jar"), "ExyliaLib", "1.703.1");
        Path stale = jar(update().resolve("ExyliaLib.jar"), "ExyliaLib", "1.650.0");

        assertNull(LibrarySelfInstall.install(plugins, update(), "1.703.1", LOG));
        assertEquals("1.703.1", version(running));
        assertFalse(Files.exists(stale));
    }

    @Test
    void otherPluginsInTheUpdateFolderAreLeftAlone() throws IOException {
        jar(plugins.resolve("ExyliaLib.jar"), "ExyliaLib", "1.703.1");
        Path mines = jar(update().resolve("ExyliaMines.jar"), "ExyliaMines", "2.0.0");

        LibrarySelfInstall.install(plugins, update(), "1.703.1", LOG);

        assertTrue(Files.exists(mines));
    }

    @Test
    void aSymlinkedDevJarIsLeftToTheServer(@TempDir Path build) throws IOException {
        Path real = jar(build.resolve("ExyliaLib-dev.jar"), "ExyliaLib", "1.600.0");
        Path link = Files.createSymbolicLink(plugins.resolve("ExyliaLib.jar"), real);
        Path staged = jar(update().resolve("ExyliaLib.jar"), "ExyliaLib", "1.703.1");

        assertNull(LibrarySelfInstall.install(plugins, update(), "1.600.0", LOG));
        assertTrue(Files.isSymbolicLink(link));
        assertEquals("1.600.0", version(real));
        assertTrue(Files.exists(staged));
    }
}
