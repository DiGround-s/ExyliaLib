package net.exylia.lib.model;

import net.exylia.lib.model.internal.ModelFolder;
import net.exylia.lib.model.internal.ModelRuntime;
import net.exylia.lib.model.internal.PackRuntime;
import net.exylia.lib.model.internal.PlacedModelRuntime;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One plugin's models: the ones in its {@code models} folder, and the ones it
 * put on carriers.
 *
 * <pre>{@code
 * PluginModels models = Models.of(this);
 *
 * // On the mob's thread, as it spawns:
 * ModelInstance live = models.attach(mob, "stone_golem", ModelOptions.DEFAULT.withScale(1.3));
 * }</pre>
 *
 * <p>The folder is {@code plugins/<Plugin>/models/}: every {@code .bbmodel}
 * in it is a model named after its file, read again whenever it changes, so
 * saving in Blockbench is the whole reload.
 *
 * @since 1.317.0
 */
public final class PluginModels {

    private final Plugin plugin;
    private final ModelFolder folder;
    /** The library models this plugin asked for: what the resource pack draws under its name. */
    private final Map<String, Model> borrowed = new ConcurrentHashMap<>();

    PluginModels(@NotNull Plugin plugin) {
        this.plugin = plugin;
        File models = new File(plugin.getDataFolder(), "models");
        this.folder = new ModelFolder(models, problem -> plugin.getLogger().warning("models/" + problem));
    }

    /** The folder its models are read from; it may not exist yet. */
    public @NotNull File folder() {
        return folder.folder();
    }

    /** Every model in its folder, by name, sorted. */
    public @NotNull Collection<String> names() {
        return new TreeSet<>(folder.models().keySet());
    }

    /** Every model in its folder; the library's are not among them (see {@link #available}). */
    public @NotNull Map<String, Model> models() {
        return folder.models();
    }

    /**
     * Every name {@link #model} answers to, sorted: its folder's and the library's ({@link ModelLibrary}). Reads no
     * library model.
     *
     * @since 1.809.0
     */
    public @NotNull Collection<String> available() {
        TreeSet<String> names = new TreeSet<>(folder.models().keySet());
        ModelLibrary.entries().forEach(entry -> names.add(entry.name()));
        return names;
    }

    /**
     * A model from its folder, or since 1.809.0 the library's ({@link ModelLibrary}) when the folder has none by that
     * name.
     *
     * @param name the file's name without {@code .bbmodel}, in any case
     * @return the model, or {@code null} when there is none by that name
     */
    public @Nullable Model model(@NotNull String name) {
        Model own = folder.model(name);
        if (own != null) {
            return own;
        }
        Model shared = ModelLibrary.model(name);
        if (shared != null && borrowed.putIfAbsent(shared.name(), shared) == null) {
            PackRuntime.rebuildSoon();
        }
        return shared;
    }

    /**
     * Copies a library model into its folder, where the server can open it in Blockbench and change it: from then on
     * the folder's is the one drawn. A file already there is left alone.
     *
     * @param name the library model's name
     * @return whether it was copied
     * @since 1.809.0
     */
    public boolean export(@NotNull String name) {
        ModelLibrary.Entry entry = ModelLibrary.entry(name);
        String project = entry == null ? null : ModelLibrary.project(name);
        if (project == null) {
            return false;
        }
        Path target = folder().toPath().resolve(entry.name() + ".bbmodel");
        try {
            Files.createDirectories(target.getParent());
            Files.writeString(target, project, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            return true;
        } catch (FileAlreadyExistsException theirs) {
            return false;
        } catch (IOException failed) {
            plugin.getLogger().warning("models/" + entry.name() + ".bbmodel could not be written: " + failed.getMessage());
            return false;
        }
    }

    /** Its folder's models and the library's it has drawn: what the resource pack holds for it. */
    @NotNull Map<String, Model> drawn() {
        Map<String, Model> all = new TreeMap<>(borrowed);
        all.putAll(folder.models());
        return all;
    }

    /**
     * Reads the folder again now, rather than when it is next asked.
     *
     * @return how many models it holds
     */
    public int reload() {
        return folder.refresh(true);
    }

    /**
     * Puts a model on a carrier.
     *
     * <p>The carrier is hidden &mdash; body, armour and name &mdash; and the model
     * drawn in its place, following it, turning with it, walking when it
     * walks. A carrier that already wears a model takes this one instead.
     * Call it on the carrier's thread: as it spawns, or in a task on it.
     *
     * @param carrier what wears it
     * @param model   the model's name in this plugin's folder
     * @param options how it is worn
     * @return the live model, or {@code null} when there is no such model or the
     *         server cannot draw models
     */
    public @Nullable ModelInstance attach(@NotNull LivingEntity carrier, @NotNull String model,
                                          @NotNull ModelOptions options) {
        Model found = model(model);
        return found == null ? null : attach(carrier, found, options);
    }

    /**
     * Puts a model already read on a carrier; see {@link #attach(LivingEntity, String, ModelOptions)}.
     *
     * @return the live model, or {@code null} when the server cannot draw models
     */
    public @Nullable ModelInstance attach(@NotNull LivingEntity carrier, @NotNull Model model,
                                          @NotNull ModelOptions options) {
        return ModelRuntime.attach(plugin, carrier, model, options);
    }

    /**
     * Stands a model where no entity is: a packet body the library moves (see {@link ModelBody}), ticking in the
     * region of where it stands. Costs the server no entity; clients get only the model and its click box.
     * Safe from any thread.
     *
     * @param at      where it stands, facing its yaw
     * @param model   the model's name in this plugin's folder
     * @param options how it is drawn; {@link ModelOptions#withAudience} for a private preview
     * @return the live model, whose {@link ModelInstance#body()} moves it, or {@code null} when there is no such
     *         model or the server cannot draw models
     * @since 1.728.0
     */
    public @Nullable ModelInstance spawn(@NotNull Location at, @NotNull String model, @NotNull ModelOptions options) {
        return spawn(null, at, model, options);
    }

    /**
     * {@link #spawn(Location, String, ModelOptions)} ticking with an anchor: on the anchor's thread (a pet near
     * its owner lives in the owner's region), and removed when the anchor is (a player: when they leave).
     *
     * @param anchor what it ticks with, or {@code null} for none
     * @since 1.728.0
     */
    public @Nullable ModelInstance spawn(@Nullable Entity anchor, @NotNull Location at, @NotNull String model,
                                         @NotNull ModelOptions options) {
        Model found = model(model);
        return found == null ? null : ModelRuntime.spawn(plugin, anchor, at, found, options);
    }

    /**
     * The editor for what a wearer changes about one of these models: bones,
     * size and place, speeds, hitbox, with a live preview. See {@link ModelTweakEditor}.
     *
     * @param model   the model's name in this plugin's folder
     * @param options how it is worn now; its scale and tweaks are what the editor opens on
     * @return the editor, or {@code null} when there is no such model
     * @since 1.321.0
     */
    public @Nullable ModelTweakEditor tweakEditor(@NotNull String model, @NotNull ModelOptions options) {
        Model found = model(model);
        return found == null ? null : tweakEditor(found, options);
    }

    /** {@link #tweakEditor(String, ModelOptions)} for a model already read. @since 1.321.0 */
    public @NotNull ModelTweakEditor tweakEditor(@NotNull Model model, @NotNull ModelOptions options) {
        return new ModelTweakEditor(plugin, this, model, options);
    }

    /**
     * Places a model that stands there until removed, drawn for each player near it and answering
     * them: growing while looked at, greeting who walks up, playing an animation on a click. See
     * {@link PlacedModel}. Replaces this plugin's placed model of the same id.
     *
     * @param id        unique within this plugin
     * @param model     the model's name in this plugin's folder; one that is missing is drawn as
     *                  soon as it is saved there
     * @param at        where it stands, facing the location's yaw
     * @param options   how it is drawn; its view range is how near a player has to be. Its audience
     *                  is ignored: use {@link PlacedModel#visibleIf}
     * @param reactions how it answers players
     * @return the placed model
     * @since 1.800.0
     */
    public @NotNull PlacedModel place(@NotNull String id, @NotNull String model, @NotNull Location at,
                                      @NotNull ModelOptions options, @NotNull ModelReactions reactions) {
        return PlacedModelRuntime.place(plugin, this, id, model, at, options, reactions);
    }

    /** This plugin's placed model of that id. @since 1.800.0 */
    public @NotNull Optional<PlacedModel> placed(@NotNull String id) {
        return PlacedModelRuntime.placed(plugin.getName(), id);
    }

    /** Every model this plugin placed. @since 1.800.0 */
    public @NotNull Collection<PlacedModel> allPlaced() {
        return PlacedModelRuntime.all(plugin.getName());
    }

    /** Removes this plugin's placed model of that id, if there is one. @since 1.800.0 */
    public void unplace(@NotNull String id) {
        placed(id).ifPresent(PlacedModel::remove);
    }

    /** The model a carrier wears, whoever put it on, or {@code null}. */
    public @Nullable ModelInstance worn(@NotNull Entity carrier) {
        return ModelRuntime.of(carrier);
    }

    /** How many models it has on, carriers and dying ones. */
    public int active() {
        return ModelRuntime.active(plugin.getName());
    }

    /** Takes off every model it put on. Done for it when the plugin is disabled. */
    public void removeAll() {
        PlacedModelRuntime.release(plugin.getName());
        ModelRuntime.release(plugin.getName());
    }

    /** Whether this server can draw models: PacketEvents is installed. */
    public boolean isSupported() {
        return ModelRuntime.isSupported();
    }

    /** What could not be read from one model's files, or nothing when it has no problems or does not exist. */
    public @NotNull List<String> problems(@NotNull String name) {
        Model found = model(name);
        return found == null ? List.of() : found.problems();
    }
}
