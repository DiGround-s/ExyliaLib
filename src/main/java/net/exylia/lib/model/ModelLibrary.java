package net.exylia.lib.model;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.exylia.lib.config.internal.BundledResources;
import org.bukkit.Material;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The models ExyliaLib ships with: bosses, monsters, characters, animals and props, animated and ready to be worn by
 * name from any plugin, with nothing to install.
 *
 * <pre>{@code
 * // No file in plugins/<Plugin>/models: the library's knight.
 * Models.of(this).attach(mob, "soulbound_knight", ModelOptions.DEFAULT);
 *
 * // For a screen that offers them, without reading one:
 * ModelLibrary.entries().forEach(entry -> row(entry.name(), entry.icon(), entry.kind()));
 * }</pre>
 *
 * <p>A plugin's own folder always wins over a library model of the same name, so {@link PluginModels#export} hands a
 * server the Blockbench project to make its own. Each model is read from the jar the first time somebody asks for it
 * and kept: a server pays only for the ones it uses. Who made them and under which licence is in every entry, and in
 * the jar's {@code model-library/CREDITS.md}.
 *
 * @since 1.809.0
 */
public final class ModelLibrary {

    private static final String FOLDER = "model-library/";
    private static final Map<String, Model> READ = new ConcurrentHashMap<>();

    private ModelLibrary() {
        throw new AssertionError("No instances.");
    }

    /** What a library model is, for screens that group them. */
    public enum Kind { BOSS, MONSTER, CHARACTER, ANIMAL, PROP }

    /**
     * A library model as a screen lists it, known without reading the model.
     *
     * @param name       what it is asked for by
     * @param kind       what it is
     * @param icon       an item that stands for it
     * @param cubes      how many cubes it is drawn with
     * @param animations the animations it has, sorted
     * @param author     who made it
     * @param license    the licence it is shared under, as SPDX names it
     * @param source     where it comes from
     */
    public record Entry(@NotNull String name, @NotNull Kind kind, @NotNull Material icon, int cubes,
                        @NotNull List<String> animations, @NotNull String author, @NotNull String license,
                        @NotNull String source) {
    }

    /** The index is read on first use, once. */
    private static final class Index {
        private static final Map<String, Entry> ENTRIES = load();

        private static Map<String, Entry> load() {
            Map<String, Entry> entries = new TreeMap<>();
            String text = text("library.json");
            if (text != null) {
                for (Map.Entry<String, JsonElement> one : JsonParser.parseString(text).getAsJsonObject().entrySet()) {
                    JsonObject said = one.getValue().getAsJsonObject();
                    List<String> animations = new ArrayList<>();
                    said.getAsJsonArray("animations").forEach(name -> animations.add(name.getAsString()));
                    Material icon = Material.getMaterial(said.get("icon").getAsString());
                    entries.put(one.getKey(), new Entry(one.getKey(),
                            Kind.valueOf(said.get("kind").getAsString().toUpperCase(Locale.ROOT)),
                            icon == null ? Material.ARMOR_STAND : icon, said.get("cubes").getAsInt(),
                            List.copyOf(animations), said.get("author").getAsString(),
                            said.get("license").getAsString(), said.get("source").getAsString()));
                }
            }
            return Collections.unmodifiableMap(entries);
        }
    }

    /** Every library model, sorted by name. */
    public static @NotNull Collection<Entry> entries() {
        return Index.ENTRIES.values();
    }

    /** One of them by name, in any case, or {@code null}. */
    public static @Nullable Entry entry(@NotNull String name) {
        return Index.ENTRIES.get(key(name));
    }

    /** The model by that name, read the first time it is asked for, or {@code null} when the library has none. */
    static @Nullable Model model(@NotNull String name) {
        String key = key(name);
        if (!Index.ENTRIES.containsKey(key)) {
            return null;
        }
        return READ.computeIfAbsent(key, wanted -> {
            String text = project(wanted);
            return text == null ? null : Models.read(text, wanted, problem ->
                    Logger.getLogger("ExyliaLib").warning(FOLDER + wanted + ": " + problem));
        });
    }

    /** The Blockbench project itself, as it is packaged. */
    @ApiStatus.Internal
    static @Nullable String project(@NotNull String name) {
        return text(key(name) + ".bbmodel");
    }

    private static String key(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }

    private static @Nullable String text(String file) {
        try (InputStream in = BundledResources.open(ModelLibrary.class.getClassLoader(), FOLDER + file)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            Logger.getLogger("ExyliaLib").log(Level.WARNING, FOLDER + file + " could not be read", unreadable);
            return null;
        }
    }
}
