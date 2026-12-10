package net.exylia.lib.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The network half of both updaters: where a release may come from, and the
 * download that checks it.
 *
 * <p>Every hop is checked, not only the first. A redirect is followed only
 * over https and only to GitHub's own release hosts, so a {@code Location}
 * header cannot send the updater to fetch a jar from anywhere else. When a
 * release carries a {@code <asset>.sha256} next to the jar, the download must
 * match it; a release without one is accepted as before.
 */
final class UpdateDownloads {

    /** The hosts a release lookup or download may touch. */
    static final Set<String> HOSTS = Set.of(
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com");

    private static final int MOST_REDIRECTS = 5;
    private static final Pattern SHA256 = Pattern.compile("\\b([0-9a-fA-F]{64})\\b");

    private UpdateDownloads() {
        throw new AssertionError("No instances.");
    }

    /**
     * Resolves a {@code Location} against the URL that answered with it and
     * refuses anything that is not https on a GitHub release host.
     *
     * @param base     the URL that was asked
     * @param location where it pointed, absolute or relative
     * @return the URL to follow
     * @throws IOException when the target is not trusted
     */
    static String follow(String base, String location) throws IOException {
        URI target;
        try {
            target = URI.create(base).resolve(location.trim());
        } catch (IllegalArgumentException unreadable) {
            throw new IOException("Unreadable redirect: " + location);
        }
        if (!trusted(target)) {
            throw new IOException("Refusing a redirect to " + target.getScheme() + "://" + target.getHost());
        }
        return target.toString();
    }

    /** Whether a URL is https on one of {@link #HOSTS}. */
    static boolean trusted(URI target) {
        String host = target.getHost();
        return "https".equalsIgnoreCase(target.getScheme())
                && host != null && HOSTS.contains(host.toLowerCase(Locale.ROOT));
    }

    /**
     * Downloads a release asset into a file, following trusted redirects only,
     * and checks it against the release's {@code .sha256} when there is one.
     *
     * @param url       the versioned asset URL
     * @param into      the file to write
     * @param agent     the User-Agent
     * @param timeoutMs connect timeout; reads wait twice as long
     * @throws IOException on any failure, a refused host or a checksum mismatch
     */
    static void download(String url, Path into, String agent, int timeoutMs) throws IOException {
        HttpURLConnection connection = open(url, agent, timeoutMs);
        try {
            try (InputStream in = connection.getInputStream(); OutputStream out = Files.newOutputStream(into)) {
                in.transferTo(out);
            }
        } finally {
            connection.disconnect();
        }
        String expected = checksum(url + ".sha256", agent, timeoutMs);
        if (expected != null) {
            verify(into, expected);
        }
    }

    /** The checksum a release publishes for an asset, or {@code null} when it publishes none. */
    private static String checksum(String url, String agent, int timeoutMs) throws IOException {
        HttpURLConnection connection;
        try {
            connection = open(url, agent, timeoutMs);
        } catch (NotFound none) {
            return null;
        }
        try (InputStream in = connection.getInputStream()) {
            String body = new String(in.readNBytes(4096), StandardCharsets.UTF_8);
            Matcher matcher = SHA256.matcher(body);
            if (!matcher.find()) {
                throw new IOException("The release's checksum file is unreadable");
            }
            return matcher.group(1);
        } finally {
            connection.disconnect();
        }
    }

    /**
     * Fails unless a file's SHA-256 is {@code expected}.
     *
     * @param file     the downloaded file
     * @param expected the hex digest the release publishes
     * @throws IOException on a mismatch
     */
    static void verify(Path file, String expected) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IOException(impossible);
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[8192];
            for (int read; (read = in.read(buffer)) != -1; ) {
                digest.update(buffer, 0, read);
            }
        }
        String actual = HexFormat.of().formatHex(digest.digest());
        if (!actual.equalsIgnoreCase(expected.trim())) {
            throw new IOException("The download does not match the release's SHA-256 checksum");
        }
    }

    /** Opens a GET, following trusted redirects by hand, answering only a 200. */
    private static HttpURLConnection open(String url, String agent, int timeoutMs) throws IOException {
        String target = url;
        if (!trusted(URI.create(target))) {
            throw new IOException("Refusing to download from " + target);
        }
        for (int hop = 0; hop <= MOST_REDIRECTS; hop++) {
            HttpURLConnection connection = (HttpURLConnection) URI.create(target).toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs * 2);
            connection.setRequestProperty("User-Agent", agent);
            int code = connection.getResponseCode();
            if (code == 200) {
                return connection;
            }
            String location = connection.getHeaderField("Location");
            connection.disconnect();
            if (code == 404) {
                throw new NotFound(target);
            }
            if (code / 100 != 3 || location == null) {
                throw new IOException("Download returned HTTP " + code);
            }
            target = follow(target, location);
        }
        throw new IOException("Too many redirects downloading " + url);
    }

    /** An asset the release does not have. */
    private static final class NotFound extends IOException {
        NotFound(String url) {
            super("Not found: " + url);
        }
    }
}
