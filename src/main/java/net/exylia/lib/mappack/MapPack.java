package net.exylia.lib.mappack;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * One plugin's pack of ready-made maps: {@code <root>pack.yml} plus, under
 * {@code <root>maps/}, a {@code <map>.schem} and a {@code <map>.json} per map.
 *
 * <p>{@code pack.yml} needs only {@code maps} (the map names, in install
 * order); {@code id} defaults to the plugin's name. Any other key is the
 * consuming plugin's (team variants, kits) and is read from {@link #descriptor()}.
 *
 * @param plugin     the plugin whose jar carries the pack
 * @param root       the resource folder inside that jar, ending in {@code /}
 * @param descriptor {@code pack.yml}
 * @since 1.745.0
 */
public record MapPack(@NotNull Plugin plugin, @NotNull String root, @NotNull YamlConfiguration descriptor) {

    /** The pack's id: {@code id} in pack.yml, else the plugin's name. */
    public @NotNull String id() {
        return descriptor.getString("id", plugin.getName());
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
     * A map's {@code .schem}, opened from the jar. The caller closes it.
     *
     * @param map the map name
     * @return the stream
     * @throws IOException when the jar has no such file
     */
    public @NotNull InputStream schematic(@NotNull String map) throws IOException {
        return resource(map + ".schem");
    }

    private @NotNull InputStream resource(String file) throws IOException {
        @Nullable InputStream in = plugin.getResource(root + "maps/" + file);
        if (in == null) {
            throw new IOException(plugin.getName() + " has no " + root + "maps/" + file);
        }
        return in;
    }
}
