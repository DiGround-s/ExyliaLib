package net.exylia.lib.internal;

import com.google.gson.JsonParser;
import net.exylia.lib.ExyliaLib;
import org.bukkit.Bukkit;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Predicate;
import java.util.jar.JarFile;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;

/**
 * Checks for a newer version of ExyliaLib after the server has started,
 * downloads it and writes it to {@code plugins/update/} so the server applies
 * it on the next restart.
 *
 * <p>This runs asynchronously — it never blocks the main thread. Everything
 * it reads comes from one URL: {@code releases/latest/download/ExyliaLib.jar},
 * which every release publishes under that fixed name. Asking for it without
 * following the redirect answers with the release it currently points at, so
 * the newest version is read from the {@code Location} header without
 * downloading anything.
 *
 * <p>The update is gated by {@code auto-update: true} in
 * {@code plugins/ExyliaLib/config.yml}. If that file is absent, the
 * default is {@code true} and the file is generated on first run. A new major
 * also needs {@code auto-update-major: true}, off by default; until then the
 * server keeps getting the fixes of the major it runs, which the release's
 * {@code lib-manifest.json} names.
 *
 * @since 1.6.0
 */
public final class ExyliaLibUpdater {

    /**
     * The download that always names the newest release.
     *
     * <p>Resolved by GitHub per request, so a release is visible the moment it
     * exists — unlike a file on the default branch, which is served by a CDN
     * that holds it for five minutes.
     */
    private static final String LATEST_JAR_URL =
        "https://github.com/DiGround-s/ExyliaLib/releases/latest/download/ExyliaLib.jar";

    /** The asset a withdrawn release carries. */
    private static final String WITHDRAWN_URL =
        "https://github.com/DiGround-s/ExyliaLib/releases/download/v%s/withdrawn";

    /** One release's jar, under the same fixed name {@code latest} publishes. */
    private static final String RELEASE_JAR_URL =
        "https://github.com/DiGround-s/ExyliaLib/releases/download/v%s/ExyliaLib.jar";

    /** The newest release of every major, as of the newest release. */
    private static final String MANIFEST_URL =
        "https://github.com/DiGround-s/ExyliaLib/releases/latest/download/lib-manifest.json";

    /**
     * How many redirects to follow looking for the versioned download.
     *
     * <p>One is the release lookup itself. The rest are for a repository that
     * has been renamed or moved to another owner: GitHub answers those with a
     * permanent redirect to the same {@code latest/download} path under the new
     * name, which carries no version, and an updater that read only the first
     * hop reported the release as unreadable and stopped updating itself.
     */
    private static final int MOST_REDIRECTS = 3;

    /** Pulls {@code 1.64.3} out of {@code .../releases/download/v1.64.3/ExyliaLib.jar}. */
    private static final Pattern RELEASE_IN_LOCATION =
        Pattern.compile("/releases/download/v(\\d+\\.\\d+\\.\\d+)/");

    private static final int TIMEOUT_MS = 15_000;

    private ExyliaLibUpdater() {
        throw new AssertionError("No instances.");
    }

    /**
     * Checks for an update and stages it if one is available.
     *
     * <p>Run on shutdown as well as on startup. The server applies
     * {@code plugins/update/} while it is discovering plugins, before it loads
     * any of them, so a jar staged during shutdown is picked up by the very
     * next start: one restart, not two. The startup pass stays as a safety net
     * for servers that are killed rather than stopped, where {@code onDisable}
     * never runs.
     *
     * @param plugin the ExyliaLib plugin instance
     */
    public static UpdateOutcome checkForUpdate(ExyliaLib plugin) {
        LibrarySettings settings = LibrarySettings.load(plugin);

        if (!settings.autoUpdate()) {
            plugin.getLogger().fine("Auto-update is disabled — skipping update check.");
            return new UpdateOutcome(UpdateStatus.DISABLED, version(plugin), null);
        }

        return stageNow(plugin);
    }

    /** The notice of a new major already given on this run, so a poll does not repeat it. */
    private static volatile String announcedMajor;

    /**
     * Checks and stages regardless of {@code auto-update}.
     *
     * <p>What {@code /exylialib update} runs. The setting governs the passes
     * nobody asked for — startup, shutdown, the poll — and an admin typing the
     * command has asked. Nothing else differs: the same release, the same
     * checks, the same staged jar applied on the next restart. That includes a
     * new major, which needs {@code auto-update-major: true} here too: it is
     * the only number allowed to break the plugins this server runs.
     *
     * @param plugin the ExyliaLib plugin instance
     * @return what happened, for a caller that has somebody to tell
     * @since 1.65.0
     */
    public static UpdateOutcome stageNow(ExyliaLib plugin) {
        String currentVersion = version(plugin);

        Release latest;
        try {
            latest = resolveLatest();
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING,
                "Could not check for ExyliaLib updates: " + e.getMessage());
            return new UpdateOutcome(UpdateStatus.FAILED, currentVersion, e.getMessage());
        }

        String notice = null;
        if (isNewMajor(latest.version, currentVersion) && !LibrarySettings.load(plugin).autoUpdateMajor()) {
            notice = majorNotice(latest.version, currentVersion);
            String own = newestOfOwnMajor(plugin, currentVersion);
            latest = new Release(own, RELEASE_JAR_URL.formatted(own));
            notice += waitingNotice(jarVersion(updateDir().resolve("ExyliaLib.jar")), own, currentVersion);
            if (!notice.equals(announcedMajor)) {
                announcedMajor = notice;
                plugin.getLogger().warning(notice);
            }
        }

        if (!isNewer(latest.version, currentVersion)) {
            if (dropWithdrawn(updateDir().resolve("ExyliaLib.jar"), latest.version, ExyliaLibUpdater::isWithdrawn)) {
                plugin.getLogger().warning("The ExyliaLib release waiting in the update folder was withdrawn"
                    + " after this server downloaded it: it was removed and will not be installed.");
            }
            if (notice != null) return new UpdateOutcome(UpdateStatus.FAILED, currentVersion, notice);
            plugin.getLogger().fine("ExyliaLib " + currentVersion + " is up to date.");
            return new UpdateOutcome(UpdateStatus.UP_TO_DATE, currentVersion, null);
        }

        try {
            Path updateDir = updateDir();
            Files.createDirectories(updateDir);
            Path dest = updateDir.resolve("ExyliaLib.jar");

            // Startup already staged this one, or a previous shutdown did.
            // Downloading it again would cost the admin a slower stop for a
            // file that is already the release we would fetch.
            //
            // Checked before announcing anything: on a poll this is the usual
            // outcome, and a line every half hour about a jar that has not
            // moved is noise the console does not need.
            if (isAlready(dest, latest.version)) {
                plugin.getLogger().fine(String.format(
                    "ExyliaLib %s is already staged — will be applied on next restart.",
                    latest.version));
                return new UpdateOutcome(UpdateStatus.ALREADY_STAGED, latest.version, null);
            }

            plugin.getLogger().info(String.format(
                "ExyliaLib %s is available (current: %s). Downloading...",
                latest.version, currentVersion));

            downloadWithVerification(latest, dest);
            plugin.getLogger().info(String.format(
                "ExyliaLib %s ready — will be applied on next restart.", latest.version));
            return new UpdateOutcome(UpdateStatus.STAGED, latest.version, null);
        } catch (Exception e) {
            String why = e.getMessage() + (LibrarySettings.load(plugin).autoUpdateMajor() ? ""
                : waitingNotice(jarVersion(updateDir().resolve("ExyliaLib.jar")), currentVersion, currentVersion));
            plugin.getLogger().log(Level.WARNING, "Failed to download ExyliaLib " + latest.version + ": " + why, e);
            return new UpdateOutcome(UpdateStatus.FAILED, currentVersion, why);
        }
    }

    /**
     * What an update check found.
     *
     * @param status  what happened
     * @param version the version the status is about: the one running for
     *                everything except a staged jar, which names the new one
     * @param detail  why it failed, or {@code null} when it did not
     * @since 1.65.0
     */
    public record UpdateOutcome(UpdateStatus status, String version, String detail) {}

    /** The outcomes an update check has. */
    public enum UpdateStatus {
        /** {@code auto-update} is off, so the automatic passes did nothing. */
        DISABLED,
        /** Nothing newer has been released. */
        UP_TO_DATE,
        /** The newer jar was already sitting in the update folder. */
        ALREADY_STAGED,
        /** The newer jar was downloaded, verified and staged. */
        STAGED,
        /** The release or the download could not be read, or it is a new major nobody accepted. */
        FAILED
    }

    /**
     * Returns whether {@code file} already holds exactly the expected release.
     *
     * <p>Reads the version out of the jar rather than trusting the file name: a
     * staged jar from an interrupted download carries the right name and is not
     * a readable jar at all, and skipping on name alone would keep serving it
     * forever.
     */
    private static boolean isAlready(Path file, String expectedVersion) {
        return expectedVersion != null && expectedVersion.equals(jarVersion(file));
    }

    // ---- internal ----

    /**
     * Removes a staged jar whose release was withdrawn after this server
     * downloaded it.
     *
     * <p>The running version is the latest one again, so nothing else looks at
     * the update folder and the next restart would install the bad release.
     * Only a jar newer than the latest release is asked about, and only one
     * whose release says it was withdrawn is removed: a build an admin put
     * there by hand stays.
     *
     * @return whether the jar was removed
     */
    private static boolean dropWithdrawn(Path staged, String latestVersion, Predicate<String> withdrawn) {
        String version = jarVersion(staged);
        if (version == null || !isNewer(version, latestVersion) || !withdrawn.test(version)) return false;
        try {
            return Files.deleteIfExists(staged);
        } catch (IOException locked) {
            return false;
        }
    }

    /**
     * Whether a release carries the {@code withdrawn} asset, which is how
     * {@code tools/release/channel.sh} marks one. No answer is a no: the jar
     * waiting was a release when it was downloaded.
     */
    private static boolean isWithdrawn(String version) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) URI.create(WITHDRAWN_URL.formatted(version)).toURL().openConnection();
            conn.setRequestMethod("HEAD");
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", "ExyliaLib-Updater/1.0");
            // An asset that exists redirects to where it is stored; a missing one is a 404.
            return conn.getResponseCode() == HttpURLConnection.HTTP_MOVED_TEMP;
        } catch (IOException | RuntimeException unreachable) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** The newest release of the major this server runs, or the running version when nobody says. */
    private static String newestOfOwnMajor(ExyliaLib plugin, String current) {
        Path manifest = null;
        try {
            manifest = Files.createTempFile("ExyliaLib", ".json");
            downloadFile(MANIFEST_URL, manifest);
            String newest = newestOfMajor(Files.readString(manifest), current);
            return newest == null ? current : newest;
        } catch (IOException unreachable) {
            plugin.getLogger().warning("Could not check for fixes to ExyliaLib " + current + ": " + unreachable.getMessage());
            return current;
        } finally {
            if (manifest != null) manifest.toFile().delete();
        }
    }

    /**
     * Reads {@code latest.major<N>} for the major of {@code current}, or
     * {@code null} when the manifest does not name a release of that major.
     * Only the number is taken from it: where the jar comes from and its
     * checksum are the release's own, as for any other update.
     */
    private static String newestOfMajor(String manifest, String current) {
        int[] running = parseTriple(current);
        if (running == null) return null;
        try {
            String newest = JsonParser.parseString(manifest).getAsJsonObject()
                .getAsJsonObject("latest").get("major" + running[0]).getAsString();
            return newest.matches(running[0] + "\\.\\d+\\.\\d+") ? newest : null;
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    /** What to add when a new major waits in the update folder, whichever it is; a fix of this major replaces it. */
    private static String waitingNotice(String waiting, String own, String current) {
        if (waiting == null || !isNewMajor(waiting, current) || isNewer(own, current)) return "";
        return " ExyliaLib " + waiting + " is already waiting in the update folder and the next restart installs it:"
            + " delete it to stay.";
    }

    private static String majorNotice(String latest, String current) {
        return "ExyliaLib " + latest + " is a new major version and is not installed by itself (current: " + current
            + "). It may need newer versions of your plugins: update them first, then set auto-update-major: true"
            + " in plugins/ExyliaLib/config.yml and restart.";
    }

    @SuppressWarnings("deprecation")
    private static String version(ExyliaLib plugin) {
        return plugin.getDescription().getVersion();
    }

    /**
     * Returns the {@code plugins/update/} directory, respecting the
     * {@code settings.update-folder} in {@code bukkit.yml}.
     */
    private static Path updateDir() {
        // Bukkit.getUpdateFolderFile() returns the canonical update directory.
        // It respects the server's configured update folder name.
        File updateFolder = Bukkit.getUpdateFolderFile();
        return updateFolder.toPath();
    }

    /**
     * Asks GitHub which release {@code latest} points at, without downloading
     * it.
     *
     * <p>A {@code HEAD} that does not follow the redirect costs a round trip
     * and no body, and neither touches the API nor its 60-requests-per-hour
     * limit. The versioned URL it answers with is what the download then uses:
     * a release published between these two calls cannot swap the bytes
     * underneath a download that is already running.
     */
    private static Release resolveLatest() throws IOException {
        HttpURLConnection conn = null;
        try {
            String target = LATEST_JAR_URL;
            for (int hop = 0; hop < MOST_REDIRECTS; hop++) {
                conn = (HttpURLConnection) URI.create(target).toURL().openConnection();
                conn.setRequestMethod("HEAD");
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(TIMEOUT_MS);
                conn.setReadTimeout(TIMEOUT_MS);
                conn.setRequestProperty("User-Agent", "ExyliaLib-Updater/1.0");

                int code = conn.getResponseCode();
                String location = conn.getHeaderField("Location");
                if (code / 100 != 3 || location == null) {
                    throw new IOException("Latest release lookup returned HTTP " + code);
                }

                String version = versionFromLocation(location);
                // Not the versioned download yet: this hop moved the repository
                // rather than resolving the release, so ask the name it gave us.
                if (version == null) {
                    target = UpdateDownloads.follow(target, location);
                    conn.disconnect();
                    conn = null;
                    continue;
                }
                return new Release(version, UpdateDownloads.follow(target, location));
            }
            throw new IOException("Could not read a version out of " + target
                    + " within " + MOST_REDIRECTS + " redirects");
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IOException("Failed to reach " + LATEST_JAR_URL + ": " + e.getMessage(), e);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Reads the release version out of the URL {@code latest} redirects to, or
     * {@code null} when it is not a release download at all.
     */
    private static String versionFromLocation(String location) {
        if (location == null) return null;
        Matcher matcher = RELEASE_IN_LOCATION.matcher(location);
        return matcher.find() ? matcher.group(1) : null;
    }

    /**
     * Reads the version a jar declares in its {@code plugin.yml}, or
     * {@code null} when the file is absent, unreadable, or not an ExyliaLib
     * jar.
     */
    private static String jarVersion(Path jar) {
        if (!Files.isRegularFile(jar)) return null;
        try (JarFile file = new JarFile(jar.toFile())) {
            ZipEntry entry = file.getEntry("plugin.yml");
            if (entry == null) return null;
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(file.getInputStream(entry), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("version:")) continue;
                    String value = line.substring("version:".length()).trim();
                    if (value.length() >= 2
                        && (value.charAt(0) == '\'' || value.charAt(0) == '"')
                        && value.charAt(value.length() - 1) == value.charAt(0)) {
                        value = value.substring(1, value.length() - 1);
                    }
                    return value.isBlank() ? null : value;
                }
            }
            return null;
        } catch (IOException e) {
            // Truncated, half-written, or not a zip: not the release we want.
            return null;
        }
    }

    private static void downloadWithVerification(Release release, Path dest) throws IOException {
        Path tmp = Files.createTempFile(dest.getParent(), "ExyliaLib", ".tmp");
        try {
            downloadFile(release.url, tmp);

            // What a hash used to cover: a download cut short by a dropped
            // connection is not a readable jar, and one that somehow answered
            // with a different release does not declare this version. Both
            // leave the staged jar untouched instead of handing the server a
            // library it cannot load.
            String downloaded = jarVersion(tmp);
            if (!release.version.equals(downloaded)) {
                throw new IOException(downloaded == null
                    ? "The download is not a readable ExyliaLib jar"
                    : "The download declares " + downloaded + ", expected " + release.version);
            }

            try {
                Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING,
                           StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            Files.deleteIfExists(tmp);
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
    }

    private static void downloadFile(String urlStr, Path dest) throws IOException {
        try {
            UpdateDownloads.download(urlStr, dest, "ExyliaLib-Updater/1.0", TIMEOUT_MS);
        } catch (Exception e) {
            Files.deleteIfExists(dest);
            throw new IOException("Failed to download from " + urlStr + ": " + e.getMessage(), e);
        }
    }

    // --- semver helpers ---

    /**
     * Returns whether {@code candidate} is a release worth installing over
     * {@code current}.
     *
     * <p>Only the direction is checked here; {@link #isNewMajor} is asked
     * separately. What this refuses is going backwards — a build ahead of the
     * newest release, which is what a developer running a local jar has, is
     * left alone rather than pulled back to it.
     */
    private static boolean isNewer(String candidate, String current) {
        int[] a = parseTriple(candidate);
        int[] b = parseTriple(current);
        if (a == null) return false;
        if (b == null) return true;
        return compareSemver(a, b) > 0;
    }

    /** Whether {@code candidate} is of a higher major than {@code current}, the only step that may break plugins. */
    private static boolean isNewMajor(String candidate, String current) {
        int[] a = parseTriple(candidate);
        int[] b = parseTriple(current);
        return a != null && b != null && a[0] > b[0];
    }

    private static int[] parseTriple(String v) {
        if (v == null || v.isBlank()) return null;
        String[] parts = v.split("\\.");
        if (parts.length < 2) return null;
        try {
            return new int[]{
                Integer.parseInt(parts[0]),
                Integer.parseInt(parts[1]),
                parts.length >= 3 ? Integer.parseInt(parts[2]) : 0
            };
        } catch (NumberFormatException e) { return null; }
    }

    private static int compareSemver(int[] a, int[] b) {
        for (int i = 0; i < 3; i++) {
            int diff = a[i] - b[i];
            if (diff != 0) return diff;
        }
        return 0;
    }

    // --- the release `latest` currently points at ---

    private record Release(String version, String url) {}
}
