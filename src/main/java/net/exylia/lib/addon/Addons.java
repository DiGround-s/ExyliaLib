package net.exylia.lib.addon;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.exylia.lib.task.Tasks;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * The add-ons a plugin's license owns, downloaded into its {@code addons/} folder.
 *
 * <p>An add-on is paid content for one plugin (maps, configurations), bought
 * apart. There is no key for it: Exylia's license server is asked with the
 * plugin's own. Each comes as one zip, kept as it is and read in place, for
 * example by {@link net.exylia.lib.mappack.MapPacks.Builder#archives}.
 *
 * <pre>{@code
 * Addons.download(plugin, loader.getLoaderSettings().getLicenseKey())
 *         .thenAccept(fresh -> packs.installNew());
 * }</pre>
 *
 * <p>Never in the way: with no internet, no license or our server down it logs
 * one line and completes with what it got, and every zip already there, or put
 * there by hand, keeps working.
 *
 * @since 1.814.0
 */
public final class Addons {

    /** The folder inside the plugin's data folder. */
    public static final String FOLDER = "addons";

    private static final String BASE = System.getProperty("exylia.addons.url", "https://licenses.exylia.net");
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofMinutes(10);
    private static final int MAX_ANSWER_BYTES = 256 * 1024;
    private static final long MAX_ZIP_BYTES = 64L * 1024 * 1024;

    private Addons() {
    }

    /** One add-on on disk. */
    public record Addon(@NotNull String slug, @NotNull String name, @NotNull String version, @NotNull File file) {
    }

    /**
     * Brings {@code addons/} up to date with what the license owns. Runs off
     * the server threads; the future never fails.
     *
     * @param plugin     the plugin whose add-ons they are
     * @param licenseKey its license key; nothing happens without one
     * @return the add-ons downloaded now: new ones, and newer versions of those already there
     */
    public static @NotNull CompletableFuture<List<Addon>> download(@NotNull Plugin plugin, @Nullable String licenseKey) {
        Objects.requireNonNull(plugin, "plugin");
        CompletableFuture<List<Addon>> out = new CompletableFuture<>();
        if (licenseKey == null || licenseKey.isBlank()) {
            out.complete(List.of());
            return out;
        }
        Tasks.of(plugin).runAsync(() -> out.complete(sync(plugin, licenseKey.trim(), BASE)));
        return out;
    }

    /** A plugin's version, as its plugin.yml has it. */
    @SuppressWarnings("deprecation")
    public static @NotNull String versionOf(@NotNull Plugin plugin) {
        return plugin.getDescription().getVersion();
    }

    static List<Addon> sync(Plugin plugin, String licenseKey, String base) {
        List<Addon> fresh = new ArrayList<>();
        HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT)
                .version(base.startsWith("http://") ? HttpClient.Version.HTTP_1_1 : HttpClient.Version.HTTP_2).build();
        try {
            JsonObject ask = new JsonObject();
            ask.addProperty("licenseKey", licenseKey);
            ask.addProperty("plugin", plugin.getName());
            for (JsonElement element : post(http, base + "/api/addons", ask).getAsJsonArray("addons")) {
                JsonObject offer = element.getAsJsonObject();
                try {
                    Addon addon = fetch(plugin, http, base, licenseKey, offer);
                    if (addon != null) {
                        fresh.add(addon);
                    }
                } catch (IOException | RuntimeException failure) {
                    plugin.getLogger().warning("Add-on " + offer.get("name") + " could not be downloaded: "
                            + reason(failure) + ". It is tried again on the next start.");
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException failure) {
            plugin.getLogger().info("The add-ons of this license could not be checked: " + reason(failure));
        } finally {
            http.shutdown();
        }
        return List.copyOf(fresh);
    }

    private static @Nullable Addon fetch(Plugin plugin, HttpClient http, String base, String licenseKey, JsonObject offer)
            throws IOException, InterruptedException {
        String slug = offer.get("slug").getAsString();
        if (!slug.matches("[a-z0-9-]{1,64}")) {
            throw new IOException("unexpected name");
        }
        Path folder = plugin.getDataFolder().toPath().resolve(FOLDER);
        Path file = folder.resolve(slug + ".zip");
        if (Files.isRegularFile(file) && sha256(file).equals(offer.get("sha256").getAsString())) {
            return null;
        }
        JsonObject ask = new JsonObject();
        ask.addProperty("licenseKey", licenseKey);
        ask.addProperty("slug", slug);
        JsonObject grant = post(http, base + "/api/addons/download", ask);
        Files.createDirectories(folder);
        Path part = Files.createTempFile(folder, slug, ".part");
        try {
            // The link carries its own signature: a second credential would be refused.
            HttpResponse<InputStream> answer = http.send(HttpRequest.newBuilder(URI.create(grant.get("url").getAsString()))
                    .timeout(DOWNLOAD_TIMEOUT).header("User-Agent", "ExyliaLib").build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = answer.body()) {
                if (answer.statusCode() != 200) {
                    throw new IOException("the download answered " + answer.statusCode());
                }
                long left = MAX_ZIP_BYTES;
                try (var to = Files.newOutputStream(part)) {
                    byte[] buffer = new byte[64 * 1024];
                    for (int read; (read = in.read(buffer)) >= 0; ) {
                        if ((left -= read) < 0) {
                            throw new IOException("the file is too large");
                        }
                        to.write(buffer, 0, read);
                    }
                }
            }
            if (!sha256(part).equals(grant.get("sha256").getAsString())) {
                throw new IOException("the file arrived damaged");
            }
            Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
        Addon addon = new Addon(slug, offer.get("name").getAsString(), grant.get("version").getAsString(), file.toFile());
        plugin.getLogger().info("Add-on downloaded: " + addon.name() + " " + addon.version());
        return addon;
    }

    private static JsonObject post(HttpClient http, String url, JsonObject body) throws IOException, InterruptedException {
        HttpResponse<InputStream> answer = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT)
                .header("Content-Type", "application/json").header("User-Agent", "ExyliaLib")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(), HttpResponse.BodyHandlers.ofInputStream());
        String text;
        try (InputStream in = answer.body()) {
            text = new String(in.readNBytes(MAX_ANSWER_BYTES), StandardCharsets.UTF_8);
        }
        JsonObject json;
        try {
            json = JsonParser.parseString(text).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException malformed) {
            throw new IOException("the license server answered " + answer.statusCode());
        }
        if (answer.statusCode() != 200) {
            JsonObject error = json.getAsJsonObject("error");
            throw new IOException(error == null ? "the license server answered " + answer.statusCode() : error.get("message").getAsString());
        }
        return json.getAsJsonObject("data");
    }

    private static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
                in.transferTo(java.io.OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String reason(Exception failure) {
        return failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
    }
}
