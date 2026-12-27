package net.exylia.lib.internal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Covers the decisions the updater makes before it touches the network: which
 * release the {@code latest} link names, which version counts as newer, and
 * whether a staged jar can be left alone.
 *
 * <p>All three are private — implementation detail, not API — so they are
 * reached reflectively rather than widened just to be tested.
 */
class ExyliaLibUpdaterTest {

    private static String versionFromLocation(String location) throws Exception {
        Method m = ExyliaLibUpdater.class
            .getDeclaredMethod("versionFromLocation", String.class);
        m.setAccessible(true);
        return (String) m.invoke(null, location);
    }

    private static boolean isNewer(String candidate, String current) throws Exception {
        Method m = ExyliaLibUpdater.class
            .getDeclaredMethod("isNewer", String.class, String.class);
        m.setAccessible(true);
        return (boolean) m.invoke(null, candidate, current);
    }

    private static boolean isNewMajor(String candidate, String current) throws Exception {
        Method m = ExyliaLibUpdater.class
            .getDeclaredMethod("isNewMajor", String.class, String.class);
        m.setAccessible(true);
        return (boolean) m.invoke(null, candidate, current);
    }

    private static String newestOfMajor(String manifest, String current) throws Exception {
        Method m = ExyliaLibUpdater.class
            .getDeclaredMethod("newestOfMajor", String.class, String.class);
        m.setAccessible(true);
        return (String) m.invoke(null, manifest, current);
    }

    private static boolean dropWithdrawn(Path staged, String latest, Predicate<String> withdrawn) throws Exception {
        Method m = ExyliaLibUpdater.class
            .getDeclaredMethod("dropWithdrawn", Path.class, String.class, Predicate.class);
        m.setAccessible(true);
        return (boolean) m.invoke(null, staged, latest, withdrawn);
    }

    private static boolean isAlready(Path file, String version) throws Exception {
        Method m = ExyliaLibUpdater.class
            .getDeclaredMethod("isAlready", Path.class, String.class);
        m.setAccessible(true);
        return (boolean) m.invoke(null, file, version);
    }

    /** Writes a jar that declares {@code version} the way the build does. */
    private static Path jar(Path dir, String name, String version) throws Exception {
        Path jar = dir.resolve(name);
        try (OutputStream out = Files.newOutputStream(jar);
             ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("plugin.yml"));
            zip.write(("name: ExyliaLib\nversion: '" + version + "'\nmain: net.exylia.lib.ExyliaLib\n")
                .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return jar;
    }

    @Test
    @DisplayName("the release behind the latest link is read from the redirect")
    void readsVersionFromRedirect() throws Exception {
        assertEquals("1.64.3", versionFromLocation(
            "https://github.com/DiGround-s/ExyliaLib/releases/download/v1.64.3/ExyliaLib.jar"));
    }

    @Test
    @DisplayName("a redirect that is not a release download names no version")
    void rejectsUnrelatedRedirect() throws Exception {
        assertNull(versionFromLocation("https://github.com/login?return_to=%2FDiGround-s"));
        assertNull(versionFromLocation(null));
        // A tag that is not a plain X.Y.Z is not a stable release.
        assertNull(versionFromLocation(
            "https://github.com/DiGround-s/ExyliaLib/releases/download/dev-v1.64.3/ExyliaLib.jar"));
    }

    @Test
    @DisplayName("an older install is offered the newer release")
    void offersNewerRelease() throws Exception {
        assertTrue(isNewer("1.17.1", "1.17.0"));
        assertTrue(isNewer("1.18.0", "1.17.9"));
        assertTrue(isNewer("2.0.0", "1.64.3"));
    }

    @Test
    @DisplayName("a new major is told apart from every other update")
    void recognisesNewMajor() throws Exception {
        // It used to install itself like any other. Now it waits for auto-update-major.
        assertTrue(isNewMajor("2.0.0", "1.64.3"));
        assertFalse(isNewMajor("1.65.0", "1.64.3"));
        assertFalse(isNewMajor("2.1.0", "2.0.0"));
        assertFalse(isNewMajor("1.65.0", "2.0.0"));
        assertFalse(isNewMajor("nightly", "1.64.3"));
        assertFalse(isNewMajor("2.0.0", null));
    }

    @Test
    @DisplayName("a server that stays on its major still finds the fixes of that major")
    void findsFixesOfItsOwnMajor() throws Exception {
        String manifest = "{\"versions\":{},\"latest\":{\"major1\":\"1.900.2\",\"major2\":\"2.1.0\"}}";
        assertEquals("1.900.2", newestOfMajor(manifest, "1.808.0"));
        assertEquals("2.1.0", newestOfMajor(manifest, "2.0.0"));
    }

    @Test
    @DisplayName("a manifest that does not name a release of that major offers nothing")
    void rejectsUnusableManifest() throws Exception {
        assertNull(newestOfMajor("{\"latest\":{\"major2\":\"2.1.0\"}}", "1.808.0"));
        assertNull(newestOfMajor("{\"latest\":{\"major1\":\"2.1.0\"}}", "1.808.0"));
        assertNull(newestOfMajor("{\"latest\":{\"major1\":\"1.9.0/../../v2.0.0\"}}", "1.808.0"));
        assertNull(newestOfMajor("{}", "1.808.0"));
        assertNull(newestOfMajor("<html>", "1.808.0"));
        assertNull(newestOfMajor("", "1.808.0"));
    }

    @Test
    @DisplayName("a new major does not install itself unless the config says so")
    void majorIsOptIn() throws Exception {
        Object defaults = new LibrarySettings();
        assertEquals(false, LibrarySettings.class.getMethod("autoUpdateMajor").invoke(defaults));
    }

    @Test
    @DisplayName("any new major waiting to be installed is told, unless a fix is about to replace it")
    void tellsOfAWaitingMajor() throws Exception {
        Method m = ExyliaLibUpdater.class
            .getDeclaredMethod("waitingNotice", String.class, String.class, String.class);
        m.setAccessible(true);
        assertTrue(((String) m.invoke(null, "2.0.0", "1.18.0", "1.18.0")).contains("ExyliaLib 2.0.0 is already waiting"));
        assertEquals("", m.invoke(null, "2.0.0", "1.18.1", "1.18.0"));
        assertEquals("", m.invoke(null, "1.18.1", "1.18.0", "1.18.0"));
        assertEquals("", m.invoke(null, null, "1.18.0", "1.18.0"));
    }

    @Test
    @DisplayName("a staged release that was withdrawn is removed")
    void dropsWithdrawnRelease(@TempDir Path dir) throws Exception {
        Path staged = jar(dir, "ExyliaLib.jar", "1.18.0");

        assertTrue(dropWithdrawn(staged, "1.17.1", "1.18.0"::equals));
        assertFalse(Files.exists(staged));
    }

    @Test
    @DisplayName("a staged jar nobody withdrew stays, and so does one that is not ahead of the latest")
    void keepsEverythingElse(@TempDir Path dir) throws Exception {
        Path staged = jar(dir, "ExyliaLib.jar", "1.18.0");

        assertFalse(dropWithdrawn(staged, "1.17.1", version -> false));
        assertFalse(dropWithdrawn(staged, "1.18.0", version -> fail("asked about " + version)));
        assertTrue(Files.exists(staged));
        assertFalse(dropWithdrawn(dir.resolve("absent.jar"), "1.17.1", version -> true));
    }

    @Test
    @DisplayName("the current release is not offered to itself")
    void currentIsUpToDate() throws Exception {
        assertFalse(isNewer("1.17.1", "1.17.1"));
    }

    @Test
    @DisplayName("a newer install is never downgraded")
    void neverDowngrades() throws Exception {
        // What a developer running a local build ahead of the newest release has.
        assertFalse(isNewer("1.17.1", "1.18.0"));
    }

    @Test
    @DisplayName("an unreadable release version is never installed")
    void rejectsUnparsableRelease() throws Exception {
        assertFalse(isNewer(null, "1.17.0"));
        assertFalse(isNewer("", "1.17.0"));
        assertFalse(isNewer("nightly", "1.17.0"));
    }

    @Test
    @DisplayName("a jar already staged for that release is not downloaded again")
    void skipsWhenAlreadyStaged(@TempDir Path dir) throws Exception {
        assertTrue(isAlready(jar(dir, "ExyliaLib.jar", "1.17.1"), "1.17.1"));
    }

    @Test
    @DisplayName("a second release before the restart replaces the staged one")
    void newerReleaseSupersedesWhatIsStaged(@TempDir Path dir) throws Exception {
        // A server can stay up across several releases. The check compares
        // against the version running, not against the jar already staged, so
        // 1.17.2 must be offered to a 1.17.0 install that already has 1.17.1
        // waiting — and must overwrite it.
        assertTrue(isNewer("1.17.2", "1.17.0"));
        assertFalse(isAlready(jar(dir, "ExyliaLib.jar", "1.17.1"), "1.17.2"));
    }

    @Test
    @DisplayName("a half-written jar is replaced rather than served")
    void restagesWhenTruncated(@TempDir Path dir) throws Exception {
        // An interrupted download from a shutdown pass: right name, not a
        // readable jar. Skipping on the name alone would serve it forever.
        Path staged = dir.resolve("ExyliaLib.jar");
        Files.write(staged, "truncated".getBytes(StandardCharsets.UTF_8));

        assertFalse(isAlready(staged, "1.17.1"));
    }

    @Test
    @DisplayName("a jar without a plugin.yml is not the release")
    void restagesWhenNotAPlugin(@TempDir Path dir) throws Exception {
        Path staged = dir.resolve("ExyliaLib.jar");
        try (OutputStream out = Files.newOutputStream(staged);
             ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zip.write("Manifest-Version: 1.0\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        assertFalse(isAlready(staged, "1.17.1"));
    }

    @Test
    @DisplayName("nothing staged means nothing to skip")
    void handlesMissingFile(@TempDir Path dir) throws Exception {
        assertFalse(isAlready(dir.resolve("absent.jar"), "1.17.1"));
    }

    @Test
    @DisplayName("no expected version never skips a download")
    void blankVersionDoesNotSkip(@TempDir Path dir) throws Exception {
        assertFalse(isAlready(jar(dir, "ExyliaLib.jar", "1.17.1"), null));
    }
}
