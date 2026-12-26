package net.exylia.lib.util.sequence.internal;

import net.exylia.lib.display.DisplayModel;
import net.exylia.lib.display.DisplayMotion;
import net.exylia.lib.util.sequence.internal.Scene.Cube;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * The figures {@code [SCENE]} draws, read from {@code plugins/<Plugin>/scenes/}.
 *
 * <p>Read the first time a line asks for one and again whenever a file there changed, as
 * {@code RagdollAnimations} does with {@code animations/}: a reload of the plugin's own effects is all it takes.
 * The folder is only ever read, so what a server owner puts there stays as they left it.
 */
@ApiStatus.Internal
public final class SceneFolder {

    private static final Map<String, Loaded> LOADED = new ConcurrentHashMap<>();

    /** One piece ready to be sent, {@code from} milliseconds after the scene starts. */
    record Part(DisplayModel model, long from, DisplayMotion motion) {
    }

    /** One scene, solved: playing it is sending it. */
    record Ready(List<Part> parts, long millis, boolean loop) {
    }

    /** @param broken what is wrong with each file that could not be read */
    record Loaded(long signature, Map<String, Ready> scenes, Map<String, String> broken) {
    }

    private SceneFolder() {
    }

    /** The scenes a plugin has, by file name, in order. */
    public static List<String> names(String owner) {
        return List.copyOf(of(owner).scenes().keySet());
    }

    /** @throws IllegalArgumentException saying why there is no such scene */
    static Ready find(String owner, String name) {
        Loaded loaded = of(owner);
        String id = name.trim().toLowerCase(Locale.ROOT);
        Ready ready = loaded.scenes().get(id);
        if (ready != null) {
            return ready;
        }
        String wrong = loaded.broken().get(id);
        throw new IllegalArgumentException(wrong != null ? "scenes/" + id + ".yml: " + wrong
                : "there is no scene called \"" + id + "\" in plugins/" + owner + "/scenes");
    }

    private static Loaded of(String owner) {
        File folder = folder(owner);
        File[] files = folder == null ? null : folder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null) {
            return new Loaded(0, Map.of(), Map.of());
        }
        Arrays.sort(files);
        long signature = 17;
        for (File file : files) {
            signature = signature * 31 + file.getName().hashCode();
            signature = signature * 31 + file.lastModified();
            signature = signature * 31 + file.length();
        }
        Loaded loaded = LOADED.get(owner);
        if (loaded == null || loaded.signature() != signature) {
            loaded = load(files, signature, SceneFolder::look, Logger.getLogger(owner)::warning);
            LOADED.put(owner, loaded);
        }
        return loaded;
    }

    private static File folder(String owner) {
        try {
            Plugin plugin = Bukkit.getPluginManager().getPlugin(owner);
            return plugin == null ? null : new File(plugin.getDataFolder(), "scenes");
        } catch (RuntimeException | LinkageError noServer) {
            return null;
        }
    }

    /** Reads every file; one that is wrong is told and left out, and the rest are still there. */
    static Loaded load(File[] files, long signature, Function<Cube, DisplayModel> look, Consumer<String> problems) {
        Map<String, Ready> scenes = new TreeMap<>();
        Map<String, String> broken = new TreeMap<>();
        for (File file : files) {
            String id = file.getName().substring(0, file.getName().length() - 4).toLowerCase(Locale.ROOT);
            try {
                YamlConfiguration yaml = new YamlConfiguration();
                yaml.loadFromString(Files.readString(file.toPath(), StandardCharsets.UTF_8));
                scenes.put(id, ready(Scene.read(yaml), look));
            } catch (IOException | InvalidConfigurationException | IllegalArgumentException wrong) {
                broken.put(id, wrong.getMessage());
                problems.accept("scenes/" + file.getName() + " was skipped: " + wrong.getMessage());
            }
        }
        return new Loaded(signature, scenes, broken);
    }

    static Ready ready(Scene scene, Function<Cube, DisplayModel> look) {
        Map<Cube, DisplayModel> looks = new java.util.IdentityHashMap<>();
        List<Part> parts = new ArrayList<>();
        for (SceneSolver.Piece piece : SceneSolver.solve(scene)) {
            parts.add(new Part(looks.computeIfAbsent(piece.cube(), look), piece.from(), piece.motion()));
        }
        return new Ready(List.copyOf(parts), SceneSolver.millis(scene), scene.loop());
    }

    /**
     * What a cube is drawn with. Its culling box stays at zero on purpose: the client never culls a display without
     * one, while a box is measured from the scene's anchor and would hide the pieces far from it.
     */
    private static DisplayModel look(Cube cube) {
        DisplayModel model;
        if (cube.item()) {
            Material material = Material.matchMaterial(cube.material());
            if (material == null || !material.isItem()) {
                throw new IllegalArgumentException("there is no item called \"" + cube.material() + "\"");
            }
            model = DisplayModel.item(new ItemStack(material));
        } else {
            try {
                model = DisplayModel.block(Bukkit.createBlockData(cube.material()));
            } catch (IllegalArgumentException unknown) {
                throw new IllegalArgumentException("there is no block called \"" + cube.material() + "\"");
            }
        }
        if (cube.glow() >= 0) {
            model = model.glow(cube.glow());
        }
        return cube.light() < 0 ? model : model.light(cube.light());
    }
}
