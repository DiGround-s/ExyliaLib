package net.exylia.lib.mappack;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * One plugin's pack of ready-made maps: {@code <root>pack.yml} plus, under
 * {@code <root>maps/}, a {@code <map>.schem} and a {@code <map>.json} per map.
 *
 * <p>{@code pack.yml} needs only {@code maps} (the map names, in install
 * order); {@code id} defaults to the plugin's name. Any other key is the
 * consuming plugin's (team variants, kits) and is read from {@link #descriptor()}.
 *
 * <p>A pack may also come in an add-on zip, with {@code pack.yml} and {@code maps/}
 * at its top level (see {@link MapPacks.Builder#archives}); it is read without
 * being extracted.
 *
 * @param plugin     the plugin whose jar carries the pack, or that the archive is for
 * @param root       the folder inside the jar, ending in {@code /}; empty for an archive
 * @param descriptor {@code pack.yml}
 * @param archive    the zip it comes in, or {@code null} for a jar
 * @since 1.745.0
 */
public record MapPack(@NotNull Plugin plugin, @NotNull String root, @NotNull YamlConfiguration descriptor,
                      @Nullable File archive) {

    /** A pack in a plugin's jar. */
    public MapPack(@NotNull Plugin plugin, @NotNull String root, @NotNull YamlConfiguration descriptor) {
        this(plugin, root, descriptor, null);
    }

    /** The pack's id: {@code id} in pack.yml, else the plugin's name (the file's, for an archive). */
    public @NotNull String id() {
        return descriptor.getString("id", archive == null ? plugin.getName() : archive.getName().replaceFirst("\\.zip$", ""));
    }

    /** The map names it ships, in install order. */
    public @NotNull List<String> maps() {
        return descriptor.getStringList("maps");
    }

    /**
     * A map's {@code .json}.
     *
     * @param map the map name
     * @return the parsed object
     * @throws IOException when the jar has no such file or it is not a JSON object
     */
    public @NotNull JsonObject meta(@NotNull String map) throws IOException {
        try (InputStream in = resource(map + ".json")) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IllegalStateException | com.google.gson.JsonParseException malformed) {
            throw new IOException(map + ".json is not a JSON object: " + malformed.getMessage(), malformed);
        }
    }

    /**
     * A map's {@code .schem}, opened from where the pack is. The caller closes it.
     *
     * @param map the map name
     * @return the stream
     * @throws IOException when the jar has no such file
     */
    public @NotNull InputStream schematic(@NotNull String map) throws IOException {
        return resource(map + ".schem");
    }

    private @NotNull InputStream resource(String file) throws IOException {
        if (archive != null) {
            return entry(archive, root + "maps/" + file);
        }
        @Nullable InputStream in = plugin.getResource(root + "maps/" + file);
        if (in == null) {
            throw new IOException(plugin.getName() + " has no " + root + "maps/" + file);
        }
        return in;
    }

    /** One file of a zip; closing the stream closes the zip. */
    static @NotNull InputStream entry(File archive, String name) throws IOException {
        ZipFile zip = new ZipFile(archive);
        try {
            ZipEntry entry = zip.getEntry(name);
            if (entry == null) {
                throw new IOException(archive.getName() + " has no " + name);
            }
            return new FilterInputStream(zip.getInputStream(entry)) {
                @Override
                public void close() throws IOException {
                    try (zip) {
                        super.close();
                    }
                }
            };
        } catch (IOException | RuntimeException failure) {
            zip.close();
            throw failure;
        }
    }
}
