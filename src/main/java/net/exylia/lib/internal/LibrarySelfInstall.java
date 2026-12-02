package net.exylia.lib.internal;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Puts a staged ExyliaLib release in place itself while the server stops, instead of trusting the
 * server's update folder to do it on the next start.
 *
 * <p>The update folder does not apply everywhere: Spigot and hybrid servers only swap a staged jar
 * named like the installed one, and Paper fails when two ExyliaLib jars sit in {@code plugins/}. A
 * server where it never applies runs the old library forever, and every plugin built for a newer
 * one stays off "until a restart", restart after restart. Doing the swap here ends that loop on the
 * first clean stop, whatever staged the jar: the library's own updater, an admin, or a plugin's
 * loader that held its plugin back.
 *
 * <p>Runs last in {@code onDisable}. Replacing the jar by a rename is safe then: Paper loads the
 * library from its remapped copy, and on other servers the open jar keeps its old contents. When the
 * swap cannot be done (a locked file on Windows, a dev symlink) the staged jar stays where it is and
 * the server's update folder remains the fallback, as before.
 *
 * @since 1.704.0
 */
public final class LibrarySelfInstall {

    private static final String NAME = "ExyliaLib";

    private LibrarySelfInstall() {
        throw new AssertionError("No instances.");
    }

    /** Installs the newest staged release over the running library's jar, if one is newer. */
    @SuppressWarnings("deprecation")
    public static void run(@NotNull Plugin library) {
        Logger log = library.getLogger();
        try {
            install(library.getDataFolder().toPath().getParent(), Bukkit.getUpdateFolderFile().toPath(),
                    library.getDescription().getVersion(), log);
        } catch (IOException | RuntimeException failure) {
            log.log(Level.WARNING, "Could not install the staged ExyliaLib; the server's update folder will try on the next start: "
                    + failure.getMessage());
        }
    }

    /**
     * Moves the newest staged jar newer than {@code running} over the installed one, sets aside any
     * other ExyliaLib jar in {@code plugins}, and clears every staged jar that is left.
     *
     * @return the jar the release now lives in, or {@code null} when nothing was installed
     */
    static @Nullable Path install(@NotNull Path plugins, @NotNull Path update, @NotNull String running,
                                  @NotNull Logger log) throws IOException {
        List<Path> staged = libraryJars(update);
        Path newest = null;
        String newestVersion = running;
        for (Path jar : staged) {
            String version = PluginUpdater.describe(jar).version();
            if (PluginUpdater.isNewer(version, newestVersion)) {
                newest = jar;
                newestVersion = version;
            }
        }
        if (newest == null) {
            // Nothing newer: what is left would at best reinstall this version, at worst downgrade it.
            for (Path jar : staged) Files.deleteIfExists(jar);
            return null;
        }

        List<Path> installed = libraryJars(plugins);
        Path target = target(installed, running, plugins);
        // A developer's link to a build folder: replacing it would cut the link.
        if (Files.isSymbolicLink(target)) return null;

        PluginUpdater.move(newest, target);
        for (Path jar : staged) {
            if (!jar.equals(newest)) Files.deleteIfExists(jar);
        }
        for (Path other : installed) {
            if (other.equals(target)) continue;
            // Two jars with one plugin name make the server pick either, or fail to update both.
            Path aside = other.resolveSibling(other.getFileName() + ".duplicate");
            try {
                PluginUpdater.move(other, aside);
                log.warning("Set aside a second ExyliaLib jar: " + other.getFileName() + " -> " + aside.getFileName());
            } catch (IOException locked) {
                log.warning("Another ExyliaLib jar is in plugins/ and could not be set aside: " + other.getFileName()
                        + ". Delete it so only one remains.");
            }
        }
        log.info("ExyliaLib " + newestVersion + " installed; it runs from the next start.");
        return target;
    }

    /** The jar the server loaded: the one at the running version, else {@code ExyliaLib.jar}, else any. */
    private static Path target(List<Path> installed, String running, Path plugins) {
        for (Path jar : installed) {
            if (running.equals(PluginUpdater.describe(jar).version())) return jar;
        }
        Path plain = plugins.resolve(NAME + ".jar");
        if (installed.contains(plain) || installed.isEmpty()) return plain;
        return installed.get(0);
    }

    /** Every top-level jar in {@code dir} whose plugin.yml names ExyliaLib, sorted by file name. */
    private static List<Path> libraryJars(Path dir) throws IOException {
        List<Path> jars = new ArrayList<>();
        if (!Files.isDirectory(dir)) return jars;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.jar")) {
            for (Path jar : files) {
                if (NAME.equals(PluginUpdater.describe(jar).name())) jars.add(jar);
            }
        }
        jars.sort(null);
        return jars;
    }
}
